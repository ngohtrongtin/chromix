// SPDX-License-Identifier: GPL-3.0-or-later
// JavaScriptSandbox is V8 without browser APIs. No DOM, network or page bindings.
import 'core-js/actual/url/index.js';
import 'core-js/actual/structured-clone.js';
import 'core-js/actual/array/to-sorted.js';
import codecs from 'fast-text-encoding';
// In a bare isolate the bundled CommonJS module installs its codecs on exports.
globalThis.TextEncoder ??= codecs.TextEncoder;
globalThis.TextDecoder ??= codecs.TextDecoder;
const timers = new Map();
let serial = 0;
globalThis.setTimeout = (callback, delay = 0) => {
    const id = ++serial;
    timers.set(id, { callback, at: Date.now() + Math.max(0, Number(delay) || 0) });
    return id;
};
globalThis.clearTimeout = id => timers.delete(id);
// Only uBO maintenance uses timers. Android calls this between request batches;
// never run synchronous callbacks from inside setTimeout (upstream stores the id).
export function maintenance() {
    const now = Date.now();
    for (const [id, task] of Array.from(timers)) if (task.at <= now && timers.delete(id)) task.callback();
}
globalThis.crypto = { randomUUID: () => globalThis.__adblockSession };
