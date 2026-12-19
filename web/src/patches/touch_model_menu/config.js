/**
 * patches/touch_model_menu/config.js - config, guard and bundle scope.
 *
 * First fragment: if the patch already installed, exit the whole IIFE.
 */
'use strict';

if (window.__agTouchModelMenu && window.__agTouchModelMenu.__installed) {
  return;
}

var CONFIG = {
  // selectors
  trigger: '[data-testid="model-selector-trigger"]',
  panel: '[data-testid="model-selector-panel"]',
  effortGroup: '[data-testid="model-selector-effort-group"],[data-testid="model-selector-effort-group-row"],[data-testid="model-selector-orchestrator"],[data-testid="orchestrator-picker-row"][data-model-base]',
  effortOption: '[data-testid="model-selector-effort-option"],[data-testid="orchestrator-picker-effort"]',
  modelItem: '[data-testid="model-selector-item"]',
  menuItemRole: '[role="menuitem"]',
  // observer root (Base UI portals menu popups under document.body outside #root)
  root: 'body',
  // behaviour
  fallbackDelayMs: 60,
  retryDelayMs: 220,
  reopenGuardMs: 140
};
