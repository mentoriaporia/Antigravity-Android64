/**
 * patches/touch_model_menu/install.js - arm the observer on touch devices.
 */
function onDelegatedCapture(event) {
  if (!event || event.__agTouchSynthetic) return;
  if (typeof event.button === 'number' && event.button !== 0) return;
  var target = event.target;
  if (!target || typeof target.closest !== 'function') return;
  var group = target.closest(CONFIG.effortGroup);
  if (!group || typeof group.closest !== 'function') return;
  var row = group.closest(CONFIG.menuItemRole);
  if (!row || row.__agTouchManaged) return;
  registerRow(row);
  if (row.hasAttribute('disabled') || row.getAttribute('aria-disabled') === 'true') return;
  event.preventDefault();
  event.stopPropagation();
  event.stopImmediatePropagation();
  openSubmenu(row);
}

function install() {
  if (state.installed) return;
  state.hasTouch = detectTouch();
  state.installed = true;

  if (!state.hasTouch) {
    console.log('[agTouchModelMenu] no touch input detected; patch is a no-op.');
    return;
  }

  document.addEventListener('pointerdown', onDelegatedCapture, true);
  document.addEventListener('mousedown', onDelegatedCapture, true);
  document.addEventListener('click', onDelegatedCapture, true);

  scan();

  var root = document.body || document.querySelector(CONFIG.root) || document.documentElement;
  if (window.MutationObserver && root) {
    state.observer = new MutationObserver(scheduleScan);
    state.observer.observe(root, { childList: true, subtree: true });
  }
  console.log('[agTouchModelMenu] active (rows=' + state.rows + ').');
}
