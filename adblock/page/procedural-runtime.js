// SPDX-License-Identifier: GPL-3.0-or-later
import { createSelectorEngine, BudgetExceeded } from './generated/procedural-selectors.js';
import { MAX_PROCEDURAL_RULES, HIDE_STYLE, proceduralUnsupported, proceduralAttribute, proceduralStyles } from '../core/procedural-support.js';

/** Apply uBO selector results without owning or editing the document's stylesheets. */
export class ProceduralRuntime {
    #document;
    #engine;
    #rules = [];
    #styles = new Map();
    #attribute;
    #marked = new Set();
    #expected = new WeakMap();
    #inlineBackups = new WeakMap();
    #tokenToStyle = new Map();
    #observer;
    #timer;
    #signature = '';
    #pending;
    #paused = false;
    #closed = false;
    #dirty = false;
    #generation = 0;
    #status = { state: 'idle', rules: 0, matched: 0, disabled: 0, errors: 0, omitted: 0, irreversible: false };
    #load;
    #resize;

    constructor({ document }) {
        this.#document = document;
        this.#observer = new document.defaultView.MutationObserver(records => {
            for (const record of records) {
                if (record.type === 'attributes' && record.attributeName === this.#attribute &&
                    record.target.getAttribute(this.#attribute) === (this.#expected.get(record.target) || null)) continue;
                this.#schedule(); break;
            }
        });
        this.#load = () => this.#schedule();
        this.#resize = () => this.#schedule();
    }
    get status() { return { ...this.#status }; }

    validate(plan) {
        const raw = plan.procedural || [];
        if (!Array.isArray(raw) || raw.length > MAX_PROCEDURAL_RULES ||
            !raw.every(value => typeof value === 'string' && value.length <= 65536) ||
            raw.reduce((size, value) => size + value.length, 0) > 2 * 1024 * 1024) throw new Error('Invalid procedural plan');
        return raw.map(value => {
            const spec = JSON.parse(value), unsupported = proceduralUnsupported(spec);
            if (unsupported) throw new Error(`Unsupported procedural selector: ${unsupported}`);
            return spec;
        });
    }
    replace(plan, specs) {
        if (this.#closed) return;
        const attribute = proceduralAttribute(plan);
        const signature = JSON.stringify([attribute, plan.enabled, plan.procedural, plan.proceduralOmitted]);
        if (this.#signature === signature) { this.#schedule(); return; }
        this.#clear(); this.#signature = signature; this.#attribute = attribute;
        this.#status = { state: plan.enabled ? 'applied' : 'disabled', rules: specs.length, matched: 0,
            disabled: 0, errors: 0, omitted: plan.proceduralOmitted || 0, irreversible: this.#status.irreversible };
        if (!plan.enabled || specs.length === 0) return;
        this.#engine = createSelectorEngine({ document: this.#document, onChange: () => this.#schedule(),
            ignoreMutation: record => record.type === 'attributes' && record.attributeName === this.#attribute &&
                record.target.getAttribute(this.#attribute) === (this.#expected.get(record.target) || null),
        });
        this.#styles = proceduralStyles(specs);
        this.#tokenToStyle = new Map();
        for (const [cssText, token] of this.#styles) this.#tokenToStyle.set(token, cssText);
        this.#rules = specs.map(spec => {
            try { return { spec, selector: this.#engine.create(spec), disabled: false }; }
            catch (error) { this.#error(error); return { spec, disabled: true }; }
        });
        this.#status.disabled = this.#rules.filter(rule => rule.disabled).length;
        this.#listen(); this.#schedule();
    }
    #listen() {
        if (this.#paused || !this.#rules.length) return;
        this.#observer.observe(this.#document, { subtree: true, childList: true, characterData: true, attributes: true });
        this.#document.addEventListener('load', this.#load, true);
        this.#document.defaultView.addEventListener('resize', this.#resize);
    }
    #unlisten() {
        this.#observer.disconnect();
        this.#document.removeEventListener('load', this.#load, true);
        this.#document.defaultView.removeEventListener('resize', this.#resize);
    }
    #schedule(dirty = true) {
        if (this.#paused || this.#closed || !this.#rules.length) return;
        if (dirty) this.#dirty = true;
        if (this.#timer !== undefined) return;
        this.#timer = setTimeout(() => { this.#timer = undefined; this.#run(); }, 50);
    }
    #error(error) {
        this.#status.errors++;
        this.#status.message = String(error.message || error).slice(0, 300);
    }
    #run() {
        if (this.#closed || this.#paused || !this.#engine) return;
        const clock = this.#document.defaultView.performance;
        const start = clock.now(), epoch = this.#generation;
        if (!this.#pending) { this.#pending = { index: 0, nodes: new Map(), matches: 0 }; this.#dirty = false; }
        const cycle = this.#pending;
        while (cycle.index < this.#rules.length) {
            const rule = this.#rules[cycle.index++];
            if (!rule.disabled) {
                try {
                    const nodes = this.#engine.evaluate(rule.selector, { milliseconds: 16, steps: 20000 });
                    if (nodes.length > 20000) throw new BudgetExceeded('Too many procedural matches');
                    const hits = new Set(nodes.filter(node => node.nodeType === 1 && node.ownerDocument === this.#document &&
                        node.isConnected && node.getRootNode() === this.#document));
                    if (cycle.matches + hits.size > 40000) throw new BudgetExceeded('Too many procedural matches in one pass');
                    this.#process(rule.spec, hits, cycle.nodes);
                    cycle.matches += hits.size;
                } catch (error) {
                    rule.disabled = true; this.#status.disabled++; this.#error(error);
                }
            }
            if (this.#closed || epoch !== this.#generation) return;
            if (clock.now() - start >= 16) { this.#schedule(false); return; }
        }
        this.#pending = undefined;
        this.#mark(cycle.nodes);
        // Own remove/attribute/class operations may change another rule's result.
        if (this.#dirty) this.#schedule();
    }
    #process(spec, hits, matched) {
        const [action = '', argument = ''] = spec.action || [];
        if (action === '' || action === 'style') {
            const token = this.#styles.get(action === '' ? HIDE_STYLE : argument);
            let added = 0;
            for (const node of hits) if (!matched.has(node)) added++;
            if (matched.size + added > 20000) throw new BudgetExceeded('Too many marked elements');
            for (const node of hits) {
                let tokens = matched.get(node);
                if (!tokens) matched.set(node, tokens = new Set());
                tokens.add(token);
            }
            return;
        }
        const expression = /^\/(.+)\/([imu]*)$/.exec(argument);
        const pattern = action === 'remove' ? undefined : argument === '' ? /^/ : expression ? new RegExp(expression[1], expression[2])
            : new RegExp(`^${argument.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}$`);
        for (const node of hits) {
            if (action === 'remove') { node.remove(); node.textContent = ''; this.#status.irreversible = true; }
            else if (action === 'remove-attr') {
                for (const name of node.getAttributeNames()) if (name !== this.#attribute && pattern.test(name)) {
                    node.removeAttribute(name); this.#status.irreversible = true;
                }
            } else if (action === 'remove-class') {
                for (const name of Array.from(node.classList)) if (pattern.test(name)) {
                    node.classList.remove(name); this.#status.irreversible = true;
                }
            }
        }
    }
    #restoreInline(node) {
        if (!this.#inlineBackups.has(node)) return;
        const orig = this.#inlineBackups.get(node);
        this.#inlineBackups.delete(node);
        if (orig === null) node.removeAttribute('style');
        else node.setAttribute('style', orig);
    }
    #enforceInlineImportant(node, tokens) {
        // Inspector CSS cannot beat inline !important (e.g. style="display:block!important").
        // When a matched node carries inline !important, override directly via inline style and
        // snapshot the original attribute for clean restoration on unmatch/pause.
        const inlineText = node.getAttribute('style');
        if (!inlineText || !inlineText.includes('!important')) return;
        if (!this.#inlineBackups.has(node)) this.#inlineBackups.set(node, inlineText);
        for (const token of tokens) {
            const cssText = this.#tokenToStyle.get(token);
            if (!cssText) continue;
            for (const decl of cssText.split(';')) {
                const colon = decl.indexOf(':');
                if (colon <= 0) continue;
                const prop = decl.slice(0, colon).trim();
                const val = decl.slice(colon + 1).replace(/!important\s*$/i, '').trim();
                if (prop && val && (node.style.getPropertyValue(prop) !== val || node.style.getPropertyPriority(prop) !== 'important')) {
                    node.style.setProperty(prop, val, 'important');
                }
            }
        }
    }
    #mark(nodes) {
        for (const node of this.#marked) if (!nodes.has(node) || !node.isConnected) {
            node.removeAttribute(this.#attribute); this.#expected.delete(node); this.#restoreInline(node);
        }
        this.#marked.clear();
        for (const [node, tokens] of nodes) {
            if (!node.isConnected) continue;
            const value = Array.from(tokens).join(' ');
            this.#expected.set(node, value);
            if (node.getAttribute(this.#attribute) !== value) node.setAttribute(this.#attribute, value);
            this.#enforceInlineImportant(node, tokens);
            this.#marked.add(node);
        }
        this.#status.matched = this.#marked.size;
    }
    pause() {
        this.#paused = true; this.#generation++; clearTimeout(this.#timer); this.#timer = undefined;
        this.#pending = undefined; this.#unlisten();
        // Rule-specific media/navigation/attribute observers are owned by this factory too.
        this.#engine?.dispose(); this.#engine = undefined; this.#signature = '';
    }
    #clear() {
        this.#generation++; clearTimeout(this.#timer); this.#timer = undefined; this.#pending = undefined;
        this.#unlisten(); this.#engine?.dispose(); this.#engine = undefined;
        for (const node of this.#marked) { node.removeAttribute(this.#attribute); this.#restoreInline(node); }
        this.#marked.clear(); this.#expected = new WeakMap(); this.#inlineBackups = new WeakMap(); this.#rules = []; this.#styles.clear(); this.#tokenToStyle.clear();
    }
    resume() { this.#paused = false; }
    dispose() {
        if (this.#closed) return;
        this.#closed = true; this.#clear(); this.#status.state = 'closed';
    }
}
