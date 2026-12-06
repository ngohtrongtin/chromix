// Only the native frame/menu witnesses can acknowledge this freshly served document.
async ({ bounded, wait }) => {
  const generation = document.documentElement.dataset.frameGeneration;
  if (!generation) throw new Error('测试文档缺少框架代次');
  await bounded(GM.setValue('__frameStage', generation));
  const deadline = Date.now() + 20000;
  while (Date.now() < deadline) {
    if (await GM.getValue('__frameStageDone') === generation) return;
    await wait(100);
  }
  throw new Error('未收到当前文档框架测试的原生确认');
}
