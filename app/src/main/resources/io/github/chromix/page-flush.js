/*cp:__INHERIT_SECRET__*/(() => {
  'use strict';
  const g = globalThis;
  const k = __PAGE_PRIM_KEY__;
  const prim = Object.prototype.hasOwnProperty.call(g, k) ? g[k] : null;
  if (prim && typeof prim.flush === 'function') prim.flush(__PAGE_STAGE_SECRET__);
})();
