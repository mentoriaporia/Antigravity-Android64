/** Adapt the workbench's browser notification API to the Android host. */
(function () {
  var host = window.Android;
  if (!host || typeof host.postNotification !== 'function' ||
      typeof host.notificationsEnabled !== 'function') return;

  var active = Object.create(null);
  var sequence = 0;
  function permission() {
    try { return host.notificationsEnabled() ? 'granted' : 'denied'; }
    catch (e) { return 'denied'; }
  }
  function AndroidNotification(title, options) {
    if (!(this instanceof AndroidNotification)) throw new TypeError('Use new Notification');
    if (permission() !== 'granted') throw new TypeError('Notifications are disabled');
    options = options || {};
    this.tag = String(options.tag || ('agy_web_' + Date.now() + '_' + (++sequence)));
    this.title = String(title);
    this.body = String(options.body || '');
    this.onclose = null;
    this.onclick = null;
    this._listeners = [];
    var previous = active[this.tag];
    if (!host.postNotification(this.title, this.body, this.tag)) throw new TypeError('Notification failed');
    active[this.tag] = this;
    if (previous) previous._closed();
  }
  Object.defineProperty(AndroidNotification, 'permission', { get: permission });
  AndroidNotification.requestPermission = function (callback) {
    var result = permission();
    if (typeof callback === 'function') callback(result);
    return Promise.resolve(result);
  };
  AndroidNotification.prototype.addEventListener = function (type, fn) {
    if (type === 'close' && typeof fn === 'function') this._listeners.push(fn);
  };
  AndroidNotification.prototype.removeEventListener = function (type, fn) {
    if (type === 'close') this._listeners = this._listeners.filter(function (item) { return item !== fn; });
  };
  AndroidNotification.prototype._closed = function () {
    if (this._isClosed) return;
    this._isClosed = true;
    var event = { type: 'close', target: this };
    this._listeners.slice().forEach(function (fn) { fn.call(this, event); }, this);
    if (typeof this.onclose === 'function') this.onclose(event);
  };
  AndroidNotification.prototype.close = function () {
    if (active[this.tag] === this) {
      delete active[this.tag];
      host.cancelNotification(this.tag);
    }
    this._closed();
  };
  window.Notification = AndroidNotification;
}());
