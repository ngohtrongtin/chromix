import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const resDir = path.join(repoRoot, 'app/src/main/resources/io/github/chromix');
const pagePrimTemplate = fs.readFileSync(path.join(resDir, 'page-prim.js'), 'utf8');
const pageFlushTemplate = fs.readFileSync(path.join(resDir, 'page-flush.js'), 'utf8');
const earlyBootstrap = fs.readFileSync(path.join(resDir, 'early-bootstrap.js'), 'utf8');
const urlPattern = fs.readFileSync(path.join(resDir, 'url-pattern.js'), 'utf8');

function renderPagePrim({ inheritSecret = 'secret', primKey, wakeBinding, stageSecret }) {
    return pagePrimTemplate
        .replace(/__INHERIT_SECRET__/g, inheritSecret)
        .replace(/__PAGE_PRIM_KEY__/g, JSON.stringify(primKey))
        .replace(/__WAKE_BINDING__/g, JSON.stringify(wakeBinding))
        .replace(/__PAGE_STAGE_SECRET__/g, JSON.stringify(stageSecret));
}

function renderPageFlush({ inheritSecret = 'secret', primKey, stageSecret }) {
    return pageFlushTemplate
        .replace(/__INHERIT_SECRET__/g, inheritSecret)
        .replace(/__PAGE_PRIM_KEY__/g, JSON.stringify(primKey))
        .replace(/__PAGE_STAGE_SECRET__/g, JSON.stringify(stageSecret));
}

function makeSandbox({ href = 'http://127.0.0.1:8080/suite', opener = null, isSubframe = false, wakeBinding }) {
    let announced = null;
    let woken = null;
    function Location() {}
    Object.defineProperty(Location.prototype, 'href', { get() { return href; } });
    Object.defineProperty(Location.prototype, 'protocol', { get() { return new URL(href).protocol; } });
    function Performance() {}
    Object.defineProperty(Performance.prototype, 'timeOrigin', { get() { return 12345.5; } });
    function Window() {}
    Object.defineProperty(Window.prototype, 'opener', { get() { return opener; } });

    const ctx = {
        URL, Location, Performance, Window,
        location: Object.create(Location.prototype),
        performance: Object.create(Performance.prototype),
        console: { debug(...args) { announced = args; } },
        started: false,
        startCount: 0,
        [wakeBinding](msg) { woken = msg; },
    };
    ctx.globalThis = ctx;
    ctx.window = ctx;
    ctx.top = isSubframe ? {} : ctx;
    vm.createContext(ctx);
    return { ctx, getAnnounced: () => announced, getWoken: () => woken };
}

test('pagePrimSource + early-bootstrap + pageFlushSource execute cleanly in strict V8 page world', () => {
    const primKey = '__cp_prim_test';
    const wakeBinding = '__userscript_wake_test';
    const stageSecret = 'sec_test';
    const announce = 'ann_test';
    const { ctx, getAnnounced, getWoken } = makeSandbox({ wakeBinding });

    const primCode = renderPagePrim({ primKey, wakeBinding, stageSecret });
    const flushCode = renderPageFlush({ primKey, stageSecret });

    vm.runInContext(primCode, ctx);
    assert.equal(typeof ctx[wakeBinding], 'undefined', 'pagePrim must delete wake binding from page global');

    const config = {
        info: { match: ['http://127.0.0.1:8080/*'], include: [], excludeMatch: [], exclude: [], noframes: false },
        excludeMatch: [], disabledSites: [], regexPrograms: {},
    };
    const bootCode = earlyBootstrap
        .replace(/__PAGE_WORLD__/g, 'true')
        .replace(/__PAGE_PRIM_KEY__/g, JSON.stringify(primKey))
        .replace(/__PAGE_STAGE_SECRET__/g, JSON.stringify(stageSecret))
        .replace(/__ANNOUNCE__/g, JSON.stringify(announce))
        .replace(/__WAKE_BINDING__/g, JSON.stringify(wakeBinding))
        .replace(/__URL_PATTERN__/g, urlPattern)
        .replace(/__RUNTIME__/g, '({ start() { globalThis.started = true; globalThis.startCount++; notifyNative(); } })')
        .replace(/__SCRIPT_CONFIG__/g, JSON.stringify(JSON.stringify(config)));

    vm.runInContext(bootCode, ctx);
    const announced = getAnnounced();
    assert.ok(announced, 'page-world bootstrap must announce runtime');
    assert.equal(announced[0], announce);
    assert.equal(announced[1], 'http://127.0.0.1:8080/suite');
    assert.ok(announced[2], 'page-world runtime object must be non-null');
    assert.equal(announced[3], 12345.5);
    assert.equal(ctx.started, false, 'page-world start must wait for pageFlush');

    vm.runInContext(flushCode, ctx);
    assert.equal(ctx.started, true);
    assert.equal(ctx.startCount, 1);
    assert.equal(getWoken(), announce);
});

test('early-bootstrap handles opener rejection, disabledSites, and content world', () => {
    const primKey = '__cp_prim_test';
    const wakeBinding = '__userscript_wake_test';
    const stageSecret = 'sec_test';
    const announce = 'ann_opener';
    const primCode = renderPagePrim({ primKey, wakeBinding, stageSecret });

    // 1. Page world with window.opener announces null to trigger auto fallback.
    const openerBox = makeSandbox({ opener: {}, wakeBinding });
    vm.runInContext(primCode, openerBox.ctx);
    const baseConfig = {
        info: { match: ['http://127.0.0.1:8080/*'], include: [], excludeMatch: [], exclude: [], noframes: false },
        excludeMatch: [], disabledSites: [], regexPrograms: {},
    };
    const renderBoot = (pageWorld, cfg) => earlyBootstrap
        .replace(/__PAGE_WORLD__/g, String(pageWorld))
        .replace(/__PAGE_PRIM_KEY__/g, JSON.stringify(primKey))
        .replace(/__PAGE_STAGE_SECRET__/g, JSON.stringify(stageSecret))
        .replace(/__ANNOUNCE__/g, JSON.stringify(announce))
        .replace(/__WAKE_BINDING__/g, JSON.stringify(wakeBinding))
        .replace(/__URL_PATTERN__/g, urlPattern)
        .replace(/__RUNTIME__/g, '({ start() { globalThis.started = true; } })')
        .replace(/__SCRIPT_CONFIG__/g, JSON.stringify(JSON.stringify(cfg)));

    vm.runInContext(renderBoot(true, baseConfig), openerBox.ctx);
    assert.equal(openerBox.getAnnounced()[2], null);

    // 2. disabledSites prevents execution completely.
    const disabledBox = makeSandbox({ wakeBinding });
    vm.runInContext(primCode, disabledBox.ctx);
    vm.runInContext(renderBoot(true, { ...baseConfig, disabledSites: ['127.0.0.1'] }), disabledBox.ctx);
    assert.equal(disabledBox.getAnnounced(), null);

    // 3. Content world executes immediately without pagePrim.
    const contentBox = makeSandbox({ wakeBinding });
    vm.runInContext(renderBoot(false, baseConfig), contentBox.ctx);
    assert.equal(contentBox.ctx.started, true);
    assert.ok(contentBox.getAnnounced()[2]);
});

test('self-test fixture scripts parse cleanly in V8', () => {
    const abSelfTest = fs.readFileSync(path.join(resDir, 'adblock/selftest.js'), 'utf8');
    new vm.Script(abSelfTest, { filename: 'adblock/selftest.js' });

    const usSelfTest = fs.readFileSync(path.join(resDir, 'selftest.user.js'), 'utf8')
        .replace(/__INCLUDE__/g, '/.*/')
        .replace(/__ROOT__/g, '"http://127.0.0.1:8080/"')
        .replace(/__SAVE_PICKER__/g, 'false')
        .replace(/__HEAVY__/g, 'false')
        .replace(/__GROUPS__/g, '["all"]')
        .replace(/__SYSTEM__/g, 'false')
        .replace(/__DOWNLOAD_CHECK__/g, '(() => {})')
        .replace(/__BROWSER_CHECK__/g, '(() => {})')
        .replace(/__LIFECYCLE_CHECK__/g, '(() => {})')
        .replace(/__FRAME_STAGE__/g, '(() => {})');
    // selftest.user.js uses top-level `return (async () => ...)()` inside userscript wrapper.
    new vm.Script(`(function(){${usSelfTest}})`, { filename: 'selftest.user.js' });
});
