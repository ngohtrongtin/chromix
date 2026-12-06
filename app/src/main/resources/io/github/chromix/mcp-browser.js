(() => {
  const resolveEl = (ref, selector) => {
    if (ref) return window.__chromixMcpRefs && window.__chromixMcpRefs[ref];
    return selector ? document.querySelector(selector) : null;
  };
  const viewportState = () => {
    const de = document.documentElement;
    return {
      scrollX: Math.round(scrollX),
      scrollY: Math.round(scrollY),
      scrollHeight: de ? de.scrollHeight : 0,
      viewportHeight: innerHeight
    };
  };
  return {
    snapshot(max, includeText) {
      const refs = Object.create(null);
      const list = [];
      const isInteractive = el => {
        const tag = el.tagName;
        if (tag === 'A' && el.hasAttribute('href')) return true;
        if (tag === 'BUTTON' || tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return true;
        if (el.isContentEditable) return true;
        const role = el.getAttribute('role');
        if (role && /^(button|link|textbox|searchbox|combobox|checkbox|radio|switch|tab|menuitem|option)$/i.test(role)) return true;
        return el.hasAttribute('onclick') || (el.tabIndex >= 0 && tag !== 'BODY' && tag !== 'HTML');
      };
      const visit = root => {
        const walker = document.createTreeWalker(root, 1);
        for (let node = walker.nextNode(); node && list.length < max; node = walker.nextNode()) {
          if (node.shadowRoot) visit(node.shadowRoot);
          if (!isInteractive(node)) continue;
          const rect = node.getBoundingClientRect();
          if (rect.width <= 0 || rect.height <= 0) continue;
          const style = getComputedStyle(node);
          if (style.visibility === 'hidden' || style.display === 'none') continue;
          const id = 'e' + (list.length + 1);
          refs[id] = node;
          const item = {
            ref: id,
            tag: node.tagName.toLowerCase(),
            rect: { x: Math.round(rect.left), y: Math.round(rect.top), w: Math.round(rect.width), h: Math.round(rect.height) }
          };
          const role = node.getAttribute('role'); if (role) item.role = role;
          const type = node.getAttribute('type'); if (type) item.type = type;
          const aria = node.getAttribute('aria-label'); if (aria) item.ariaLabel = aria.slice(0, 120);
          const text = (node.innerText || node.textContent || '').replace(/\s+/g, ' ').trim();
          if (text) item.text = text.slice(0, 140);
          if ('placeholder' in node && node.placeholder) item.placeholder = String(node.placeholder).slice(0, 80);
          if ('value' in node && node.type !== 'password' && node.value) item.value = String(node.value).slice(0, 120);
          if (node.tagName === 'A' && node.href) item.href = String(node.href).slice(0, 200);
          if (node.disabled) item.disabled = true;
          if ('checked' in node && typeof node.checked === 'boolean') item.checked = node.checked;
          list.push(item);
        }
      };
      if (document.documentElement) visit(document.documentElement);
      window.__chromixMcpRefs = refs;
      const de = document.documentElement, body = document.body;
      return {
        url: location.href,
        title: document.title,
        readyState: document.readyState,
        viewport: {
          width: innerWidth,
          height: innerHeight,
          scrollX: Math.round(scrollX),
          scrollY: Math.round(scrollY),
          scrollHeight: de ? de.scrollHeight : 0
        },
        textSnippet: includeText && body ? (body.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 4000) : undefined,
        elements: list
      };
    },
    locate(ref, selector) {
      const el = resolveEl(ref, selector);
      if (!el || !el.isConnected) throw new Error('目标元素不存在或已失效，请重新执行 browser_snapshot');
      el.scrollIntoView({ block: 'center', inline: 'center', behavior: 'instant' });
      const r = el.getBoundingClientRect();
      if (r.width <= 0 || r.height <= 0) throw new Error('目标元素当前不可见');
      return {
        x: r.left + r.width / 2,
        y: r.top + r.height / 2,
        tag: el.tagName.toLowerCase(),
        text: (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 80)
      };
    },
    prepInput(ref, selector, clear) {
      const el = resolveEl(ref, selector);
      if (!el) throw new Error('未找到目标元素');
      el.focus();
      if (clear) {
        if ('value' in el) el.value = '';
        else el.textContent = '';
        el.dispatchEvent(new Event('input', { bubbles: true }));
      }
      return true;
    },
    clearActive() {
      const el = document.activeElement;
      if (el) {
        if ('value' in el) el.value = '';
        else if (el.isContentEditable) el.textContent = '';
        el.dispatchEvent(new Event('input', { bubbles: true }));
      }
      return true;
    },
    scrollToTarget(ref, selector) {
      const el = resolveEl(ref, selector);
      if (!el) throw new Error('未找到滚动目标元素');
      el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
      return viewportState();
    },
    scrollBy(dx, dy) {
      window.scrollBy(dx, dy);
      return viewportState();
    },
    scrollDirection(dir, amount) {
      const step = amount > 0 ? amount : Math.max(200, Math.round(innerHeight * 0.75));
      const de = document.documentElement;
      const maxY = de ? de.scrollHeight : 0;
      if (dir === 'top') window.scrollTo(0, 0);
      else if (dir === 'bottom') window.scrollTo(0, maxY);
      else if (dir === 'up') window.scrollBy(0, -step);
      else if (dir === 'down') window.scrollBy(0, step);
      else throw new Error('direction 无效');
      return viewportState();
    }
  };
})()
