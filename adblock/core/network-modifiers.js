// SPDX-License-Identifier: GPL-3.0-or-later
import resources from './generated/redirect-resources.js';
const byToken = new Map(), byURL = new Map();
for (const resource of resources) {
    const dataURL = `data:${resource.mime};base64,${resource.body}`;
    const entry = { ...resource, dataURL };
    for (const token of [resource.name, ...resource.aliases]) byToken.set(token, entry);
    byURL.set(dataURL, entry);
}
export const redirectPort = Object.freeze({
    hasToken: token => token === 'none' || byToken.has(token),
    tokenToURL(context, token) {
        const resource = byToken.get(token);
        if (resource?.types.includes(context.type)) return resource.dataURL;
    },
});
export const resourceName = url => byURL.get(url)?.name;
export const modifierRequestSupported = (url, method, type) => /^https?:/.test(url) &&
    /^(GET|HEAD)$/i.test(method) && ['script', 'stylesheet', 'image', 'font', 'media', 'xmlhttprequest', 'sub_frame', 'other'].includes(type);
export const queryModifierSupported = (url, method, type) => /^https?:/.test(url) &&
    /^(GET|HEAD)$/i.test(method) && (type === 'main_frame' || ['script', 'stylesheet', 'image', 'font', 'media', 'xmlhttprequest', 'sub_frame', 'other'].includes(type));

// Parameter cleanup must never change authority/path or introduce a new destination.
export function validQueryRewrite(before, after) {
    if (typeof after !== 'string' || after.length >= before.length) return false;
    try {
        const a = new URL(before), b = new URL(after);
        return /^https?:$/.test(b.protocol) && a.origin === b.origin && a.pathname === b.pathname &&
            a.username === b.username && a.password === b.password && a.hash === b.hash;
    } catch { return false; }
}
