// SPDX-License-Identifier: GPL-3.0-or-later
// Shared by the Android diagnostic page and the desktop CDP integration check.
async function chromeAdblockRedirectTests(root, run) {
  const check = (value, message) => { if (!value) throw new Error(message); };
  const fetchResource = (name, options = {}) => fetch(root + name,
    { cache: 'no-store', signal: AbortSignal.timeout(6000), ...options });
  const load = (tag, path, event = 'load') => new Promise((resolve, reject) => {
    const element = document.createElement(tag);
    if (tag === 'audio' || tag === 'video') { element.preload = 'auto'; element.muted = true; }
    const cleanup = () => { clearTimeout(timer); element.remove(); };
    const timer = setTimeout(() => { cleanup(); reject(new Error(path + ' 加载超时')); }, 6000);
    element.addEventListener(event, () => {
      clearTimeout(timer); resolve({ element, cleanup });
    }, { once: true });
    element.addEventListener('error', () => { cleanup(); reject(new Error(path + ' 加载失败')); }, { once: true });
    element.src = root + path;
    document.body.append(element);
  });
  await run('web_redirect_sdk', async () => {
    let queued = 0;
    window.googletag = { cmd: [() => queued++] };
    for (const name of ['sdk-gpt.js', 'sdk-ga.js', 'sdk-ima.js', 'sdk-ads.js']) {
      const loaded = await load('script', name); loaded.cleanup();
    }
    check(queued === 1 && googletag.apiReady === true, 'GPT 预先排队的命令未执行');
    googletag.cmd.push(() => queued++);
    check(queued === 2 && googletag.defineSlot('/test', [1, 1], 'test').addService(googletag.pubads()), 'GPT 接口不完整');
    let callback = 0;
    ga('send', 'event', { hitCallback: () => callback++ });
    check(callback === 1 && ga.loaded === true, 'Analytics 完成回调未执行');
    check(adsbygoogle.loaded === true && typeof adsbygoogle.push === 'function', 'AdsByGoogle 接口不可用');
    await new Promise((resolve, reject) => {
      const ima = window.google?.ima;
      check(ima && typeof ima.AdsLoader === 'function', 'IMA 接口不可用');
      const loader = new ima.AdsLoader();
      const timer = setTimeout(() => { loader.destroy(); reject(new Error('IMA 管理器回调超时')); }, 4000);
      loader.addEventListener(ima.AdsManagerLoadedEvent.Type.ADS_MANAGER_LOADED, event => {
        clearTimeout(timer); loader.destroy();
        try { check(typeof event.getAdsManager().start === 'function', 'IMA 管理器不可用'); resolve(); }
        catch (error) { reject(error); }
      });
      loader.requestAds(new ima.AdsRequest());
    });
    check(!window.__originalAdScript, '原始广告脚本仍执行');
  });
  await run('web_redirect_documents', async () => {
    const frame = await load('iframe', 'empty-frame.html');
    try {
      const doc = frame.element.contentDocument;
      check(doc && doc.URL === root + 'empty-frame.html' && doc.body.textContent.trim() === '' && !doc.querySelector('script'), '空 iframe 内容不符');
    } finally { frame.cleanup(); }
    for (const [path, name, version] of [['vast2.xml', 'VAST', '2.0'], ['vast3.xml', 'VAST', '3.0'],
      ['vast4.xml', 'VAST', '4.0'], ['vmap.xml', 'VMAP', '1.0']]) {
      const response = await fetchResource(path);
      check(response.status === 200 && response.headers.get('Content-Type')?.startsWith('text/xml'), 'XML 响应类型不符：' + path + ' · HTTP ' + response.status + ' · ' + response.headers.get('Content-Type'));
      const doc = new DOMParser().parseFromString(await response.text(), 'text/xml');
      check(!doc.querySelector('parsererror') && doc.documentElement.localName === name &&
        doc.documentElement.getAttribute('version') === version, 'XML 替代资源内容不符：' + path);
    }
  });
  await run('web_redirect_media', async () => {
    for (const [tag, path] of [['audio', 'silent.mp3'], ['audio', 'silent-long.mp3'], ['video', 'blank.mp4']]) {
      const media = await load(tag, path, 'loadedmetadata');
      try { check(Number.isFinite(media.element.duration) && media.element.duration > 0, '媒体无法解码：' + path); }
      finally { media.element.removeAttribute('src'); media.element.load(); media.cleanup(); }
    }
  });
  await run('web_redirect_range', async () => {
    const full = await fetchResource('blank.mp4');
    check(full.status === 200 && full.headers.get('Content-Type') === 'video/mp4', '媒体完整响应不符：HTTP ' + full.status + ' · ' + full.headers.get('Content-Type'));
    const bytes = new Uint8Array(await full.arrayBuffer());
    check(bytes.length > 32, '媒体正文为空');
    const range = await fetchResource('blank.mp4', { headers: { Range: 'bytes=0-31' } });
    check(range.status === 206 && range.headers.get('Content-Range') === 'bytes 0-31/' + bytes.length, '范围响应不符');
    check(Array.from(new Uint8Array(await range.arrayBuffer())).join() === Array.from(bytes.slice(0, 32)).join(), '范围正文不符');
    const suffix = await fetchResource('blank.mp4', { headers: { Range: 'bytes=-8' } });
    check(suffix.status === 206 && Array.from(new Uint8Array(await suffix.arrayBuffer())).join() === Array.from(bytes.slice(-8)).join(), '后缀范围正文不符');
    const unsatisfied = await fetchResource('blank.mp4', { headers: { Range: 'bytes=' + bytes.length + '-' } });
    check(unsatisfied.status === 416 && unsatisfied.headers.get('Content-Range') === 'bytes */' + bytes.length &&
      (await unsatisfied.arrayBuffer()).byteLength === 0, '越界范围响应不符');
    const head = await fetchResource('blank.mp4', { method: 'HEAD', headers: { Range: 'bytes=0-31' } });
    check(head.status === 200 && head.headers.get('Content-Length') === String(bytes.length) &&
      (await head.arrayBuffer()).byteLength === 0, 'HEAD 应保留完整长度且无正文');
  });
}
