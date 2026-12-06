// SPDX-License-Identifier: GPL-3.0-or-later
import test from 'node:test';
import assert from 'node:assert/strict';
import { compileLists, serializeBundle, restoreBundle, MemoryStore, SubscriptionManager } from '../core/index.js';
import { includeURLs, validateIncludeRedirect } from '../core/includes.js';

const root = 'https://filters.test/lists/root.txt', child = 'https://filters.test/lists/child.txt';
const config = (subscriptions = [{ url: root, title: 'Root', enabled: true }]) =>
    ({ version: 1, enabled: true, customRules: '', disabledSites: [], subscriptions });
const response = (text, etag = 'v1') => new Response(text, { headers: { 'Content-Type': 'text/plain', ETag: etag } });
const doc = (url, text, finalURL = url) => ({ url, text, finalURL });

test('conditional includes use the same mobile Chromium branches and original child line numbers', async () => {
    const text = '!#if env_firefox\n!#include ignored.txt\n!#else\n!#include child.txt\n!#endif\n||root-ad.test^';
    assert.deepEqual(includeURLs(text, root), [child]);
    const bundle = compileLists([{ id: root, text, finalURL: root, documents: [
        doc(child, '! comment\n!#if env_mobile\n||child-ad.test^$script\n!#endif'),
    ] }]);
    assert.equal(bundle.sources[0].networkRules, 2);
    assert.ok(bundle.sourceMap.flatMap(([, origins]) => origins).some(o =>
        o.source === root && o.resource === child && o.line === 3 && o.raw === '||child-ad.test^$script'));
    assert.deepEqual(await restoreBundle(await serializeBundle(bundle)), bundle);
});

test('relative paths stay within the parent origin and directory, including encoded input', () => {
    for (const path of ['../private', '%2e%2e/private', 'https://other.test/a', '//other.test/a', '/a',
        'a%252f..', 'a%5cb', 'a?secret=1', 'a#fragment', 'a:b']) {
        assert.throws(() => includeURLs('!#include ' + path, root), /include/i, path);
    }
    assert.deepEqual(includeURLs('!#include ./sub/child.txt', root), ['https://filters.test/lists/sub/child.txt']);
    for (const url of ['https://other.test/lists/a', 'http://filters.test/lists/a', 'https://filters.test/private/a']) {
        assert.throws(() => validateIncludeRedirect(child, url), /redirect/);
    }
    validateIncludeRedirect(child, 'https://filters.test/lists/published.txt');
});

test('missing, cyclic, unreachable and excessively deep child graphs are rejected', () => {
    assert.throws(() => compileLists([{ id: root, text: '!#include child.txt' }]), /Unresolved/);
    assert.throws(() => compileLists([{ id: root, text: '!#include child.txt', documents: [
        doc(child, '!#include root.txt'),
    ] }]), /Unresolved|cycle/);
    assert.throws(() => compileLists([{ id: root, text: '! comment', documents: [doc(child, '||ad.test^')] }]), /Unreferenced/);
    const documents = Array.from({ length: 9 }, (_, i) =>
        doc('https://filters.test/lists/' + (i + 1) + '.txt', '!#include ' + (i + 2) + '.txt'));
    assert.throws(() => compileLists([{ id: root, text: '!#include 1.txt', documents }]), /depth/);
});

test('repeated includes compile once and disabled branches never load', async () => {
    const seen = [];
    const manager = new SubscriptionManager({ store: new MemoryStore(), fetcher: async url => {
        seen.push(url);
        return response(url === root ? '!#include child.txt\n!#include child.txt\n!#if env_firefox\n!#include absent\n!#endif' : '||ads.test^');
    } });
    const result = await manager.refresh(config());
    assert.deepEqual(seen, [root, child]);
    assert.equal(result.bundle.sources[0].networkRules, 1);
});

test('parent 304 still revalidates children; offline restore preserves original documents', async () => {
    const store = new MemoryStore(), calls = [];
    let round = 0;
    const manager = new SubscriptionManager({ store, fetcher: async (url, init) => {
        calls.push([url, init.headers['If-None-Match']]);
        if (url === root) return round ? new Response(null, { status: 304 }) : response('!#include child.txt');
        return response(round ? '||new.test^' : '||old.test^', 'child-' + round);
    } });
    await manager.refresh(config());
    round = 1;
    const changed = await manager.refresh(config(), { force: true });
    assert.equal(changed.bundle.sources[0].documents[0].text, '||new.test^');
    assert.deepEqual(calls, [[root, undefined], [child, undefined], [root, 'v1'], [child, 'child-0']]);
    const restored = await new SubscriptionManager({ store, fetcher: () => { throw new Error('offline'); } }).restore();
    assert.deepEqual(restored.bundle, changed.bundle);
});

test('child failure keeps previous rules, root and child cache dates and durable generation', async () => {
    const store = new MemoryStore();
    let fail = false, now = 100;
    const manager = new SubscriptionManager({ store, now: () => now, fetcher: async url => {
        if (url === child && fail) return new Response('failure', { status: 503 });
        return response(url === root ? '!#include child.txt' : '||old.test^');
    } });
    await manager.refresh(config()); const before = manager.current;
    fail = true; now = 200;
    await assert.rejects(manager.refresh(config(), { force: true }), /503/);
    assert.deepEqual(manager.current, before);
    assert.equal((await new SubscriptionManager({ store }).restore()).generation, before.generation);
});

test('child redirects are checked before contact; root redirect sets the relative base', async () => {
    const seen = [];
    const manager = new SubscriptionManager({ store: new MemoryStore(), fetcher: async url => {
        seen.push(url);
        if (url === root) return new Response(null, { status: 302, headers: { Location: 'https://cdn.test/pub/root.txt' } });
        if (url.endsWith('/root.txt')) return response('!#include child.txt');
        return new Response(null, { status: 302, headers: { Location: 'https://other.test/file' } });
    } });
    await assert.rejects(manager.refresh(config()), /redirect/);
    assert.deepEqual(seen, [root, 'https://cdn.test/pub/root.txt', 'https://cdn.test/pub/child.txt']);
});

test('cycles and fanout stop downloading, and disabled graphs retain cache without requests', async () => {
    const store = new MemoryStore(); let text = '!#include child.txt', count = 0;
    const manager = new SubscriptionManager({ store, fetcher: async url => {
        count++;
        return response(url === root ? text : '||ads.test^');
    } });
    await manager.refresh(config());
    await manager.refresh(config([{ url: root, title: '', enabled: false }]), { force: true });
    assert.equal(count, 2); assert.equal(manager.current.caches.length, 2);
    text = '!#include root.txt';
    await assert.rejects(manager.refresh(config(), { force: true }), /cycle/);
    assert.equal(count, 3);
    text = Array.from({ length: 64 }, (_, i) => '!#include c' + i).join('\n');
    await assert.rejects(manager.refresh(config(), { force: true }), /Too many/);
    assert.equal(count, 4);
    await manager.refresh(config([])); assert.deepEqual(manager.current.caches, []);
});

test('shared children use one refreshed representation across roots', async () => {
    const other = 'https://filters.test/lists/other.txt';
    const subscriptions = [{ url: root, title: '', enabled: true }, { url: other, title: '', enabled: true }];
    const calls = [];
    const manager = new SubscriptionManager({ store: new MemoryStore(), fetcher: async url => {
        calls.push(url); return response(url === child ? '||ad.test^' : '!#include child.txt');
    } });
    const result = await manager.refresh(config(subscriptions), { force: true });
    assert.equal(calls.filter(url => url === child).length, 1);
    assert.deepEqual(result.bundle.sources[0].documents, result.bundle.sources[1].documents);
});

test('native AdGuard app options are diagnosed rather than treated as URL text', () => {
    const bundle = compileLists([{ id: root, text: '||ad.test^$app=com.example\n||normal.test^' }]);
    assert.ok(bundle.diagnostics.some(d => d.code === 'unsupported-dialect'));
    assert.equal(bundle.sources[0].networkRules, 1);
});

test('identical child rule line numbers retain every contributing resource in match results', async t => {
    const { UboEngine } = await import('../core/index.js');
    const { readFile } = await import('node:fs/promises');
    const engine = UboEngine.create({ publicSuffixText: await readFile(new URL('../vendor/public_suffix_list.dat', import.meta.url), 'utf8') });
    t.after(() => engine.close());
    const second = 'https://filters.test/lists/second.txt';
    engine.replace(compileLists([{ id: root, text: '!#include child.txt\n!#include second.txt',
        documents: [doc(child, '||ads.test^'), doc(second, '||ads.test^')] }]));
    engine.configure({ enabled: true });
    const decision = engine.matchRequest({ url: 'https://ads.test/a', type: 'script',
        originURL: 'https://site.test/', topURL: 'https://site.test/' }, { explain: true });
    assert.deepEqual(decision.origins.map(o => o.resource).sort(), [child, second].sort());
});
