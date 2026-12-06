import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { readFile, mkdtemp, rm, access } from 'node:fs/promises';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { tmpdir } from 'node:os';
import { join, resolve, sep, extname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { compile, wrapped } from './scriptlet-fixture.mjs';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const executable = process.env.ADBLOCK_TEST_CHROME || '/opt/google/chrome/chrome';
let available = true;
try { await access(executable); } catch { available = false; }

test('isolated desktop Chrome page runtime and picker', { skip: !available, timeout: 60000 }, async t => {
    let scriptletFetchHits = 0;
    const server = createServer(async (req, res) => {
        try {
            const pathname = new URL(req.url, 'http://localhost').pathname;
            if (pathname === '/scriptlet-blocked') {
                scriptletFetchHits++; res.end('original'); return;
            }
            if (pathname.startsWith('/scriptlets')) {
                if (pathname === '/scriptlets-csp') res.setHeader('Content-Security-Policy', "script-src 'nonce-fixture'; connect-src 'self'");
                res.setHeader('content-type','text/html');
                res.end(`<!doctype html><html><head><script nonce="fixture">
                    window.__siteSnapshot={early:window.__earlyFlag===true, excepted:window.__exceptFlag===undefined,
                        storage:localStorage.getItem('scriptlet-browser')==='true'};
                    if (window !== top) top.postMessage({path:location.pathname,snapshot:window.__siteSnapshot},'*');
                    window.__frameResults={};
                    addEventListener('message',e=>{if(e.data?.path?.startsWith('/scriptlets-')) window.__frameResults[e.data.path]=e.data.snapshot;});
                    setTimeout(function adTimer(){window.__adTimer=true},5);
                    addEventListener('testAdEvent',function adClick(){window.__adClick=true});
                    dispatchEvent(new Event('testAdEvent'));
                    </script></head><body>${pathname === '/scriptlets' ? '<iframe src="/scriptlets-child"></iframe>'
                        : pathname === '/scriptlets-frames' ? `<iframe src="/scriptlets-same"></iframe><iframe src="http://localhost:${server.address().port}/scriptlets-cross"></iframe>`
                        : pathname === '/scriptlets-cross' ? `<iframe src="http://127.0.0.1:${server.address().port}/scriptlets-nested"></iframe>` : ''}</body></html>`); return;
            }
            if (pathname === '/' || pathname === '/csp') {
                if (pathname === '/csp') res.setHeader('Content-Security-Policy', "script-src 'self'; style-src 'none'");
                res.setHeader('content-type', 'text/html');
                res.end('<!doctype html><html><head><meta charset="utf-8"></head><body></body></html>'); return;
            }
            const file = resolve(root, '.' + decodeURIComponent(pathname));
            if (!file.startsWith(root + sep)) { res.writeHead(403); res.end(); return; }
            const body = await readFile(file);
            res.setHeader('content-type', ['.js', '.mjs'].includes(extname(file)) ? 'text/javascript' : 'text/plain'); res.end(body);
        } catch { res.writeHead(404); res.end(); }
    });
    server.listen(0, '127.0.0.1'); await once(server, 'listening');
    t.after(() => { server.closeAllConnections(); server.close(); });
    const profile = await mkdtemp(join(tmpdir(), 'chrome-adblock-browser-test-'));
    const child = spawn(executable, ['--headless=new', '--no-sandbox', '--disable-gpu', '--no-first-run',
        '--disable-background-networking', '--disable-component-update', '--no-proxy-server', '--remote-debugging-port=0', '--site-per-process',
        '--disable-client-side-phishing-detection', '--no-default-browser-check', '--password-store=basic', '--use-mock-keychain',
        '--disable-features=OptimizationHints,MediaRouter,Translate,AutofillServerCommunication',
        `--user-data-dir=${profile}`, 'about:blank'], { stdio: ['ignore', 'ignore', 'pipe'] });
    t.after(async () => {
        if (child.exitCode === null) { const ended = once(child, 'exit'); child.kill('SIGKILL'); await ended; }
        await rm(profile, { recursive: true, force: true, maxRetries: 3 });
    });
    let output = '';
    const endpoint = await new Promise((resolveEndpoint, reject) => {
        const timer = setTimeout(() => reject(new Error('Chrome startup timed out')), 25000);
        child.once('error', error => { clearTimeout(timer); reject(error); });
        child.stderr.on('data', chunk => {
            output += chunk;
            const match = /DevTools listening on (ws:\/\/[^\s]+)/.exec(output);
            if (match) { clearTimeout(timer); resolveEndpoint(match[1]); }
        });
        child.once('exit', code => { clearTimeout(timer); reject(new Error(`Chrome exited: ${code}\n${output.slice(-2000)}`)); });
    });
    const socket = new WebSocket(endpoint);
    await new Promise((resolveOpen, reject) => { socket.addEventListener('open', resolveOpen, { once: true }); socket.addEventListener('error', reject, { once: true }); });
    t.after(() => socket.close());
    const pending = new Map(); let sequence = 0;
    socket.addEventListener('message', event => {
        const message = JSON.parse(event.data), callback = pending.get(message.id);
        if (!callback) return;
        pending.delete(message.id); clearTimeout(callback.timer);
        if (message.error) callback.reject(new Error(message.error.message)); else callback.resolve(message.result);
    });
    function command(method, params = {}, sessionId) {
        return new Promise((resolveCommand, reject) => {
            const id = ++sequence;
            const timer = setTimeout(() => { pending.delete(id); reject(new Error(`CDP timeout: ${method}`)); }, 15000);
            pending.set(id, { resolve: resolveCommand, reject, timer });
            socket.send(JSON.stringify({ id, method, params, sessionId }));
        });
    }
    t.after(() => { for (const callback of pending.values()) clearTimeout(callback.timer); });
    const version = await command('Browser.getVersion'); t.diagnostic(version.product);
    for (const path of ['/', '/csp']) {
        const url = `http://127.0.0.1:${server.address().port}${path}`;
        const { targetId } = await command('Target.createTarget', { url: 'about:blank' });
        const { sessionId } = await command('Target.attachToTarget', { targetId, flatten: true });
        await command('Page.enable', {}, sessionId);
        const loaded = new Promise((resolveLoaded, reject) => {
            const timer = setTimeout(() => { socket.removeEventListener('message', listener); reject(new Error('Page load timed out')); }, 10000);
            const listener = event => {
                const message = JSON.parse(event.data);
                if (message.method !== 'Page.loadEventFired' || message.sessionId !== sessionId) return;
                clearTimeout(timer); socket.removeEventListener('message', listener); resolveLoaded();
            };
            socket.addEventListener('message', listener);
        });
        await Promise.all([command('Page.navigate', { url }, sessionId).then(result => {
            assert.equal(result.errorText, undefined, result.errorText);
        }), loaded]);
        const result = await command('Runtime.evaluate', {
            expression: "(async () => { if (document.readyState === 'loading') await new Promise(resolve => document.addEventListener('DOMContentLoaded', resolve, {once:true})); return (await import('/test/browser-suite.mjs')).runSuite(); })()",
            awaitPromise: true, returnByValue: true,
        }, sessionId);
        assert.equal(result.exceptionDetails, undefined, JSON.stringify(result.exceptionDetails));
        assert.ok(Array.isArray(result.result.value), 'Browser suite did not return results');
        for (const outcome of result.result.value) await t.test(outcome.name, () => assert.equal(outcome.passed, true, outcome.error));
        await command('Target.closeTarget', { targetId });
    }
    const base = `http://127.0.0.1:${server.address().port}`;
    const { targetId } = await command('Target.createTarget', { url: 'about:blank' });
    const { sessionId } = await command('Target.attachToTarget', { targetId, flatten: true });
    const cdp = (method, params = {}) => command(method, params, sessionId);
    await cdp('Page.enable');
    const evaluate = async expression => {
        const response = await cdp('Runtime.evaluate', {expression,awaitPromise:true,returnByValue:true});
        assert.equal(response.exceptionDetails,undefined,JSON.stringify(response.exceptionDetails));
        return response.result.value;
    };
    const navigate = async path => {
        const loaded = new Promise((resolveLoaded,reject) => {
            const timeout=setTimeout(()=>{socket.removeEventListener('message',listener); reject(new Error('scriptlet navigation timeout'));},10000);
            const listener=event=>{
                const message=JSON.parse(event.data);
                if(message.method!=='Page.loadEventFired'||message.sessionId!==sessionId)return;
                clearTimeout(timeout);socket.removeEventListener('message',listener);resolveLoaded();
            };
            socket.addEventListener('message',listener);
        });
        await Promise.all([cdp('Page.navigate',{url:base+path}),loaded]);
    };
    const rules = ['127.0.0.1##+js(set, __earlyFlag, true)',
        '127.0.0.1##+js(set, __exceptFlag, true)', '127.0.0.1#@#+js(set-constant, __exceptFlag, true)',
        '127.0.0.1##+js(set-local-storage-item, scriptlet-browser, true)',
        '127.0.0.1##+js(json-prune, adField)', '127.0.0.1##+js(no-fetch-if, url:scriptlet-blocked)',
        '127.0.0.1##+js(no-setTimeout-if, adTimer)',
        '127.0.0.1##+js(aeld, testAdEvent, adClick)'].join('\n');
    const programs=compile(rules);
    const ids=[];
    const install=async (options={})=>{
        for (const [world,program] of Object.entries(programs)) {
            const result=await cdp('Page.addScriptToEvaluateOnNewDocument', {source:wrapped(program,options),runImmediately:false,
                ...(world==='ISOLATED'?{worldName:'Adblock-scriptlet-test'}:{})});
            ids.push(result.identifier);
        }
    };
    const remove=async()=>{for(const identifier of ids.splice(0))await cdp('Page.removeScriptToEvaluateOnNewDocument',{identifier});};
    await install();
    await t.test('scriptlets run before inline site code in their designated worlds, with alias exceptions',async()=>{
        await navigate('/scriptlets');
        assert.deepEqual(await evaluate('window.__siteSnapshot'),{early:true,excepted:true,storage:true});
        const {frameTree}=await cdp('Page.getFrameTree');
        const isolated=await cdp('Page.createIsolatedWorld',{frameId:frameTree.frame.id,worldName:'Adblock-scriptlet-test'});
        const result=await cdp('Runtime.evaluate',{contextId:isolated.executionContextId,expression:'({flag:typeof __earlyFlag,report:globalThis.__report})',returnByValue:true});
        assert.equal(result.result.value.flag,'undefined');assert.equal(result.result.value.report.invoked,1);
        assert.equal(await evaluate('frames[0].__siteSnapshot.early'),true);
    });
    await t.test('upstream JSON, fetch, timer and event resources change real browser behavior',async()=>{
        assert.deepEqual(await evaluate(`(async()=>{await new Promise(resolve=>setTimeout(resolve,30));
            return {json:JSON.parse('{"adField":1,"content":2}'),body:await(await fetch('/scriptlet-blocked')).text(),
                timer:!!window.__adTimer,event:!!window.__adClick,errors:window.__report.errors};})()`),
            {json:{content:2},body:'',timer:false,event:false,errors:0});
        assert.equal(scriptletFetchHits,0);
    });
    await t.test('same-document duplicate registrations do not wrap functions twice',async()=>{
        const count=await evaluate('window.__report.invoked');
        await install();await navigate('/scriptlets');
        assert.equal(await evaluate('window.__report.invoked'),count);
    });
    await t.test('early scriptlets retain execution under strict CSP',async()=>{
        await navigate('/scriptlets-csp');assert.equal(await evaluate('window.__siteSnapshot.early'),true);
    });
    await t.test('removing registrations stops future execution while existing effects need navigation',async()=>{
        await remove();assert.equal(await evaluate('window.__earlyFlag'),true);
        await evaluate("localStorage.removeItem('scriptlet-browser')");
        await navigate('/scriptlets');
        assert.deepEqual(await evaluate('window.__siteSnapshot'),{early:false,excepted:true,storage:false});
    });
    await t.test('disabled and site-excepted registrations do not execute',async()=>{
        for (const options of [{enabled:false},{disabledSites:['127.0.0.1']}]) {
            await install(options);await navigate('/scriptlets');
            assert.equal(await evaluate('window.__siteSnapshot.early'),false);await remove();
        }
    });
    await t.test('rule replacement and re-enable use the new program on the next document',async()=>{
        const replacement=compile('127.0.0.1##+js(set, __newFlag, true)');
        const {identifier}=await cdp('Page.addScriptToEvaluateOnNewDocument',{source:wrapped(replacement.MAIN),runImmediately:false});
        await navigate('/scriptlets');assert.equal(await evaluate('window.__newFlag===true && window.__earlyFlag===undefined'),true);
        await cdp('Page.removeScriptToEvaluateOnNewDocument',{identifier});
    });
    await command('Target.closeTarget',{targetId});

    await t.test('cross-process and nested frames register before site code and clean up before detach', async () => {
        const page = await command('Target.createTarget', {url:'about:blank'});
        const rootSession = (await command('Target.attachToTarget', {targetId:page.targetId,flatten:true})).sessionId;
        const registered = new Map(), parents = new Map(), work = new Set(), errors = [], detached = new Set();
        const enable = {autoAttach:true,waitForDebuggerOnStart:true,flatten:true,
            filter:[{type:'iframe',exclude:false},{exclude:true}]};
        const disable = {autoAttach:false,waitForDebuggerOnStart:false,flatten:true};
        let active = true, options = {}, attached = 0;
        const programs = compile('127.0.0.1,localhost##+js(set, __earlyFlag, true)\n'
            + '127.0.0.1,localhost##+js(set-local-storage-item, scriptlet-browser, true)');
        const install = async sid => {
            await command('Page.enable', {}, sid);
            const ids=[]; registered.set(sid,ids);
            for (const [world,program] of Object.entries(programs)) {
                if(detached.has(sid)) {registered.delete(sid);return;}
                const result=await command('Page.addScriptToEvaluateOnNewDocument', {source:wrapped(program,options),runImmediately:false,
                    ...(world==='ISOLATED'?{worldName:'Adblock-frame-test'}:{})},sid);
                ids.push(result.identifier);
            }
        };
        const remove = async sid => {
            for(const identifier of registered.get(sid)||[]) await command('Page.removeScriptToEvaluateOnNewDocument',{identifier},sid);
            registered.delete(sid);
        };
        const listener = event => {
            const m=JSON.parse(event.data);
            if(m.method==='Target.detachedFromTarget') {detached.add(m.params.sessionId);parents.delete(m.params.sessionId);registered.delete(m.params.sessionId);return;}
            if(m.method!=='Target.attachedToTarget'||(m.sessionId!==rootSession&&!parents.has(m.sessionId)))return;
            const sid=m.params.sessionId; parents.set(sid,m.sessionId); attached++;
            const task=(async()=>{
                try { if(active) {await install(sid);if(!detached.has(sid))await command('Target.setAutoAttach',enable,sid);} }
                finally {if(!detached.has(sid))await command('Runtime.runIfWaitingForDebugger',{},sid);}
            })().catch(error=>{if(!detached.has(sid))errors.push(error);}).finally(()=>work.delete(task));work.add(task);
        };
        socket.addEventListener('message',listener);
        try {
            const evalPage=async expression=>{
                const r=await command('Runtime.evaluate',{expression,awaitPromise:true,returnByValue:true},rootSession);
                assert.equal(r.exceptionDetails,undefined,JSON.stringify(r.exceptionDetails));return r.result.value;
            };
            const load=async()=>{
                await command('Page.navigate',{url:base+'/scriptlets-frames'},rootSession);
                return await evalPage(`new Promise((resolve,reject)=>{const until=Date.now()+5000;const check=()=>{
                    if(Object.keys(window.__frameResults||{}).length===3)return resolve(window.__frameResults);
                    if(Date.now()>until)return reject(Error('frame reports timed out'));setTimeout(check,20);};check();})`);
            };
            await install(rootSession);await command('Target.setAutoAttach',enable,rootSession);
            const results=await load();await Promise.all([...work]);
            assert.ok(attached>=1,'site isolation must produce a real iframe target');
            assert.deepEqual(Object.keys(results).sort(),['/scriptlets-cross','/scriptlets-nested','/scriptlets-same']);
            for(const value of Object.values(results))assert.deepEqual(value,{early:true,excepted:true,storage:true});
            assert.deepEqual(errors,[]);
            active=false;
            const retire=async sid=>{
                await command('Runtime.runIfWaitingForDebugger',{},sid);
                for(const [child,parent]of [...parents])if(parent===sid)await retire(child);
                await remove(sid);await command('Target.setAutoAttach',disable,sid);
                await command('Target.detachFromTarget',{sessionId:sid},parents.get(sid));
            };
            for(const [sid,parent]of [...parents])if(parent===rootSession)await retire(sid);
            await command('Target.setAutoAttach',disable,rootSession);await remove(rootSession);
            assert.equal(parents.size,0);assert.equal(registered.size,0);
            options={disabledSites:['127.0.0.1']};active=true;
            await install(rootSession);await command('Target.setAutoAttach',enable,rootSession);
            const disabled=await load();await Promise.all([...work]);
            for(const value of Object.values(disabled))assert.equal(value.early,false,'top-site pause covers child hosts');
            assert.deepEqual(errors,[]);
        } finally {socket.removeEventListener('message',listener);await command('Target.closeTarget',{targetId:page.targetId});}
    });

});
