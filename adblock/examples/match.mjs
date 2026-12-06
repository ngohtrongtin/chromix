import { readFileSync } from 'node:fs';
import { UboEngine, compileLists, RequestLog } from '../core/index.js';

const engine = UboEngine.create({
    publicSuffixText: readFileSync(new URL('../vendor/public_suffix_list.dat', import.meta.url), 'utf8'),
});
try {
    engine.replace(compileLists([{ id: 'example', text: '||ads.example^\n@@||ads.example/allowed' }]));
    engine.configure({ enabled: true });
    const log = new RequestLog(); log.enabled = true;
    for (const url of ['https://ads.example/banner.js', 'https://ads.example/allowed']) {
        const request = { url, type: 'script', originURL: 'https://site.example/', topURL: 'https://site.example/' };
        const decision = engine.matchRequest(request, { explain: true });
        log.record(request, decision);
        console.log(JSON.stringify(decision));
    }
    // There is no browser adapter here: execution remains pending.
    console.log(JSON.stringify(log.snapshot()));
} finally { engine.close(); }
