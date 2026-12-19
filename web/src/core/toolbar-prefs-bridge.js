/**
 * core/toolbar-prefs-bridge.js - mounts the "Chat Input Bar" settings section
 * inside Settings -> Application (#agy-settings-toolbar-section) directly
 * beneath #agy-settings-backup-section, letting users hide the Permissions
 * preset selector and/or Live Voice mode button independently.
 */

function getToolbarPrefsState() {
  try {
    if (window.__agToolbarPrefs && typeof window.__agToolbarPrefs.get === 'function') {
      return window.__agToolbarPrefs.get();
    }
  } catch (e) {}
  try {
    return {
      hidePermissions: !!(window.localStorage && window.localStorage.getItem('agy_hide_permissions_selector') === '1'),
      hideVoice: !!(window.localStorage && window.localStorage.getItem('agy_hide_voice_button') === '1')
    };
  } catch (e) {
    return { hidePermissions: false, hideVoice: false };
  }
}

function setToolbarPrefValue(key, hidden) {
  try {
    if (window.__agToolbarPrefs && typeof window.__agToolbarPrefs.set === 'function') {
      window.__agToolbarPrefs.set(key, !!hidden);
      return;
    }
  } catch (e) {}
  try {
    var storageKey = key === 'hidePermissions' ? 'agy_hide_permissions_selector' : 'agy_hide_voice_button';
    var attr = key === 'hidePermissions' ? 'data-agy-hide-permissions' : 'data-agy-hide-voice';
    if (window.localStorage) {
      if (hidden) {
        window.localStorage.setItem(storageKey, '1');
      } else {
        window.localStorage.removeItem(storageKey);
      }
    }
    if (document.documentElement) {
      if (hidden) {
        document.documentElement.setAttribute(attr, '1');
      } else {
        document.documentElement.removeAttribute(attr);
      }
    }
  } catch (e) {}
}

function styleToolbarSwitch(btn, checked) {
  if (!btn) return;
  var on = !!checked;
  setAttrIfChanged(btn, 'aria-checked', on ? 'true' : 'false');
  setCssIfChanged(btn, [
    'width:38px',
    'height:22px',
    'border-radius:9999px',
    'padding:2px',
    'display:inline-flex',
    'align-items:center',
    'direction:ltr',
    'cursor:pointer',
    'flex-shrink:0',
    'transition:background-color 150ms ease,border-color 150ms ease',
    on ? 'background:#3b82f6;border:1px solid #3b82f6' : 'background:rgba(128,128,128,0.28);border:1px solid rgba(128,128,128,0.35)'
  ].join(';'));
  var thumb = btn.firstChild;
  if (thumb && thumb.nodeType === 1) {
    setCssIfChanged(thumb, [
      'display:block',
      'width:16px',
      'height:16px',
      'border-radius:9999px',
      'background:#ffffff',
      'box-shadow:0 1px 2px rgba(0,0,0,0.35)',
      'transition:transform 150ms ease',
      on ? 'transform:translateX(16px)' : 'transform:translateX(0)'
    ].join(';'));
  }
}

function createToolbarToggleRow(opts) {
  var row = document.createElement('div');
  row.className = 'py-2.5 px-3 w-full bg-transparent flex justify-between gap-4 items-center';

  var left = document.createElement('div');
  left.className = 'flex-1 min-w-[180px] flex flex-col gap-0.5';

  var titleEl = document.createElement('span');
  titleEl.id = opts.titleId;
  titleEl.textContent = opts.title;

  var descEl = document.createElement('span');
  descEl.id = opts.descId;
  descEl.className = 'text-sm text-muted-foreground';
  descEl.textContent = opts.desc;

  left.appendChild(titleEl);
  left.appendChild(descEl);

  var right = document.createElement('div');
  right.className = 'shrink-0';

  var btn = document.createElement('button');
  btn.id = opts.btnId;
  btn.type = 'button';
  btn.setAttribute('role', 'switch');
  btn.setAttribute('data-testid', opts.testId);
  btn.setAttribute('aria-labelledby', opts.titleId);

  var thumb = document.createElement('span');
  thumb.setAttribute('aria-hidden', 'true');
  btn.appendChild(thumb);

  btn.addEventListener('click', function() {
    var cur = getToolbarPrefsState();
    setToolbarPrefValue(opts.prefKey, !cur[opts.prefKey]);
    renderSettingsToolbarSection();
  });

  right.appendChild(btn);
  row.appendChild(left);
  row.appendChild(right);
  return row;
}

function renderSettingsToolbarSection() {
  if (typeof document === 'undefined') return;
  var container = document.getElementById('agy-application-settings-anchor');
  if (!container) return;

  var backupSec = document.getElementById('agy-settings-backup-section');
  var updatesSec = document.getElementById('agy-settings-updates-section');
  var sec = document.getElementById('agy-settings-toolbar-section');

  if (!sec) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-toolbar-section';
    sec.className = 'space-y-2';

    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex flex-col gap-1';
    var hdrRow = document.createElement('div');
    hdrRow.className = 'flex items-center justify-between';
    var h3 = document.createElement('h3');
    h3.id = 'agy-settings-toolbar-h3';
    h3.className = 'm-0 font-medium';
    h3.textContent = 'Chat Input Bar';
    hdrRow.appendChild(h3);
    hdrWrap.appendChild(hdrRow);

    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';

    card.appendChild(createToolbarToggleRow({
      prefKey: 'hidePermissions',
      btnId: 'agy-toggle-hide-permissions',
      testId: 'agy-toggle-hide-permissions',
      titleId: 'agy-toolbar-perm-title',
      descId: 'agy-toolbar-perm-desc',
      title: 'Hide Permissions Selector',
      desc: 'Hide the agent permissions preset button from the chat input toolbar.'
    }));

    card.appendChild(createToolbarToggleRow({
      prefKey: 'hideVoice',
      btnId: 'agy-toggle-hide-voice',
      testId: 'agy-toggle-hide-voice',
      titleId: 'agy-toolbar-voice-title',
      descId: 'agy-toolbar-voice-desc',
      title: 'Hide Voice Mode Button',
      desc: 'Hide the live voice mode button from the chat input toolbar.'
    }));

    sec.appendChild(hdrWrap);
    sec.appendChild(card);
  }

  var prevAnchor = (backupSec && backupSec.parentElement === container)
    ? backupSec
    : ((updatesSec && updatesSec.parentElement === container) ? updatesSec : null);
  var desiredNext = prevAnchor ? prevAnchor.nextSibling : null;
  if (sec.parentElement !== container || (prevAnchor && sec.previousSibling !== prevAnchor)) {
    container.insertBefore(sec, desiredNext);
  }

  var state = getToolbarPrefsState();
  setTextIfChanged(document.getElementById('agy-settings-toolbar-h3'), 'Chat Input Bar');
  setTextIfChanged(document.getElementById('agy-toolbar-perm-title'), 'Hide Permissions Selector');
  setTextIfChanged(document.getElementById('agy-toolbar-perm-desc'), 'Hide the agent permissions preset button from the chat input toolbar.');
  setTextIfChanged(document.getElementById('agy-toolbar-voice-title'), 'Hide Voice Mode Button');
  setTextIfChanged(document.getElementById('agy-toolbar-voice-desc'), 'Hide the live voice mode button from the chat input toolbar.');
  styleToolbarSwitch(document.getElementById('agy-toggle-hide-permissions'), state.hidePermissions);
  styleToolbarSwitch(document.getElementById('agy-toggle-hide-voice'), state.hideVoice);
}
