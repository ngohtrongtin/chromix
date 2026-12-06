// SPDX-License-Identifier: GPL-3.0-or-later
import { hostname } from './common.js';

/** Bounded, opt-in request log. A match is never recorded as an executed block. */
export class RequestLog {
    #capacity;
    #entries = new Map();
    #sequence = 0;
    #evicted = 0;
    #enabled = false;
    #clock;

    constructor({ capacity = 1000, now = Date.now } = {}) {
        if (!Number.isInteger(capacity) || capacity < 1 || capacity > 10000 || typeof now !== 'function') throw new TypeError('Invalid log options');
        this.#capacity = capacity; this.#clock = now;
    }
    set enabled(value) {
        if (typeof value !== 'boolean') throw new TypeError('Expected boolean');
        this.#enabled = value;
    }
    get enabled() { return this.#enabled; }

    record(request, decision) {
        if (!this.#enabled) return null;
        if (!['block', 'allow', 'rewrite', 'redirect'].includes(decision?.action)) throw new TypeError('Invalid decision');
        let truncated = false;
        let remaining = 16384;
        const bounded = (value, length = 8192) => {
            if (typeof value !== 'string') return '';
            length = Math.min(length, remaining);
            if (value.length > length) truncated = true;
            const text = value.slice(0, length);
            remaining -= text.length;
            return text;
        };
        let site = '';
        try { site = hostname(request.topURL); } catch { /* Unknown context stays explicit. */ }
        const id = ++this.#sequence;
        const entry = { id, time: this.#clock(), site, url: bounded(request.url), originURL: bounded(request.originURL),
            topURL: bounded(request.topURL), type: bounded(request.type, 40), tabId: bounded(String(request.tabId ?? ''), 100),
            frameId: bounded(String(request.frameId ?? ''), 100), navigationId: bounded(String(request.navigationId ?? ''), 100),
            requestId: bounded(String(request.requestId ?? ''), 100), action: decision.action, reason: bounded(decision.reason, 100),
            generation: Number.isSafeInteger(decision.generation) ? decision.generation : null, rule: bounded(decision.rule),
            origins: (decision.origins || []).slice(0, 20).map(item => ({ source: bounded(item.source),
                line: Number.isSafeInteger(item.line) ? item.line : null, raw: bounded(item.raw) })), outcome: 'pending' };
        entry.rewriteURL = bounded(decision.rewriteURL);
        entry.evaluatedURL = bounded(decision.evaluatedURL);
        entry.redirectResource = bounded(decision.redirectResource, 100);
        entry.modifierStatus = bounded(decision.modifierStatus, 100);
        entry.modifiers = (decision.modifiers || []).slice(0, 32).map(item => ({ kind: bounded(item.kind, 40),
            rule: bounded(item.rule), origins: (item.origins || []).slice(0, 20).map(origin => ({
                source: bounded(origin.source), line: Number.isSafeInteger(origin.line) ? origin.line : null, raw: bounded(origin.raw),
            })) }));
        entry.truncated = truncated || (decision.origins?.length || 0) > 20 || (decision.modifiers?.length || 0) > 32 ||
            !!decision.modifiersTruncated || (decision.modifiers || []).some(item => (item.origins?.length || 0) > 20);
        if (this.#entries.size === this.#capacity) { this.#entries.delete(this.#entries.keys().next().value); this.#evicted++; }
        this.#entries.set(id, entry);
        return id;
    }

    complete(id, outcome, error = '') {
        if (!['blocked', 'allowed', 'rewritten', 'substituted', 'failed', 'unknown'].includes(outcome)) throw new TypeError('Invalid execution outcome');
        const entry = this.#entries.get(id);
        if (!entry || entry.outcome !== 'pending') return false;
        if (outcome === 'blocked' && entry.action !== 'block') throw new Error('An allow decision cannot be acknowledged as blocked');
        if (outcome === 'rewritten' && entry.action !== 'rewrite' || outcome === 'substituted' && entry.action !== 'redirect') {
            throw new Error('Execution outcome does not match the requested modifier');
        }
        entry.outcome = outcome; entry.completedAt = this.#clock();
        entry.error = String(error).slice(0, 1000);
        return true;
    }

    snapshot({ after = 0, site, type, outcome, limit = this.#capacity } = {}) {
        if (!Number.isSafeInteger(after) || after < 0 || !Number.isInteger(limit) || limit < 1 || limit > this.#capacity) throw new TypeError('Invalid log query');
        const entries = [];
        for (const entry of this.#entries.values()) {
            if (entry.id <= after || site !== undefined && entry.site !== site || type !== undefined && entry.type !== type ||
                outcome !== undefined && entry.outcome !== outcome) continue;
            entries.push(structuredClone(entry));
            if (entries.length === limit) break;
        }
        return { entries, evicted: this.#evicted, lastId: this.#sequence };
    }

    clear() { this.#entries.clear(); this.#evicted = 0; }
}
