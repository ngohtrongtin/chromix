import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { readFile, writeFile, mkdtemp, rm, access } from 'node:fs/promises';
import { spawn, execFileSync } from 'node:child_process';
import { once } from 'node:events';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { UboEngine, compileLists } from '../core/index.js';
import resources from '../core/generated/redirect-resources.js';

const repo = fileURLToPath(new URL('../../', import.meta.url));
const chrome = process.env.ADBLOCK_TEST_CHROME || '/opt/google/chrome/chrome';
const jdk = name => process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', name) : name;
let available = true;
try { await access(chrome); } catch { available = false; }

test('real Chrome consumes native replacement responses and runs the shared Android checks',
  { skip: !available, timeout: 60000 }, async t => {
    const dir = await mkdtemp(join(tmpdir(), 'chrome-redirect-test-'));
    t.after(() => rm(dir, { recursive: true, force: true, maxRetries: 3 }));
    const helper = join(dir, 'ResourceHarness.java');
    await writeFile(helper, [
      'package io.github.chromix.adblock;',
      'import java.util.*;',
      'import java.nio.charset.StandardCharsets;',
      'public class ResourceHarness { public static void main(String[] args) {',
      'if(args[0].equals("rules")) { AdBlockTestFixture f=new AdBlockTestFixture(""); f.root=args[1];',
      'f.mode=AdBlockTestFixture.Mode.UPDATED; System.out.print(f.response("rules/child.txt","",Map.of()).body()); return; }',
      'var r=AdBlockResourceResponse.create(args[0],Base64.getDecoder().decode(args[1]),args[2],args[3],args[4],args[5]);',
      'System.out.println(r.status()); System.out.println(r.body());',
      'r.headers().forEach((k,v)->System.out.println(k+"\\t"+Base64.getEncoder().encodeToString(v.getBytes(StandardCharsets.UTF_8))));',
      '} }',
    ].join('\n'));
    execFileSync(jdk('javac'), ['-encoding', 'UTF-8', '-d', dir, helper,
      join(repo, 'app/src/main/java/io/github/chromix/adblock/AdBlockResourceResponse.java'),
      join(repo, 'app/src/main/java/io/github/chromix/adblock/AdBlockTestFixture.java')]);
    const java = args => execFileSync(jdk('java'), ['-cp', dir, 'io.github.chromix.adblock.ResourceHarness', ...args], { encoding: 'utf8' });
    const hits = new Map();
    const serve = (req, res) => {
      const path = new URL(req.url, 'http://fixture').pathname;
      hits.set(path, (hits.get(path) || 0) + 1);
      if (path === '/page' || path === '/csp') {
        res.setHeader('Content-Type', 'text/html');
        if (path === '/csp') res.setHeader('Content-Security-Policy', "script-src 'none'");
        res.end('<!doctype html><html><body></body></html>');
      } else { res.setHeader('Content-Type', 'text/plain'); res.end('original-ad-content'); }
    };
    const servers = [createServer(serve), createServer(serve)];
    for (const server of servers) {
      server.listen(0, '127.0.0.1'); await once(server, 'listening');
      t.after(() => { server.closeAllConnections(); server.close(); });
    }
    const root = 'http://127.0.0.1:' + servers[0].address().port + '/';
    const cross = 'http://127.0.0.1:' + servers[1].address().port + '/';
    const engine = UboEngine.create({ publicSuffixText: await readFile(new URL('../vendor/public_suffix_list.dat', import.meta.url), 'utf8') });
    t.after(() => engine.close());
    engine.replace(compileLists([{id:'native-fixture',text:java(['rules',root])+'\n'+java(['rules',cross])}]));
    engine.configure({ enabled:true });
    const child = spawn(chrome, ['--headless=new','--no-sandbox','--disable-gpu','--no-first-run',
      '--disable-background-networking','--disable-component-update','--no-proxy-server','--remote-debugging-port=0',
      '--no-default-browser-check','--password-store=basic','--disable-features=OptimizationHints,MediaRouter,Translate',
      '--user-data-dir='+join(dir,'profile'),'about:blank'], {stdio:['ignore','ignore','pipe']});
    t.after(async () => { if(child.exitCode===null){const done=once(child,'exit');child.kill('SIGKILL');await done;} });
    const endpoint = await new Promise((resolve, reject) => {
      const timer=setTimeout(()=>reject(Error('Chrome startup timeout')),25000);let output='';
      child.once('error',e=>{clearTimeout(timer);reject(e);});
      child.stderr.on('data',chunk=>{output+=chunk;const match=/DevTools listening on (ws:\/\/[^\s]+)/.exec(output);
        if(match){clearTimeout(timer);resolve(match[1]);}});
    });
    const socket = new WebSocket(endpoint);
    await new Promise((resolve,reject)=>{socket.addEventListener('open',resolve,{once:true});socket.addEventListener('error',reject,{once:true});});
    t.after(()=>socket.close());
    let sequence=0, session;
    const pending=new Map(), actions=[], errors=[];
    const command=(method,params={},sessionId=session)=>new Promise((resolve,reject)=>{
      const id=++sequence,timer=setTimeout(()=>{pending.delete(id);reject(Error('CDP timeout: '+method));},15000);
      pending.set(id,{resolve,reject,timer});socket.send(JSON.stringify({id,method,params,sessionId}));
    });
    t.after(()=>{for(const p of pending.values())clearTimeout(p.timer);});
    const paused = async message => {
      const p=message.params, request=p.request;
      const type={Script:'script',Document:'sub_frame',Media:'media',XHR:'xmlhttprequest',Fetch:'xmlhttprequest'}[p.resourceType]||'other';
      const decision=engine.matchRequest({url:request.url,originURL:root+'page',topURL:root+'page',method:request.method,type});
      if(decision.action!=='redirect') {
        await command('Fetch.continueRequest',{requestId:p.requestId}); return;
      }
      const resource=resources.find(r=>r.name===decision.redirectResource);
      const headers=Object.fromEntries(Object.entries(request.headers).map(([k,v])=>[k.toLowerCase(),v]));
      const response=java([resource.mime,resource.body,request.method,headers.origin||'',headers.range||'',headers['if-range']||'']).trimEnd().split('\n');
      const responseHeaders=response.slice(2).map(line=>{const [name,value]=line.split('\t');return {name,value:Buffer.from(value,'base64').toString()};});
      await command('Fetch.fulfillRequest',{requestId:p.requestId,responseCode:Number(response[0]),responseHeaders,body:response[1]});
      actions.push({url:request.url,resource:resource.name,status:Number(response[0])});
    };
    socket.addEventListener('message', event=>{
      const message=JSON.parse(event.data), callback=pending.get(message.id);
      if(callback){pending.delete(message.id);clearTimeout(callback.timer);
        message.error?callback.reject(Error(message.error.message)):callback.resolve(message.result);}
      else if(message.method==='Fetch.requestPaused' && message.sessionId===session) paused(message).catch(e=>errors.push(String(e)));
    });
    t.diagnostic((await command('Browser.getVersion')).product);
    const {targetId}=await command('Target.createTarget',{url:'about:blank'});
    session=(await command('Target.attachToTarget',{targetId,flatten:true})).sessionId;
    await command('Page.enable');await command('Fetch.enable',{patterns:[{urlPattern:'*',requestStage:'Request'}]});
    const evaluate=async expression=>{
      const response=await command('Runtime.evaluate',{expression,awaitPromise:true,returnByValue:true});
      assert.equal(response.exceptionDetails,undefined,JSON.stringify(response.exceptionDetails));
      return response.result.value;
    };
    const navigate=async path=>{
      const loaded=new Promise((resolve,reject)=>{
        const timer=setTimeout(()=>reject(Error('Navigation timeout')),10000);
        const listener=event=>{const m=JSON.parse(event.data);if(m.method==='Page.loadEventFired'&&m.sessionId===session){
          clearTimeout(timer);socket.removeEventListener('message',listener);resolve();}};
        socket.addEventListener('message',listener);
      });
      await command('Page.navigate',{url:root+path});await loaded;
    };
    await navigate('page');
    const source=await readFile(join(repo,'app/src/main/resources/io/github/chromix/adblock/redirect-selftest.js'),'utf8');
    const report=await evaluate('(async()=>{'+source+'\nconst results=[];await chromeAdblockRedirectTests('+JSON.stringify(root)+
      ',async(id,fn)=>{try{await fn();results.push({id,ok:true})}catch(e){results.push({id,ok:false,error:String(e)})}});return results;})()');
    for(const result of report) await t.test(result.id,()=>assert.equal(result.ok,true,result.error));
    await t.test('original advertising resources never reach the HTTP server',()=>{
      assert.deepEqual([...hits.keys()].filter(path=>!['/page','/favicon.ico'].includes(path)),[]);
      assert.ok(actions.some(a=>a.status===206));assert.ok(actions.some(a=>a.status===416));
      assert.deepEqual(errors,[]);
    });
    await t.test('credentialed cross-origin fetch exposes native range metadata',async()=>{
      assert.deepEqual(await evaluate('(async()=>{const r=await fetch('+JSON.stringify(cross+'blank.mp4')+
        ',{credentials:"include",headers:{Range:"bytes=0-7"}});return [r.status,r.headers.get("Content-Range"),(await r.arrayBuffer()).byteLength]})()'),
        [206,'bytes 0-7/3753',8]);
    });
    await t.test('page CSP still blocks loading an otherwise eligible replacement',async()=>{
      await navigate('csp');
      assert.equal(await evaluate('new Promise(resolve=>{const s=document.createElement("script");s.onload=()=>resolve(false);s.onerror=()=>resolve(true);s.src="sdk-gpt.js";document.body.append(s)})'),true);
      assert.equal(await evaluate('typeof googletag'),'undefined');
    });
    await t.test('SRI still rejects incompatible replacement bytes',async()=>{
      await navigate('page');
      assert.equal(await evaluate('new Promise(resolve=>{const s=document.createElement("script");s.integrity="sha256-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";s.onload=()=>resolve(false);s.onerror=()=>resolve(true);s.src="sdk-gpt.js";document.body.append(s)})'),true);
      assert.equal(await evaluate('typeof googletag'),'undefined');
    });
    await command('Fetch.disable');await command('Target.closeTarget',{targetId});
  });
