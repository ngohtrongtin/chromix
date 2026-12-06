// Port of Violentmonkey d53bb4a src/injected/web/notifications.js (MIT).
// Android uses one bridge instance per creation, retaining safe handles across tag replacement.
(S) => {
  'use strict';
  const { Object, Error } = S;
  let sequence = 0;
  return function makeNotifications(bridge) {
    const notifications = Object.create(null);
    bridge.addHandlers({ __proto__: null,
      NotificationClicked(id, ...args) {
        return notifications[id]?.onclick?.(...S.iterate(args));
      },
      NotificationClosed(id) {
        const options = notifications[id];
        if (options) {
          delete notifications[id];
          return options.ondone?.();
        }
      },
    });
    function createNotification(text, title, image, onclick) {
      let options, tag;
      if (text && typeof text === 'object') {
        options = Object.assign(Object.create(null), text);
        text = options.text; tag = options.tag;
      } else options = { __proto__: null, text, title, image, onclick };
      if (!text) throw new Error('Notification `text` is required!');
      const id = this.id + ':' + (options.tag = tag ?? 'VMnt-' + ++sequence);
      const msg = Object.create(null);
      for (const key of S.iterate(Object.keys(options))) msg[key] = typeof options[key] === 'function' ? true : options[key];
      msg.id = id;
      const previous = notifications[id];
      notifications[id] = options;
      try { bridge.post('Notification', msg); }
      catch (error) {
        if (previous) notifications[id] = previous; else delete notifications[id];
        throw error;
      }
      return { __proto__: null, remove: () => bridge.promise('RemoveNotification', id) };
    }
    return { __proto__: null, createNotification,
      discard(id) { delete notifications[id]; }, // Failed native creation does not deliver ondone.
    };
  };
}
