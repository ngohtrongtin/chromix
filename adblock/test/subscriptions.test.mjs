import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { once } from 'node:events';
import { compileLists, downloadList, MemoryStore, SubscriptionManager } from '../core/index.js';

const listURL = 'https://lists.test/easy.txt';
const config = (extra = {}) => ({ version: 1, enabled: true, subscriptions: [{ url: listURL, title: 'Test', enabled: true }],
    customRules: '', disabledSites: [], ...extra });
const reply = (text = '||ads.test^', headers = {}) => new Response(text, { headers: { 'content-type': 'text/plain', ...headers } });

test('real HTTP download handles redirects, caching and streamed bytes', async t => {
    const server = createServer((req, res) => {
        if (req.url === '/start') { res.writeHead(302, { location: '/list' }); res.end(); return; }
        if (req.headers['if-none-match'] === '"one"') { res.writeHead(304); res.end(); return; }
        res.writeHead(200, { 'content-type': 'text/plain', etag: '"one"' });
        res.write(Buffer.from([0xef, 0xbb, 0xbf])); res.end('||ads.test^');
    });
    server.listen(0, '127.0.0.1'); await once(server, 'listening');
    t.after(() => { server.closeAllConnections(); server.close(); });
    const url = `http://127.0.0.1:${server.address().port}/start`;
    const downloaded = await downloadList(url);
    assert.equal(downloaded.text, '||ads.test^');
    assert.equal(downloaded.notModified, false);
    assert.equal((await downloadList(url, { previous: downloaded })).notModified, true);
});

test('transport rejects HTML, invalid UTF-8, oversize, downgrade and orphan 304', async () => {
    await assert.rejects(downloadList(listURL, { fetcher: async () => reply('<html>oops') }), /HTML/);
    await assert.rejects(downloadList(listURL, { fetcher: async () => reply('plain', { 'content-type': 'text/html' }) }), /Unexpected/);
    await assert.rejects(downloadList(listURL, { fetcher: async () => reply(new Uint8Array([0xc3, 0x28])) }), /encoded/);
    await assert.rejects(downloadList(listURL, { maxBytes: 4, fetcher: async () => reply('12345') }), /size/);
    await assert.rejects(downloadList(listURL, { fetcher: async () => new Response(null, { status: 302, headers: { location: 'http://lists.test/a' } }) }), /downgrade/);
    await assert.rejects(downloadList(listURL, { fetcher: async () => new Response(null, { status: 304 }) }), /304/);
});

test('32 MiB subscription downloads, compiles and restores from cache', async () => {
    const limit = 32 * 1024 * 1024;
    const rule = '||ads.test^';
    const comment = '!'.padEnd(8191, 'x') + '\n';
    const text = comment.repeat(limit / comment.length - 1) + comment.slice(0, -rule.length - 1) + '\n' + rule;
    assert.equal(Buffer.byteLength(text), limit);
    const store = new MemoryStore();
    const manager = new SubscriptionManager({ store, fetcher: async () => reply(text) });
    await manager.refresh(config());
    const { bundle } = await new SubscriptionManager({ store }).restore();
    assert.equal(bundle.sources[0].networkRules, 1);
    assert.equal(Buffer.byteLength(bundle.sources[0].text), limit);
});

test('one byte over 32 MiB fails header, streamed body and compiler checks', async () => {
    const bytes = 32 * 1024 * 1024 + 1;
    await assert.rejects(downloadList(listURL, {
        fetcher: async () => reply('small', { 'content-length': String(bytes) }),
    }), /oversized/);
    const text = 'x'.repeat(bytes);
    await assert.rejects(downloadList(listURL, { fetcher: async () => reply(text) }), /exceeds size limit/);
    assert.throws(() => compileLists([{ id: listURL, text }]), /Filter list too large/);
});

test('deadline applies to the body and caller cancellation is propagated', async () => {
    let bodyCancelled = false;
    await assert.rejects(downloadList(listURL, { timeoutMs: 15, fetcher: async () => new Response(new ReadableStream({
        start() {}, cancel() { bodyCancelled = true; },
    })) }), /timed out/);
    assert.equal(bodyCancelled, true);
    const controller = new AbortController(); controller.abort(new Error('user cancelled'));
    let called = false;
    await assert.rejects(downloadList(listURL, { signal: controller.signal, fetcher: async () => { called = true; return reply(); } }), /cancelled/);
    assert.equal(called, false);
});

test('validators do not leak to a different redirected representation', async () => {
    const seen = [];
    await downloadList(listURL, { previous: { finalURL: listURL, etag: '"secret"', lastModified: '', text: '||ads.test^' }, fetcher: async (url, init) => {
        seen.push(init);
        return url === listURL ? new Response(null, { status: 302, headers: { location: 'https://other.test/list' } }) : reply();
    } });
    assert.equal(seen[0].headers['If-None-Match'], '"secret"');
    assert.equal(seen[1].headers['If-None-Match'], undefined);
    assert.ok(seen.every(s => s.credentials === 'omit' && s.redirect === 'manual'));
});

test('updates use intervals, 304 reuse, force refresh and restore without downloading', async () => {
    const store = new MemoryStore();
    let now = 100, calls = 0;
    const manager = new SubscriptionManager({ store, now: () => now, fetcher: async (_url, init) => {
        calls++;
        return init.headers['If-None-Match'] ? new Response(null, { status: 304 }) : reply(undefined, { etag: '"one"' });
    } });
    const first = await manager.refresh(config());
    assert.equal(first.generation, 1);
    now = 150;
    await manager.refresh(config(), { intervalMs: 1000 });
    assert.equal(calls, 1);
    await manager.refresh(config(), { force: true });
    assert.equal(calls, 2);
    assert.equal(manager.current.caches[0].updatedAt, 100);
    assert.equal(manager.current.caches[0].checkedAt, 150);
    const restored = await new SubscriptionManager({ store, fetcher: async () => { throw new Error('offline'); } }).restore();
    assert.equal(restored.bundle.sources[0].text, '||ads.test^');
    assert.equal(restored.generation, 3);
});

test('a failed member, invalid custom rule or cyclic include retains the whole previous generation', async () => {
    const store = new MemoryStore(); let content = '||ads.test^';
    const manager = new SubscriptionManager({ store, fetcher: async url => {
        if (url.includes('fail')) throw new Error('offline');
        return reply(content);
    } });
    await manager.refresh(config());
    const before = manager.current;
    content = '||new.test^';
    await assert.rejects(manager.refresh(config({ subscriptions: [...config().subscriptions,
        { url: 'https://lists.test/fail', title: '', enabled: true }] }), { force: true }), /offline/);
    assert.deepEqual(manager.current, before);
    await assert.rejects(manager.refresh(config({ customRules: '||x.test^$script,unknown' })), /Invalid custom/);
    assert.deepEqual(manager.current, before);
    content = '!#include child.txt';
    await assert.rejects(manager.refresh(config(), { force: true }), /cycle/);
    assert.deepEqual(manager.current, before);
    assert.equal((await new SubscriptionManager({ store }).restore()).generation, 1);
});

test('storage failure does not publish new state and concurrent calls serialize', async () => {
    const memory = new MemoryStore(); let fail = false;
    const store = { get: key => memory.get(key), set: async (key, value) => {
        if (fail) throw new Error('disk full');
        return memory.set(key, value);
    } };
    let calls = 0;
    const manager = new SubscriptionManager({ store, fetcher: async () => reply(`||ad${++calls}.test^`) });
    await manager.refresh(config());
    fail = true;
    await assert.rejects(manager.refresh(config(), { force: true }), /disk full/);
    assert.equal(manager.current.generation, 1);
    fail = false;
    const results = await Promise.all([manager.refresh(config(), { force: true }), manager.refresh(config(), { force: true })]);
    assert.deepEqual(results.map(r => r.generation), [2, 3]);
});

test('configuration is captured before queued work; disabled and removed lists are not active', async () => {
    const manager = new SubscriptionManager({ store: new MemoryStore(), fetcher: async () => reply() });
    const input = config();
    const pending = manager.refresh(input);
    input.customRules = '||mutated.test^'; input.subscriptions[0].enabled = false;
    assert.equal((await pending).bundle.sources[0].text, '||ads.test^');
    const disabled = await manager.refresh(config({ subscriptions: [{ ...config().subscriptions[0], enabled: false }] }));
    assert.equal(disabled.bundle.sources.length, 1);
    await manager.refresh(config({ subscriptions: [] }));
    assert.equal(manager.current.caches.length, 0);
});

test('cache corruption fails clearly on restore', async () => {
    const memory = new MemoryStore();
    const manager = new SubscriptionManager({ store: memory, fetcher: async () => reply() });
    await manager.refresh(config());
    const broken = { get: async key => { const saved = await memory.get(key); saved.caches[0].text += 'x'; return saved; }, set() {} };
    await assert.rejects(new SubscriptionManager({ store: broken }).restore(), /Corrupt/);
});
