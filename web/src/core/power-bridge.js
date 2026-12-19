/**
 * core/power-bridge.js - mounts the "Power & Background" settings section
 * inside Settings -> Application (#agy-settings-power-section) beneath
 * #agy-settings-toolbar-section, backed by PowerPrefs & CoreServerService.
 */

var cachedPowerSettings = {
  keepAwakeAlways: false,
  stopOnSwipe: false,
  idleTimeoutMinutes: 15
};

function readNativePowerSettings() {
  try {
    if (window.Android && typeof window.Android.getPowerSettingsJson === 'function') {
      var raw = window.Android.getPowerSettingsJson();
      if (raw) {
        var parsed = JSON.parse(raw);
        if (parsed && typeof parsed === 'object') {
          cachedPowerSettings = {
            keepAwakeAlways: !!parsed.keepAwakeAlways,
            stopOnSwipe: !!parsed.stopOnSwipe,
            idleTimeoutMinutes: Number(parsed.idleTimeoutMinutes) || 0
          };
        }
      }
    }
  } catch (e) {
    warn('power.getSettings', e);
  }
  return cachedPowerSettings;
}

function saveNativePowerSettings(next) {
  cachedPowerSettings = {
    keepAwakeAlways: !!next.keepAwakeAlways,
    stopOnSwipe: !!next.stopOnSwipe,
    idleTimeoutMinutes: Number(next.idleTimeoutMinutes) || 0
  };
  try {
    if (window.Android && typeof window.Android.setPowerSettings === 'function') {
      window.Android.setPowerSettings(
        cachedPowerSettings.keepAwakeAlways,
        cachedPowerSettings.stopOnSwipe,
        cachedPowerSettings.idleTimeoutMinutes
      );
    }
  } catch (e) {
    warn('power.setSettings', e);
  }
}

function stylePowerSwitch(btn, checked) {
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

function createPowerSwitchRow(opts) {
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
    var cur = readNativePowerSettings();
    var next = {
      keepAwakeAlways: cur.keepAwakeAlways,
      stopOnSwipe: cur.stopOnSwipe,
      idleTimeoutMinutes: cur.idleTimeoutMinutes
    };
    next[opts.prefKey] = !cur[opts.prefKey];
    saveNativePowerSettings(next);
    renderSettingsPowerSection();
  });

  right.appendChild(btn);
  row.appendChild(left);
  row.appendChild(right);
  return row;
}

function renderSettingsPowerSection() {
  if (typeof document === 'undefined') return;
  var container = document.getElementById('agy-application-settings-anchor');
  if (!container) return;

  var toolbarSec = document.getElementById('agy-settings-toolbar-section');
  var backupSec = document.getElementById('agy-settings-backup-section');
  var sec = document.getElementById('agy-settings-power-section');

  if (!sec) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-power-section';
    sec.className = 'space-y-2';

    var hdrWrap = document.createElement('div');
    hdrWrap.className = 'flex flex-col gap-1';
    var hdrRow = document.createElement('div');
    hdrRow.className = 'flex items-center justify-between';
    var h3 = document.createElement('h3');
    h3.id = 'agy-settings-power-h3';
    h3.className = 'm-0 font-medium';
    h3.textContent = 'Power & Background';
    hdrRow.appendChild(h3);
    hdrWrap.appendChild(hdrRow);

    var card = document.createElement('div');
    card.className = 'agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border';

    // Row 1: Idle auto-shutdown selector
    var idleRow = document.createElement('div');
    idleRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-wrap justify-between gap-3 items-center';

    var idleLeft = document.createElement('div');
    idleLeft.className = 'flex-1 min-w-[180px] flex flex-col gap-0.5';
    var idleTitle = document.createElement('span');
    idleTitle.id = 'agy-power-idle-title';
    idleTitle.textContent = 'Auto-Stop When Idle';
    var idleDesc = document.createElement('span');
    idleDesc.id = 'agy-power-idle-desc';
    idleDesc.className = 'text-sm text-muted-foreground';
    idleDesc.textContent = 'Automatically stop the local engine after being idle in the background with no active agent runs.';
    idleLeft.appendChild(idleTitle);
    idleLeft.appendChild(idleDesc);

    var idleRight = document.createElement('div');
    idleRight.className = 'shrink-0';
    var sel = document.createElement('select');
    sel.id = 'agy-power-idle-select';
    sel.setAttribute('data-testid', 'agy-power-idle-select');
    sel.className = 'px-3 py-1.5 rounded-lg text-xs font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer outline-none';
    sel.style.cssText = 'min-width:130px;';

    var idleOpts = [
      { value: '0', id: 'agy-power-idle-opt-0', text: 'Never' },
      { value: '5', id: 'agy-power-idle-opt-5', text: '5 minutes' },
      { value: '15', id: 'agy-power-idle-opt-15', text: '15 minutes' },
      { value: '30', id: 'agy-power-idle-opt-30', text: '30 minutes' },
      { value: '60', id: 'agy-power-idle-opt-60', text: '1 hour' }
    ];
    for (var i = 0; i < idleOpts.length; i++) {
      var opt = document.createElement('option');
      opt.value = idleOpts[i].value;
      opt.id = idleOpts[i].id;
      opt.textContent = idleOpts[i].text;
      sel.appendChild(opt);
    }
    sel.addEventListener('change', function() {
      var cur = readNativePowerSettings();
      saveNativePowerSettings({
        keepAwakeAlways: cur.keepAwakeAlways,
        stopOnSwipe: cur.stopOnSwipe,
        idleTimeoutMinutes: parseInt(sel.value, 10) || 0
      });
      renderSettingsPowerSection();
    });
    idleRight.appendChild(sel);
    idleRow.appendChild(idleLeft);
    idleRow.appendChild(idleRight);
    card.appendChild(idleRow);

    // Row 2: Stop when swiped from Recents
    card.appendChild(createPowerSwitchRow({
      prefKey: 'stopOnSwipe',
      btnId: 'agy-toggle-stop-on-swipe',
      testId: 'agy-toggle-stop-on-swipe',
      titleId: 'agy-power-swipe-title',
      descId: 'agy-power-swipe-desc',
      title: 'Stop When Swiped Away',
      desc: 'Stop the local engine when Antigravity is swiped from Recents (if idle).'
    }));

    // Row 3: Hold CPU Wake Lock 24/7
    card.appendChild(createPowerSwitchRow({
      prefKey: 'keepAwakeAlways',
      btnId: 'agy-toggle-keep-awake',
      testId: 'agy-toggle-keep-awake',
      titleId: 'agy-power-wake-title',
      descId: 'agy-power-wake-desc',
      title: 'Hold CPU Wake Lock 24/7',
      desc: 'Keep the CPU awake even while idle in the background. Leave off to save battery.'
    }));

    // Row 4: Clean Stop & Exit button
    var stopRow = document.createElement('div');
    stopRow.className = 'py-2.5 px-3 w-full bg-transparent flex flex-wrap justify-between gap-3 items-center';

    var stopLeft = document.createElement('div');
    stopLeft.className = 'flex-1 min-w-[180px] flex flex-col gap-0.5';
    var stopTitle = document.createElement('span');
    stopTitle.id = 'agy-power-stop-title';
    stopTitle.textContent = 'Local Engine Control';
    var stopDesc = document.createElement('span');
    stopDesc.id = 'agy-power-stop-desc';
    stopDesc.className = 'text-sm text-muted-foreground';
    stopDesc.textContent = 'Cleanly shut down the background engine and close the app without force-stopping.';
    stopLeft.appendChild(stopTitle);
    stopLeft.appendChild(stopDesc);

    var stopRight = document.createElement('div');
    stopRight.className = 'shrink-0';
    var stopBtn = document.createElement('button');
    stopBtn.id = 'agy-power-stop-btn';
    stopBtn.type = 'button';
    stopBtn.setAttribute('data-testid', 'agy-power-stop-btn');
    stopBtn.className = 'px-3 py-1.5 rounded-full text-xs font-medium bg-secondary text-secondary-foreground hover:opacity-90 border border-border cursor-pointer';
    stopBtn.textContent = 'Stop & Exit';
    stopBtn.addEventListener('click', function() {
      try {
        if (window.Android && typeof window.Android.stopCoreAndExit === 'function') {
          window.Android.stopCoreAndExit();
        }
      } catch (e) {
        warn('power.stopCoreAndExit', e);
      }
    });
    stopRight.appendChild(stopBtn);
    stopRow.appendChild(stopLeft);
    stopRow.appendChild(stopRight);
    card.appendChild(stopRow);

    sec.appendChild(hdrWrap);
    sec.appendChild(card);
  }

  var prevAnchor = (toolbarSec && toolbarSec.parentElement === container)
    ? toolbarSec
    : ((backupSec && backupSec.parentElement === container) ? backupSec : null);
  var desiredNext = prevAnchor ? prevAnchor.nextSibling : null;
  if (sec.parentElement !== container || (prevAnchor && sec.previousSibling !== prevAnchor)) {
    container.insertBefore(sec, desiredNext);
  }

  var st = readNativePowerSettings();
  setTextIfChanged(document.getElementById('agy-settings-power-h3'), 'Power & Background');
  setTextIfChanged(document.getElementById('agy-power-idle-title'), 'Auto-Stop When Idle');
  setTextIfChanged(document.getElementById('agy-power-idle-desc'), 'Automatically stop the local engine after being idle in the background with no active agent runs.');
  setTextIfChanged(document.getElementById('agy-power-idle-opt-0'), 'Never');
  setTextIfChanged(document.getElementById('agy-power-idle-opt-5'), '5 minutes');
  setTextIfChanged(document.getElementById('agy-power-idle-opt-15'), '15 minutes');
  setTextIfChanged(document.getElementById('agy-power-idle-opt-30'), '30 minutes');
  setTextIfChanged(document.getElementById('agy-power-idle-opt-60'), '1 hour');
  setTextIfChanged(document.getElementById('agy-power-swipe-title'), 'Stop When Swiped Away');
  setTextIfChanged(document.getElementById('agy-power-swipe-desc'), 'Stop the local engine when Antigravity is swiped from Recents (if idle).');
  setTextIfChanged(document.getElementById('agy-power-wake-title'), 'Hold CPU Wake Lock 24/7');
  setTextIfChanged(document.getElementById('agy-power-wake-desc'), 'Keep the CPU awake even while idle in the background. Leave off to save battery.');
  setTextIfChanged(document.getElementById('agy-power-stop-title'), 'Local Engine Control');
  setTextIfChanged(document.getElementById('agy-power-stop-desc'), 'Cleanly shut down the background engine and close the app without force-stopping.');
  setTextIfChanged(document.getElementById('agy-power-stop-btn'), 'Stop & Exit');

  var selEl = document.getElementById('agy-power-idle-select');
  var valStr = String(st.idleTimeoutMinutes);
  if (selEl && selEl.value !== valStr) {
    selEl.value = valStr;
  }
  stylePowerSwitch(document.getElementById('agy-toggle-stop-on-swipe'), st.stopOnSwipe);
  stylePowerSwitch(document.getElementById('agy-toggle-keep-awake'), st.keepAwakeAlways);
}
