/**
 * patches/ui_i18n/config.js - configuration, guard, and language resolution.
 */
'use strict';

if (window.__agUiI18n && window.__agUiI18n.__installed) {
  return;
}

var STORAGE_KEY = 'agy_ui_lang';
var SUPPORTED_MODES = { auto: 1, en: 1, es: 1, ru: 1, ar: 1, 'zh-cn': 1, 'zh-tw': 1 };

function normalizeLangCode(raw) {
  if (!raw) return 'en';
  var s = String(raw).trim().toLowerCase().replace(/_/g, '-');
  if (s.indexOf('ar') === 0) return 'ar';
  if (s.indexOf('es') === 0) return 'es';
  if (s.indexOf('ru') === 0) return 'ru';
  if (s.indexOf('zh') === 0) {
    if (s.indexOf('hant') !== -1 || s.indexOf('-tw') !== -1 || s.indexOf('-hk') !== -1 || s.indexOf('-mo') !== -1) {
      return 'zh-tw';
    }
    return 'zh-cn';
  }
  return 'en';
}

var BOOT_SYSTEM_LANG = (function() {
  try {
    if (window.__AG_LANG__ === 'auto' && typeof window.__AG_RESOLVED_LANG__ === 'string' && window.__AG_RESOLVED_LANG__) {
      return normalizeLangCode(window.__AG_RESOLVED_LANG__);
    }
  } catch (_) {}
  try {
    var nav0 = (navigator.languages && navigator.languages[0]) || navigator.language || '';
    if (nav0) return normalizeLangCode(nav0);
  } catch (_) {}
  return '';
})();

function detectSystemLang() {
  try {
    if (window.Android && typeof window.Android.getResolvedAppLanguage === 'function') {
      var nat = normalizeLangCode(window.Android.getResolvedAppLanguage());
      if (nat === 'ar' || nat === 'es' || nat === 'ru' || nat === 'zh-cn' || nat === 'zh-tw' || nat === 'en') {
        return nat;
      }
    }
  } catch (_) {}
  if (BOOT_SYSTEM_LANG) return BOOT_SYSTEM_LANG;
  try {
    var nav = (navigator.languages && navigator.languages[0]) || navigator.language || 'en';
    return normalizeLangCode(nav);
  } catch (_) {
    return 'en';
  }
}

function normalizePersistedMode(raw) {
  if (!raw) return '';
  var m = String(raw).trim().toLowerCase().replace(/_/g, '-');
  if (SUPPORTED_MODES[m]) return m;
  if (m.indexOf('zh') === 0) return normalizeLangCode(m);
  return '';
}

function readPersistedMode() {
  try {
    if (window.Android && typeof window.Android.getAppLanguage === 'function') {
      var m = normalizePersistedMode(window.Android.getAppLanguage());
      if (m) return m;
    }
  } catch (_) {}
  try {
    var wm = normalizePersistedMode(window.__AG_LANG__);
    if (wm) return wm;
  } catch (_) {}
  try {
    var ls = normalizePersistedMode(localStorage.getItem(STORAGE_KEY));
    if (ls) return ls;
  } catch (_) {}
  return 'auto';
}

function resolveActiveLang(mode) {
  var m = SUPPORTED_MODES[mode] ? mode : 'auto';
  if (m === 'auto') return detectSystemLang();
  return m;
}

var currentMode = readPersistedMode();
var currentLang = resolveActiveLang(currentMode);
