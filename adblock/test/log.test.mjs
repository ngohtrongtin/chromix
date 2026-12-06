import test from 'node:test';
import assert from 'node:assert/strict';
import { RequestLog } from '../core/index.js';

const request = { url: 'https://ads.test/a', originURL: 'https://frame.test/', topURL: 'https://site.test/',
    type: 'script', tabId: 1, navigationId: 'doc-1' };
const decision = { action: 'block', reason: 'rule', generation: 1, rule: '||ads.test^', origins: [{ source: 'list', line: 2, raw: '||ads.test^' }] };

test('logging is opt-in and records decisions separately from execution', () => {
    const log = new RequestLog();
    assert.equal(log.record(request, decision), null);
    log.enabled = true;
    const id = log.record(request, decision);
    assert.equal(log.snapshot().entries[0].outcome, 'pending');
    assert.equal(log.complete(id, 'failed', 'CDP disconnected'), true);
    assert.equal(log.complete(id, 'blocked'), false);
    assert.equal(log.snapshot({ outcome: 'blocked' }).entries.length, 0);
    assert.equal(log.snapshot({ outcome: 'failed' }).entries[0].error, 'CDP disconnected');
});

test('ring capacity, eviction, clear, pause and immutable snapshots', () => {
    const log = new RequestLog({ capacity: 2 }); log.enabled = true;
    const first = log.record(request, decision);
    const second = log.record(request, decision);
    const third = log.record(request, decision);
    assert.equal(log.complete(first, 'blocked'), false);
    assert.equal(log.snapshot().evicted, 1);
    log.complete(second, 'blocked');
    const snapshot = log.snapshot({ site: 'site.test', outcome: 'blocked' });
    snapshot.entries[0].origins[0].source = 'tampered';
    assert.equal(log.snapshot({ after: first }).entries[0].origins[0].source, 'list');
    log.enabled = false;
    assert.equal(log.record(request, decision), null);
    assert.equal(log.complete(third, 'allowed'), true);
    log.clear(); log.enabled = true;
    assert.ok(log.record(request, decision) > third);
    assert.equal(log.snapshot().evicted, 0);
});

test('bounded text and impossible block acknowledgements are explicit', () => {
    const log = new RequestLog(); log.enabled = true;
    const id = log.record({ ...request, url: 'x'.repeat(10000) }, { ...decision, action: 'allow' });
    assert.equal(log.snapshot().entries[0].url.length, 8192);
    assert.equal(log.snapshot().entries[0].truncated, true);
    assert.throws(() => log.complete(id, 'blocked'), /allow decision/);
});
test('rewrites and resource substitutions have distinct confirmed outcomes', () => {
    const log = new RequestLog(); log.enabled = true;
    const rewrite = log.record(request, { action: 'rewrite', rewriteURL: 'https://ads.test/a',
        modifiers: [{ kind: 'removeparam', rule: '||ads.test^$removeparam=track', origins: [] }] });
    const redirect = log.record(request, { action: 'redirect', redirectResource: 'noop.js' });
    assert.throws(() => log.complete(rewrite, 'substituted'), /modifier/);
    assert.throws(() => log.complete(redirect, 'rewritten'), /modifier/);
    log.complete(rewrite, 'rewritten'); log.complete(redirect, 'substituted');
    assert.equal(log.snapshot({ outcome: 'rewritten' }).entries[0].modifiers[0].kind, 'removeparam');
    assert.equal(log.snapshot({ outcome: 'substituted' }).entries[0].redirectResource, 'noop.js');
    assert.equal(log.snapshot({ outcome: 'blocked' }).entries.length, 0);
});
