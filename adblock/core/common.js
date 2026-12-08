// SPDX-License-Identifier: GPL-3.0-or-later
export const UBO_REVISION = '5934db2a0437a50182c4a8f3da2e0941cf806253';
export const FORMAT_VERSION = 7;
export const LIMITS = Object.freeze({ listBytes: 32 * 1024 * 1024, totalBytes: 128 * 1024 * 1024,
    customBytes: 1024 * 1024, subscriptions: 100, sites: 1000, lineLength: 65536 });
export const byteLength = text => new TextEncoder().encode(text).byteLength;

export function webURL(value, protocols = ['http:', 'https:']) {
    if (typeof value !== 'string' || value.length > 8192) throw new TypeError('Invalid URL');
    const url = new URL(value);
    if (!protocols.includes(url.protocol) || url.username || url.password) throw new TypeError('Unsupported URL');
    url.hash = '';
    return url.href;
}

export function hostname(value) {
    return new URL(webURL(value)).hostname.toLowerCase().replace(/\.$/, '');
}

export function normalizeConfig(input) {
    if (input?.version !== 1 || typeof input.enabled !== 'boolean' ||
        typeof input.customRules !== 'string' || !Array.isArray(input.subscriptions) || !Array.isArray(input.disabledSites)) {
        throw new TypeError('Invalid adblock configuration');
    }
    if (byteLength(input.customRules) > LIMITS.customBytes || input.subscriptions.length > LIMITS.subscriptions ||
        input.disabledSites.length > LIMITS.sites) throw new RangeError('Configuration limit exceeded');
    const urls = new Set();
    const subscriptions = input.subscriptions.map(s => {
        if (typeof s?.enabled !== 'boolean' || typeof s.title !== 'string' || s.title.length > 200 ||
            typeof s.url !== 'string' || s.url.length > 4096 ||
            (s.trusted !== undefined && typeof s.trusted !== 'boolean')) throw new TypeError('Invalid subscription');
        const url = webURL(s.url);
        if (s.trusted === true && !url.startsWith('https://')) {
            throw new TypeError('Trusted subscription requires HTTPS');
        }
        if (urls.has(url)) throw new TypeError('Duplicate subscription');
        urls.add(url);
        return s.trusted === true ? { url, title: s.title, enabled: s.enabled, trusted: true }
            : { url, title: s.title, enabled: s.enabled };
    });
    const disabledSites = input.disabledSites.map(site => {
        if (typeof site !== 'string' || !site || site.length > 255 || /[\s/@?#]/.test(site)) {
            throw new TypeError('Invalid site exception');
        }
        const normalized = hostname(`https://${site}/`);
        if (normalized !== site.toLowerCase().replace(/\.$/, '')) throw new TypeError('Expected a hostname');
        return normalized;
    });
    if (new Set(disabledSites).size !== disabledSites.length) throw new TypeError('Duplicate site exception');
    return { version: 1, enabled: input.enabled, subscriptions, customRules: input.customRules, disabledSites };
}

export async function sha256(text) {
    const digest = await globalThis.crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
    return Array.from(new Uint8Array(digest), b => b.toString(16).padStart(2, '0')).join('');
}

export function freeze(value) {
    if (value && typeof value === 'object' && !Object.isFrozen(value)) {
        for (const item of Object.values(value)) freeze(item);
        Object.freeze(value);
    }
    return value;
}
