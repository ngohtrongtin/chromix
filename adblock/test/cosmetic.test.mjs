import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { UboEngine, compileLists, createElementRule, appendElementRule, serializeBundle, restoreBundle } from '../core/index.js';
import { cosmeticHash } from '../page/tokens.js';
import { MAX_PROCEDURAL_RULES, proceduralAttribute } from '../core/procedural-support.js';

const publicSuffixText = readFileSync(new URL('../vendor/public_suffix_list.dat', import.meta.url), 'utf8');
const hashes = ['generic', 'except', 'negative'].map(name => cosmeticHash(46, name));
function setup(t, rules) {
    const engine = UboEngine.create({ publicSuffixText }); t.after(() => engine.close());
    engine.replace(compileLists([{ id: 'rules', text: rules }])); engine.configure({ enabled: true });
    return engine;
}
function plan(engine, host = 'site.test', extra = {}) {
    return engine.cosmeticPlan({ url: `https://${host}/`, topURL: `https://${host}/`, documentId: 'doc-1', hashes, ...extra });
}

test('uBO cosmetic lookup applies specific, generic and exception filters together', t => {
    const engine = setup(t, 'site.test##.specific\n##.generic\n##.except\nsite.test#@#.except');
    const css = plan(engine).css.join('\n');
    assert.match(css, /\.specific/); assert.match(css, /\.generic/); assert.doesNotMatch(css, /\.except/);
    assert.doesNotMatch(plan(engine, 'other.test').css.join('\n'), /\.specific/);
    assert.match(plan(engine, 'other.test').css.join('\n'), /\.except/);
    assert.match(plan(engine, 'sub.site.test').css.join('\n'), /\.specific/);
});

test('entity, negated hostname, global exceptions and native :has retain uBO semantics', t => {
    const engine = setup(t, 'site.*##.entity\n~site.test##.negative\n##[data-ad]\n#@#[data-ad]\nsite.test##.box:has(.ad)');
    const css = plan(engine).css.join('\n');
    assert.match(css, /\.entity/); assert.match(css, /:has\(/);
    assert.doesNotMatch(css, /\.negative|data-ad/);
    assert.match(plan(engine, 'site.co.uk').css.join('\n'), /\.entity/);
    assert.match(plan(engine, 'other.test').css.join('\n'), /\.negative/);
});

test('generichide, specifichide and elemhide are evaluated through network core', t => {
    const rules = '##.generic\n##[data-ad]\n*##.specific\n@@||generic.test^$generichide\n@@||specific.test^$specifichide\n@@||off.test^$elemhide';
    const engine = setup(t, rules);
    const generic = plan(engine, 'generic.test');
    assert.equal(generic.noGeneric, true); assert.match(generic.css.join('\n'), /\.specific/);
    assert.doesNotMatch(generic.css.join('\n'), /\.generic|data-ad/);
    const specific = plan(engine, 'specific.test');
    assert.equal(specific.noSpecific, true); assert.doesNotMatch(specific.css.join('\n'), /\.specific/);
    assert.match(specific.css.join('\n'), /\.generic/); assert.match(specific.css.join('\n'), /data-ad/);
    assert.deepEqual(plan(engine, 'off.test').css, []);
});

test('specific hiding exemption preserves exceptions to generic rules', t => {
    const engine = setup(t, '##.generic\n##[data-ad]\nsite.test#@#.generic\nsite.test#@#[data-ad]\n@@||site.test^$specifichide');
    assert.deepEqual(plan(engine).css, []);
});

test('top-level site exceptions, revision changes and rule replacement affect page plans', t => {
    const engine = setup(t, 'site.test##.old');
    const before = plan(engine);
    engine.configure({ enabled: true, disabledSites: ['top.test'] });
    const disabled = plan(engine, 'site.test', { topURL: 'https://top.test/' });
    assert.equal(disabled.enabled, false); assert.deepEqual(disabled.css, []);
    assert.ok(disabled.revision > before.revision);
    engine.replace(compileLists([{ id: 'new', text: 'site.test##.new' }]));
    assert.match(plan(engine).css.join('\n'), /\.new/); assert.doesNotMatch(plan(engine).css.join('\n'), /\.old/);
    assert.throws(() => plan(engine, 'site.test', { hashes: [NaN] }), /Invalid/);
});

test('supported procedural rules are routed to the page, unsupported capabilities stay diagnosed', t => {
    const engine = setup(t, 'site.test##.plain\nsite.test##.ad:has-text(sponsor)\nsite.test##.host:shadow(.ad)\nsite.test##+js(set, foo, false)');
    assert.equal(engine.status.diagnostics.length, 1);
    assert.ok(engine.status.diagnostics.some(d => d.code === 'unsupported-procedural'));
    assert.match(plan(engine).css.join('\n'), /\.plain/);
    assert.doesNotMatch(plan(engine).css.join('\n'), /sponsor|foo/);
    const result = plan(engine);
    assert.equal(result.procedural.length, 1);
    assert.deepEqual(JSON.parse(result.procedural[0]).tasks, [['has-text', 'sponsor']]);
    assert.ok(result.css.join('\n').includes(proceduralAttribute(result)));
    assert.deepEqual(plan(engine, 'other.test').procedural, []);
});

test('serialized bundles preserve cosmetic rules, exceptions and unsupported diagnostics', async t => {
    const rules = 'site.test##.specific\n##.generic\nsite.test#@#.generic\nsite.test##.ad:has-text(sponsor)\nsite.test##+js(set, foo, false)';
    const engine = setup(t, rules);
    const bundle = compileLists([{ id: 'cache', text: rules }]);
    const before = plan(engine);
    engine.replace(await restoreBundle(await serializeBundle(bundle)));
    const after = plan(engine);
    assert.deepEqual(after.procedural, before.procedural);
    assert.notEqual(proceduralAttribute(after), proceduralAttribute(before));
    const normalize = result => result.css.map(css => css.replaceAll(proceduralAttribute(result), 'marker'));
    assert.deepEqual(normalize(after), normalize(before));
    assert.equal(engine.status.diagnostics.length, 0);
});

test('procedural exceptions and cosmetic switches preserve uBO host semantics', t => {
    const engine = setup(t, 'site.test##.ad:has-text(sponsor)\nsub.site.test#@#.ad:has-text(sponsor)\n' +
        'site.*##.item:has-text(promo):upward(1)\n@@||off.site.test^$specifichide\n@@||generic.site.test^$generichide');
    assert.equal(plan(engine).procedural.length, 2);
    assert.equal(plan(engine, 'sub.site.test').procedural.length, 1);
    assert.equal(plan(engine, 'off.site.test').procedural.length, 0);
    assert.equal(plan(engine, 'generic.site.test').procedural.length, 2);
    engine.configure({ enabled: true, disabledSites: ['top.test'] });
    assert.deepEqual(plan(engine, 'site.test', { topURL: 'https://top.test/' }).procedural, []);
    engine.configure({ enabled: false });
    assert.deepEqual(plan(engine).procedural, []);
});

test('procedural actions and global exceptions compile without becoming plain hiding rules', t => {
    const engine = setup(t, 'site.test##.ad:remove()\nsite.test##.item:has-text(sponsor):style(opacity: 0.1 !important)\n' +
        'site.test##.item:remove-attr(data-track)\nsite.test##.item:remove-class(promoted)\n' +
        'site.test##.keep:has-text(sponsor)\n#@#.keep:has-text(sponsor)');
    assert.deepEqual(engine.status.diagnostics, []);
    const result = plan(engine), specs = result.procedural.map(JSON.parse);
    assert.equal(specs.length, 4);
    assert.deepEqual(specs.map(spec => spec.action[0]).sort(), ['remove', 'remove-attr', 'remove-class', 'style']);
    assert.match(result.css.join('\n'), /opacity/);
    assert.doesNotMatch(result.css.join('\n'), /display:none/);
});

test('oversized procedural plans report omitted rules and retain the supported subset', t => {
    const engine = setup(t, Array.from({ length: MAX_PROCEDURAL_RULES + 1 }, (_, i) => `site.test##.ad${i}:has-text(sponsor)`).join('\n'));
    const result = plan(engine);
    assert.equal(result.procedural.length, MAX_PROCEDURAL_RULES);
    assert.equal(result.proceduralOmitted, 1);
});

test('picker rules are validated by uBO and append without deleting existing rules', () => {
    assert.equal(createElementRule('https://SITE.test/page', '.ad'), 'site.test##.ad');
    const first = appendElementRule('||ads.test^', { url: 'https://site.test/', selector: '.ad' });
    assert.equal(first.customRules, '||ads.test^\nsite.test##.ad\n');
    assert.equal(appendElementRule(first.customRules, { url: 'https://site.test/', selector: '.ad' }).added, false);
    for (const selector of ['.ad\n||evil^', '+js(set, foo, false)', '.ad:has-text(sponsor)', 'body{color:red}']) {
        assert.throws(() => createElementRule('https://site.test/', selector));
    }
    assert.throws(() => appendElementRule('!'.repeat(1024 * 1024), { url: 'https://site.test/', selector: '.ad' }), /1 MiB/);
});

test('recreating an engine invalidates PSL hostname query state before same-host entity lookup', () => {
    for (let i = 0; i < 3; i++) {
        const engine = UboEngine.create({ publicSuffixText });
        try {
            engine.replace(compileLists([{ id: 'rules', text: 'site.*##.ad:has-text(sponsor)' }]));
            engine.configure({ enabled: true });
            assert.equal(plan(engine).procedural.length, 1);
        } finally { engine.close(); }
    }
});
