// Reference runs upstream directly in another realm, independently of the adapter.
import { parentPort, workerData } from 'node:worker_threads';
import { readFileSync } from 'node:fs';
import snfe from '../vendor/ublock/src/js/static-net-filtering.js';
import { AstFilterParser } from '../vendor/ublock/src/js/static-filtering-parser.js';
import { CompiledListWriter, CompiledListReader } from '../vendor/ublock/src/js/static-filtering-io.js';
import { FilteringContext } from '../vendor/ublock/src/js/filtering-context.js';
import psl from '../vendor/ublock/src/lib/publicsuffixlist/publicsuffixlist.js';
import punycode from '../vendor/ublock/src/lib/punycode.js';

psl.parse(readFileSync(new URL('../vendor/public_suffix_list.dat', import.meta.url), 'utf8'), punycode.toASCII);
snfe.reset();
const writer = new CompiledListWriter(), compiler = snfe.createCompiler();
const parser = new AstFilterParser({ maxTokenLength: snfe.MAX_TOKEN_LENGTH });
for (const line of workerData.rules.split('\n')) {
    parser.parse(line);
    if (parser.isNetworkFilter()) compiler.compile(parser, writer);
}
snfe.fromCompiled(new CompiledListReader(writer.toString()));
snfe.freeze(); snfe.optimize();
const results = workerData.requests.map(request => {
    const context = new FilteringContext().fromDetails(request)
        .setTabOriginFromURL(request.topURL).setMethod(request.method || 'GET');
    const result = snfe.matchRequest(context);
    return { result, rule: result ? snfe.toLogData().raw : undefined };
});
snfe.reset();
parentPort.postMessage(results);
