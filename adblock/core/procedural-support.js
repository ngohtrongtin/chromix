// SPDX-License-Identifier: GPL-3.0-or-later
// Shared capability contract: do not compile selectors the Android executor cannot run.
export const MAX_PROCEDURAL_RULES = 1024;
export const HIDE_STYLE = 'display:none!important;';
const nested = new Set(['has', 'if', 'if-not', 'not']);
const strings = new Set(['has-text', 'matches-media', 'matches-path', 'xpath', 'spath']);
const css = new Set(['matches-css', 'matches-css-before', 'matches-css-after']);
const attributes = new Set(['matches-attr', 'matches-prop']);
const string = value => typeof value === 'string' && value.length <= 65536;

export function proceduralUnsupported(spec) {
    let count = 0;
    function inspect(value, depth) {
        if (!value || typeof value !== 'object' || !string(value.selector) || depth > 16) return 'invalid-selector';
        if (value.tasks !== undefined && !Array.isArray(value.tasks)) return 'invalid-tasks';
        for (const task of value.tasks || []) {
            if (++count > 128 || !Array.isArray(task) || !string(task[0])) return 'invalid-task';
            const [operator, arg] = task;
            if (nested.has(operator)) { const reason = inspect(arg, depth + 1); if (reason) return reason; }
            else if (strings.has(operator)) { if (!string(arg)) return operator; }
            else if (css.has(operator)) {
                if (!arg || !string(arg.name) || (arg.pseudo !== undefined && !string(arg.pseudo)) ||
                    !(string(arg.value) || Array.isArray(arg.value) && arg.value.length === 2 && arg.value.every(string))) return operator;
            } else if (attributes.has(operator)) {
                if (!arg || !string(arg.attr) || !string(arg.value)) return operator;
            } else if (operator === 'upward') {
                if (!(string(arg) && arg.length || Number.isInteger(arg) && arg > 0 && arg <= 1000)) return operator;
            } else if (operator === 'min-text-length') {
                if (!Number.isSafeInteger(arg) || arg < 0) return operator;
            } else if (operator === 'watch-attr') {
                if (!Array.isArray(arg) || arg.length > 128 || !arg.every(string)) return operator;
            } else if (operator !== 'others') return operator; // content/shadow require a different style/root channel.
        }
        if (value.action !== undefined) {
            if (depth !== 0 || !Array.isArray(value.action)) return 'invalid-action';
            const [action, arg] = value.action;
            if (action !== 'remove' && !(['style', 'remove-attr', 'remove-class'].includes(action) && string(arg))) return `action:${action}`;
        }
        return '';
    }
    return inspect(spec, 0);
}

// Stable for a plan revision, and different from previous engine/configuration generations.
export function proceduralAttribute({ documentId, sessionId, revision }) {
    const encode = text => Array.from(text, character => character.codePointAt(0).toString(16)).join('');
    return `data-cp-ab-${encode(documentId)}-${encode(sessionId)}-${revision}`;
}

export function proceduralStyles(specs) {
    const styles = new Map();
    for (const spec of specs) {
        const action = spec.action;
        const style = action === undefined ? HIDE_STYLE : action[0] === 'style' ? action[1] : undefined;
        if (style !== undefined && !styles.has(style)) styles.set(style, `p${styles.size}`);
    }
    return styles;
}

export function proceduralCSS(specs, attribute) {
    return Array.from(proceduralStyles(specs), ([style, token]) => `[${attribute}~="${token}"]\n{${style}}`).join('\n');
}
