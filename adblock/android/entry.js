// SPDX-License-Identifier: GPL-3.0-or-later
import { maintenance } from './platform.js';
import { compileScriptlets, scriptletCount, createScriptletIndex } from '../core/scriptlets.js';
import { includeURLs, validateIncludeRedirect } from '../core/includes.js';
import { UboEngine } from '../core/engine.js';
import { createStreamCompiler } from '../core/compiler.js';
import { appendElementRule } from '../core/picker-rules.js';
let engine;
let scriptlets = {};
let scriptletIndex = null;
let scriptletsPerHost = false;
let titles = new Map();
let streamCompiler = null;
let pendingExport = '';
globalThis.ChromeAdblock = Object.freeze({
    includes(text, url) {
        try { return JSON.stringify({ urls: includeURLs(text, url) }); }
        catch (error) { return JSON.stringify({ error: error.message }); }
    },
    includeRedirect(url, finalURL) {
        try { validateIncludeRedirect(url, finalURL); return '{}'; }
        catch (error) { return JSON.stringify({ error: error.message }); }
    },
    beginPrepare(psl, config) {
        engine = UboEngine.create({ publicSuffixText: psl });
        engine.configure(config);
        engine.beginLoad();
        titles = new Map(config.subscriptions.map(s => [s.url, s.title]));
        scriptlets = {};
        scriptletIndex = null;
        scriptletsPerHost = false;
        pendingExport = '';
        streamCompiler = createStreamCompiler();
        return '{}';
    },
    addList(list, exportChunk = false) {
        if (!streamCompiler || !engine) throw new Error('Engine preparation not started');
        pendingExport = '';
        const chunk = streamCompiler.compile(list);
        const errors = streamCompiler.state.userErrors;
        if (errors.length) {
            streamCompiler = null;
            return JSON.stringify({ error: `自定义规则第 ${errors[0].line} 行：${errors[0].message}` });
        }
        engine.loadCompiled(chunk.compiledText);
        if (exportChunk) {
            pendingExport = JSON.stringify(chunk);
            return JSON.stringify({ exportLength: pendingExport.length });
        }
        return '{}';
    },
    readExportSlice(offset, length) {
        if (!pendingExport || offset < 0 || length <= 0 || offset >= pendingExport.length) {
            pendingExport = '';
            return '';
        }
        const end = offset + length;
        const slice = pendingExport.slice(offset, end);
        if (end >= pendingExport.length) pendingExport = '';
        return slice;
    },
    clearExport() {
        pendingExport = '';
        return '';
    },
    addCompiledChunk(chunk) {
        if (!streamCompiler || !engine) throw new Error('Engine preparation not started');
        pendingExport = '';
        const compiledText = streamCompiler.loadCompiledChunk(chunk);
        engine.loadCompiled(compiledText);
        return '{}';
    },
    configure(config) {
        if (!engine) throw new Error('Engine not initialized');
        engine.configure(config);
        if (Array.isArray(config?.subscriptions)) {
            titles = new Map(config.subscriptions.map(s => [s.url, s.title]));
        }
        return JSON.stringify(engine.status);
    },
    finishPrepare() {
        if (!streamCompiler || !engine) throw new Error('Engine preparation not started');
        pendingExport = '';
        const { state } = streamCompiler;
        streamCompiler = null;
        const scriptletRules = scriptletCount({ extended: state.extended });
        if (scriptletRules > 100) {
            scriptletsPerHost = true;
            scriptletIndex = createScriptletIndex(state.extended, state.websocketRules);
            scriptlets = {};
        } else {
            scriptletsPerHost = false;
            scriptletIndex = null;
            scriptlets = compileScriptlets({ extended: state.extended, websocketRules: state.websocketRules });
        }
        const status = engine.finishLoad({
            hasResponseModifiers: state.hasResponseModifiers,
            websocketRules: state.websocketRules,
            responseHeaderRules: state.responseHeaderRules,
            diagnostics: state.diagnostics,
            sourceMap: state.sourceMap,
        });
        const { diagnostics, ...summary } = status;
        return JSON.stringify({
            ...summary,
            scriptletRules,
            scriptletsPerHost,
            sourceCounts: state.sourceCounts,
            diagnostics,
            diagnosticCount: state.diagnosticCount,
        });
    },
    prepare(psl, config, lists) {
        this.beginPrepare(psl, config);
        for (const list of lists) {
            const added = JSON.parse(this.addList(list));
            if (added.error) return JSON.stringify(added);
        }
        return this.finishPrepare();
    },
    scriptlets() { return JSON.stringify(scriptlets); },
    scriptletsForHost(host) {
        return JSON.stringify(scriptletsPerHost && scriptletIndex ? scriptletIndex.compileForHost(host) : scriptlets);
    },
    match(details, explain) {
        const result = engine.matchRequest(details, { explain, explainBlocks: true });
        const origins = rows => rows.slice(0, 20).map(o => ({ ...o,
            source: o.source.slice(0, 4096), ...(o.resource ? { resource: o.resource.slice(0, 4096) } : {}), title: o.source === 'user-rules' ? '自定义规则' : titles.get(o.source) || '',
            raw: o.raw.slice(0, 4096), truncated: o.raw.length > 4096 }));
        return JSON.stringify({ ...result, ...(result.rule ? { rule: result.rule.slice(0, 4096) } : {}),
            ...(result.origins ? { origins: origins(result.origins), originsTruncated: result.origins.length > 20 } : {}),
            ...(result.modifiers ? { modifiers: result.modifiers.map(item => ({ ...item,
                rule: item.rule.slice(0, 1024), origins: origins(item.origins) })) } : {}) });
    },
    matchPopup(details, explain) {
        const result = engine.matchPopup(details, { explain });
        const origins = rows => rows.slice(0, 20).map(o => ({ ...o,
            source: o.source.slice(0, 4096), ...(o.resource ? { resource: o.resource.slice(0, 4096) } : {}), title: o.source === 'user-rules' ? '自定义规则' : titles.get(o.source) || '',
            raw: o.raw.slice(0, 4096), truncated: o.raw.length > 4096 }));
        return JSON.stringify({ ...result, ...(result.rule ? { rule: result.rule.slice(0, 4096) } : {}),
            ...(result.origins ? { origins: origins(result.origins), originsTruncated: result.origins.length > 20 } : {}) });
    },
    cosmetic(details) {
        try { return JSON.stringify(engine.cosmeticPlan(details)); }
        catch (error) { return JSON.stringify({ error: String(error.message) }); }
    },
    appendRule(rules, details) {
        try { return JSON.stringify(appendElementRule(rules, details)); }
        catch (error) { return JSON.stringify({ error: String(error.message) }); }
    },
    maintenance() { maintenance(); return ''; },
});
