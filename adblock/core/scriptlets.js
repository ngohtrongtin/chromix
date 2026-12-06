// SPDX-License-Identifier: GPL-3.0-or-later
import resources from './generated/scriptlet-resources.js';
import templates from './generated/scriptlet-templates.js';
import * as make from './generated/make-scriptlets.js';
const byName = new Map(resources.map(r => [r.name, r]));
const aliases = new Map(resources.flatMap(r => (r.aliases || []).map(a => [a, r.name])));
export function scriptletResource(token) {
    const name = token.endsWith('.js') ? token : token + '.js';
    return byName.get(aliases.get(name) || name);
}
export function scriptletProblem(args, domains, exception, trustedSource = false) {
    if (exception && domains.some(d => d.not)) return ['unsupported-scriptlet', 'Negated scriptlet exceptions are not supported'];
    if (!args.length) return exception ? null : ['unsupported-scriptlet', 'Tokenless scriptlet requires an exception'];
    const resource = scriptletResource(args[0]);
    if (!resource || !resource.name.endsWith('.js')) return ['unsupported-scriptlet', 'Scriptlet resource is not packaged'];
    if ((resource.requiresTrust || resource.name.startsWith('trusted-')) && !trustedSource)
        return ['scriptlet-trust-required', 'Trusted scriptlets require a source trust policy and are not enabled'];
    if (!exception && !domains.some(d => !d.bad && !d.not)) return ['unsupported-scriptlet', 'Scriptlet requires a positive target'];
    return null;
}
export function scriptletCount(bundle) {
    return bundle.extended.filter(r => r.kind === 'scriptlet' && r.supported && !r.exception).length;
}
function websocketGuardCode(rules) {
    if (!rules || !rules.length) return '';
    return `(function(rules){
try{
const NativeWS=window.WebSocket;if(typeof NativeWS!=='function')return;
const hostMatch=(h,d)=>h===d||h.endsWith('.'+d);
const effectiveHost=()=>{if(location.hostname)return location.hostname.toLowerCase();try{if(self.origin&&self.origin!=='null')return new URL(self.origin).hostname.toLowerCase();}catch{}try{const a=location.ancestorOrigins?.[0];if(a&&a!=='null')return new URL(a).hostname.toLowerCase();}catch{}return '';};
const domainOk=(doms)=>{if(!doms.length)return true;const h=effectiveHost();if(!h)return false;let pos=false,hit=false;for(const d of doms){if(d.startsWith('~')){if(hostMatch(h,d.slice(1)))return false;}else{pos=true;if(hostMatch(h,d))hit=true;}}return !pos||hit;};
const matchRule=(r,u)=>{if(!domainOk(r.domains))return false;if(r.isRegex){try{return new RegExp(r.pattern,'i').test(u);}catch{return false;}}
let p=r.pattern.replace(/[.+?^{}()$|[\\]\\\\]/g,'\\\\$&').replace(/\\*+/g,'.*').replace(/\\^/g,'(?:[^\\\\w\\\\d_.%-]|$)');
if(r.leftAnchor==='hn')p='^[a-z]+:\\\\/\\\\/(?:[^\\\\/]+\\\\.)?'+p;else if(r.leftAnchor==='start')p='^'+p;
if(r.rightAnchor)p+='$';try{return new RegExp(p,'i').test(u);}catch{return false;}};
const shouldBlock=(u)=>{let blk=false;for(const r of rules){if(matchRule(r,u)){if(r.exception)return false;blk=true;}}return blk;};
function GuardedWebSocket(url,protocols){
let abs=String(url);try{const base=location.protocol==='about:'&&self.origin&&self.origin!=='null'?self.origin+'/':location.href;abs=new URL(abs,base).href;}catch{}
if(shouldBlock(abs)){throw new DOMException('WebSocket blocked by adblock','SecurityError');}
return protocols===undefined?new NativeWS(url):new NativeWS(url,protocols);
}
GuardedWebSocket.prototype=NativeWS.prototype;
Object.setPrototypeOf(GuardedWebSocket,NativeWS);
Object.defineProperty(window,'WebSocket',{value:GuardedWebSocket,writable:true,configurable:true});
}catch{}
})(${JSON.stringify(rules)});`;
}
/** Produce precompiled uBO MAIN/ISOLATED programs; subscription arguments stay JSON data. */
export function compileScriptlets(bundle) {
    const wsGuard = websocketGuardCode(bundle.websocketRules);
    if (scriptletCount(bundle) === 0 && !wsGuard) return {};
    const out = {};
    if (scriptletCount(bundle) > 0) {
        make.resetAll();
        make.init(resources.map(r => ({ ...r, fn: { name: r.functionName, toString: () => r.code } })));
        for (const row of bundle.extended) {
            if (row.kind !== 'scriptlet' || !row.supported) continue;
            const positive = row.domains.filter(d => !d.bad && !d.not).map(d => d.hn);
            const negative = row.domains.filter(d => !d.bad && d.not).map(d => d.hn);
            make.compile('chrome', { args: row.args.slice(), trustedSource: Boolean(row.trusted),
                matches: row.exception ? [] : positive,
                excludeMatches: row.exception ? (row.domains.length ? positive : ['*']) : negative });
        }
        const secret = '__chromeScriptlet_' + globalThis.crypto.randomUUID();
        const core = make.commit('chrome', templates.core, secret);
        const framework = make.commitFramework(templates.begin, templates.end, secret);
        for (const world of ['MAIN', 'ISOLATED']) if (core[world]) {
            out[world] = framework[world].beginCode + '\n' + core[world].code + '\n' + framework[world].endCode;
        }
    }
    if (wsGuard) {
        out.MAIN = out.MAIN ? out.MAIN + '\n' + wsGuard : wsGuard;
    }
    for (const world of ['MAIN', 'ISOLATED']) if (out[world]) {
        // JSON argument strings and upstream source remain ASCII on the CDP STRING16 path.
        out[world] = out[world].replace(/[^\x00-\x7f]/g, c => '\\u' + c.charCodeAt(0).toString(16).padStart(4, '0'));
        if (out[world].length > 4 * 1024 * 1024) throw new RangeError('Scriptlet program exceeds 4 MiB');
    }
    return out;
}

function normalizeHostName(raw) {
    return String(raw || '').trim().toLowerCase().replace(/\.$/, '');
}

function compileHostRegexMatcher(pattern) {
    if (typeof pattern !== 'string' || !pattern.startsWith('/')) return null;
    const pathSlash = pattern.indexOf('\\/');
    const body = pathSlash > 0 ? pattern.slice(1, pathSlash) : (pattern.endsWith('/') ? pattern.slice(1, -1) : pattern.slice(1));
    try { return new RegExp(body, 'i'); }
    catch { return null; }
}

function domainSpecMatchesHost(spec, host, hostMatches) {
    if (!spec || spec.bad || spec.not || !spec.hn) return false;
    const hn = spec.hn;
    if (hn === '*') return true;
    if (hn.startsWith('/')) {
        const re = spec._hostRe ?? (spec._hostRe = compileHostRegexMatcher(hn));
        return re ? re.test(host) : false;
    }
    const clean = hn.includes('/') ? hn.slice(0, hn.indexOf('/')) : hn;
    if (clean.endsWith('.*')) {
        const stem = clean.slice(0, -2);
        return host.startsWith(stem + '.') || host.includes('.' + stem + '.');
    }
    return host === clean || host.endsWith('.' + clean);
}

/** Index compiled scriptlets & websocket guard rules for fast per-hostname program generation. */
export function createScriptletIndex(extended = [], websocketRules = []) {
    const byDomain = new Map();
    const byEntity = new Map();
    const wildcardOrRegex = [];
    const addTo = (map, key, row) => {
        let bucket = map.get(key);
        if (!bucket) { bucket = []; map.set(key, bucket); }
        bucket.push(row);
    };
    for (const row of extended) {
        if (row?.kind !== 'scriptlet' || !row.supported) continue;
        const pos = (row.domains || []).filter(d => !d.bad && !d.not);
        if (row.exception && pos.length === 0) {
            wildcardOrRegex.push(row);
            continue;
        }
        let addedWildcard = false;
        for (const d of pos) {
            const hn = d.hn;
            if (!hn) continue;
            if (hn === '*' || hn.startsWith('/')) {
                if (!addedWildcard) { wildcardOrRegex.push(row); addedWildcard = true; }
                continue;
            }
            const clean = (hn.includes('/') ? hn.slice(0, hn.indexOf('/')) : hn).toLowerCase();
            if (clean.endsWith('.*')) {
                addTo(byEntity, clean.slice(0, -2), row);
            } else {
                addTo(byDomain, clean, row);
            }
        }
    }
    const globalWs = [];
    const scopedWsByDomain = new Map();
    const wildcardWs = [];
    for (const rule of websocketRules || []) {
        const doms = rule?.domains || [];
        if (!doms.length) { globalWs.push(rule); continue; }
        const pos = doms.filter(d => d && !d.startsWith('~'));
        if (!pos.length) { globalWs.push(rule); continue; }
        let addedWild = false;
        for (const hn of pos) {
            if (hn.includes('*') || hn.startsWith('/')) {
                if (!addedWild) { wildcardWs.push(rule); addedWild = true; }
            } else {
                addTo(scopedWsByDomain, hn.toLowerCase(), rule);
            }
        }
    }
    const cache = new Map();
    return {
        compileForHost(rawHost) {
            const host = normalizeHostName(rawHost);
            if (!host) return {};
            if (cache.has(host)) {
                const hit = cache.get(host);
                cache.delete(host); cache.set(host, hit);
                return hit;
            }
            const matched = new Set();
            // Walk domain suffixes: a.b.c -> b.c -> c
            let cur = host;
            while (cur) {
                const list = byDomain.get(cur);
                if (list) for (const row of list) matched.add(row);
                const dot = cur.indexOf('.');
                if (dot < 0) break;
                cur = cur.slice(dot + 1);
            }
            // Walk entity stems (e.g. google.* for google.com or www.google.co.uk)
            const parts = host.split('.');
            for (let i = 0; i < parts.length - 1; i++) {
                let prefix = '';
                for (let j = i; j < parts.length - 1; j++) {
                    prefix = prefix ? prefix + '.' + parts[j] : parts[j];
                    const list = byEntity.get(prefix);
                    if (list) for (const row of list) matched.add(row);
                }
            }
            for (const row of wildcardOrRegex) {
                const pos = (row.domains || []).filter(d => !d.bad && !d.not);
                if ((row.exception && pos.length === 0) || pos.some(d => domainSpecMatchesHost(d, host))) {
                    matched.add(row);
                }
            }
            const wsMatched = new Set(globalWs);
            cur = host;
            while (cur) {
                const list = scopedWsByDomain.get(cur);
                if (list) for (const r of list) wsMatched.add(r);
                const dot = cur.indexOf('.');
                if (dot < 0) break;
                cur = cur.slice(dot + 1);
            }
            for (const r of wildcardWs) wsMatched.add(r);
            const compiled = compileScriptlets({ extended: Array.from(matched), websocketRules: Array.from(wsMatched) });
            if (cache.size >= 64) cache.delete(cache.keys().next().value);
            cache.set(host, compiled);
            return compiled;
        },
    };
}
