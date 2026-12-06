import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { Worker } from 'node:worker_threads';
import { UboEngine, compileLists, serializeBundle, restoreBundle, normalizeConfig } from '../core/index.js';
import { createStreamCompiler } from '../core/compiler.js';

const publicSuffixText = readFileSync(new URL('../vendor/public_suffix_list.dat', import.meta.url), 'utf8');
const request = (url, extra = {}) => ({ url, type: 'script', originURL: 'https://site.test/', topURL: 'https://site.test/', ...extra });
function engineFor(t, rules) {
    const engine = UboEngine.create({ publicSuffixText });
    t.after(() => engine.close());
    engine.configure({ enabled: true });
    engine.replace(compileLists([{ id: 'test-list', text: rules }]));
    return engine;
}

test('uBO exceptions, important and badfilter preserve upstream semantics', t => {
    const engine = engineFor(t, '||ads.test^\n@@||ads.test/ok\n||ads.test/forced$important\n@@||ads.test/forced\n||disabled.test^\n||disabled.test^$badfilter');
    assert.equal(engine.matchRequest(request('https://ads.test/a')).result, 1);
    assert.equal(engine.matchRequest(request('https://ads.test/ok')).result, 2);
    assert.equal(engine.matchRequest(request('https://ads.test/forced')).important, true);
    assert.equal(engine.matchRequest(request('https://disabled.test/a')).result, 0);
    assert.equal(engine.matchRequest(request('https://ads.test.evil/a')).result, 0);
});

test('types, request methods, frame origin and top-level context are passed independently', t => {
    const engine = engineFor(t, '||ads.test^$script,domain=frame.test\n||post.test^$method=post\n||top.test^$top=site.test');
    assert.equal(engine.matchRequest(request('https://ads.test/a', { originURL: 'https://frame.test/' })).result, 1);
    assert.equal(engine.matchRequest(request('https://ads.test/a')).result, 0);
    assert.equal(engine.matchRequest(request('https://ads.test/a', { originURL: 'https://frame.test/', type: 'image' })).result, 0);
    assert.equal(engine.matchRequest(request('https://post.test/a', { method: 'POST' })).result, 1);
    assert.equal(engine.matchRequest(request('https://post.test/a')).result, 0);
    assert.equal(engine.matchRequest(request('https://top.test/a', { originURL: 'https://frame.test/' })).result, 1);
    assert.equal(engine.matchRequest(request('https://top.test/a', { topURL: 'https://other.test/' })).result, 0);
});

test('public suffix data includes PRIVATE suffixes for third-party decisions', t => {
    const engine = engineFor(t, '*$3p,script');
    assert.equal(engine.matchRequest(request('https://b.github.io/a', { originURL: 'https://a.github.io/' })).result, 1);
    assert.equal(engine.matchRequest(request('https://cdn.example.co.uk/a', { originURL: 'https://www.example.co.uk/' })).result, 0);
});

test('site exceptions use exact top-level hostname and missing context degrades explicitly', t => {
    const engine = engineFor(t, '||ads.test^$important');
    engine.configure({ enabled: true, disabledSites: ['SITE.TEST'] });
    assert.equal(engine.matchRequest(request('https://ads.test/a', { originURL: 'https://frame.test/' })).reason, 'site-exception');
    assert.equal(engine.matchRequest(request('https://ads.test/a', { topURL: 'https://sub.site.test/' })).result, 1);
    assert.equal(engine.matchRequest(request('https://ads.test/a', { topURL: undefined })).reason, 'invalid-context');
    engine.configure({ enabled: false });
    assert.equal(engine.matchRequest(request('https://ads.test/a')).reason, 'disabled');
});

test('conditional filters, multiline rules and source lines are retained', t => {
    const rules = '!#if env_firefox\n||firefox.test^\n!#else\n||chrome.test^\n!#endif\n||multiline.test^$script, \\\n    domain=site.test\n';
    const engine = engineFor(t, rules);
    assert.equal(engine.matchRequest(request('https://firefox.test/a')).result, 0);
    const decision = engine.matchRequest(request('https://chrome.test/a'), { explain: true });
    assert.equal(decision.origins[0].line, 4);
    assert.equal(engine.matchRequest(request('https://multiline.test/a')).result, 1);
});

test('canonical log rules map to all contributing source lists', t => {
    const engine = engineFor(t, '');
    engine.replace(compileLists([
        { id: 'one', text: '||ads.test^$third-party,script' },
        { id: 'two', text: '||ads.test^$script,3p' },
    ]));
    const result = engine.matchRequest(request('https://ads.test/a'), { explain: true });
    assert.equal(result.rule, '||ads.test^$script,3p');
    assert.deepEqual(result.origins.map(o => o.source).sort(), ['one', 'two']);
    assert.ok(Object.isFrozen(result.origins));
});

test('unsupported modifiers never silently degrade to a plain block', t => {
    const rules = ['redirect=not-packaged.js', 'redirect-rule=not-packaged.js', 'urlskip=+https', 'uritransform=/a/b/',
        'requestheader=x-foo', 'responseheader=x-foo', 'empty', 'mp4'].map((option, i) => `||host${i}.test^$${option}`).join('\n');
    const bundle = compileLists([{ id: 'test-list', text: rules }]);
    assert.equal(bundle.diagnostics.length, 8);
    assert.ok(bundle.diagnostics.every(d => ['unsupported-action', 'unsupported-resource', 'invalid-rule'].includes(d.code)));
    const engine = engineFor(t, rules);
    for (let i = 0; i < 8; i++) assert.equal(engine.matchRequest(request(`https://host${i}.test/a`)).result, 0);
});

test('cosmetic rules compile and packaged scriptlets are recognized', () => {
    const bundle = compileLists([{ id: 'test-list', text: 'example.com##.ad\nexample.com#@#.ad\nexample.com##+js(set, foo, false)' }]);
    assert.equal(bundle.extended[0].compiled, '.ad');
    assert.equal(bundle.extended[1].exception, true);
    assert.deepEqual(bundle.extended[2].args, ['set', 'foo', 'false']);
    assert.equal(bundle.extended[2].supported, true);
    assert.equal(bundle.diagnostics.length, 0);
    assert.throws(() => compileLists([{ id: 'x', text: '!#include child.txt' }]), /Unresolved/);
});

test('unsupported options from a previous AST do not contaminate subsequent rules', t => {
    const engine = engineFor(t, '||redirect.test^$redirect=not-packaged.js\n||ads.test^\n||other.test^$script');
    assert.equal(engine.matchRequest(request('https://ads.test/a')).result, 1);
    assert.equal(engine.matchRequest(request('https://other.test/a')).result, 1);
    assert.equal(engine.status.diagnostics.length, 1);
});

test('cache integrity, version checks and source recompile prevent corrupt state', async t => {
    const bundle = compileLists([{ id: 'test-list', text: '||ads.test^' }]);
    const serialized = await serializeBundle(bundle);
    const restored = await restoreBundle(serialized);
    const engine = engineFor(t, '||old.test^');
    engine.replace(restored);
    assert.equal(engine.matchRequest(request('https://ads.test/a')).result, 1);
    assert.equal(engine.matchRequest(request('https://old.test/a')).result, 0);
    const corrupt = JSON.parse(serialized); corrupt.payload += ' ';
    await assert.rejects(restoreBundle(JSON.stringify(corrupt)), /corrupt/);
    corrupt.revision = 'wrong';
    await assert.rejects(restoreBundle(JSON.stringify(corrupt)), /Incompatible/);
    assert.throws(() => engine.replace(JSON.parse(JSON.stringify(bundle))), /compiler-produced/);
    assert.equal(engine.matchRequest(request('https://ads.test/a')).result, 1);
});

test('singleton lifecycle rejects accidental duplicate engines and permits clean recreation', t => {
    const engine = engineFor(t, '||ads.test^');
    assert.throws(() => UboEngine.create({ publicSuffixText }), /Only one/);
    engine.close();
    assert.throws(() => engine.matchRequest(request('https://ads.test/')), /closed/);
    const next = UboEngine.create({ publicSuffixText });
    t.after(() => next.close());
    next.configure({ enabled: true });
    assert.equal(next.matchRequest(request('https://ads.test/')).reason, 'not-ready');
});

test('configuration normalization validates duplicate URLs, sites and strict field types', () => {
    const base = { version: 1, enabled: true, subscriptions: [], customRules: '', disabledSites: [] };
    assert.deepEqual(normalizeConfig(base), base);
    assert.throws(() => normalizeConfig({ ...base, enabled: 1 }));
    assert.throws(() => normalizeConfig({ ...base, disabledSites: ['site.test', 'SITE.TEST'] }));
    assert.throws(() => normalizeConfig({ ...base, disabledSites: ['site.test:443'] }));
    assert.throws(() => normalizeConfig({ ...base, subscriptions: [
        { url: 'https://lists.test/a#one', title: '', enabled: true }, { url: 'https://lists.test/a#two', title: '', enabled: true },
    ] }));
    // uBO trust alignment: http:// permitted as untrusted, forbidden from trusted
    const httpSub = normalizeConfig({ ...base, subscriptions: [{ url: 'http://lists.test/a.txt', title: 'HTTP', enabled: true }] });
    assert.equal(httpSub.subscriptions[0].trusted, undefined);
    assert.throws(() => normalizeConfig({ ...base, subscriptions: [{ url: 'http://lists.test/a.txt', title: 'HTTP', enabled: true, trusted: true }] }), /HTTPS/);
    const httpsTrusted = normalizeConfig({ ...base, subscriptions: [{ url: 'https://lists.test/a.txt', title: 'HTTPS', enabled: true, trusted: true }] });
    assert.equal(httpsTrusted.subscriptions[0].trusted, true);
});

test('network adapter matches direct upstream execution across a request matrix', async t => {
    const rules = '||ads.test^\n@@||ads.test/ok\n||ads.test/forced$important\n@@||ads.test/forced\n||track.test^$3p,script\n||disabled.test^\n||disabled.test^$badfilter\n/advert[0-9]+/$image\n||origin.test^$domain=frame.test\n||post.test^$method=post';
    const engine = engineFor(t, rules);
    const requests = [];
    for (const url of ['https://ads.test/a', 'https://ads.test/ok', 'https://ads.test/forced', 'https://track.test/a',
        'https://disabled.test/a', 'https://clean.test/advert123/', 'https://origin.test/a', 'https://post.test/a']) {
        for (const type of ['script', 'image', 'xmlhttprequest']) {
            for (const originURL of ['https://site.test/', 'https://frame.test/']) {
                requests.push(request(url, { type, originURL, method: 'POST' }));
            }
        }
    }
    const reference = await new Promise((resolve, reject) => {
        const worker = new Worker(new URL('./reference-worker.mjs', import.meta.url), { workerData: { rules, requests } });
        worker.once('message', resolve); worker.once('error', reject);
        worker.once('exit', code => { if (code) reject(new Error(`Reference worker exited ${code}`)); });
    });
    assert.deepEqual(requests.map(r => {
        const matched = engine.matchRequest(r, { explain: true });
        return { result: matched.result, rule: matched.rule };
    }), reference);
});

test('block explanations are independent of optional full diagnostics', t => {
    const engine = engineFor(t, '||ads.test^$script\n@@||ads.test/allowed.js$script');
    const blocked = engine.matchRequest(request('https://ads.test/banner.js'), { explainBlocks: true });
    assert.equal(blocked.action, 'block'); assert.equal(blocked.origins[0].line, 1);
    assert.equal(blocked.origins[0].raw, '||ads.test^$script');
    assert.equal(blocked.modifiers, undefined);
    assert.equal(engine.matchRequest(request('https://ads.test/banner.js')).rule, undefined);
    assert.equal(engine.matchRequest(request('https://ads.test/allowed.js'), { explainBlocks: true }).rule, undefined);
});

test('responseheader allowlist blocks dangerous and domainless rules while guarding regexes', () => {
    const blocked = compileLists([{ id: 'list', text: [
        'example.test##^responseheader(content-security-policy)',
        'example.test##^responseheader(x-frame-options)',
        '##^responseheader(location)',
        'example.test##.item:has-text(/(a+)+b/)',
        '/(a+)+/$websocket,from=example.test',
    ].join('\n') }]);
    assert.equal(blocked.responseHeaderRules.length, 0);
    assert.equal(blocked.websocketRules.length, 0);
    assert.ok(blocked.diagnostics.some(d => d.message.includes('requires a target domain')));
    assert.ok(blocked.diagnostics.some(d => d.code === 'unsupported-procedural'));
    assert.ok(blocked.diagnostics.some(d => d.message.includes('nested quantifier')));
    const allowed = compileLists([{ id: 'list', text: 'example.test##^responseheader(location)' }]);
    assert.equal(allowed.responseHeaderRules.length, 1);
    assert.equal(allowed.responseHeaderRules[0].header, 'location');
});

test('stream compiler compiled chunk round-trips network, cosmetic, scriptlets and source attribution', t => {
    const first = createStreamCompiler();
    const chunk = first.compile({
        id: 'https://lists.example/sub.txt',
        trusted: true,
        text: [
            '||ads.example^$script',
            'site.test##.promo-banner',
            'site.test##+js(abort-on-property-read, adsLoaded)',
        ].join('\n'),
    });
    const roundTripped = JSON.parse(JSON.stringify(chunk));

    const engine = UboEngine.create({ publicSuffixText });
    t.after(() => engine.close());
    engine.configure({ enabled: true, disabledSites: [] });
    engine.beginLoad();
    const restored = createStreamCompiler();
    const compiledText = restored.loadCompiledChunk(roundTripped);
    engine.loadCompiled(compiledText);
    const status = engine.finishLoad({
        hasResponseModifiers: restored.state.hasResponseModifiers,
        websocketRules: restored.state.websocketRules,
        responseHeaderRules: restored.state.responseHeaderRules,
        diagnostics: restored.state.diagnostics,
        sourceMap: restored.state.sourceMap,
    });
    assert.equal(status.ready, true);
    assert.equal(restored.state.sourceCounts['https://lists.example/sub.txt'], 3);
    assert.equal(restored.state.extended.length, 1);

    const hit = engine.matchRequest(request('https://ads.example/ad.js'), { explainBlocks: true });
    assert.equal(hit.action, 'block');
    assert.equal(hit.origins[0].source, 'https://lists.example/sub.txt');

    // Hot configure site exception without rebuilding engine
    engine.configure({ enabled: true, disabledSites: ['site.test'] });
    assert.equal(engine.matchRequest(request('https://ads.example/ad.js')).action, 'allow');
});
