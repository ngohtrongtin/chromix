// SPDX-License-Identifier: GPL-3.0-or-later
import * as sfp from '../vendor/ublock/src/js/static-filtering-parser.js';
import { LIMITS, byteLength, webURL } from './common.js';

export const INCLUDE_LIMITS = Object.freeze({ depth: 8, files: 64, cacheFiles: 512 });
const environment = ['ublock', 'chromium', 'mobile'];

// The compiler and both download adapters use the pinned uBO conditional parser.
export function* activeLines(text) {
    const ranges = sfp.utils.preparser.splitter(text, environment);
    const lines = text.split('\n');
    let offset = 0, range = 0;
    for (let index = 0; index < lines.length; index++) {
        const start = offset, line = index + 1;
        let raw = lines[index].replace(/\r$/, '');
        offset += lines[index].length + 1;
        while (range + 1 < ranges.length && start >= ranges[range + 1]) range += 2;
        if (range >= ranges.length || start < ranges[range]) continue;
        while (raw.endsWith(' \\') && lines[index + 1]?.startsWith('    ')) {
            index++;
            raw = raw.slice(0, -2).trim() + lines[index].trim();
            offset += lines[index].length + 1;
        }
        yield { line, raw };
    }
}

function includeURL(raw, parent) {
    if (!/^\s*!#include\b/.test(raw)) return null;
    const path = /^!#include +([^\s]+)(?:\s.*)?$/.exec(raw)?.[1];
    if (!path || raw.length > LIMITS.lineLength) throw new Error('Invalid subscription include');
    let decoded;
    try { decoded = decodeURIComponent(path); } catch { throw new Error('Invalid subscription include path'); }
    // uBO uses relative files. Reject unsafe directives instead of silently dropping them.
    if (/[\\:?#\s%]/.test(decoded) || decoded.startsWith('/') || decoded.includes('..')) {
        throw new Error('Subscription include must stay in its parent directory');
    }
    if (!/^https?:\/\//.test(parent ?? '')) throw new Error('Unresolved subscription include: source URL is required');
    const base = new URL(webURL(parent));
    const url = webURL(new URL(path, base).href);
    validateIncludeRedirect(base.href, url);
    return url;
}

export function validateIncludeRedirect(requested, finalURL) {
    const from = new URL(webURL(requested)), to = new URL(webURL(finalURL));
    const directory = from.pathname.slice(0, from.pathname.lastIndexOf('/') + 1);
    if (to.origin !== from.origin || !to.pathname.startsWith(directory)) {
        throw new Error('Subscription include redirect left its origin or directory');
    }
}

export function includeURLs(text, url) {
    if (typeof text !== 'string' || byteLength(text) > LIMITS.listBytes) throw new RangeError('Filter list too large');
    const urls = new Set();
    for (const { raw } of activeLines(text)) {
        const child = includeURL(raw, url);
        if (child) urls.add(child);
        if (urls.size >= INCLUDE_LIMITS.files) throw new RangeError('Too many subscription includes');
    }
    return [...urls];
}

// Keep original documents and line numbers for diagnostics and blocked-request attribution.
export function* subscriptionLines(list) {
    const documents = list.documents ?? [];
    if (!Array.isArray(documents) || documents.length >= INCLUDE_LIMITS.files) throw new RangeError('Too many subscription includes');
    const byURL = new Map();
    for (const doc of documents) {
        if (typeof doc?.text !== 'string' || byteLength(doc.text) > LIMITS.listBytes ||
            webURL(doc.url) !== doc.url || byURL.has(doc.url)) throw new TypeError('Invalid included document');
        validateIncludeRedirect(doc.url, doc.finalURL);
        byURL.set(doc.url, doc);
    }
    const visited = new Set(), stack = new Set();
    function* visit(doc, depth) {
        if (depth > INCLUDE_LIMITS.depth) throw new RangeError('Subscription include depth exceeded');
        const key = doc.finalURL ?? doc.url;
        if (stack.has(key) || stack.has(doc.url)) throw new Error('Subscription include cycle');
        if (visited.has(doc.url)) return;
        visited.add(doc.url); stack.add(doc.url); stack.add(key);
        for (const entry of activeLines(doc.text)) {
            const child = includeURL(entry.raw, key);
            if (child) {
                const nested = byURL.get(child);
                if (!nested) throw new Error('Unresolved subscription include');
                yield* visit(nested, depth + 1);
            } else yield { ...entry, ...(depth ? { resource: doc.url } : {}) };
        }
        stack.delete(doc.url); stack.delete(key);
    }
    yield* visit({ url: list.id, finalURL: list.finalURL, text: list.text }, 0);
    if (documents.some(doc => !visited.has(doc.url))) throw new Error('Unreferenced included document');
}
