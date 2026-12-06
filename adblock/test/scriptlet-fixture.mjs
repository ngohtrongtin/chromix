import { readFileSync } from 'node:fs';
import { createContext, runInContext } from 'node:vm';
import { compileLists } from '../core/compiler.js';
import { compileScriptlets } from '../core/scriptlets.js';
export const bootstrap = readFileSync(new URL('../../app/src/main/resources/io/github/chromix/adblock/scriptlet-bootstrap.js', import.meta.url), 'utf8');
export function wrapped(program, options = {}) {
  return bootstrap.replace('__CONFIG__', JSON.stringify({ key: '__report', enabled: true, disabledSites: [], root: '', ...options }))
    .replace('__PROGRAM__', () => program);
}
export function compile(rules) { return compileScriptlets(compileLists([{id:'test',text:rules}])); }
export function page(url = 'https://site.test/path') {
  const storage = new Map();
  class XMLHttpRequest { open() {} send() {} }
  const location = new URL(url);
  const document = { location, readyState: 'complete', currentScript: null };
  const context = createContext({ URL, Request, Response, Headers, XMLHttpRequest, EventTarget, structuredClone,
    console, fetch: async () => new Response('original'), location, origin: location.origin, document,
    localStorage: { setItem: (k,v) => storage.set(k,v), getItem: k => storage.get(k) ?? null, removeItem: k => storage.delete(k) },
  });
  runInContext('self=globalThis; window=globalThis; top=globalThis;',context);
  return context;
}
export function execute(rules, url, options = {}) {
  const context = page(url), programs = compile(rules);
  for (const program of Object.values(programs)) runInContext(wrapped(program, options),context);
  return context;
}
