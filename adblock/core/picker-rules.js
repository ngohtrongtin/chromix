// SPDX-License-Identifier: GPL-3.0-or-later
import { AstFilterParser } from '../vendor/ublock/src/js/static-filtering-parser.js';
import { byteLength, hostname, LIMITS } from './common.js';

export function createElementRule(url, selector) {
    if (typeof selector !== 'string' || !selector.trim() || selector.length > 4096 || /[\r\n\0]/.test(selector)) {
        throw new TypeError('Invalid element selector');
    }
    const host = hostname(url);
    const rule = `${host}##${selector.trim()}`;
    const parser = new AstFilterParser({ nativeCssHas: true });
    parser.parse(rule);
    if (parser.hasError() || !parser.isCosmeticFilter() || parser.isException() ||
        typeof parser.result.compiled !== 'string' || parser.result.compiled.startsWith('{')) {
        throw new TypeError('Only declarative hiding selectors are supported');
    }
    return rule;
}

export function appendElementRule(customRules, { url, selector }) {
    if (typeof customRules !== 'string') throw new TypeError('Expected rule text');
    const rule = createElementRule(url, selector);
    if (customRules.split(/\r?\n/).some(line => line.trim() === rule)) return { customRules, rule, added: false };
    const updated = customRules + (customRules && !customRules.endsWith('\n') ? '\n' : '') + rule + '\n';
    if (byteLength(updated) > LIMITS.customBytes) throw new RangeError('Custom rules exceed 1 MiB');
    return { customRules: updated, rule, added: true };
}
