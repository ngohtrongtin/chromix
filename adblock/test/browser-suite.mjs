import { UboEngine, compileLists, appendElementRule, createElementRule } from '../core/index.js';
import { CosmeticRuntime } from '../page/cosmetic-runtime.js';
import { ElementPicker } from '../page/element-picker.js';
import { createSelectorEngine, BudgetExceeded } from '../page/generated/procedural-selectors.js';

const assert = (value, message) => { if (!value) throw new Error(message); };
const tick = () => new Promise(resolve => setTimeout(resolve, 80));
const until = async (predicate, message) => {
    for (let i = 0; i < 20; i++) { if (predicate()) return; await tick(); }
    assert(predicate(), message);
};
const visible = node => getComputedStyle(node).display !== 'none';
const host = location.hostname;
const engine = UboEngine.create({ publicSuffixText: await fetch('/vendor/public_suffix_list.dat').then(r => r.text()) });
const rules = text => { engine.replace(compileLists([{ id: 'browser-rules', text }])); engine.configure({ enabled: true }); };
const query = request => engine.cosmeticPlan({ ...request, topURL: location.href });
const results = [];

async function check(name, run) {
    document.body.innerHTML = '<div id="fixture"></div>';
    try { await run(document.querySelector('#fixture')); results.push({ name, passed: true }); }
    catch (error) { results.push({ name, passed: false, error: String(error.stack || error) }); }
}

export async function runSuite() {
    try {
        if (location.pathname === '/csp') {
            await check('CSP rejection is reported without claiming styles applied', async fixture => {
                fixture.innerHTML = '<div class="ad">Ad</div>';
                rules(`${host}##.ad`);
                const runtime = new CosmeticRuntime({ document, documentId: 'csp', query });
                try {
                    assert(await runtime.start() === false, 'CSP should reject stylesheet');
                    assert(runtime.status.state === 'error', 'missing error state');
                    assert(visible(fixture.firstElementChild), 'CSP-blocked style should not hide element');
                } finally { runtime.dispose(); }
            });
            return results;
        }

        await check('specific CSS, dynamic generic survey, exceptions and style cleanup', async fixture => {
            fixture.innerHTML = '<div class="ad">Ad</div><div class="except">Keep</div>';
            rules(`${host}##.ad\n##.dynamic-ad\n##.except\n${host}#@#.except`);
            const runtime = new CosmeticRuntime({ document, documentId: 'doc-1', query });
            const otherStyle = document.createElement('style'); otherStyle.textContent = '#fixture{color:rgb(1,2,3)}'; document.head.append(otherStyle);
            try {
                assert(await runtime.start(), 'runtime did not apply');
                assert(!visible(fixture.querySelector('.ad')), 'specific ad remained visible');
                assert(visible(fixture.querySelector('.except')), 'exception was hidden');
                const dynamic = document.createElement('div'); dynamic.className = 'dynamic-ad'; fixture.append(dynamic);
                await tick(); assert(!visible(dynamic), 'new generic element remained visible');
                engine.configure({ enabled: false }); await runtime.refresh();
                assert(visible(fixture.querySelector('.ad')) && visible(dynamic), 'disable did not restore visibility');
                assert(otherStyle.isConnected, 'unrelated user stylesheet was removed');
                assert(runtime.status.state === 'disabled', 'disabled state missing');
            } finally { runtime.dispose(); otherStyle.remove(); }
        });

        await check('class changes trigger generic discovery and SPA refresh removes obsolete rules', async fixture => {
            fixture.innerHTML = '<div class="plain">Content</div>';
            rules('##.dynamic-ad');
            const runtime = new CosmeticRuntime({ document, documentId: 'doc-2', query });
            try {
                await runtime.start();
                fixture.firstElementChild.className = 'dynamic-ad';
                await tick(); assert(!visible(fixture.firstElementChild), 'class mutation not surveyed');
                history.pushState({}, '', '/next'); rules(''); await runtime.refresh();
                assert(visible(fixture.firstElementChild), 'old CSS survived replacement');
            } finally { runtime.dispose(); history.replaceState({}, '', '/'); }
        });

        await check('out-of-order and wrong-document plans cannot overwrite current styles', async fixture => {
            fixture.innerHTML = '<div class="ad">Ad</div>'; rules(`${host}##.ad`);
            const pending = [];
            const runtime = new CosmeticRuntime({ document, documentId: 'doc-3', query: request => new Promise(resolve => pending.push({ request, resolve })) });
            try {
                const first = runtime.start();
                const second = runtime.refresh();
                pending[1].resolve(query(pending[1].request)); assert(await second, 'new query did not apply');
                pending[0].resolve({ ...query(pending[0].request), enabled: false, css: [] });
                assert(await first === false, 'stale query was accepted');
                assert(!visible(fixture.firstElementChild), 'stale query removed CSS');
                const third = runtime.refresh();
                pending[2].resolve({ ...query(pending[2].request), documentId: 'other-doc' });
                assert(await third === false && runtime.status.state === 'error', 'wrong document accepted');
            } finally { runtime.dispose(); }
        });

        await check('dispose cancels late plans and releases only owned styles', async fixture => {
            fixture.innerHTML = '<div class="ad">Ad</div>'; rules(`${host}##.ad`);
            let resolve;
            const runtime = new CosmeticRuntime({ document, documentId: 'doc-4', query: request => new Promise(done => { resolve = () => done(query(request)); }) });
            const applying = runtime.start(); runtime.dispose(); resolve();
            assert(await applying === false && runtime.status.state === 'closed', 'late query resurrected runtime');
            assert(visible(fixture.firstElementChild), 'late plan hid content after dispose');
        });

        await check('query timeout aborts transport, keeps last styles and permits retry', async fixture => {
            fixture.innerHTML = '<div class="ad">Ad</div>'; rules(`${host}##.ad`);
            let stall = false, signal;
            const runtime = new CosmeticRuntime({ document, documentId: 'timeout', queryTimeoutMs: 20,
                query: (request, options) => {
                    if (!stall) return query(request);
                    signal = options.signal; return new Promise(() => {});
                } });
            try {
                await runtime.start(); stall = true;
                assert(await runtime.refresh() === false, 'hung query did not fail');
                assert(signal.aborted && runtime.status.state === 'error', 'timeout did not cancel transport');
                assert(!visible(fixture.firstElementChild), 'failed update removed working CSS');
                stall = false; engine.configure({ enabled: false });
                assert(await runtime.refresh(), 'retry did not complete');
                assert(visible(fixture.firstElementChild), 'retry did not restore disabled element');
            } finally { runtime.dispose(); }
        });

        await check('older revisions, changed engine sessions and invalid CSS retain working styles', async fixture => {
            fixture.innerHTML = '<div class="ad">Ad</div>'; rules(`${host}##.ad`);
            let change = plan => plan;
            const runtime = new CosmeticRuntime({ document, documentId: 'invalid-plans', query: request => change(query(request)) });
            try {
                await runtime.start();
                for (const mutate of [
                    plan => ({ ...plan, revision: plan.revision - 1, enabled: false }),
                    plan => ({ ...plan, sessionId: 'old-engine', enabled: false }),
                    plan => ({ ...plan, css: ['??? { display:none!important; }'] }),
                ]) {
                    change = mutate;
                    assert(await runtime.refresh() === false, 'invalid plan accepted');
                    assert(runtime.status.state === 'error' && !visible(fixture.firstElementChild), 'working styles lost');
                }
            } finally { runtime.dispose(); }
        });

        await check('BFCache lifecycle pause invalidates requests and resume rechecks configuration', async fixture => {
            fixture.innerHTML = '<div class="ad">Ad</div>'; rules(`${host}##.ad\n##.after-restore`);
            const runtime = new CosmeticRuntime({ document, documentId: 'doc-5', query });
            try {
                await runtime.start();
                fixture.firstElementChild.classList.add('before-pause');
                await Promise.resolve(); // Queue a survey refresh before the lifecycle pause.
                dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true }));
                assert(runtime.status.state === 'paused', 'runtime did not pause');
                assert(await runtime.refresh() === false, 'paused document made a query');
                engine.configure({ enabled: false });
                dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true }));
                await tick(); assert(visible(fixture.firstElementChild), 'restored document kept disabled filtering');
                engine.configure({ enabled: true }); await runtime.refresh();
                const dynamic = document.createElement('div'); dynamic.className = 'after-restore'; fixture.append(dynamic);
                await tick(); assert(!visible(dynamic), 'survey did not resume after queued timer was cancelled');
            } finally { runtime.dispose(); }
        });

        await check('procedural nested selectors, upward, exceptions and text mutations restore visibility', async fixture => {
            fixture.innerHTML = '<section class="card"><span class="label">Sponsored</span></section>' +
                '<div class="keep">Sponsored</div><div class="dynamic">Article</div>';
            rules(`${host}##.label:has-text(Sponsored):upward(.card)\n${host}##.dynamic:has-text(Sponsored)\n` +
                `${host}##.keep:has-text(Sponsored)\n${host}#@#.keep:has-text(Sponsored)\n` +
                `${host}##.card:has(.label:has-text(Sponsored))`);
            const runtime = new CosmeticRuntime({ document, documentId: 'procedural-text', query });
            try {
                await runtime.start();
                const card = fixture.querySelector('.card'), label = fixture.querySelector('.label'), dynamic = fixture.querySelector('.dynamic');
                await until(() => !visible(card), 'procedural parent remained visible');
                assert(visible(fixture.querySelector('.keep')), 'procedural exception ignored');
                label.firstChild.data = 'Article'; dynamic.firstChild.data = 'Sponsored';
                await until(() => visible(card) && !visible(dynamic), 'text mutation did not update procedural styles');
                const late = document.createElement('div'); late.className = 'dynamic'; late.textContent = 'Sponsored'; fixture.append(late);
                await until(() => !visible(late), 'added procedural element remained visible');
                engine.configure({ enabled: false }); await runtime.refresh();
                assert(visible(dynamic) && visible(late), 'disable did not remove procedural styles');
                assert(!dynamic.getAttributeNames().some(name => name.startsWith('data-cp-ab-')), 'marker leaked after disable');
            } finally { runtime.dispose(); }
        });

        await check('procedural style and removal actions preserve unrelated DOM and explain irreversible changes', async fixture => {
            fixture.innerHTML = '<div class="styled">Sponsored</div><div class="remove">Sponsored</div>' +
                '<div class="mutate promoted ordinary" data-track="a" data-keep="b">Article</div>';
            rules(`${host}##.styled:has-text(Sponsored):style(opacity: 0.1 !important)\n${host}##.remove:remove()\n` +
                `${host}##.mutate:remove-attr(data-track)\n${host}##.mutate:remove-class(promoted)`);
            const runtime = new CosmeticRuntime({ document, documentId: 'procedural-actions', query });
            try {
                await runtime.start();
                const styled = fixture.querySelector('.styled'), mutate = fixture.querySelector('.mutate');
                await until(() => !fixture.querySelector('.remove') && !mutate.hasAttribute('data-track') &&
                    !mutate.classList.contains('promoted') && getComputedStyle(styled).opacity === '0.1', 'action did not run');
                assert(mutate.classList.contains('ordinary') && mutate.getAttribute('data-keep') === 'b', 'unrelated properties changed');
                engine.configure({ enabled: false }); await runtime.refresh();
                assert(getComputedStyle(styled).opacity === '1', 'style action was not undone');
                assert(runtime.status.procedural.irreversible, 'deletion warning lost on disable');
                assert(!fixture.querySelector('.remove'), 'removed nodes must not be fabricated on disable');
            } finally { runtime.dispose(); }
        });

        await check('procedural path and attribute matches follow SPA and BFCache lifecycle', async fixture => {
            fixture.innerHTML = '<div class="ad" data-state="open">Ad</div>';
            rules(`${host}##.ad:matches-path(/special)\n${host}##.ad:matches-attr(data-state=blocked)`);
            const runtime = new CosmeticRuntime({ document, documentId: 'procedural-navigation', query });
            try {
                await runtime.start(); await tick();
                const ad = fixture.firstElementChild;
                assert(visible(ad), 'initial path unexpectedly hidden');
                history.pushState({}, '', '/special'); await runtime.refresh();
                await until(() => !visible(ad), 'same-document path was not reevaluated');
                history.replaceState({}, '', '/'); await runtime.refresh();
                await until(() => visible(ad), 'old path match survived navigation');
                ad.setAttribute('data-state', 'blocked');
                await until(() => !visible(ad), 'attribute change not observed');
                dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true }));
                engine.configure({ enabled: false });
                dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true }));
                await until(() => visible(ad), 'disabled markers survived restore');
                engine.configure({ enabled: true }); await runtime.refresh();
                await until(() => !visible(ad), 'procedural observers did not restart');
            } finally { runtime.dispose(); history.replaceState({}, '', '/'); }
        });

        await check('bad procedural plans preserve existing styles and dispose clears markers', async fixture => {
            fixture.innerHTML = '<div class="ad">Sponsored</div>';
            rules(`${host}##.ad:has-text(Sponsored)`);
            let corrupt = false;
            const runtime = new CosmeticRuntime({ document, documentId: 'procedural-invalid', query: request => {
                const plan = query(request);
                return corrupt ? { ...plan, procedural: ['{"selector":".ad","tasks":[["unknown","x"]]}'] } : plan;
            } });
            try {
                await runtime.start(); await until(() => !visible(fixture.firstElementChild), 'initial hiding missing');
                corrupt = true; assert(await runtime.refresh() === false, 'unsupported plan was accepted');
                assert(!visible(fixture.firstElementChild), 'invalid plan removed previous hiding');
            } finally { runtime.dispose(); }
            assert(visible(fixture.firstElementChild), 'dispose left procedural styles');
            assert(!fixture.firstElementChild.getAttributeNames().some(name => name.startsWith('data-cp-ab-')), 'dispose left marker');
        });

        await check('selector budgets abort expensive traversal without disabling independent selectors', async fixture => {
            fixture.innerHTML = '<div class="ad">Sponsored</div><div class="ad">Sponsored</div>';
            const selectors = createSelectorEngine({ document, onChange() {} });
            try {
                const text = selectors.create({ selector: '.ad', tasks: [['has-text', 'Sponsored']] });
                let exhausted = false;
                try { selectors.evaluate(text, { milliseconds: 1000, steps: 1 }); }
                catch (error) { exhausted = error instanceof BudgetExceeded; }
                assert(exhausted, 'budget did not interrupt traversal');
                assert(selectors.evaluate(text, { milliseconds: 1000, steps: 100 }).length === 2, 'budget failure poisoned later evaluation');
            } finally { selectors.dispose(); }
        });

        await check('picker click selection, preview, cancel and selector escaping', async fixture => {
            fixture.innerHTML = '<section><button id="ad:1" class="sponsor">Ad</button></section>';
            let saves = 0, websiteClicks = 0;
            const button = fixture.querySelector('button'); button.addEventListener('click', () => websiteClicks++);
            const picker = new ElementPicker({ document, documentId: 'pick-1', requireTrusted: false, save: async () => saves++ });
            try {
                picker.start(); button.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
                assert(picker.state.state === 'selected', 'click did not select element');
                assert(websiteClicks === 0, 'selection click activated website');
                assert(picker.state.selector === '#ad\\:1', 'ID was not CSS-escaped');
                picker.preview(); assert(!visible(button), 'preview did not hide element');
                button.click(); assert(websiteClicks === 0, 'preview allowed a page click');
                picker.cancel(); assert(visible(button), 'cancel did not restore element');
                assert(saves === 0, 'cancel saved a rule');
                button.click(); assert(websiteClicks === 1, 'click interception leaked after cancel');
            } finally { picker.cancel(); }
        });

        await check('picker selection geometry survives preview and reselect has a distinct identity', async fixture => {
            fixture.innerHTML = '<div id="picker-upper">Top</div><div id="picker-lower">Bottom</div>';
            const upper = fixture.firstElementChild, lower = fixture.lastElementChild;
            upper.style.cssText = 'position:fixed;top:20px;left:20px;width:40px;height:20px';
            lower.style.cssText = 'position:fixed;bottom:20px;left:20px;width:40px;height:20px';
            const picker = new ElementPicker({ document, documentId: 'picker-position', save: async () => ({ saved: true }) });
            try {
                picker.start(); assert(picker.state.anchorY === null, 'selecting retained an old anchor');
                picker.select(upper);
                const first = picker.state;
                assert(first.anchorY >= 0 && first.anchorY < .5, 'upper selection has no usable position');
                picker.preview();
                assert(!visible(upper) && picker.state.anchorY === first.anchorY
                    && picker.state.selectionId === first.selectionId, 'preview changed the hidden target anchor or identity');
                await picker.cancelPreview();
                assert(picker.state.anchorY === first.anchorY && picker.state.selectionId === first.selectionId,
                    'unpreview discarded selection identity');
                picker.select(lower);
                assert(picker.state.anchorY > .5 && picker.state.anchorY <= 1
                    && picker.state.selectionId > first.selectionId, 'bottom selection did not update docking hint');
                const previous = picker.state.selectionId;
                picker.start(); assert(picker.state.anchorY === null, 'reselect retained old geometry');
                picker.select(lower);
                assert(picker.state.selectionId > previous, 'same target reselect was mistaken for a duplicate event');
                picker.cancel(); assert(picker.state.anchorY === null, 'cancel retained selected geometry');
            } finally { picker.cancel(); }
        });

        await check('picker generated brace selectors can preview and save', async fixture => {
            fixture.innerHTML = '<div id="ad{hero}" class="banner{top}">Ad</div>';
            const target = fixture.firstElementChild;
            let saved;
            const picker = new ElementPicker({ document, documentId: 'pick-braces', save: async details => {
                saved = createElementRule(details.url, details.selector); return { saved: true };
            } });
            try {
                picker.start(); picker.select(target);
                assert(picker.state.selector.startsWith('#ad\\7b '), 'ID braces were not encoded for the native preview');
                picker.preview(); assert(!visible(target), 'escaped ID did not hide the element');
                picker.start(); target.removeAttribute('id'); picker.select(target);
                assert(picker.state.selector.startsWith('div.banner\\7b '), 'class braces were not encoded');
                picker.preview(); assert(!visible(target), 'escaped class did not hide the element');
                await picker.commit();
                assert(saved.includes('##div.banner\\7b '), 'escaped selector did not persist through uBO validation');
            } finally { picker.cancel(); }
        });

        await check('picker untouched previews use the page selection and invalid edits remain retryable', async fixture => {
            fixture.innerHTML = '<div class="picker-ad">Ad</div><div class="picker-ad">Ad</div><div class="picker-other">Other</div>';
            const applied = [];
            let saved;
            const picker = new ElementPicker({ document, documentId: 'pick-edits',
                styleSink: { replace: async selector => applied.push(selector), clear() {} },
                save: async details => { saved = details.selector; return { saved: true }; } });
            try {
                picker.start(); picker.select(fixture.firstElementChild);
                const selected = picker.state.selector;
                await picker.preview(undefined);
                assert(applied[0] === selected, 'untouched native editor did not use the page selection');
                assert(picker.state.count === 2, 'preview count was lost from the returned state');
                for (const selector of ['', '  ', '[', '.picker-ad\nbody', '.picker-ad{display:block}', '.picker-missing', 'body']) {
                    let failed = false;
                    try { await picker.preview(selector); } catch { failed = true; }
                    assert(failed, 'invalid or dangerous edit was accepted: ' + selector);
                    assert(applied.length === 1 && picker.state.selector === selected && picker.state.count === 2,
                        'invalid edit replaced the successful preview');
                }
                await picker.preview('.picker-other');
                assert(picker.state.count === 1, 'edited selector did not update the preview count');
                await picker.commit();
                assert(saved === '.picker-other', 'save did not preserve the explicit selector edit');
            } finally { picker.cancel(); }
        });

        await check('picker cancelling preview restores the element and keeps selection for editing or saving', async fixture => {
            fixture.innerHTML = '<section><div id="picker-toggle">Ad</div></section>';
            const target = fixture.querySelector('div');
            let saves = 0;
            const picker = new ElementPicker({ document, documentId: 'pick-toggle',
                save: async () => { saves++; return { saved: true }; } });
            try {
                picker.start(); picker.select(target);
                const selector = picker.state.selector;
                picker.preview(); assert(!visible(target), 'preview did not hide the element');
                await picker.cancelPreview();
                assert(visible(target), 'cancelling preview did not restore the element');
                assert(picker.state.state === 'selected' && picker.state.selector === selector && saves === 0,
                    'cancelling preview lost selection or saved a rule');
                picker.preview(); assert(!visible(target), 'preview could not be applied again');
                await picker.cancelPreview(); picker.selectParent();
                assert(picker.state.state === 'selected', 'parent adjustment was unavailable after cancelling preview');
                await picker.commit(); assert(saves === 1, 'selection could not be saved after cancelling preview');
            } finally { picker.cancel(); }
        });

        await check('picker waits for host preview clearing, retries failure and ignores late completion after exit', async fixture => {
            fixture.innerHTML = '<div id="picker-clear">Ad</div>';
            let clear = () => Promise.resolve();
            const picker = new ElementPicker({ document, documentId: 'pick-clear', save: async () => ({ saved: true }),
                styleSink: { replace: async () => {}, clear: () => clear() } });
            try {
                picker.start(); picker.select(fixture.firstElementChild); await picker.preview();
                const selector = picker.state.selector;
                let reject;
                clear = () => new Promise((resolve, fail) => { reject = fail; });
                const failed = picker.cancelPreview().then(() => false, () => true);
                assert(picker.state.state === 'preview', 'preview ended before host acknowledgement');
                reject(new Error('host clear failed'));
                assert(await failed, 'host clear failure was swallowed');
                assert(picker.state.state === 'preview' && picker.state.selector === selector && picker.state.count === 1,
                    'failed clear lost preview state needed for retry');
                let finish;
                clear = () => new Promise(resolve => { finish = resolve; });
                const retry = picker.cancelPreview();
                assert(picker.state.state === 'preview', 'retry reported success before acknowledgement');
                finish(); await retry;
                assert(picker.state.state === 'selected' && picker.state.selector === selector && picker.state.count === 0,
                    'acknowledged clear did not restore the selected state');
                clear = () => Promise.resolve(); await picker.preview();
                let finishLate;
                const pending = new Promise(resolve => { finishLate = resolve; });
                clear = () => pending;
                const late = picker.cancelPreview().then(() => false, () => true);
                picker.cancel(); finishLate();
                assert(await late && picker.state.state === 'cancelled', 'late clear resurrected a closed picker');
            } finally { clear = () => Promise.resolve(); picker.cancel(); }
        });

        await check('picker parent adjustment, save, apply and delete persist through rule text', async fixture => {
            fixture.innerHTML = '<section class="sponsored"><button id="target">Ad</button></section>';
            let customRules = '', saves = 0;
            const picker = new ElementPicker({ document, documentId: 'pick-2', save: async ({ url, selector, signal, documentId }) => {
                assert(documentId === 'pick-2' && !signal.aborted, 'save identity missing');
                customRules = appendElementRule(customRules, { url, selector }).customRules; saves++; return { saved: true };
            } });
            let runtime;
            try {
                picker.start(); picker.select(fixture.querySelector('button')); picker.selectParent();
                picker.preview(); await picker.commit();
                assert(saves === 1 && picker.state.state === 'saved', 'save did not complete');
                assert(customRules.includes(`${host}##section.sponsored`), 'parent rule was not generated');
                assert(visible(fixture.firstElementChild), 'temporary preview survived save');
                rules(customRules); runtime = new CosmeticRuntime({ document, documentId: 'doc-6', query }); await runtime.start();
                assert(!visible(fixture.firstElementChild), 'saved rule did not hide element');
                rules(''); await runtime.refresh(); assert(visible(fixture.firstElementChild), 'removed rule still hid element');
            } finally { picker.cancel(); runtime?.dispose(); }
        });

        await check('picker failed save remains retryable and document changes invalidate selection', async fixture => {
            fixture.innerHTML = '<div id="ad">Ad</div>';
            const picker = new ElementPicker({ document, documentId: 'pick-3', save: async () => { throw new Error('disk full'); } });
            try {
                picker.start(); picker.select(fixture.firstElementChild); picker.preview();
                let failed = false; try { await picker.commit(); } catch { failed = true; }
                assert(failed && picker.state.state === 'preview', 'failed save was not retryable');
                history.pushState({}, '', '/changed');
                failed = false; try { await picker.commit(); } catch { failed = true; }
                assert(failed && picker.state.state === 'cancelled', 'changed document accepted stale selection');
                assert(visible(fixture.firstElementChild), 'navigation did not clear preview');
            } finally { picker.cancel(); history.replaceState({}, '', '/'); }
        });

        await check('picker cancellation aborts pending save and ignores its late completion', async fixture => {
            fixture.innerHTML = '<div id="ad">Ad</div>';
            let finish, signal;
            const picker = new ElementPicker({ document, documentId: 'pick-4', save: payload => {
                signal = payload.signal; return new Promise(resolve => { finish = resolve; });
            } });
            picker.start(); picker.select(fixture.firstElementChild);
            const saving = picker.commit(); picker.cancel(); finish({ saved: true });
            assert(signal.aborted, 'pending save was not cancelled');
            assert(await saving === false && picker.state.state === 'cancelled', 'late completion changed state');
        });

        await check('picker requires explicit persistence acknowledgement and tolerates failed UI notifications', async fixture => {
            fixture.innerHTML = '<div id="ad">Ad</div>';
            let acknowledge = false, saves = 0;
            const picker = new ElementPicker({ document, documentId: 'pick-ack',
                onChange: () => { throw new Error('UI unavailable'); },
                save: async () => { saves++; return { saved: acknowledge }; } });
            try {
                picker.start(); picker.select(fixture.firstElementChild);
                let failed = false; try { await picker.commit(); } catch { failed = true; }
                assert(failed && picker.state.state === 'selected', 'unacknowledged save was reported saved');
                acknowledge = true; await picker.commit();
                assert(saves === 2 && picker.state.state === 'saved', 'UI failure changed save outcome');
            } finally { picker.cancel(); }
        });

        await check('cosmetic runtime hides elements inside open Shadow DOM roots via adoptedStyleSheets and cleans up on dispose', async fixture => {
            const hostEl = document.createElement('div');
            fixture.append(hostEl);
            const shadow = hostEl.attachShadow({ mode: 'open' });
            shadow.innerHTML = '<div class="shadow-banner">Shadow Ad</div><p class="keep">Keep</p>';
            const siteSheet = new CSSStyleSheet();
            siteSheet.replaceSync('.keep{color:rgb(4,5,6)}');
            shadow.adoptedStyleSheets = [siteSheet];
            rules(`${host}##.shadow-banner`);
            const runtime = new CosmeticRuntime({ document, documentId: 'doc-shadow', query });
            try {
                await runtime.start();
                assert(!visible(shadow.querySelector('.shadow-banner')), 'shadow DOM banner was not hidden');
                assert(visible(shadow.querySelector('.keep')), 'unrelated shadow DOM element was hidden');
                assert(shadow.querySelectorAll('style').length === 0, 'open Shadow DOM should use adoptedStyleSheets instead of <style> tags');
                assert(shadow.adoptedStyleSheets.includes(siteSheet) && shadow.adoptedStyleSheets.length > 1,
                    'site adoptedStyleSheets were not preserved alongside cosmetic sheet');
                assert(getComputedStyle(shadow.querySelector('.keep')).color === 'rgb(4, 5, 6)',
                    'site adoptedStyleSheets rule lost styling');
                // Dynamically appended shadow host is also observed
                const lateHost = document.createElement('div');
                const lateShadow = lateHost.attachShadow({ mode: 'open' });
                lateShadow.innerHTML = '<div class="shadow-banner">Late Shadow Ad</div>';
                fixture.append(lateHost);
                await new Promise(resolve => setTimeout(resolve, 120));
                assert(!visible(lateShadow.querySelector('.shadow-banner')), 'late shadow DOM banner was not hidden');
                assert(lateShadow.querySelectorAll('style').length === 0, 'late Shadow DOM inserted <style> element');
            } finally { runtime.dispose(); }
            assert(visible(shadow.querySelector('.shadow-banner')), 'shadow DOM style leaked after dispose');
            assert(shadow.adoptedStyleSheets.length === 1 && shadow.adoptedStyleSheets[0] === siteSheet,
                'dispose did not restore exact site adoptedStyleSheets');
        });

        await check('procedural runtime defeats inline !important and restores it when rules are cleared', async fixture => {
            fixture.innerHTML = '<div class="stubborn" style="display: block !important;">Sponsored Stubborn</div>';
            const el = fixture.firstElementChild;
            assert(visible(el), 'stubborn element not initially visible');
            rules(`${host}##.stubborn:has-text(Sponsored)`);
            const runtime = new CosmeticRuntime({ document, documentId: 'doc-important', query });
            try {
                await runtime.start();
                await new Promise(resolve => setTimeout(resolve, 100));
                assert(!visible(el), 'procedural rule did not defeat inline display:block !important');
                rules('');
                await runtime.refresh();
                assert(visible(el), 'restoring inline !important failed after clearing rule');
                assert(el.style.getPropertyValue('display') === 'block' && el.style.getPropertyPriority('display') === 'important',
                    'original inline display !important declaration was not restored');
            } finally { runtime.dispose(); }
        });

        await check('picker descends into accessible same-origin iframes and walks parent out to frameElement', async fixture => {
            fixture.innerHTML = '<iframe id="ad-frame" style="width:200px;height:120px;border:0;display:block;"></iframe>';
            const frame = fixture.querySelector('#ad-frame');
            frame.contentDocument.open();
            frame.contentDocument.write('<!doctype html><body style="margin:0"><div class="inner-ad" style="width:180px;height:80px;background:#f00">Inside</div></body>');
            frame.contentDocument.close();
            const picker = new ElementPicker({ document, documentId: 'pick-iframe', requireTrusted: false, save: async () => ({ saved: true }) });
            try {
                picker.start();
                const rect = frame.getBoundingClientRect();
                frame.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, clientX: rect.left + 20, clientY: rect.top + 20 }));
                assert(picker.state.state === 'selected' && picker.state.selector.includes('inner-ad'),
                    `picker did not descend into same-origin iframe: ${picker.state.selector}`);
                let climbedToFrame = false;
                for (let i = 0; i < 6; i++) {
                    if (picker.selectParent().selector === '#ad-frame') { climbedToFrame = true; break; }
                }
                assert(climbedToFrame, 'selectParent did not climb from iframe document out to frameElement');
            } finally { picker.cancel(); }
        });
        return results;
    } finally { engine.close(); }
}
