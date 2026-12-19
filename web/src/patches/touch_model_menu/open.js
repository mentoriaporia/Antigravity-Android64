/**
 * patches/touch_model_menu/open.js - open the effort submenu on tap.
 */
function openSubmenu(row) {
  if (!row) return;
  if (row.hasAttribute('disabled') || row.getAttribute('aria-disabled') === 'true') return;
  var now = Date.now();
  if (state.lastRow === row && now - state.lastOpenAt < CONFIG.reopenGuardMs) return;
  state.lastRow = row;
  state.lastOpenAt = now;
  state.opens++;

  focusQuietly(row);
  if (!rowSubmenuOpen(row)) {
    dispatchPointerSequence(row);
  }

  // Fallback: ArrowRight opens a focused Base UI submenu trigger.
  setTimeout(function () {
    if (row.isConnected && !rowSubmenuOpen(row)) {
      focusQuietly(row);
      arrowRight(row);
    }
  }, CONFIG.fallbackDelayMs);
  setTimeout(function () {
    if (row.isConnected && !rowSubmenuOpen(row)) {
      focusQuietly(row);
      arrowRight(row);
    }
  }, CONFIG.retryDelayMs);
}
