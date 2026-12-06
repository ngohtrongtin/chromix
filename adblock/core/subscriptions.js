// SPDX-License-Identifier: GPL-3.0-or-later
import { includeURLs, validateIncludeRedirect, INCLUDE_LIMITS } from './includes.js';
import { compileLists, RuleCompileError } from './compiler.js';
import { LIMITS, byteLength, normalizeConfig, webURL, sha256 } from './common.js';

const STORE_KEY = 'chrome-adblock-subscriptions-v1';
const DEFAULT_INTERVAL = 24 * 60 * 60 * 1000;

/** Test/ephemeral storage. A host store must make set(key, value) atomic. */
export class MemoryStore {
    #data = new Map();
    async get(key) { return structuredClone(this.#data.get(key)); }
    async set(key, value) { this.#data.set(key, structuredClone(value)); }
}

/** Fetch the full bounded body within one deadline, without Chrome login cookies. */
export async function downloadList(url, { fetcher = globalThis.fetch, previous, signal, timeoutMs = 15000,
    maxBytes = LIMITS.listBytes, include = false } = {}) {
    if (typeof fetcher !== 'function' || !Number.isInteger(timeoutMs) || timeoutMs < 1 ||
        !Number.isInteger(maxBytes) || maxBytes < 1 || maxBytes > LIMITS.listBytes) throw new TypeError('Invalid download options');
    url = webURL(url);
    const controller = new AbortController();
    const abort = () => controller.abort(signal.reason ?? new Error('Download cancelled'));
    if (signal?.aborted) abort();
    else signal?.addEventListener('abort', abort, { once: true });
    const timer = setTimeout(() => controller.abort(new Error('Subscription download timed out')), timeoutMs);
    let rejectAbort;
    const cancelled = new Promise((_, reject) => {
        rejectAbort = () => reject(controller.signal.reason);
        if (controller.signal.aborted) rejectAbort();
        else controller.signal.addEventListener('abort', rejectAbort, { once: true });
    });
    const run = async () => {
        let current = url;
        for (let redirects = 0; ; redirects++) {
            controller.signal.throwIfAborted();
            const headers = { Accept: 'text/plain, */*;q=0.1' };
            // Validators belong to a representation at a specific final URL.
            if (previous?.finalURL === current) {
                if (previous.etag) headers['If-None-Match'] = previous.etag;
                if (previous.lastModified) headers['If-Modified-Since'] = previous.lastModified;
            }
            const response = await fetcher(current, { method: 'GET', headers, redirect: 'manual', credentials: 'omit', signal: controller.signal });
            if ([301, 302, 303, 307, 308].includes(response.status)) {
                await response.body?.cancel();
                if (redirects >= 5) throw new Error('Too many subscription redirects');
                const location = response.headers.get('location');
                if (!location) throw new Error('Missing redirect location');
                const next = webURL(new URL(location, current).href);
                if (current.startsWith('https:') && next.startsWith('http:')) throw new Error('HTTPS downgrade refused');
                if (include) validateIncludeRedirect(url, next);
                current = next; continue;
            }
            if (response.status === 304) {
                await response.body?.cancel();
                if (!previous || previous.finalURL !== current || !previous.text || (!previous.etag && !previous.lastModified)) {
                    throw new Error('304 without a reusable cached list');
                }
                return { ...previous, notModified: true };
            }
            if (response.status !== 200) { await response.body?.cancel(); throw new Error(`Subscription HTTP ${response.status}`); }
            if (/\b(?:text\/html|application\/xhtml\+xml)\b/i.test(response.headers.get('content-type') || '') ||
                Number(response.headers.get('content-length')) > maxBytes) {
                await response.body?.cancel(); throw new Error('Unexpected or oversized subscription response');
            }
            if (!response.body) throw new Error('Missing subscription body');
            const reader = response.body.getReader();
            const cancelReader = () => { void reader.cancel(controller.signal.reason).catch(() => {}); };
            controller.signal.addEventListener('abort', cancelReader, { once: true });
            const decoder = new TextDecoder('utf-8', { fatal: true });
            let size = 0, text = '';
            try {
                for (;;) {
                    const { done, value } = await reader.read();
                    controller.signal.throwIfAborted();
                    if (done) break;
                    size += value.byteLength;
                    if (size > maxBytes) throw new Error('Subscription exceeds size limit');
                    text += decoder.decode(value, { stream: true });
                }
                text += decoder.decode();
            } catch (error) { void reader.cancel().catch(() => {}); throw error; }
            finally { controller.signal.removeEventListener('abort', cancelReader); reader.releaseLock(); }
            if (!text.trim() || /^\s*<(?:!doctype\s+html|html|head|body)\b/i.test(text)) throw new Error('Empty or HTML subscription');
            return { text, finalURL: current, etag: response.headers.get('etag') || '',
                lastModified: response.headers.get('last-modified') || '', notModified: false };
        }
    };
    try { return await Promise.race([run(), cancelled]); }
    finally {
        clearTimeout(timer); signal?.removeEventListener('abort', abort);
        controller.signal.removeEventListener('abort', rejectAbort);
    }
}

/** Downloads + compiles a complete generation, then atomically persists it. No timers or browser IO at construction. */
export class SubscriptionManager {
    #store;
    #fetcher;
    #clock;
    #tail = Promise.resolve();
    #state;
    #status = { state: 'idle' };

    constructor({ store, fetcher = globalThis.fetch, now = Date.now } = {}) {
        if (!store || typeof store.get !== 'function' || typeof store.set !== 'function' || typeof fetcher !== 'function') {
            throw new TypeError('Storage and fetch transport are required');
        }
        this.#store = store; this.#fetcher = fetcher; this.#clock = now;
    }
    get status() { return structuredClone(this.#status); }
    get current() { return this.#state ? structuredClone(this.#state) : null; }

    #enqueue(task) {
        const pending = this.#tail.then(task);
        this.#tail = pending.catch(() => {});
        return pending;
    }

    async #read() {
        if (this.#state) return this.#state;
        const saved = await this.#store.get(STORE_KEY);
        if (!saved) return { version: 1, generation: 0, caches: [] };
        if (saved.version !== 1 || !Number.isSafeInteger(saved.generation) || saved.generation < 0 ||
            !Array.isArray(saved.caches) || saved.caches.length > INCLUDE_LIMITS.cacheFiles) throw new Error('Invalid subscription storage');
        const config = normalizeConfig(saved.config);
        const seen = new Set();
        let total = 0;
        for (const cache of saved.caches) {
            if (webURL(cache.url) !== cache.url || seen.has(cache.url) || typeof cache.text !== 'string' || !cache.text.trim() ||
                byteLength(cache.text) > LIMITS.listBytes || (total += byteLength(cache.text)) > LIMITS.totalBytes ||
                await sha256(cache.text) !== cache.digest || !Number.isFinite(cache.checkedAt) ||
                !Number.isFinite(cache.updatedAt) || typeof cache.etag !== 'string' || typeof cache.lastModified !== 'string') {
                throw new Error('Corrupt subscription cache');
            }
            webURL(cache.finalURL); seen.add(cache.url);
        }
        this.#state = structuredClone(saved);
        return this.#state;
    }

    #compile(config, caches) {
        const byURL = new Map(caches.map(c => [c.url, c]));
        const lists = config.subscriptions.filter(s => s.enabled).map(s => {
            const cache = byURL.get(s.url);
            if (!cache) throw new Error(`Subscription has no cached content: ${s.url}`);
            const documents = new Map();
            const visit = (url, depth, stack) => {
                if (depth > INCLUDE_LIMITS.depth) throw new RangeError('Subscription include depth exceeded');
                if (stack.has(url)) throw new Error('Subscription include cycle');
                if (documents.has(url)) return;
                if (documents.size >= INCLUDE_LIMITS.files) throw new RangeError('Too many subscription includes');
                const doc = byURL.get(url);
                if (!doc) throw new Error('Unresolved subscription include');
                if (depth) validateIncludeRedirect(url, doc.finalURL);
                if (stack.has(doc.finalURL)) throw new Error('Subscription include cycle');
                documents.set(url, { url, finalURL: doc.finalURL, text: doc.text });
                stack.add(url); stack.add(doc.finalURL);
                for (const child of includeURLs(doc.text, doc.finalURL)) visit(child, depth + 1, stack);
                stack.delete(url); stack.delete(doc.finalURL);
            };
            visit(s.url, 0, new Set());
            documents.delete(s.url);
            return { id: s.url, finalURL: cache.finalURL, text: cache.text, documents: [...documents.values()] };
        });
        lists.push({ id: 'user-rules', text: config.customRules });
        const bundle = compileLists(lists);
        const invalidCustom = bundle.diagnostics.filter(d => d.source === 'user-rules' && d.severity === 'error');
        if (invalidCustom.length) throw new RuleCompileError('Invalid custom rules', invalidCustom);
        return bundle;
    }

    restore() {
        return this.#enqueue(async () => {
            const state = await this.#read();
            if (!state.config) return null;
            return { generation: state.generation, config: structuredClone(state.config), bundle: this.#compile(state.config, state.caches) };
        });
    }

    refresh(input, { force = false, intervalMs = DEFAULT_INTERVAL, timeoutMs = 15000, signal } = {}) {
        // Capture configuration before any asynchronous operation can observe caller mutations.
        const config = normalizeConfig(input);
        if (typeof force !== 'boolean' || !Number.isFinite(intervalMs) || intervalMs < 0) throw new TypeError('Invalid update schedule');
        return this.#enqueue(async () => {
            this.#status = { state: 'updating', startedAt: this.#clock() };
            try {
                signal?.throwIfAborted();
                const old = await this.#read();
                const byURL = new Map(old.caches.map(c => [c.url, c]));
                const selected = new Map(), fetched = new Set();
                let bytes = 0;
                const visit = async (url, enabled, reload, depth, members, stack) => {
                    signal?.throwIfAborted();
                    if (depth > INCLUDE_LIMITS.depth) throw new RangeError('Subscription include depth exceeded');
                    if (stack.has(url)) throw new Error('Subscription include cycle');
                    if (members.has(url)) return;
                    if (members.size >= INCLUDE_LIMITS.files) throw new RangeError('Too many subscription includes');
                    let cached = selected.get(url) ?? byURL.get(url);
                    if (enabled && (!cached || reload && !fetched.has(url))) {
                        const downloaded = await downloadList(url, { fetcher: this.#fetcher, previous: cached,
                            signal, timeoutMs, include: depth > 0 });
                        const checkedAt = this.#clock();
                        cached = { url, text: downloaded.text, finalURL: downloaded.finalURL,
                            etag: downloaded.etag, lastModified: downloaded.lastModified, checkedAt,
                            updatedAt: downloaded.notModified ? cached.updatedAt : checkedAt,
                            digest: await sha256(downloaded.text) };
                        fetched.add(url);
                    }
                    if (!cached) return;
                    if (depth) validateIncludeRedirect(url, cached.finalURL);
                    if (stack.has(cached.finalURL)) throw new Error('Subscription include cycle');
                    bytes -= byteLength(selected.get(url)?.text ?? '');
                    bytes += byteLength(cached.text);
                    selected.set(url, cached);
                    if (bytes > LIMITS.totalBytes || selected.size > INCLUDE_LIMITS.cacheFiles) throw new RangeError('Subscription cache limit exceeded');
                    members.add(url); stack.add(url); stack.add(cached.finalURL);
                    for (const child of includeURLs(cached.text, cached.finalURL)) {
                        await visit(child, enabled, reload, depth + 1, members, stack);
                    }
                    stack.delete(url); stack.delete(cached.finalURL);
                };
                const roots = config.subscriptions.map(s => {
                    const cache = byURL.get(s.url), now = this.#clock();
                    const reload = s.enabled && (!cache || force || now < cache.checkedAt || now - cache.checkedAt >= intervalMs);
                    return { ...s, reload };
                }).sort((a, b) => Number(b.reload) - Number(a.reload));
                for (const root of roots) await visit(root.url, root.enabled, root.reload, 0, new Set(), new Set());
                const caches = [...selected.values()];
                const bundle = this.#compile(config, caches);
                const state = { version: 1, generation: old.generation + 1, config, caches };
                signal?.throwIfAborted();
                await this.#store.set(STORE_KEY, state);
                // Commit is final once atomic storage succeeds; a late cancellation cannot undo it.
                this.#state = state;
                this.#status = { state: 'ready', generation: state.generation, completedAt: this.#clock() };
                return { generation: state.generation, config: structuredClone(config), bundle };
            } catch (error) {
                this.#status = { state: 'error', message: String(error.message || error), completedAt: this.#clock() };
                throw error;
            }
        });
    }
}
