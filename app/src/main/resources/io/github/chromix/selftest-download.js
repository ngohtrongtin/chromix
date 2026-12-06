// Built-in diagnostics only: bound both transfer progress and the final Blob verification.
(options, verify) => new Promise((resolve, reject) => {
  const started = performance.now();
  let progressed = started, loaded = 0, total = 0, phase = '下载及响应回传';
  let task, timer, settled = false;
  const finish = (ok, value) => {
    if (settled) return;
    settled = true; clearTimeout(timer);
    if (ok) resolve(value); else reject(value);
  };
  const tick = () => {
    const now = performance.now();
    if (now - started >= 120000 || now - progressed >= 30000) {
      const reason = now - started >= 120000 ? '超过 120 秒总时限' : '30 秒无进展';
      const bytes = (loaded / 1048576).toFixed(2) + (total > 0 ? ' / ' + (total / 1048576).toFixed(2) : '') + ' MiB';
      // Preserve the diagnostic error when abort synchronously triggers onabort/onloadend.
      finish(false, new Error(phase + '：' + reason + '（' + bytes + '）'));
      try { task?.abort(); } catch (_) { }
      return;
    }
    timer = setTimeout(tick, 1000);
  };
  timer = setTimeout(tick, 1000);
  try {
    task = GM.download({ ...options, onprogress(event) {
      if (settled) return;
      if (Number.isFinite(event.loaded) && event.loaded > loaded) {
        loaded = event.loaded; progressed = performance.now();
      }
      if (Number.isFinite(event.total) && event.total > 0) total = event.total;
      phase = total > 0 && loaded >= total ? '等待文件发布及完成回调' : '下载及响应回传';
    } });
    Promise.resolve(task).then(value => {
      if (settled) return;
      phase = '验证返回的 Blob'; progressed = performance.now();
      return verify(value);
    }).then(value => finish(true, value), error => finish(false, error));
  } catch (error) { finish(false, error); }
})
