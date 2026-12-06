// SPDX-License-Identifier: GPL-3.0-or-later
import { scriptletProblem } from './scriptlets.js';
import { subscriptionLines } from './includes.js';
import { proceduralUnsupported } from './procedural-support.js';
import { redirectPort } from './network-modifiers.js';
import * as sfp from '../vendor/ublock/src/js/static-filtering-parser.js';
import snfe from '../vendor/ublock/src/js/static-net-filtering.js';
import { CompiledListReader, CompiledListWriter } from '../vendor/ublock/src/js/static-filtering-io.js';
import { FORMAT_VERSION, UBO_REVISION, LIMITS, byteLength, freeze, sha256 } from './common.js';
import cosmetic from './generated/cosmetic-filtering.js';
import { takeCosmeticMessages } from './cosmetic-platform.js';

// These require capabilities beyond request/response-header filtering and the supported modifiers.
const unsupportedOptions = [
    'REPLACE', 'URLSKIP',
    'URLTRANSFORM', 'REQUESTHEADER', 'RESPONSEHEADER', 'IPADDRESS',
    'INLINEFONT', 'INLINESCRIPT', 'CNAME', 'EMPTY', 'MP4',
    'GENERICBLOCK', 'WEBRTC', 'ALL',
].map(name => [name.toLowerCase(), sfp[`NODE_TYPE_NET_OPTION_NAME_${name}`]])
    .filter(([, type]) => type !== undefined);
const REMOVABLE_RESPONSE_HEADERS = new Set([
    'location', 'refresh', 'report-to', 'set-cookie', 'x-pingback', 'link', 'nel',
]);
function unsafeRegexReason(pattern, maxLen = 512) {
    if (typeof pattern !== 'string') return '';
    if (pattern.length > maxLen) return 'Regex exceeds length limit';
    if (/\((?:[^()\\]|\\.)*[+*](?:[^()\\]|\\.)*\)\s*(?:[+*]|\{\d+)/.test(pattern)) {
        return 'Unsafe nested quantifier regex';
    }
    return '';
}
function proceduralRegexProblem(spec) {
    if (!spec || typeof spec !== 'object') return '';
    for (const task of spec.tasks || []) {
        if (!Array.isArray(task)) continue;
        const [op, arg] = task;
        if (['has', 'if', 'if-not', 'not'].includes(op)) {
            const nested = proceduralRegexProblem(arg);
            if (nested) return nested;
        } else if (op === 'has-text' || op === 'matches-path') {
            const reason = unsafeRegexReason(arg, 512);
            if (reason) return reason;
        } else if (op === 'matches-attr' || op === 'matches-prop') {
            const reason = unsafeRegexReason(arg?.value, 512);
            if (reason) return reason;
        } else if (op === 'matches-css' || op === 'matches-css-before' || op === 'matches-css-after') {
            const val = arg?.value;
            const reason = Array.isArray(val)
                ? (unsafeRegexReason(val[0], 512) || unsafeRegexReason(val[1], 512))
                : unsafeRegexReason(val, 512);
            if (reason) return reason;
        }
    }
    if (Array.isArray(spec.action) && ['remove-attr', 'remove-class'].includes(spec.action[0])) {
        const reason = unsafeRegexReason(spec.action[1], 512);
        if (reason) return reason;
    }
    return '';
}
const compiledBundles = new WeakSet();

export class RuleCompileError extends Error {
    constructor(message, diagnostics) { super(message); this.name = 'RuleCompileError'; this.diagnostics = diagnostics; }
}

export function isCompiledBundle(bundle) { return compiledBundles.has(bundle); }

export function isTrustedSource(list) {
    if (list?.id === 'user-rules') return true;
    if (list?.trusted !== true || typeof list?.id !== 'string') return false;
    if (!/^https:\/\//i.test(list.id)) return false;
    if (typeof list.finalURL === 'string' && list.finalURL && !/^https:\/\//i.test(list.finalURL)) return false;
    return true;
}

// Called for source attribution too: uBO canonicalizes rule spelling in its logger.
export function fingerprints(raw) {
    const parser = new sfp.AstFilterParser({ maxTokenLength: snfe.MAX_TOKEN_LENGTH });
    parser.parse(raw);
    const writer = new CompiledListWriter();
    if (!snfe.createCompiler().compile(parser, writer)) return [];
    return writer.blocks.get('NETWORK_FILTERS:GOOD') || [];
}

function compileSingleList(list, state) {
    const {
        compact = false,
        ids,
        sourceMap,
        sourceMapLimit = Infinity,
        diagnostics,
        diagnosticLimit = Infinity,
        extended,
        websocketRules,
        responseHeaderRules,
    } = state;
    if (typeof list?.id !== 'string' || !list.id || list.id.length > 8192 || ids.has(list.id) || typeof list.text !== 'string') {
        throw new TypeError('Expected unique list id and text');
    }
    ids.add(list.id);
    const trusted = isTrustedSource(list);
    const bytes = byteLength(list.text);
    const includedBytes = (list.documents ?? []).reduce((n, doc) => n + byteLength(doc.text), 0);
    if (bytes > LIMITS.listBytes || (state.totalBytes += bytes + includedBytes) > LIMITS.totalBytes) {
        throw new RangeError('Filter list too large');
    }
    const writer = new CompiledListWriter();
    writer.properties.set('name', list.id);
    const compiler = snfe.createCompiler();
    const parser = new sfp.AstFilterParser({ maxTokenLength: snfe.MAX_TOKEN_LENGTH, nativeCssHas: true });
    let count = 0;
    let cosmeticCount = 0;
    let scriptletRuleCount = 0;
    let responseHeaderRuleCount = 0;
    let hasResponseModifiers = false;
    const responseModifierNodes = state.responseModifierNodes;
    try {
        for (const { line, raw, resource } of subscriptionLines(list)) {
            const report = (code, message, severity = 'warning') => {
                state.diagnosticCount++;
                const item = {
                    source: compact ? list.id.slice(0, 256) : list.id,
                    ...(resource ? { resource: compact ? resource.slice(0, 256) : resource } : {}),
                    line,
                    raw: compact ? raw.slice(0, 512) : raw,
                    code,
                    message: compact ? message.slice(0, 256) : message,
                    severity,
                };
                if (list.id === 'user-rules' && severity === 'error') {
                    state.userErrors.push(item);
                }
                if (diagnostics.length < diagnosticLimit) diagnostics.push(item);
            };
            if (raw.length > LIMITS.lineLength) { report('line-limit', 'Rule exceeds line limit', 'error'); continue; }
            parser.parse(raw);
            if (parser.hasError() || parser.isUnsupported()) { report('invalid-rule', 'uBO rejected this rule', 'error'); continue; }
            if (!parser.isFilter()) continue;
            if (parser.isExtendedFilter()) {
                const kind = parser.isCosmeticFilter() ? 'cosmetic'
                    : parser.isScriptletFilter() ? 'scriptlet'
                    : parser.isResponseheaderFilter() ? 'responseheader'
                    : 'other';
                const exception = parser.isException();
                const domains = parser.hasOptions() ? Array.from(parser.getExtFilterDomainIterator(), d => ({ ...d })) : [];
                const compiledCosmetic = parser.isCosmeticFilter() ? parser.result.compiled : null;
                const args = parser.isScriptletFilter() ? parser.getScriptletArgs() : null;
                if (!compact) {
                    extended.push({
                        source: list.id, ...(resource ? { resource } : {}), line, raw, kind,
                        exception, domains, compiled: compiledCosmetic, args,
                    });
                }
                const entry = !compact ? extended[extended.length - 1] : null;
                if (parser.isCosmeticFilter() && typeof compiledCosmetic === 'string') {
                    if (compiledCosmetic.startsWith('{')) {
                        const spec = JSON.parse(compiledCosmetic);
                        const unsupported = proceduralUnsupported(spec);
                        if (unsupported) { report('unsupported-procedural', `Unsupported procedural capability: ${unsupported}`); continue; }
                        const regexIssue = proceduralRegexProblem(spec);
                        if (regexIssue) { report('unsupported-procedural', regexIssue); continue; }
                    }
                    takeCosmeticMessages();
                    cosmetic.compile(parser, writer);
                    const msgs = takeCosmeticMessages();
                    for (const message of msgs) report('cosmetic-compile-error', message.text, 'error');
                    if (msgs.length === 0) cosmeticCount++;
                } else if (parser.isScriptletFilter()) {
                    const problem = scriptletProblem(args, domains, exception, trusted);
                    if (entry) {
                        entry.trusted = trusted;
                        entry.supported = !problem;
                    }
                    if (problem) {
                        report(...problem);
                    } else {
                        scriptletRuleCount++;
                        if (compact) {
                            extended.push({ source: list.id, kind: 'scriptlet', trusted, supported: true, exception, domains, args });
                        }
                    }
                } else if (parser.isResponseheaderFilter()) {
                    const header = parser.getResponseheaderName().trim().toLowerCase();
                    if ((header && !/^[!#$%&'*+\-.^_`|~0-9a-z]+$/.test(header)) || (!exception && !header)) {
                        report('invalid-rule', `Invalid responseheader name: ${header}`, 'error'); continue;
                    }
                    if (!exception && !REMOVABLE_RESPONSE_HEADERS.has(header)) {
                        report('unsupported-action', `Response header removal blocked: ${header}`); continue;
                    }
                    if (!exception && !domains.some(d => !d.bad && !d.not)) {
                        report('unsupported-action', 'Response header removal requires a target domain'); continue;
                    }
                    if (entry) entry.supported = true;
                    responseHeaderRuleCount++;
                    responseHeaderRules.push({ header, exception, domains, raw });
                    if (!exception) hasResponseModifiers = true;
                } else {
                    report('page-adapter-required', `${kind} requires a script or response execution adapter`);
                }
                continue;
            }
            if (raw.includes('$') && /(?:^|,)~?app=/.test(raw.slice(raw.lastIndexOf('$') + 1))) {
                report('unsupported-dialect', 'Android app rules require the official uBO list variant'); continue;
            }
            const activeNodes = parser.nodeTypeRegister.slice(0, parser.nodeTypeRegisterPtr);
            const unsupported = unsupportedOptions.filter(([, type]) => activeNodes.includes(type)).map(([name]) => name);
            if (unsupported.length) { report('unsupported-action', unsupported.join(', ')); continue; }
            const redirectType = [sfp.NODE_TYPE_NET_OPTION_NAME_REDIRECT, sfp.NODE_TYPE_NET_OPTION_NAME_REDIRECTRULE]
                .find(type => activeNodes.includes(type));
            if (redirectType !== undefined) {
                const { token } = sfp.parseRedirectValue(parser.getNetOptionValue(redirectType));
                if (!(parser.isException() && token === '') && !redirectPort.hasToken(token)) {
                    report('unsupported-resource', `Redirect resource is not packaged: ${token}`); continue;
                }
            }
            if (activeNodes.includes(sfp.NODE_TYPE_NET_OPTION_NAME_WEBSOCKET)) {
                const wsPattern = parser.getNetPattern();
                const wsRegexProblem = parser.isRegexPattern() ? unsafeRegexReason(wsPattern, 256) : '';
                if (!wsPattern || wsPattern.length > 256 || wsRegexProblem) {
                    report('unsupported-action', wsRegexProblem || 'WebSocket pattern exceeds limit'); continue;
                }
            }
            // Capture only the atoms emitted by this rule, including multi-type rules.
            const lengths = new Map(Array.from(writer.blocks, ([key, rows]) => [key, rows.length]));
            if (!compiler.compile(parser, writer)) { report('compile-error', compiler.error || 'Rule cannot be compiled', 'error'); continue; }
            count++;
            if (activeNodes.some(type => responseModifierNodes.has(type))) hasResponseModifiers = true;
            if (activeNodes.includes(sfp.NODE_TYPE_NET_OPTION_NAME_WEBSOCKET) && websocketRules.length < 512) {
                const pattern = parser.getNetPattern();
                if (pattern && pattern.length <= 256) {
                    const domains = [];
                    if (activeNodes.includes(sfp.NODE_TYPE_NET_OPTION_NAME_FROM)) {
                        const rawDom = parser.getNetOptionValue(sfp.NODE_TYPE_NET_OPTION_NAME_FROM) || '';
                        for (const part of rawDom.split('|')) if (part) domains.push(part.toLowerCase());
                    }
                    websocketRules.push({
                        exception: parser.isException(),
                        pattern,
                        isRegex: parser.isRegexPattern(),
                        leftAnchor: parser.isLeftHnAnchored() ? 'hn' : parser.isLeftAnchored() ? 'start' : '',
                        rightAnchor: parser.isRightAnchored(),
                        domains,
                    });
                }
            }
            const rows = writer.blocks.get('NETWORK_FILTERS:GOOD') || [];
            if (compact) {
                for (const fingerprint of rows.slice(lengths.get('NETWORK_FILTERS:GOOD') || 0)) {
                    sourceMap.add(fingerprint, list.id);
                }
            } else {
                const origin = { source: list.id, ...(resource ? { resource } : {}), line, raw };
                for (const fingerprint of rows.slice(lengths.get('NETWORK_FILTERS:GOOD') || 0)) {
                    const origins = sourceMap.get(fingerprint) || [];
                    origins.push(origin); sourceMap.set(fingerprint, origins);
                }
            }
        }
    } catch (error) {
        const code = /Unresolved/.test(error.message) ? 'unresolved-include' : 'invalid-include';
        state.diagnosticCount++;
        diagnostics.push({ source: list.id, line: 0, raw: '', code, message: error.message, severity: 'error' });
        throw new RuleCompileError(error.message, diagnostics);
    }
    return {
        compiledText: writer.toString(),
        networkRules: count,
        ruleCount: count + cosmeticCount + scriptletRuleCount + responseHeaderRuleCount,
        hasResponseModifiers,
    };
}

function hashKey(key) {
    let h1 = 0x811c9dc5;
    let h2 = 0x9e3779b1;
    for (let i = 0; i < key.length; i++) {
        const c = key.charCodeAt(i);
        h1 = Math.imul(h1 ^ c, 0x01000193);
        h2 = Math.imul(h2 ^ c, 0x85ebca6b);
        h2 = (h2 ^ (h2 >>> 13)) >>> 0;
    }
    return [(h1 >>> 0) || 1, h2 >>> 0];
}

/**
 * Compact open-addressed 64-bit hash table mapping rule fingerprints to source IDs
 * without retaining per-rule fingerprint strings in V8 heap.
 */
class CompactSourceMap {
    #hi;
    #lo;
    #val;
    #sources = [];
    #sourceToIdx = new Map();
    #multi = [];
    #count = 0;

    constructor(initialCapacity = 65536) {
        this.#hi = new Uint32Array(initialCapacity);
        this.#lo = new Uint32Array(initialCapacity);
        this.#val = new Int32Array(initialCapacity);
    }

    get size() {
        return this.#count;
    }

    #sourceIndex(sourceId) {
        let idx = this.#sourceToIdx.get(sourceId);
        if (idx === undefined) {
            idx = this.#sources.length;
            this.#sources.push(sourceId);
            this.#sourceToIdx.set(sourceId, idx);
        }
        return idx;
    }

    #rehash() {
        const oldHi = this.#hi;
        const oldLo = this.#lo;
        const oldVal = this.#val;
        const newCap = oldHi.length << 1;
        const newHi = new Uint32Array(newCap);
        const newLo = new Uint32Array(newCap);
        const newVal = new Int32Array(newCap);
        const mask = newCap - 1;
        for (let i = 0; i < oldHi.length; i++) {
            const h1 = oldHi[i];
            if (h1 === 0) continue;
            let slot = h1 & mask;
            while (newHi[slot] !== 0) {
                slot = (slot + 1) & mask;
            }
            newHi[slot] = h1;
            newLo[slot] = oldLo[i];
            newVal[slot] = oldVal[i];
        }
        this.#hi = newHi;
        this.#lo = newLo;
        this.#val = newVal;
    }

    add(key, sourceId) {
        const [h1, h2] = hashKey(key);
        if (this.#hi.length === 0) {
            this.#hi = new Uint32Array(65536);
            this.#lo = new Uint32Array(65536);
            this.#val = new Int32Array(65536);
        } else if ((this.#count + 1) * 10 >= this.#hi.length * 7) {
            this.#rehash();
        }
        const mask = this.#hi.length - 1;
        let slot = h1 & mask;
        while (true) {
            const curHi = this.#hi[slot];
            if (curHi === 0) {
                this.#hi[slot] = h1;
                this.#lo[slot] = h2;
                this.#val[slot] = this.#sourceIndex(sourceId);
                this.#count++;
                return;
            }
            if (curHi === h1 && this.#lo[slot] === h2) {
                const sIdx = this.#sourceIndex(sourceId);
                const v = this.#val[slot];
                if (v >= 0) {
                    if (v !== sIdx) {
                        const mIdx = this.#multi.length;
                        this.#multi.push([v, sIdx]);
                        this.#val[slot] = -1 - mIdx;
                    }
                } else {
                    const arr = this.#multi[-1 - v];
                    if (!arr.includes(sIdx)) arr.push(sIdx);
                }
                return;
            }
            slot = (slot + 1) & mask;
        }
    }

    get(key) {
        if (this.#count === 0) return undefined;
        const [h1, h2] = hashKey(key);
        const mask = this.#hi.length - 1;
        let slot = h1 & mask;
        while (true) {
            const curHi = this.#hi[slot];
            if (curHi === 0) return undefined;
            if (curHi === h1 && this.#lo[slot] === h2) {
                const v = this.#val[slot];
                if (v >= 0) return this.#sources[v];
                return this.#multi[-1 - v].map(i => this.#sources[i]);
            }
            slot = (slot + 1) & mask;
        }
    }

    clear() {
        this.#hi = new Uint32Array(0);
        this.#lo = new Uint32Array(0);
        this.#val = new Int32Array(0);
        this.#sources.length = 0;
        this.#sourceToIdx.clear();
        this.#multi.length = 0;
        this.#count = 0;
    }
}

export function createStreamCompiler({ maxDiagnostics = 100 } = {}) {
    const state = {
        compact: true,
        ids: new Set(),
        totalBytes: 0,
        sourceMap: new CompactSourceMap(),
        diagnostics: [],
        diagnosticLimit: maxDiagnostics,
        diagnosticCount: 0,
        userErrors: [],
        extended: [],
        websocketRules: [],
        responseHeaderRules: [],
        hasResponseModifiers: false,
        sourceCounts: {},
        responseModifierNodes: new Set([
            sfp.NODE_TYPE_NET_OPTION_NAME_CSP,
            sfp.NODE_TYPE_NET_OPTION_NAME_PERMISSIONS,
        ].filter(v => v !== undefined)),
    };
    return {
        compile(list) {
            if (state.ids.size >= LIMITS.subscriptions + 1) throw new TypeError('Invalid filter lists');
            const extStart = state.extended.length;
            const wsStart = state.websocketRules.length;
            const rhStart = state.responseHeaderRules.length;
            const diagStart = state.diagnostics.length;
            const diagCountStart = state.diagnosticCount;
            const chunk = compileSingleList(list, state);
            if (chunk.hasResponseModifiers) state.hasResponseModifiers = true;
            state.sourceCounts[list.id] = chunk.ruleCount;
            return {
                ...chunk,
                id: list.id,
                extended: state.extended.slice(extStart),
                websocketRules: state.websocketRules.slice(wsStart),
                responseHeaderRules: state.responseHeaderRules.slice(rhStart),
                diagnostics: state.diagnostics.slice(diagStart),
                diagnosticCount: state.diagnosticCount - diagCountStart,
            };
        },
        loadCompiledChunk(chunk) {
            if (state.ids.size >= LIMITS.subscriptions + 1) throw new TypeError('Invalid filter lists');
            if (!chunk || typeof chunk.id !== 'string' || !chunk.id || state.ids.has(chunk.id)
                    || typeof chunk.compiledText !== 'string') {
                throw new TypeError('Invalid compiled chunk');
            }
            state.ids.add(chunk.id);
            if (chunk.hasResponseModifiers) state.hasResponseModifiers = true;
            state.sourceCounts[chunk.id] = Number(chunk.ruleCount) || 0;
            if (Array.isArray(chunk.extended)) {
                for (const item of chunk.extended) state.extended.push(item);
            }
            if (Array.isArray(chunk.websocketRules)) {
                for (const item of chunk.websocketRules) state.websocketRules.push(item);
            }
            if (Array.isArray(chunk.responseHeaderRules)) {
                for (const item of chunk.responseHeaderRules) state.responseHeaderRules.push(item);
            }
            if (Array.isArray(chunk.diagnostics)) {
                for (const item of chunk.diagnostics) {
                    if (state.diagnostics.length < state.diagnosticLimit) state.diagnostics.push(item);
                }
            }
            state.diagnosticCount += Number(chunk.diagnosticCount) || 0;
            if (chunk.compiledText) {
                const reader = new CompiledListReader(chunk.compiledText, 'NETWORK_FILTERS:GOOD');
                while (reader.next()) {
                    const fp = reader.fingerprint();
                    if (fp) state.sourceMap.add(fp, chunk.id);
                }
            }
            return chunk.compiledText;
        },
        state,
    };
}

export function compileLists(lists) {
    if (!Array.isArray(lists) || lists.length > LIMITS.subscriptions + 1) throw new TypeError('Invalid filter lists');
    const state = {
        compact: false,
        ids: new Set(),
        totalBytes: 0,
        sourceMap: new Map(),
        diagnostics: [],
        diagnosticCount: 0,
        userErrors: [],
        extended: [],
        websocketRules: [],
        responseHeaderRules: [],
        responseModifierNodes: new Set([
            sfp.NODE_TYPE_NET_OPTION_NAME_CSP,
            sfp.NODE_TYPE_NET_OPTION_NAME_PERMISSIONS,
        ].filter(v => v !== undefined)),
    };
    const compiled = [], sources = [];
    let hasResponseModifiers = false;
    for (const list of lists) {
        const chunk = compileSingleList(list, state);
        if (chunk.hasResponseModifiers) hasResponseModifiers = true;
        compiled.push(chunk.compiledText);
        sources.push({ id: list.id, text: list.text, networkRules: chunk.networkRules,
            ...(list.trusted === true ? { trusted: true } : {}),
            ...(list.finalURL ? { finalURL: list.finalURL } : {}),
            ...(list.documents ? { documents: list.documents } : {}) });
    }
    const bundle = freeze({ format: FORMAT_VERSION, revision: UBO_REVISION, compiled, extended: state.extended, diagnostics: state.diagnostics,
        sourceMap: Array.from(state.sourceMap), sources, hasResponseModifiers, websocketRules: state.websocketRules, responseHeaderRules: state.responseHeaderRules });
    compiledBundles.add(bundle);
    return bundle;
}

// Persist source + compiled data together and verify both before accepting a cache.
// Restoration recompiles sources: untrusted cached compiler instructions never enter uBO.
export async function serializeBundle(bundle) {
    if (!isCompiledBundle(bundle)) throw new TypeError('Expected compiler-produced bundle');
    const payload = JSON.stringify(bundle);
    return JSON.stringify({ format: FORMAT_VERSION, revision: UBO_REVISION, digest: await sha256(payload), payload });
}

export async function restoreBundle(serialized) {
    if (typeof serialized !== 'string' || byteLength(serialized) > LIMITS.totalBytes * 6) throw new RangeError('Cache too large');
    const data = JSON.parse(serialized);
    if (data.format !== FORMAT_VERSION || data.revision !== UBO_REVISION || typeof data.payload !== 'string' ||
        await sha256(data.payload) !== data.digest) throw new Error('Incompatible or corrupt rule cache');
    const cached = JSON.parse(data.payload);
    const bundle = compileLists(cached.sources);
    if (JSON.stringify(bundle) !== data.payload) throw new Error('Compiled cache does not match sources');
    return bundle;
}
