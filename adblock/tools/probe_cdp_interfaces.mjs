// SPDX-License-Identifier: GPL-3.0-or-later
// Disposable desktop fixtures only. Does not connect to a phone or an existing browser.
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { createHash } from 'node:crypto';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const report = { scope: 'isolated desktop fixtures; not Android validation', startedAt: new Date().toISOString(), checks: {} };
const hits = [], pauses = [], failures = [], sockets = new Set();
let upgrades = 0;
const server = createServer((req, res) => {
    const path = new URL(req.url, 'http://localhost').pathname; hits.push(path);
    if (path === '/network') {
        res.setHeader('Content-Type', 'text/html');
        res.end('<!doctype html><script src="/ad.js"></script><script src="/allowed.js"></script><iframe src="/frame"></iframe>');
    } else if (path === '/frame') {
        res.setHeader('Content-Type', 'text/html'); res.end('<!doctype html><script src="/frame-ad.js"></script>');
    } else if (path === '/csp') {
        res.setHeader('Content-Type', 'text/html');
        res.setHeader('Content-Security-Policy', "style-src 'none'");
        res.end('<!doctype html><div id="ad">Ad</div><div id="stubborn">Inline important</div><div id="keeper">Other inspector sheet</div>');
    } else if (path === '/redirect') {
        res.writeHead(302, { Location: '/redirect-ad' }); res.end();
    } else if (path === '/worker.js') {
        res.setHeader('Content-Type', 'text/javascript');
        res.end("fetch('/browser-scope-worker-ad').then(() => postMessage('allowed'), () => postMessage('blocked'));");
    } else {
        res.setHeader('Content-Type', path.endsWith('.js') ? 'text/javascript' : 'text/plain');
        res.end(path === '/allowed.js' ? 'globalThis.allowedScriptRan = true;' : 'fixture');
    }
});
server.on('connection', socket => { sockets.add(socket); socket.on('close', () => sockets.delete(socket)); });
server.on('upgrade', (req, socket) => {
    upgrades++;
    const accept = createHash('sha1').update(req.headers['sec-websocket-key'] + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest('base64');
    socket.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${accept}\r\n\r\n`);
});
server.listen(0, '127.0.0.1'); await once(server, 'listening');
const base = `http://127.0.0.1:${server.address().port}`;
const profile = await mkdtemp(join(tmpdir(), 'chrome-adblock-interface-probe-'));
const child = spawn(process.env.ADBLOCK_TEST_CHROME || '/opt/google/chrome/chrome', [
    '--headless=new', '--no-sandbox', '--disable-gpu', '--no-first-run', '--no-default-browser-check',
    '--disable-background-networking', '--disable-component-update', '--no-proxy-server',
    '--disable-client-side-phishing-detection', '--password-store=basic', '--use-mock-keychain',
    '--disable-features=OptimizationHints,MediaRouter,Translate,AutofillServerCommunication',
    '--remote-debugging-port=0', `--user-data-dir=${profile}`, 'about:blank',
], { stdio: ['ignore', 'ignore', 'pipe'] });
let socket, sequence = 0;
const pending = new Map(), waiters = new Set(), contexts = [], transportErrors = [];
function eventWait(method, sessionId, predicate = () => true) {
    return new Promise((resolve, reject) => {
        const waiter = { method, sessionId, predicate, resolve, reject };
        waiter.timer = setTimeout(() => { waiters.delete(waiter); reject(new Error(`Event timeout: ${method}`)); }, 10000);
        waiters.add(waiter);
    });
}
function command(method, params = {}, sessionId) {
    return new Promise((resolve, reject) => {
        const id = ++sequence;
        const timer = setTimeout(() => { pending.delete(id); reject(new Error(`Command timeout: ${method}`)); }, 10000);
        pending.set(id, { resolve, reject, timer }); socket.send(JSON.stringify({ id, method, params, sessionId }));
    });
}
async function evaluate(sessionId, expression, contextId) {
    const result = await command('Runtime.evaluate', { expression, contextId, awaitPromise: true, returnByValue: true }, sessionId);
    assert.equal(result.exceptionDetails, undefined, JSON.stringify(result.exceptionDetails));
    return result.result.value;
}
async function navigate(sessionId, path) {
    const loaded = eventWait('Page.loadEventFired', sessionId);
    await Promise.all([loaded, command('Page.navigate', { url: base + path }, sessionId).then(result => assert.equal(result.errorText, undefined))]);
}
async function enableFetch(sessionId) {
    await command('Fetch.enable', { patterns: [{ urlPattern: '*', requestStage: 'Request' }], handleAuthRequests: false }, sessionId);
}
try {
    let stderr = '';
    const endpoint = await new Promise((resolve, reject) => {
        const timer = setTimeout(() => reject(new Error('Chrome startup timeout')), 10000);
        child.once('error', error => { clearTimeout(timer); reject(error); });
        child.once('exit', code => { clearTimeout(timer); reject(new Error(`Chrome startup exited: ${code}`)); });
        child.stderr.on('data', chunk => {
            stderr = (stderr + chunk).slice(-16000);
            const match = /DevTools listening on (ws:\/\/[^\s]+)/.exec(stderr);
            if (match) { clearTimeout(timer); resolve(match[1]); }
        });
    });
    socket = new WebSocket(endpoint);
    await new Promise((resolve, reject) => { socket.addEventListener('open', resolve, { once: true }); socket.addEventListener('error', reject, { once: true }); });
    socket.addEventListener('message', event => {
        const message = JSON.parse(event.data), callback = pending.get(message.id);
        if (callback) {
            pending.delete(message.id); clearTimeout(callback.timer);
            if (message.error) callback.reject(new Error(JSON.stringify(message.error))); else callback.resolve(message.result);
            return;
        }
        for (const waiter of waiters) if (waiter.method === message.method && waiter.sessionId === message.sessionId && waiter.predicate(message.params)) {
            waiters.delete(waiter); clearTimeout(waiter.timer); waiter.resolve(message.params);
        }
        if (message.method === 'Runtime.executionContextCreated') contexts.push({ sessionId: message.sessionId, ...message.params.context });
        if (message.method === 'Network.loadingFailed') failures.push(message.params);
        if (message.method !== 'Fetch.requestPaused') return;
        const p = message.params, path = new URL(p.request.url).pathname;
        pauses.push({ path, type: p.resourceType, frameId: p.frameId, requestId: p.requestId,
            networkId: p.networkId, redirectedRequestId: p.redirectedRequestId, scope: message.sessionId ? 'page' : 'browser' });
        if (path.startsWith('/hold-')) return;
        const blocked = ['/ad.js', '/frame-ad.js', '/redirect-ad', '/browser-scope-ad', '/browser-scope-worker-ad'].includes(path);
        void command(blocked ? 'Fetch.failRequest' : 'Fetch.continueRequest',
            { requestId: p.requestId, ...(blocked ? { errorReason: 'BlockedByClient' } : {}) }, message.sessionId)
            .catch(error => transportErrors.push(String(error)));
    });
    report.browser = await command('Browser.getVersion');
    const { targetId } = await command('Target.createTarget', { url: 'about:blank' });
    let { sessionId } = await command('Target.attachToTarget', { targetId, flatten: true });
    await command('Page.enable', {}, sessionId); await command('Network.enable', {}, sessionId); await command('Runtime.enable', {}, sessionId);
    await enableFetch(sessionId); await navigate(sessionId, '/network');
    assert.equal(await evaluate(sessionId, 'globalThis.allowedScriptRan'), true);
    assert.ok(hits.includes('/allowed.js') && hits.includes('/frame'));
    assert.ok(!hits.includes('/ad.js') && !hits.includes('/frame-ad.js'));
    report.checks.requestBlockAndAllow = { passed: true, mainDocumentObserved: pauses.some(p => p.path === '/network' && p.type === 'Document'),
        sameOriginIframeObserved: pauses.some(p => p.path === '/frame-ad.js' && p.frameId !== pauses.find(p => p.path === '/network').frameId) };
    const redirect = await evaluate(sessionId, "fetch('/redirect').then(() => 'allowed', () => 'blocked')");
    assert.equal(redirect, 'blocked'); assert.ok(hits.includes('/redirect') && !hits.includes('/redirect-ad'));
    const hop = pauses.find(p => p.path === '/redirect-ad');
    report.checks.redirect = { passed: true, redirectedRequestIdPresent: typeof hop.redirectedRequestId === 'string' };

    const websocket = await evaluate(sessionId, `new Promise(resolve => { const ws = new WebSocket(${JSON.stringify(base.replace('http:', 'ws:') + '/socket')});
        const timer = setTimeout(() => { ws.close(); resolve('timeout'); }, 2000);
        ws.onopen = () => { clearTimeout(timer); ws.close(); resolve('opened'); }; ws.onerror = () => { clearTimeout(timer); resolve('error'); }; })`);
    assert.equal(websocket, 'opened');
    report.checks.websocket = { opened: true, serverHandshakes: upgrades, fetchPauseCount: pauses.filter(p => p.path === '/socket').length };

    for (const release of ['disable', 'detach']) {
        const held = eventWait('Fetch.requestPaused', sessionId, p => p.request.url.endsWith(`/hold-${release}`));
        await evaluate(sessionId, `globalThis.releaseResult = null; void fetch('/hold-${release}').then(r => r.text()).then(v => { globalThis.releaseResult = v; })`);
        await held; assert.ok(!hits.includes(`/hold-${release}`));
        if (release === 'disable') await command('Fetch.disable', {}, sessionId);
        else {
            await command('Target.detachFromTarget', { sessionId });
            ({ sessionId } = await command('Target.attachToTarget', { targetId, flatten: true }));
            await command('Page.enable', {}, sessionId); await command('Runtime.enable', {}, sessionId);
        }
        const released = await evaluate(sessionId, `new Promise(resolve => { let attempts = 0; const timer = setInterval(() => {
            if (globalThis.releaseResult !== null || ++attempts > 100) { clearInterval(timer); resolve(globalThis.releaseResult); }
        }, 20); })`);
        assert.equal(released, 'fixture');
        report.checks[`${release}ReleasesPausedRequest`] = true;
        if (release === 'disable') await enableFetch(sessionId);
    }

    await navigate(sessionId, '/csp');
    const frameId = (await command('Page.getFrameTree', {}, sessionId)).frameTree.frame.id;
    const domStyle = await evaluate(sessionId, `(() => { const s = document.createElement('style'); s.textContent = '#ad{display:none!important}';
        document.head.append(s); document.querySelector('#stubborn').style.setProperty('display', 'block', 'important');
        return { sheetCreated: !!s.sheet, display: getComputedStyle(document.querySelector('#ad')).display }; })()`);
    assert.equal(domStyle.sheetCreated, false);
    await command('DOM.enable', {}, sessionId); await command('CSS.enable', {}, sessionId);
    const defaultSheet = (await command('CSS.createStyleSheet', { frameId }, sessionId)).styleSheetId;
    await command('CSS.setStyleSheetText', { styleSheetId: defaultSheet, text: '#keeper{color:rgb(1,2,3)}' }, sessionId);
    const ownSheet = (await command('CSS.createStyleSheet', { frameId, force: true }, sessionId)).styleSheetId;
    assert.notEqual(defaultSheet, ownSheet);
    await command('CSS.setStyleSheetText', { styleSheetId: ownSheet, text: '#ad,#stubborn{display:none!important}' }, sessionId);
    const applied = await evaluate(sessionId, `['ad','stubborn'].map(id => getComputedStyle(document.getElementById(id)).display)`);
    assert.deepEqual(applied, ['none', 'block']);
    await command('CSS.setStyleSheetText', { styleSheetId: ownSheet, text: '' }, sessionId);
    const cleared = await evaluate(sessionId, `({display:getComputedStyle(document.getElementById('ad')).display, otherColor:getComputedStyle(document.getElementById('keeper')).color})`);
    assert.equal(cleared.display, 'block'); assert.equal(cleared.otherColor, 'rgb(1, 2, 3)');
    report.checks.inspectorCSS = { domStyleBlockedByCSP: true, inspectorStyleAppliedUnderCSP: true,
        overridesInlineImportant: false, forceCreatesSeparateSheet: true, clearingOwnSheetPreservesOtherSheet: true };

    const worldName = 'ChromeAdblock-InterfaceProbe';
    await command('Runtime.addBinding', { name: '__adblockProbeBinding', executionContextName: worldName }, sessionId);
    const registration = await command('Page.addScriptToEvaluateOnNewDocument', {
        worldName, source: "globalThis.__adblockProbeMarker = 'registered';", runImmediately: false,
    }, sessionId);
    await navigate(sessionId, '/csp');
    const world = contexts.filter(c => c.sessionId === sessionId && c.name === worldName).at(-1);
    assert.ok(world);
    assert.equal(await evaluate(sessionId, '__adblockProbeMarker', world.id), 'registered');
    assert.equal(await evaluate(sessionId, 'typeof __adblockProbeMarker'), 'undefined');
    const bound = eventWait('Runtime.bindingCalled', sessionId, p => p.name === '__adblockProbeBinding');
    await evaluate(sessionId, "__adblockProbeBinding('fixture')", world.id);
    assert.equal((await bound).executionContextId, world.id);
    await command('Page.removeScriptToEvaluateOnNewDocument', registration, sessionId);
    report.checks.namedWorldAndBinding = { passed: true, registrationRemoved: true, firstPageScriptOrderingTested: false };

    // Browser-level interception only wraps factories built while it is enabled.
    await command('Fetch.enable', { patterns: [{ urlPattern: base + '/browser-scope-*', requestStage: 'Request' }] });
    const beforeNavigation = await evaluate(sessionId, "fetch('/browser-scope-ad?phase=before').then(() => 'allowed', () => 'blocked')");
    await navigate(sessionId, '/csp');
    const afterNavigation = await evaluate(sessionId, "fetch('/browser-scope-ad?phase=after').then(() => 'allowed', () => 'blocked')");
    assert.equal(afterNavigation, 'blocked');
    const worker = await evaluate(sessionId, `new Promise(resolve => { const worker = new Worker('/worker.js');
        const timer = setTimeout(() => { worker.terminate(); resolve('timeout'); }, 3000);
        worker.onmessage = event => { clearTimeout(timer); worker.terminate(); resolve(event.data); };
        worker.onerror = () => { clearTimeout(timer); worker.terminate(); resolve('error'); }; })`);
    assert.equal(worker, 'blocked');
    await command('Fetch.disable');
    report.checks.browserScope = { existingDocumentFetch: beforeNavigation, afterNavigationFetch: afterNavigation,
        newDedicatedWorkerFetch: worker, workerTargetAttached: false };
    assert.deepEqual(transportErrors, []);
    report.serverPaths = hits;
    report.pausedRequests = pauses;
    report.loadingFailures = failures.map(({ requestId, type, errorText, canceled, blockedReason }) => ({ requestId, type, errorText, canceled, blockedReason }));
    report.notTested = ['Android Chrome', 'OOPIF auto-attach', 'worker-target Fetch API', 'shared workers and Service Worker', 'cache coverage', 'native hooks', 'native user-origin CSS', 'BFCache', 'performance'];
    report.completedAt = new Date().toISOString();
    const json = JSON.stringify(report, null, 2) + '\n';
    if (process.argv[2]) await writeFile(process.argv[2], json);
    else process.stdout.write(json);
    console.error(`CDP interface probe passed: ${report.browser.product}`);
} finally {
    for (const callback of pending.values()) clearTimeout(callback.timer);
    for (const waiter of waiters) clearTimeout(waiter.timer);
    socket?.close();
    if (child.exitCode === null) { const ended = once(child, 'exit'); child.kill('SIGKILL'); await ended; }
    for (const connection of sockets) connection.destroy();
    server.close(); await rm(profile, { recursive: true, force: true, maxRetries: 3 });
}
