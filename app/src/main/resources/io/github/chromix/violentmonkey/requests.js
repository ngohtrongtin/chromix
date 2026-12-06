// Port of Violentmonkey d53bb4a web/requests.js callback tables/HttpRequested/parseRaw (MIT).
// Android supplies full-body snapshots, binary decoding and document parsing at the boundary.
(S) => {
  'use strict';
  const { Object, Promise, JSON } = S;
  const EVENTS_TO_NOTIFY = S.array(['abort', 'error', 'load', 'loadend', 'loadstart', 'progress', 'readystatechange', 'timeout']);
  const PARSEABLE_TYPES = S.array(['application/xhtml+xml', 'application/xml', 'image/svg+xml', 'text/xml', 'text/html']);

  function getContentType(msg) {
    const type = msg.contentType || '';
    let i = 0, c;
    while (i < type.length && (c = type[i]) !== ',' && c !== ';' && c > ' ') i++;
    return S.toLowerCase(S.slice(type, 0, i));
  }
  function parseRaw(req, msg, propName, target) {
    const { responseType } = req;
    if (responseType === 'stream') {
      const res = propName === 'response' ? (req.stream || null) : null;
      S.put(target, propName, res);
      return res;
    }
    let res, ct;
    if (S.own(req, 'raw')) {
      res = req.raw;
      if (!req.xhrType) {
        let text = '';
        for (const chunk of S.iterate(res)) text += chunk;
        res = text; req.raw = S.array([res]); req.responseText = res;
      } else res = req.host.decodeBinary(res, req.xhrType, getContentType(msg));
      if (responseType === 'document' && (ct = 'text/html')
          || !responseType && propName === 'responseXML' && S.includes(PARSEABLE_TYPES, ct = getContentType(msg) || 'text/html')
          || responseType === 'json') {
        try { res = ct ? req.host.parseHTML(res, ct) : JSON.parse(res); }
        catch (_) { res = null; }
      }
      if (responseType === 'document') {
        const other = propName === 'response' ? 'responseXML' : 'response';
        S.put(target, other, res); req[other] = res;
      }
      if (responseType) delete req.raw;
      req[propName] = res;
    } else res = req[propName];
    if (res === undefined) res = null;
    S.put(target, propName, res);
    return res;
  }
  function HttpRequested(req, msg) {
    const callback = req.cb[msg.upload ? 1 : 0][msg.type];
    // Snapshot ingestion is also needed without a listener: later native events
    // may only carry headers/status and must retain the preceding response body.
    const data = msg.data;
    if (S.own(data, 'response') && data.response != null) {
      if (req.responseType === 'stream') req.stream = data.response;
      else if (req.xhrType) req.raw = data.response;
      else {
        const raw = req.raw ||= S.array([]);
        if (typeof data.response === 'string') raw.push(data.response);
        else for (const chunk of S.iterate(data.response)) raw.push(chunk);
      }
    }
    if (data.responseHeaders != null) req.responseHeaders = data.responseHeaders;
    if (!callback) return;
    if (req.xhrType) S.put(data, 'responseText', null);
    else S.put(data, 'responseText', req.raw?.[0] || req.responseText || '');
    S.put(data, 'context', req.context);
    S.put(data, 'responseHeaders', req.responseHeaders || '');
    for (const name of S.iterate(S.array(['response', 'responseXML']))) Object.defineProperty(data, name,
      { __proto__: null, enumerable: true, configurable: true, get: () => parseRaw(req, msg, name, data) });
    S.call(callback, undefined, S.publicObject(data));
  }
  function onRequestInitError(options, error) {
    const callback = options && options.onerror;
    if (typeof callback === 'function') S.call(callback, undefined, error);
    else throw error;
  }
  // Shared by XHR and native downloads, as in upstream onRequestCreate.
  function createCallbacks(options, modern, reportError) {
    const cb = S.array([Object.create(null), Object.create(null)]);
    for (let i = 0; i < 2; i++) {
      const input = i ? options.upload : options;
      if (!input || typeof input !== 'object') continue;
      for (const key of S.iterate(EVENTS_TO_NOTIFY)) {
        const fn = input['on' + key];
        if (typeof fn === 'function') cb[i][key] = reportError ? value => {
          // Android also contains rejected async user callbacks; this wrapper never
          // controls the request Promise, which settles before the user callback.
          try { Promise.resolve(S.call(fn, undefined, value)).catch(reportError); }
          catch (error) { reportError(error); }
        } : fn;
      }
    }
    let resolve, reject;
    const result = modern ? new Promise((yes, no) => { resolve = yes; reject = no; }) : { __proto__: null };
    if (modern) {
      const onload = cb[0].load, onerror = cb[0].error;
      cb[0].load = onload ? value => { resolve(value); S.call(onload, undefined, value); } : resolve;
      cb[0].error = onerror ? value => { reject(value); S.call(onerror, undefined, value); } : reject;
      // Retain Android's existing cancellation/timeout settlement extension.
      for (const name of S.iterate(S.array(['abort', 'timeout']))) {
        const callback = cb[0][name];
        cb[0][name] = value => { reject(value); if (callback) S.call(callback, undefined, value); };
      }
    }
    return { __proto__: null, cb, result };
  }
  function createRequest(options, modern, responseType, host) {
    const { cb, result } = createCallbacks(options, modern);
    const req = { __proto__: null, cb, context: options.context, responseType,
      xhrType: responseType === 'blob' || responseType === 'arraybuffer' || responseType === 'stream' ? responseType : '', host };
    return { __proto__: null, result,
      receive: msg => HttpRequested(req, msg),
      resetResponse() { delete req.raw; delete req.stream; delete req.response; delete req.responseXML; delete req.responseText; },
      clearResponse() { delete req.raw; req.stream = null; req.response = req.responseXML = null; req.responseText = ''; },
    };
  }

  return { __proto__: null, createCallbacks, createRequest, onRequestInitError, getContentType };
}
