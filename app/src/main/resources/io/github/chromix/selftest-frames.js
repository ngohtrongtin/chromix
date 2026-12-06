// This fixture is installed only in the isolated self-test store.
if (window !== top) {
  const name = new URL(location.href).searchParams.get('case');
  const before = document.readyState === 'loading' && !document.documentElement?.dataset.siteRan;
  if (['same', 'cross', 'nested'].includes(name)) {
    const documentId = String(performance.timeOrigin) + ':' + Math.random();
    GM.registerMenuCommand(name, () => GM.setValue('__menu_' + name, documentId), { id: 'frame-menu' });
    // Finish each frame's parser before using it as the positive control for @noframes.
    const report = () => GM.setValue('__frame_' + name, {
      document: documentId,
      generation: new URL(location.href).searchParams.get('generation'),
      ok: before && GM_info.injectInto === 'content',
      message: before ? '在框架站点脚本之前执行，并完成独立原生存储往返' : '框架注入晚于站点脚本',
    });
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', report, { once: true });
    else report();
  }
}
