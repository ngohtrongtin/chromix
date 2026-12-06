// SPDX-License-Identifier: GPL-3.0-or-later
import { MAX_PROCEDURAL_RULES, proceduralAttribute, proceduralCSS } from './procedural-support.js';
import snfe from '../vendor/ublock/src/js/static-net-filtering.js';
import publicSuffixList from '../vendor/ublock/src/lib/publicsuffixlist/publicsuffixlist.js';
import punycode from '../vendor/ublock/src/lib/punycode.js';
import { FilteringContext } from '../vendor/ublock/src/js/filtering-context.js';
import { CompiledListReader } from '../vendor/ublock/src/js/static-filtering-io.js';
import { fingerprints, isCompiledBundle } from './compiler.js';
import { LIMITS, byteLength, normalizeConfig, webURL, hostname, freeze } from './common.js';
import cosmetic from './generated/cosmetic-filtering.js';
import { domainFromHostname } from '../vendor/ublock/src/js/uri-utils.js';
import { redirectPort, resourceName, modifierRequestSupported, queryModifierSupported, validQueryRewrite } from './network-modifiers.js';

const types = new Set(['stylesheet', 'image', 'object', 'script', 'xmlhttprequest',
    'sub_frame', 'font', 'media', 'websocket', 'ping', 'beacon', 'other', 'main_frame', 'popup', 'popunder']);
let owner;
const token = Symbol('uBO engine owner');

function load(bundle) {
    snfe.reset();
    cosmetic.reset();
    if (bundle) for (const text of bundle.compiled) {
        snfe.fromCompiled(new CompiledListReader(text));
        cosmetic.fromCompiledContent(new CompiledListReader(text), {});
    }
    snfe.freeze();
    snfe.optimize();
    cosmetic.freeze();
}

/** One engine per JS realm, matching upstream's singleton constraint. No browser IO. */
export class UboEngine {
    #closed = false;
    #bundle;
    #sourceMap = new Map();
    #sourceCache = new Map();
    #enabled = false;
    #sites = new Set();
    #generation = 0;
    #revision = 0;
    #sessionId = globalThis.crypto.randomUUID();

    constructor(key) {
        if (key !== token) throw new Error('Use UboEngine.create()');
    }

    static create({ publicSuffixText } = {}) {
        if (owner) throw new Error('Only one uBO engine may exist in a JS realm');
        if (typeof publicSuffixText !== 'string' || !publicSuffixText.trim() || byteLength(publicSuffixText) > LIMITS.listBytes) {
            throw new TypeError('A public suffix list is required');
        }
        publicSuffixList.parse(publicSuffixText, punycode.toASCII);
        // parse() can reuse its buffer while retaining the last hostname query.
        // Invalidate that query before a same-host lookup reads the new bytes.
        publicSuffixList.getDomain('');
        load();
        owner = new UboEngine(token);
        return owner;
    }

    #assertOpen() { if (this.#closed || owner !== this) throw new Error('Engine is closed'); }

    configure({ enabled, disabledSites = [] }) {
        this.#assertOpen();
        const config = normalizeConfig({ version: 1, enabled, disabledSites, subscriptions: [], customRules: '' });
        this.#enabled = config.enabled;
        this.#sites = new Set(config.disabledSites);
        this.#revision++;
    }

    replace(bundle) {
        this.#assertOpen();
        if (!isCompiledBundle(bundle)) throw new TypeError('Expected compiler-produced bundle');
        // Synchronous commit: no event-loop yield exposes a half-loaded rule generation.
        try { load(bundle); } catch (error) { load(this.#bundle); throw error; }
        this.#bundle = bundle;
        this.#sourceMap = new Map(bundle.sourceMap);
        this.#sourceCache.clear();
        this.#generation++;
        this.#revision++;
        return this.status;
    }

    beginLoad() {
        this.#assertOpen();
        snfe.reset();
        cosmetic.reset();
    }

    loadCompiled(text) {
        this.#assertOpen();
        if (typeof text !== 'string' || !text) return;
        snfe.fromCompiled(new CompiledListReader(text));
        cosmetic.fromCompiledContent(new CompiledListReader(text), {});
    }

    finishLoad({ hasResponseModifiers = false, websocketRules = [], responseHeaderRules = [], diagnostics = [], sourceMap } = {}) {
        this.#assertOpen();
        snfe.freeze();
        snfe.optimize();
        cosmetic.freeze();
        this.#bundle = freeze({ hasResponseModifiers, websocketRules, responseHeaderRules, diagnostics });
        this.#sourceMap = sourceMap && typeof sourceMap.get === 'function' ? sourceMap : new Map(sourceMap || []);
        this.#sourceCache.clear();
        this.#generation++;
        this.#revision++;
        return this.status;
    }

    get status() {
        this.#assertOpen();
        return freeze({ generation: this.#generation, enabled: this.#enabled, ready: !!this.#bundle,
            networkRules: snfe.getFilterCount(), cosmeticRules: cosmetic.getFilterCount(),
            hasResponseModifiers: Boolean(this.#bundle?.hasResponseModifiers),
            websocketRules: this.#bundle?.websocketRules?.length || 0,
            diagnostics: this.#bundle?.diagnostics || [] });
    }

    cosmeticPlan({ url, topURL, documentId, hashes = [] }) {
        this.#assertOpen();
        url = webURL(url); topURL = webURL(topURL);
        if (typeof documentId !== 'string' || !documentId || documentId.length > 256 ||
            !Array.isArray(hashes) || hashes.length > 20000 ||
            !hashes.every(hash => Number.isInteger(hash) && hash >= 0 && hash <= 0xFFFFFF)) throw new TypeError('Invalid cosmetic context');
        const base = { documentId, url, sessionId: this.#sessionId, revision: this.#revision, generation: this.#generation };
        const disabled = reason => freeze({ ...base, enabled: false, reason, css: [], procedural: [], proceduralOmitted: 0, exceptions: [] });
        if (!this.#enabled) return disabled('disabled');
        if (!this.#bundle) return disabled('not-ready');
        if (this.#sites.has(hostname(topURL))) return disabled('site-exception');
        const context = new FilteringContext().fromDetails({ url, originURL: url, type: 'generichide' })
            .setTabOriginFromURL(topURL).setMethod('GET');
        const noGeneric = snfe.matchRequest(context, 0b0010) === 2;
        context.setType('specifichide');
        const noSpecific = snfe.matchRequest(context, 0b0010) === 2;
        // Retrieve exceptions even when specific hiding is disabled: they also cancel generics.
        const request = { hostname: hostname(url), domain: domainFromHostname(hostname(url)), url };
        const all = cosmetic.retrieveSpecificSelectors(request, { dontInject: true, noGenericCosmeticFiltering: noGeneric });
        // With specifichide disabled, preserve highly generic CSS with the same exception set.
        const css = noSpecific ? [] : all.injectedCSS ? [all.injectedCSS] : [];
        if (noSpecific && !noGeneric) {
            for (const bucket of Object.values(cosmetic.highlyGeneric)) {
                const selectors = Array.from(bucket.dict).filter(selector => !all.exceptionFilters.includes(selector));
                if (selectors.length) css.push(`${selectors.join(',\n')}\n{display:none!important;}`);
            }
        }
        if (!noGeneric) {
            const generic = cosmetic.retrieveGenericSelectors({ hashes, exceptions: all.exceptionFilters });
            if (generic?.injectedCSS) css.push(generic.injectedCSS);
        }
        const available = noSpecific ? [] : all.proceduralFilters;
        const procedural = [];
        let proceduralSize = 0;
        for (const raw of available) {
            if (procedural.length >= MAX_PROCEDURAL_RULES || raw.length > 65536 || proceduralSize + raw.length > 2 * 1024 * 1024) continue;
            procedural.push(raw); proceduralSize += raw.length;
        }
        const dynamicCSS = proceduralCSS(procedural.map(raw => JSON.parse(raw)), proceduralAttribute(base));
        if (dynamicCSS) css.push(dynamicCSS);
        return freeze({ ...base, enabled: true, reason: noGeneric && noSpecific ? 'cosmetic-exception' : 'rules',
            css, procedural, proceduralOmitted: available.length - procedural.length,
            exceptions: all.exceptionFilters, noGeneric, noSpecific });
    }

    #origins(raw) {
        if (this.#sourceCache.has(raw)) return this.#sourceCache.get(raw);
        const found = new Map();
        for (const key of fingerprints(raw)) {
            const mapped = this.#sourceMap.get(key);
            if (!mapped) continue;
            if (typeof mapped === 'string') {
                found.set(mapped, { source: mapped, line: 0, raw });
            } else {
                for (const entry of mapped) {
                    if (typeof entry === 'string') found.set(entry, { source: entry, line: 0, raw });
                    else found.set(`${entry.source}\n${entry.resource ?? ''}\n${entry.line}`, entry);
                }
            }
        }
        const entries = Array.from(found.values());
        if (this.#sourceCache.size >= 1024) this.#sourceCache.delete(this.#sourceCache.keys().next().value);
        this.#sourceCache.set(raw, entries);
        return entries;
    }

    matchRequest(details, { explain = false, explainBlocks = false } = {}) {
        this.#assertOpen();
        const allow = reason => freeze({ action: 'allow', result: 0, reason, generation: this.#generation });
        if (!this.#enabled) return allow('disabled');
        if (!this.#bundle) return allow('not-ready');
        let url, originURL, topURL;
        try {
            url = webURL(details?.url, ['http:', 'https:', 'ws:', 'wss:']);
            originURL = webURL(details?.originURL);
            topURL = webURL(details?.topURL);
        } catch { return allow('invalid-context'); }
        if (this.#sites.has(hostname(topURL))) return allow('site-exception');
        if (!types.has(details.type)) return allow('unsupported-type');
        const method = details.method ?? 'GET';
        if (typeof method !== 'string' || !/^[A-Za-z]+$/.test(method)) return allow('invalid-context');
        let current = url, modifierCount = 0;
        const modifiers = [];
        const redirectSupported = modifierRequestSupported(url, method, details.type);
        const querySupported = queryModifierSupported(url, method, details.type);
        const record = (kind, directives) => {
            if (!explain) return;
            for (const directive of directives || []) {
                modifierCount++;
                if (modifiers.length >= 32) continue;
                const log = directive.logData();
                if (log) modifiers.push({ kind, rule: log.raw, origins: this.#origins(log.raw) });
            }
        };
        const collectModifiers = (context, kind) => {
            const directives = snfe.matchAndFetchModifiers(context, kind);
            if (!directives || !directives.length) return [];
            record(kind, directives);
            const allowed = new Set();
            for (const item of directives) if (item.result === 2) {
                if (!item.value) return [];
                allowed.add(item.value.toLowerCase());
            }
            const active = [];
            for (const item of directives) if (item.result === 1 && item.value && !allowed.has(item.value.toLowerCase())) {
                if (!active.includes(item.value)) active.push(item.value);
            }
            return active;
        };
        const matchesExtDomains = (host, domains) => {
            if (!domains || !domains.length) return true;
            let hasPos = false, matchedPos = false;
            for (const d of domains) {
                if (!d || d.bad || !d.hn) continue;
                const hn = d.hn.toLowerCase();
                const hit = host === hn || host.endsWith('.' + hn);
                if (d.not) { if (hit) return false; }
                else { hasPos = true; if (hit) matchedPos = true; }
            }
            return !hasPos || matchedPos;
        };
        const collectRemoveHeaders = targetURL => {
            const rules = this.#bundle?.responseHeaderRules;
            if (!rules || !rules.length) return [];
            const host = hostname(targetURL);
            const allowed = new Set();
            let allowAll = false;
            const candidates = [];
            for (const r of rules) {
                if (!matchesExtDomains(host, r.domains)) continue;
                if (r.exception) {
                    if (!r.header) allowAll = true;
                    else allowed.add(r.header);
                } else if (r.header) {
                    candidates.push(r.header);
                }
            }
            if (allowAll || !candidates.length) return [];
            const out = [];
            for (const name of candidates) if (!allowed.has(name) && !out.includes(name)) out.push(name);
            return out;
        };
        const responseModifiers = context => {
            const isDoc = details.type === 'main_frame' || details.type === 'sub_frame';
            const csp = isDoc ? collectModifiers(context, 'csp') : [];
            const permissions = isDoc ? collectModifiers(context, 'permissions') : [];
            const removeHeaders = collectRemoveHeaders(current);
            if (!csp.length && !permissions.length && !removeHeaders.length) return undefined;
            return {
                ...(csp.length ? { csp } : {}),
                ...(permissions.length ? { permissions } : {}),
                ...(removeHeaders.length ? { removeHeaders } : {}),
            };
        };
        const finish = value => freeze({ ...value, generation: this.#generation,
            ...(current !== url ? { evaluatedURL: current } : {}),
            ...(explain ? { modifiers, modifiersTruncated: modifierCount > modifiers.length } : {}) });
        // CDP's URL override does not create another requestPaused event. Rematch
        // each shortened URL here so cleanup cannot bypass rules on the final URL.
        for (let pass = 0; pass <= 8; pass++) {
            const context = new FilteringContext().fromDetails({ url: current, originURL, type: details.type })
                .setTabOriginFromURL(topURL).setMethod(method);
            const result = snfe.matchRequest(context);
            const important = result === 1 && snfe.isBlockImportant();
            const log = (explain && result !== 0 || explainBlocks && result === 1) ? snfe.toLogData() : null;
            const base = { action: result === 1 ? 'block' : 'allow', result, important,
                reason: result === 1 ? 'rule' : result === 2 ? 'exception-rule' : 'no-match',
                ...(log ? { rule: log.raw, origins: this.#origins(log.raw) } : {}) };
            if (result === 1) {
                let attempted = false;
                const directives = snfe.redirectRequest({ ...redirectPort, tokenToURL(context, token) {
                    attempted = token !== 'none'; return redirectPort.tokenToURL(context, token);
                } }, context);
                record('redirect', directives);
                const resource = resourceName(context.redirectURL);
                if (resource && redirectSupported) return finish({ ...base, action: 'redirect', reason: 'redirect-resource', redirectResource: resource });
                return finish({ ...base, ...(attempted ? { modifierStatus: redirectSupported ? 'redirect-resource-type-not-supported' : 'request-modifier-not-supported' } : {}) });
            }
            const directives = snfe.hasQuery(context) ? snfe.filterQuery(context) : undefined;
            record('removeparam', directives);
            if (context.redirectURL === undefined) {
                const respMods = responseModifiers(context);
                return finish({ ...base,
                    ...(respMods ? { responseModifiers: respMods } : {}),
                    ...(current !== url ? { action: 'rewrite', reason: 'removeparam', rewriteURL: current } : {}) });
            }
            if (!querySupported) return finish({ ...base, modifierStatus: 'request-modifier-not-supported' });
            if (!validQueryRewrite(current, context.redirectURL)) return finish({ ...base, reason: 'invalid-query-rewrite' });
            if (pass === 8) return finish({ ...base, reason: 'query-rewrite-limit' });
            current = context.redirectURL;
        }
    }

    matchPopup(details, { explain = false } = {}) {
        this.#assertOpen();
        const allow = reason => freeze({ action: 'allow', result: 0, reason, generation: this.#generation });
        if (!this.#enabled) return allow('disabled');
        if (!this.#bundle) return allow('not-ready');
        let url, originURL, topURL;
        try {
            url = webURL(details?.url);
            originURL = webURL(details?.originURL || details?.topURL);
            topURL = webURL(details?.topURL || details?.originURL);
        } catch { return allow('invalid-context'); }
        if (this.#sites.has(hostname(topURL))) return allow('site-exception');
        for (const kind of ['popup', 'popunder']) {
            const context = new FilteringContext().fromDetails({ url, originURL, type: kind })
                .setTabOriginFromURL(topURL).setMethod('GET');
            const result = snfe.matchRequest(context);
            if (result === 1) {
                const log = snfe.toLogData();
                return freeze({ action: 'block', result: 1, kind, reason: 'rule', generation: this.#generation,
                    ...(log ? { rule: log.raw, origins: this.#origins(log.raw) } : {}) });
            }
            if (result === 2) {
                const log = explain ? snfe.toLogData() : null;
                return freeze({ action: 'allow', result: 2, kind, reason: 'exception-rule', generation: this.#generation,
                    ...(log ? { rule: log.raw, origins: this.#origins(log.raw) } : {}) });
            }
        }
        return allow('no-match');
    }

    close() {
        if (this.#closed) return;
        this.#assertOpen();
        snfe.reset();
        cosmetic.reset();
        this.#closed = true;
        this.#bundle = undefined;
        this.#sourceMap.clear(); this.#sourceCache.clear(); owner = undefined;
    }
}
