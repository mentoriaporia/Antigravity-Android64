/**
 * patches/touch_model_menu/synth.js - synthetic pointer/mouse/key sequences.
 */
function dispatchPointerSequence(el) {
  var rect;
  try { rect = el.getBoundingClientRect(); } catch (_) { rect = null; }
  var cx = rect ? rect.left + rect.width / 2 : 0;
  var cy = rect ? rect.top + rect.height / 2 : 0;

  var hoverMouseInit = {
    bubbles: true, cancelable: true, composed: true,
    clientX: cx, clientY: cy, button: 0, buttons: 0
  };
  var touchDownInit = {
    bubbles: true, cancelable: true, composed: true,
    clientX: cx, clientY: cy, pointerId: 1, pointerType: 'touch',
    isPrimary: true, button: 0, buttons: 1
  };
  var mouseDownInit = {
    bubbles: true, cancelable: true, composed: true,
    clientX: cx, clientY: cy, button: 0, buttons: 1
  };
  var touchUpInit = {
    bubbles: true, cancelable: true, composed: true,
    clientX: cx, clientY: cy, pointerId: 1, pointerType: 'touch',
    isPrimary: true, button: 0, buttons: 0
  };

  function fire(make) {
    try {
      var ev = make();
      ev.__agTouchSynthetic = true;
      el.dispatchEvent(ev);
    } catch (_) { /* PointerEvent may be unavailable */ }
  }

  // Highlight the row in Base UI's parent menu (sets activeIndex)
  fire(function () { return new MouseEvent('mouseover', hoverMouseInit); });
  fire(function () { return new MouseEvent('mouseenter', hoverMouseInit); });
  fire(function () { return new MouseEvent('mousemove', hoverMouseInit); });
  // Open and pin the submenu via Base UI's touch press handler (without firing click/onDesktopClick)
  fire(function () { return new PointerEvent('pointerdown', touchDownInit); });
  fire(function () { return new MouseEvent('mousedown', mouseDownInit); });
  fire(function () { return new PointerEvent('pointerup', touchUpInit); });
}

function arrowRight(el) {
  try {
    var ev = new KeyboardEvent('keydown', {
      key: 'ArrowRight', code: 'ArrowRight', keyCode: 39, which: 39,
      bubbles: true, cancelable: true, composed: true
    });
    ev.__agTouchSynthetic = true;
    el.dispatchEvent(ev);
  } catch (_) {}
}
