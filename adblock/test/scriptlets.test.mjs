import test from 'node:test';
import assert from 'node:assert/strict';
import { runInContext } from 'node:vm';
import { compileLists } from '../core/compiler.js';
import { scriptletCount } from '../core/scriptlets.js';
import { compile, page, wrapped, execute } from './scriptlet-fixture.mjs';

test('aliases, packaged dependencies and duplicate rules execute once', () => {
  const context = execute('site.test##+js(set, foo, true)\nsite.test##+js(set-constant, foo, true)');
  assert.equal(context.foo,true);
  assert.equal(context.__report.invoked,1);
  assert.equal(context.__report.errors,0);
});
test('host, subdomain, entity, regex and path targeting follow upstream templates', () => {
  for (const rule of ['site.test##+js(set, foo, true)','site.*##+js(set, foo, true)',
      '/site\\.test/##+js(set, foo, true)','site.test/path##+js(set, foo, true)']) {
    assert.equal(execute(rule,'https://sub.site.test/path').foo,true,rule);
    assert.equal(execute(rule,'https://unrelated.test/path').foo,undefined,rule);
  }
  assert.equal(execute('site.test/path##+js(set, foo, true)','https://site.test/other').foo,undefined);
});
test('specific, global, tokenless and negated-host exclusions prevent invocation', () => {
  for (const rules of [
    'site.test##+js(set, foo, true)\nsite.test#@#+js(set, foo, true)',
    'site.test##+js(set, foo, true)\n#@#+js(set, foo, true)',
    'site.test##+js(set, foo, true)\nsite.test#@#+js()',
    'site.test##+js(set, foo, true)\n#@#+js()',
    'site.test,~sub.site.test##+js(set, foo, true)',
  ]) assert.equal(execute(rules,'https://sub.site.test/path').foo,undefined,rules);
});
test('unpackaged and privileged resources stay diagnosed and uncompiled', () => {
  const bundle=compileLists([{id:'test',text:'site.test##+js(missing)\nsite.test##+js(trusted-set, foo, true)\nsite.test##+js(set, bar, true)'}]);
  assert.equal(scriptletCount(bundle),1);
  assert.deepEqual(bundle.diagnostics.map(d=>d.code),['unsupported-scriptlet','scriptlet-trust-required']);
  const context=execute(bundle.sources[0].text);
  assert.equal(context.foo,undefined); assert.equal(context.bar,true);
});
test('main and isolated programs preserve upstream world selection', () => {
  const programs=compile('site.test##+js(set, foo, true)\nsite.test##+js(set-local-storage-item, flag, true)');
  assert.deepEqual(Object.keys(programs).sort(),['ISOLATED','MAIN']);
  const main=page(), isolated=page();
  runInContext(wrapped(programs.MAIN), main); runInContext(wrapped(programs.ISOLATED),isolated);
  assert.equal(main.foo,true); assert.equal(isolated.foo,undefined);
  assert.equal(main.localStorage.getItem('flag'),null);
  assert.equal(isolated.localStorage.getItem('flag'),'true');
});
test('JSON pruning and fetch prevention run the upstream resource bodies', async () => {
  const context=execute('site.test##+js(json-prune, ads)\nsite.test##+js(no-fetch-if, url:advert)');
  assert.equal(runInContext('JSON.parse(\'{"ads":1,"content":2}\').ads',context),undefined);
  assert.equal(await runInContext('fetch("https://site.test/advert").then(r=>r.text())',context),'');
  assert.equal(await runInContext('fetch("https://site.test/normal").then(r=>r.text())',context),'original');
  assert.equal(context.__report.errors,0);
});
test('argument quoting, unicode and template-like text stay data', () => {
  const key='中文";globalThis.compromised=true;//__PROGRAM__';
  const rules=`site.test##+js(set-local-storage-item, '${key}', true)`;
  const programs=compile(rules);
  assert.ok(!/[^\x00-\x7f]/.test(programs.ISOLATED));
  const context=execute(rules);
  assert.equal(context.compromised,undefined);
  assert.equal(context.localStorage.getItem(key),'true');
});
test('production bootstrap rejects disabled, excepted, unknown-ancestor and opaque documents', () => {
  const program=compile('site.test##+js(set, foo, true)').MAIN;
  for (const options of [{enabled:false},{disabledSites:['SITE.TEST']}]) {
    const context=page(); runInContext(wrapped(program,options),context); assert.equal(context.foo,undefined);
  }
  const spoofed=page('https://site.test/__chrome_userscripts_selftest/token/page');
  runInContext(wrapped(program),spoofed);
  assert.equal(spoofed.foo,true);
  const opaque=page('data:text/html,hello'); runInContext(wrapped(program),opaque); assert.equal(opaque.foo,undefined);
  const child=page(); child.top={}; runInContext(wrapped(program),child); assert.equal(child.foo,undefined);
});
test('iframe scope follows top site pause while matching the child document itself', () => {
  const program=compile('site.test##+js(set, foo, true)').MAIN;
  const make=(ancestors=['https://top.test'],origin='https://site.test')=>{
    const child=page();child.top={};child.location.ancestorOrigins=ancestors;child.origin=origin;return child;
  };
  const child=make();runInContext(wrapped(program),child);assert.equal(child.foo,true);
  for(const [ancestors,origin,options] of [
    [['https://top.test'],'https://site.test',{disabledSites:['TOP.TEST']}],
    [['null'],'https://site.test',{}],
    [['https://top.test'],'null',{}],
    [['https://top.test','null'],'https://site.test',{}],
    [['chrome://settings'],'https://site.test',{}],
  ]){
    const context=make(ancestors,origin);runInContext(wrapped(program,options),context);assert.equal(context.foo,undefined);
  }
  const allowed=make();runInContext(wrapped(program,{disabledSites:['site.test']}),allowed);
  assert.equal(allowed.foo,true,'only the top site pause applies');
});
test('diagnostic localhost frames require the exact test port and path and allowed top origin', () => {
  const root='http://127.0.0.1:1234/__chrome_userscripts_selftest/token/';
  const program=compile('localhost##+js(set, foo, true)').MAIN;
  for(const [url,ancestor,ok]of [
    [root.replace('127.0.0.1','localhost')+'frame','http://127.0.0.1:1234',true],
    [root.replace('127.0.0.1','localhost')+'frame','http://127.0.0.1:9999',false],
    [root.replace('127.0.0.1','localhost').replace('token/','other/')+'frame','http://127.0.0.1:1234',false],
  ]){
    const child=page(url);child.top={};child.location.ancestorOrigins=[ancestor];
    runInContext(wrapped(program,{root}),child);assert.equal(child.foo,ok?true:undefined);
  }
});
test('diagnostic bootstrap is confined to the exact origin, port and per-run path', () => {
  const root='http://127.0.0.1:1234/__chrome_userscripts_selftest/token/';
  const program=compile('127.0.0.1##+js(set, foo, true)').MAIN;
  for (const url of [root+'page',root.replace(':1234',':5678')+'page',root.replace('token/','another/')+'page',root.replace('token/','token-evil/')+'page']) {
    const context=page(url); runInContext(wrapped(program,{root}),context);
    assert.equal(context.foo,url===root+'page'?true:undefined,url);
  }
});
test('same-document duplicate invocation is skipped and fresh documents still execute', () => {
  const source=wrapped(compile('site.test##+js(set, foo, true)').MAIN), first=page(), second=page();
  runInContext(source,first); runInContext(source,first); runInContext(source,second);
  assert.equal(first.__report.invoked,1); assert.equal(second.__report.invoked,1);
});

test('regex/path scriptlet domains cannot inject out of JSON strings via placeholder names', () => {
  const program=compile('example.test/self.$scriptletArgs$##+js(set-constant, __injectedFlag, true)').MAIN;
  assert.ok(program);
  assert.ok(!program.includes('hn":"/*'));
  const hostile=page('https://example.test/other');
  runInContext(wrapped(program),hostile);
  assert.equal(hostile.__injectedFlag,undefined);
  const matched=page('https://example.test/self.$scriptletArgs$');
  runInContext(wrapped(program),matched);
  assert.equal(matched.__injectedFlag,true);
});

test('uBO trust policy rejects http:// and untrusted lists while allowing https:// trusted and user-rules', async () => {
  const { isTrustedSource } = await import('../core/compiler.js');
  assert.equal(isTrustedSource({ id: 'user-rules', text: '' }), true);
  assert.equal(isTrustedSource({ id: 'http://sub.test/a.txt', trusted: true, text: '' }), false);
  assert.equal(isTrustedSource({ id: 'https://sub.test/a.txt', trusted: false, text: '' }), false);
  assert.equal(isTrustedSource({ id: 'https://sub.test/a.txt', trusted: true, finalURL: 'http://sub.test/b.txt', text: '' }), false);
  assert.equal(isTrustedSource({ id: 'https://sub.test/a.txt', trusted: true, finalURL: 'https://sub.test/b.txt', text: '' }), true);

  const untrusted = compileLists([{ id: 'http://sub.test/list.txt', trusted: true, text: 'site.test##+js(trusted-set, evil, true)' }]);
  assert.equal(scriptletCount(untrusted), 0);
  assert.equal(untrusted.diagnostics[0].code, 'scriptlet-trust-required');

  const trustedHttps = compileLists([{ id: 'https://sub.test/list.txt', trusted: true, text: 'site.test##+js(trusted-set, trustedOk, true)' }]);
  assert.equal(scriptletCount(trustedHttps), 1);
  const httpsCtx = page('https://site.test/page');
  const httpsProg = (await import('../core/scriptlets.js')).compileScriptlets(trustedHttps).MAIN;
  runInContext(wrapped(httpsProg), httpsCtx);
  assert.equal(httpsCtx.trustedOk, true);

  const userRules = compileLists([{ id: 'user-rules', text: 'site.test##+js(trusted-set, userOk, true)' }]);
  assert.equal(scriptletCount(userRules), 1);
});

test('about:blank and about:srcdoc same-origin subframes run scriptlets and websocket guard while sandboxed frames skip', () => {
  const programs = compile('site.test##+js(set, blankProtected, true)\n||evil.ws.test^$websocket,from=site.test');
  for (const href of ['about:blank', 'about:srcdoc']) {
    const child = page(href);
    child.top = {};
    child.origin = 'https://site.test';
    child.location.ancestorOrigins = ['https://site.test'];
    class FakeWS { constructor(u) { this.url = u; } }
    child.WebSocket = FakeWS;
    child.DOMException = DOMException;
    runInContext(wrapped(programs.MAIN), child);
    assert.equal(child.blankProtected, true, href + ' did not run scriptlet');
    assert.throws(() => runInContext('new WebSocket("wss://evil.ws.test/sock")', child), /SecurityError/);
  }
  const sandboxed = page('about:blank');
  sandboxed.top = {};
  sandboxed.origin = 'null';
  sandboxed.location.ancestorOrigins = ['https://site.test'];
  runInContext(wrapped(programs.MAIN), sandboxed);
  assert.equal(sandboxed.blankProtected, undefined);
});
