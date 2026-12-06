// A real history traversal. A normal reload is not evidence of BFCache compatibility.
async ({ check, assert, status, root, report, finish }) => {
  if (await GM.getValue('__historyPending', false)) {
    await report('bfcache', true, '返回时重新加载了文档，浏览器未使用 BFCache；恢复能力未验证。', true);
    finish(); return;
  }
  const token = String(performance.timeOrigin) + ':' + Math.random();
  let restored = false;
  const onRestore = async event => {
    if (!event.persisted || restored) return;
    restored = true; window.removeEventListener('pageshow', onRestore);
    await check('bfcache', async () => {
      assert(await GM.getValue('__historyDocument') === token, '恢复后文档或存储身份变化');
      assert((await GM.getTab()).marker === 'selftest', '恢复后标签页数据丢失');
      await GM.setValue('__historyRoundtrip', token);
      assert(await GM.getValue('__historyRoundtrip') === token, '恢复后原生通信不可用');
    }, 12000);
    finish();
  };
  window.addEventListener('pageshow', onRestore);
  await GM.setValues({ __historyPending: true, __historyDocument: token });
  status.textContent = '正在离开并返回测试页，检查 BFCache 恢复后的原生通信…';
  location.assign(root + 'history');
}
