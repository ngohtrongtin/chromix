// SPDX-License-Identifier: GPL-3.0-or-later
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { UboEngine, compileLists } from '../core/index.js';
const publicSuffixText = readFileSync(new URL('../vendor/public_suffix_list.dat', import.meta.url), 'utf8');
const request = (url, extra = {}) => ({ url, originURL: 'https://site.test/', topURL: 'https://site.test/', type: 'script', method: 'GET', ...extra });
function setup(t, text) {
    const engine = UboEngine.create({ publicSuffixText }); t.after(() => engine.close());
    engine.replace(compileLists([{ id: 'rules', text }])); engine.configure({ enabled: true });
    return engine;
}

test('removeparam keeps ordering, duplicates and encoding of surviving query pairs', t => {
    const engine = setup(t, '||clean.test^$removeparam=utm_source');
    const result = engine.matchRequest(request('https://clean.test/a?id=1&utm_source=a&id=2&utm_source=b&empty=&q=a%2Bb'), { explain: true });
    assert.equal(result.action, 'rewrite');
    assert.equal(result.rewriteURL, 'https://clean.test/a?id=1&id=2&empty&q=a%2Bb');
    assert.equal(result.modifiers[0].origins[0].source, 'rules');
    assert.equal(engine.matchRequest(request(result.rewriteURL)).action, 'allow');
});

test('removeparam regex, inversion, except-all, important and badfilter use uBO semantics', t => {
    const engine = setup(t, '||regex.test^$removeparam=/^utm_/\n||inverse.test^$removeparam=~keep\n' +
        '||except.test^$removeparam=track\n@@||except.test^$removeparam\n' +
        '||important.test^$removeparam=track,important\n@@||important.test^$removeparam\n' +
        '||disabled.test^$removeparam=track\n||disabled.test^$removeparam=track,badfilter');
    assert.equal(engine.matchRequest(request('https://regex.test/a?utm_x=1&keep=2')).rewriteURL, 'https://regex.test/a?keep=2');
    assert.equal(engine.matchRequest(request('https://inverse.test/a?track=1&keep=2')).rewriteURL, 'https://inverse.test/a?keep=2');
    assert.equal(engine.matchRequest(request('https://except.test/a?track=1')).action, 'allow');
    assert.equal(engine.matchRequest(request('https://important.test/a?track=1')).rewriteURL, 'https://important.test/a');
    assert.equal(engine.matchRequest(request('https://disabled.test/a?track=1')).action, 'allow');
});

test('cleaned URLs are rematched for blocking and chained parameter rules', t => {
    const engine = setup(t, '||clean.test^$removeparam=track\n|https://clean.test/blocked|\n' +
        '|https://clean.test/next?drop=2|$removeparam=drop');
    const blocked = engine.matchRequest(request('https://clean.test/blocked?track=1'));
    assert.equal(blocked.action, 'block'); assert.equal(blocked.evaluatedURL, 'https://clean.test/blocked');
    const chained = engine.matchRequest(request('https://clean.test/next?track=1&drop=2'));
    assert.equal(chained.action, 'rewrite'); assert.equal(chained.rewriteURL, 'https://clean.test/next');
});

test('ordinary allows do not cancel removeparam while explicit modifier exceptions do', t => {
    const engine = setup(t, '||clean.test^\n@@||clean.test^\n||clean.test^$removeparam=track\n' +
        '@@||clean.test/keep$removeparam=track');
    assert.equal(engine.matchRequest(request('https://clean.test/a?track=1')).rewriteURL, 'https://clean.test/a');
    assert.equal(engine.matchRequest(request('https://clean.test/keep?track=1')).action, 'allow');
});

test('redirect-rule requires blocking, redirect aliases resolve to packaged resources', t => {
    const engine = setup(t, '||blocked.test^\n||blocked.test^$redirect-rule=noopjs\n' +
        '||alone.test^$redirect-rule=noopjs\n||direct.test^$script,redirect=abp-resource:blank-js\n' +
        '||image.test^$image,redirect=1x1-transparent.gif');
    assert.equal(engine.matchRequest(request('https://blocked.test/a')).redirectResource, 'noop.js');
    assert.equal(engine.matchRequest(request('https://alone.test/a')).action, 'allow');
    const direct = engine.matchRequest(request('https://direct.test/a'), { explain: true });
    assert.equal(direct.action, 'redirect'); assert.equal(direct.result, 1); assert.equal(direct.redirectResource, 'noop.js');
    assert.equal(direct.modifiers[0].origins[0].source, 'rules');
    assert.equal(engine.matchRequest(request('https://image.test/a', { type: 'image' })).redirectResource, '1x1.gif');
});

test('redirect priority, none, exceptions and unknown resources never imply a successful substitute', t => {
    const engine = setup(t, '||priority.test^$redirect=noop.js:1\n||priority.test^$redirect-rule=none:2\n' +
        '||except.test^\n||except.test^$redirect-rule=noopjs\n@@||except.test^$redirect-rule\n' +
        '||allowed.test^$redirect=noopjs\n@@||allowed.test^\n||unknown.test^$redirect=not-packaged.js');
    assert.equal(engine.matchRequest(request('https://priority.test/a')).action, 'block');
    assert.equal(engine.matchRequest(request('https://except.test/a')).action, 'block');
    assert.equal(engine.matchRequest(request('https://allowed.test/a')).action, 'allow');
    assert.equal(engine.matchRequest(request('https://unknown.test/a')).action, 'allow');
    assert.equal(engine.status.diagnostics[0].code, 'unsupported-resource');
});

test('POST, main documents, resource type mismatches and site exceptions preserve adapter limits', t => {
    const engine = setup(t, '||clean.test^$removeparam=track\n||ads.test^$redirect=noopjs');
    assert.equal(engine.matchRequest(request('https://clean.test/a?track=1', { method: 'POST' })).action, 'allow');
    const mainRewrite = engine.matchRequest(request('https://clean.test/a?track=1', { type: 'main_frame' }));
    assert.equal(mainRewrite.action, 'rewrite');
    assert.equal(mainRewrite.rewriteURL, 'https://clean.test/a');
    assert.equal(engine.matchRequest(request('https://ads.test/a', { method: 'POST' })).action, 'block');
    assert.equal(engine.matchRequest(request('https://ads.test/a', { type: 'image' })).action, 'block');
    engine.configure({ enabled: true, disabledSites: ['site.test'] });
    assert.equal(engine.matchRequest(request('https://ads.test/a')).reason, 'site-exception');
    assert.equal(engine.matchRequest(request('https://clean.test/a?track=1')).reason, 'site-exception');
});

test('every packaged resource and alias compiles with exact bytes and declared type limits', async t => {
    const { default: resources } = await import('../core/generated/redirect-resources.js');
    const engine = setup(t, '');
    for (const resource of resources) {
        assert.equal(Buffer.from(resource.body, 'base64').length, resource.bytes, resource.name);
        for (const token of [resource.name, ...resource.aliases]) {
            const bundle = compileLists([{ id: 'fixture', text: `||assets.test^$redirect=${token}` }]);
            assert.deepEqual(bundle.diagnostics, [], token);
            engine.replace(bundle);
            for (const type of resource.types) {
                const result = engine.matchRequest(request('https://assets.test/file', { type }));
                assert.equal(result.action, 'redirect', token + ':' + type);
                assert.equal(result.redirectResource, resource.name);
            }
            assert.equal(engine.matchRequest(request('https://assets.test/file', { type: 'font' })).action, 'block');
        }
    }
    assert.equal(resources.length, 46);
});

test('trusted and parameterized resources remain unsupported instead of losing their constraints', t => {
    const rules = '||trusted.test^$redirect=google-ima3-dai\n||params.test^$redirect=click2load.html';
    const bundle = compileLists([{ id: 'fixture', text: rules }]);
    assert.deepEqual(bundle.diagnostics.map(d => d.code), ['unsupported-resource', 'unsupported-resource']);
    const engine = setup(t, rules);
    assert.equal(engine.matchRequest(request('https://trusted.test/file')).action, 'allow');
    assert.equal(engine.matchRequest(request('https://params.test/file', { type: 'sub_frame' })).action, 'allow');
});
