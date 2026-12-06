// SPDX-License-Identifier: GPL-3.0-or-later
// Private module ports: never install globals or touch a browser tab.
const messages = [];
export const logger = { writeOne(message) { messages.push(message); } };
export const settings = { hiddenSettings: { allowGenericProceduralFilters: false } };
export function takeCosmeticMessages() { return messages.splice(0); }
export const vAPI = {
    defer: {
        create(callback) {
            let timer;
            return {
                on({ min = 0, sec = 0, ms = 0 } = {}) {
                    if (timer !== undefined) return;
                    timer = setTimeout(() => { timer = undefined; callback(); }, min * 60000 + sec * 1000 + ms);
                    timer?.unref?.();
                },
                off() { clearTimeout(timer); timer = undefined; },
                ongoing() { return timer !== undefined; },
                onidle(ms) { this.on({ ms }); },
            };
        },
    },
    tabs: {
        // Upstream also returns this same CSS. The adapter returns it to the host,
        // so this side effect is deliberately suppressed, never reported as injected.
        insertCSS() {},
    },
};
