// Port of Violentmonkey d53bb4a src/injected/web/tabs.js (MIT).
// Native ownership, close acknowledgements and retries stay in the Android bridge.
(S) => {
  'use strict';
  return function makeTabs(bridge) {
    let lastId = 0;
    const tabs = S.Object.create(null);
    bridge.addHandlers({ __proto__: null,
      TabClosed(key) {
        const item = tabs[key];
        if (item) {
          delete tabs[key];
          item.closed = true;
          return item.onclose?.();
        }
      },
    });
    return function onTabCreate(data) {
      const key = ++lastId;
      const item = { __proto__: null, onclose: null, closed: false,
        close() { bridge.post('TabClose', key); },
      };
      tabs[key] = item;
      try { bridge.post('TabOpen', { __proto__: null, key, data }); }
      catch (error) { delete tabs[key]; throw error; } // Android enqueue can fail synchronously.
      return item;
    };
  };
}
