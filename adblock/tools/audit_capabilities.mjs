// SPDX-License-Identifier: GPL-3.0-or-later
// Static capability audit only: never executes rules, scriptlets or page code.
// node adblock/tools/audit_capabilities.mjs sources.json output.json
import { readFileSync, writeFileSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import * as sfp from '../vendor/ublock/src/js/static-filtering-parser.js';
import snfe from '../vendor/ublock/src/js/static-net-filtering.js';
import { compileLists } from '../core/compiler.js';

const environment = ['ublock', 'chromium', 'mobile'];
const increment = (map, key) => { map[key] = (map[key] || 0) + 1; };
const sorted = map => Object.fromEntries(Object.entries(map).sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0])));
const digest = bytes => createHash('sha256').update(bytes).digest('hex');
const optionTypes = Object.entries(sfp).filter(([name]) => name.startsWith('NODE_TYPE_NET_OPTION_NAME_'));

function audit(source) {
    const bytes = readFileSync(source.localPath);
    if (digest(bytes) !== source.sha256) throw new Error(`Snapshot digest mismatch: ${source.id}`);
    const text = bytes.toString('utf8').replace(/^\uFEFF/, '');
    const categories = {}, options = {}, scriptlets = {}, operators = {}, actions = {}, redirects = {};
    const examples = {}, rawSyntax = {}, includes = [];
    const sample = (key, line, raw) => {
        const rows = examples[key] ||= [];
        if (rows.length < 3) rows.push({ line, raw: raw.slice(0, 1200), truncated: raw.length > 1200 });
    };
    function procedural(spec) {
        for (const [operator, arg] of spec.tasks || []) {
            increment(operators, operator);
            if (['has', 'if', 'not', 'if-not'].includes(operator)) procedural(arg);
        }
        if (spec.action) increment(actions, spec.action[0]);
    }
    const parser = new sfp.AstFilterParser({ maxTokenLength: snfe.MAX_TOKEN_LENGTH, nativeCssHas: true });
    const ranges = sfp.utils.preparser.splitter(text, environment);
    const lines = text.split('\n');
    let offset = 0, range = 0, activeRules = 0;
    for (let index = 0; index < lines.length; index++) {
        const start = offset, line = index + 1;
        let raw = lines[index].replace(/\r$/, '');
        offset += lines[index].length + 1;
        while (range + 1 < ranges.length && start >= ranges[range + 1]) range += 2;
        if (range >= ranges.length || start < ranges[range]) continue;
        while (raw.endsWith(' \\') && lines[index + 1]?.startsWith('    ')) {
            index++;
            raw = raw.slice(0, -2).trim() + lines[index].trim();
            offset += lines[index].length + 1;
        }
        if (/^\s*!#include\b/.test(raw)) { includes.push({ line, raw }); continue; }
        if (!raw.trim() || /^\s*(?:!|\[)/.test(raw)) continue;
        activeRules++;
        for (const [name, re] of Object.entries({
            adguardScriptlet: /#(?:@)?%#\/\/scriptlet\(/,
            adguardRawJavaScript: /#(?:@)?%#(?!\/\/scriptlet\()/,
            adguardHTML: /\$\$/, appModifier: /[$,]~?app=/,
            adguardResponseBody: /[$,](?:replace|jsonprune|xmlprune|hls)=/,
        })) if (re.test(raw)) increment(rawSyntax, name);
        parser.parse(raw);
        let category;
        if (parser.hasError() || parser.isUnsupported()) category = 'invalid-for-current-parser';
        else if (parser.isScriptletFilter()) {
            category = 'scriptlet';
            increment(scriptlets, parser.getScriptletArgs()[0] || '(empty-exception)');
        } else if (parser.isHtmlFilter()) category = 'html-response';
        else if (parser.isResponseheaderFilter()) category = 'response-header';
        else if (parser.isCosmeticFilter()) {
            const compiled = parser.result.compiled;
            category = typeof compiled === 'string' && compiled.startsWith('{') ? 'procedural-or-action' : 'declarative-cosmetic';
            if (category === 'procedural-or-action') procedural(JSON.parse(compiled));
        } else if (parser.isNetworkFilter()) {
            category = 'network';
            const nodes = parser.nodeTypeRegister.slice(0, parser.nodeTypeRegisterPtr);
            for (const [name, type] of optionTypes) if (nodes.includes(type)) {
                increment(options, name.slice('NODE_TYPE_NET_OPTION_NAME_'.length).toLowerCase());
                if (name.endsWith('_REDIRECT') || name.endsWith('_REDIRECTRULE')) {
                    increment(redirects, sfp.parseRedirectValue(parser.getNetOptionValue(type)).token || '(empty-exception)');
                }
            }
        } else category = 'other';
        increment(categories, category); sample(category, line, raw);
    }
    let bundle, failure;
    try { bundle = compileLists([{ id: source.id, text }]); }
    catch (error) { failure = error; }
    const diagnostics = bundle?.diagnostics || failure?.diagnostics || [];
    const diagnosticCodes = {}, diagnosticDetails = {};
    for (const d of diagnostics) {
        increment(diagnosticCodes, d.code);
        const detail = ['compile-error', 'cosmetic-compile-error'].includes(d.code)
            ? 'compiler rejected rule (see examples)' : d.message;
        increment(diagnosticDetails, `${d.code}: ${detail}`);
        sample(`diagnostic:${d.code}`, d.line, d.raw);
    }
    const { localPath, ...metadata } = source;
    if (metadata.includes) metadata.includes = metadata.includes.map(({ localPath, ...item }) => item);
    return { ...metadata, physicalLines: lines.length, activeRules, categories: sorted(categories),
        networkOptions: sorted(options), scriptlets: sorted(scriptlets), proceduralOperators: sorted(operators),
        proceduralActions: sorted(actions), redirectTokens: sorted(redirects), rawSyntax, activeIncludes: includes,
        compiler: { completed: !failure, error: failure?.message || null,
            networkRules: bundle?.sources[0].networkRules ?? null,
            diagnosedLines: new Set(diagnostics.map(d => d.line)).size,
            diagnosticCodes: sorted(diagnosticCodes), diagnosticDetails: sorted(diagnosticDetails) }, examples };
}

if (process.argv[2] === '--worker') {
    const sources = JSON.parse(readFileSync(process.argv[3], 'utf8'));
    process.stdout.write(JSON.stringify(audit(sources[Number(process.argv[4])])));
} else {
    const [, , manifest, output] = process.argv;
    if (!manifest || !output) throw new Error('Usage: audit_capabilities.mjs sources.json output.json');
    const sources = JSON.parse(readFileSync(manifest, 'utf8')), results = [];
    for (let index = 0; index < sources.length; index++) {
        const source = sources[index];
        if (source.error) { results.push(source); continue; }
        // Each list gets a fresh process: upstream modules hold singleton state.
        const child = spawnSync(process.execPath, [fileURLToPath(import.meta.url), '--worker', manifest, String(index)],
            { encoding: 'utf8', timeout: 120000, maxBuffer: 4 * 1024 * 1024 });
        if (child.status !== 0) throw new Error(`${source.id}: ${child.stderr || child.error}`);
        const result = JSON.parse(child.stdout); results.push(result);
        console.log(JSON.stringify({ id: result.id, activeRules: result.activeRules, categories: result.categories,
            completed: result.compiler.completed, diagnosticCodes: result.compiler.diagnosticCodes }));
    }
    const vendor = JSON.parse(readFileSync(new URL('../vendor/manifest.json', import.meta.url), 'utf8'));
    const sourceHashes = {};
    for (const path of ['./audit_capabilities.mjs', '../core/compiler.js', '../core/procedural-support.js', '../core/redirect-selection.json']) {
        sourceHashes[path] = digest(readFileSync(new URL(path, import.meta.url)));
    }
    writeFileSync(output, JSON.stringify({ auditedAt: new Date().toISOString(), node: process.version,
        environment, uboRevision: vendor.revision, sourceHashes,
        scope: 'Static AST classification and current compiler diagnostics; not browser execution or ad-blocking effectiveness. Counts include exceptions, are not deduplicated between lists, and scriptlet aliases are not merged. Expanded includes are research-only.',
        results }, null, 2) + '\n');
}
