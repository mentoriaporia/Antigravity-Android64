/**
 * patches/ui_i18n/engine.js - React-safe WeakMap DOM translation, case/punctuation
 * tolerant lookup, CJK typography, and Arabic RTL & code-block LTR isolator.
 */

var origTextMap = typeof WeakMap !== 'undefined' ? new WeakMap() : null;
var origAttrMap = typeof WeakMap !== 'undefined' ? new WeakMap() : null;
var TRANSLATED_ATTRS = ['placeholder', 'aria-label', 'title', 'data-placeholder'];
var SKIP_ATTR_TAGS = {
  SCRIPT: 1,
  STYLE: 1,
  NOSCRIPT: 1,
  SVG: 1,
  PATH: 1,
  CODE: 1,
  PRE: 1,
  KBD: 1,
  SAMP: 1
};
var SKIP_TAGS = {
  SCRIPT: 1,
  STYLE: 1,
  NOSCRIPT: 1,
  SVG: 1,
  PATH: 1,
  CODE: 1,
  PRE: 1,
  KBD: 1,
  SAMP: 1,
  TEXTAREA: 1
};

var lowerDictCache = { en: null, es: null, ru: null, ar: null, 'zh-cn': null, 'zh-tw': null };
var isMutatingDom = false;
var i18nObserver = null;
var pendingRoots = [];
var flushScheduled = false;

function getActiveDict(lang) {
  if (lang === 'en') return (typeof DICT_EN !== 'undefined') ? DICT_EN : null;
  if (lang === 'es') return (typeof DICT_ES !== 'undefined') ? DICT_ES : null;
  if (lang === 'ru') return (typeof DICT_RU !== 'undefined') ? DICT_RU : null;
  if (lang === 'ar') return (typeof DICT_AR !== 'undefined') ? DICT_AR : null;
  if (lang === 'zh-cn') return (typeof DICT_ZH_CN !== 'undefined') ? DICT_ZH_CN : null;
  if (lang === 'zh-tw') return (typeof DICT_ZH_TW !== 'undefined') ? DICT_ZH_TW : null;
  return null;
}

function getLowerDict(lang) {
  if (!Object.prototype.hasOwnProperty.call(lowerDictCache, lang)) return null;
  if (lowerDictCache[lang]) return lowerDictCache[lang];
  var src = getActiveDict(lang);
  if (!src) return null;
  var map = Object.create(null);
  var keys = Object.keys(src);
  for (var i = 0; i < keys.length; i++) {
    var k = keys[i];
    if (k.length >= 4) {
      var lk = k.toLowerCase();
      if (map[lk] === undefined) {
        map[lk] = src[k];
      }
    }
  }
  lowerDictCache[lang] = map;
  return map;
}

function getActivePatterns(lang) {
  if (lang === 'es') return (typeof PATTERNS_ES !== 'undefined') ? PATTERNS_ES : null;
  if (lang === 'ru') return (typeof PATTERNS_RU !== 'undefined') ? PATTERNS_RU : null;
  if (lang === 'ar') return (typeof PATTERNS_AR !== 'undefined') ? PATTERNS_AR : null;
  if (lang === 'zh-cn') return (typeof PATTERNS_ZH_CN !== 'undefined') ? PATTERNS_ZH_CN : null;
  if (lang === 'zh-tw') return (typeof PATTERNS_ZH_TW !== 'undefined') ? PATTERNS_ZH_TW : null;
  return null;
}

function formatPuncForLang(ch, lang) {
  if (lang === 'zh-cn' || lang === 'zh-tw') {
    if (ch === ':') return '：';
    if (ch === '.') return '。';
  }
  return ch;
}

function lookupCore(core, dict, lowerDict, patterns, lang) {
  if (Object.prototype.hasOwnProperty.call(dict, core)) {
    return dict[core];
  }
  if (lowerDict && core.length >= 4) {
    var lc = core.toLowerCase();
    if (lowerDict[lc] !== undefined) {
      return lowerDict[lc];
    }
  }
  // Ellipsis normalization (... <-> …)
  if (core.slice(-3) === '...') {
    var ell1 = core.slice(0, -3) + '\u2026';
    if (Object.prototype.hasOwnProperty.call(dict, ell1)) return dict[ell1];
  } else if (core.slice(-1) === '\u2026') {
    var ell3 = core.slice(0, -1) + '...';
    if (Object.prototype.hasOwnProperty.call(dict, ell3)) return dict[ell3];
  }
  // Trailing period / colon tolerance
  var lastCh = core.charAt(core.length - 1);
  if ((lastCh === '.' || lastCh === ':') && core.length > 4) {
    var stem = core.slice(0, -1);
    if (Object.prototype.hasOwnProperty.call(dict, stem)) {
      return dict[stem] + formatPuncForLang(lastCh, lang);
    }
    if (lowerDict && lowerDict[stem.toLowerCase()] !== undefined) {
      return lowerDict[stem.toLowerCase()] + formatPuncForLang(lastCh, lang);
    }
  } else if (core.length > 4) {
    var withDot = core + '.';
    if (Object.prototype.hasOwnProperty.call(dict, withDot)) {
      var td = dict[withDot];
      var endC = td.charAt(td.length - 1);
      return (endC === '.' || endC === '。') ? td.slice(0, -1) : td;
    }
  }

  if (patterns) {
    for (var i = 0; i < patterns.length; i++) {
      var re = patterns[i][0];
      var repl = patterns[i][1];
      if (re.test(core)) {
        return core.replace(re, repl);
      }
    }
  }
  return null;
}

function translateStringForLang(raw, lang) {
  if (!raw || typeof raw !== 'string') return raw;
  var dict = getActiveDict(lang);
  if (!dict) return raw;

  if (Object.prototype.hasOwnProperty.call(dict, raw)) {
    return dict[raw];
  }

  var leadMatch = raw.match(/^\s+/);
  var trailMatch = raw.match(/\s+$/);
  var lead = leadMatch ? leadMatch[0] : '';
  var trail = trailMatch ? trailMatch[0] : '';
  var core = raw.slice(lead.length, raw.length - trail.length);
  if (!core) return raw;

  var hit = lookupCore(core, dict, getLowerDict(lang), getActivePatterns(lang), lang);
  return hit !== null ? (lead + hit + trail) : raw;
}

function translateString(raw) {
  return translateStringForLang(raw, currentLang);
}

window.__agTranslateString = translateString;

function isIconOrCodeAncestor(el) {
  var cur = el;
  var depth = 0;
  while (cur && cur.nodeType === 1 && depth < 12) {
    if (SKIP_TAGS[cur.tagName]) return true;
    if (cur.hasAttribute('data-no-i18n') || cur.getAttribute('translate') === 'no') return true;
    if (cur.hasAttribute('data-icon')) return true;
    if (cur.isContentEditable || cur.getAttribute('contenteditable') === 'true') return true;

    var cls = cur.className;
    if (typeof cls === 'string' && cls) {
      if (
        cls.indexOf('google-symbols') !== -1 ||
        cls.indexOf('material-symbols') !== -1 ||
        cls.indexOf('material-icons') !== -1 ||
        cls.indexOf('codicon') !== -1 ||
        cls.indexOf('monaco-editor') !== -1 ||
        cls.indexOf('xterm') !== -1 ||
        cls.indexOf('cm-editor') !== -1 ||
        cls.indexOf('prose') !== -1 ||
        cls.indexOf('markdown-body') !== -1
      ) {
        return true;
      }
    }

    var tid = cur.getAttribute('data-testid');
    if (tid) {
      if (
        tid === 'user-message' ||
        tid === 'assistant-message' ||
        tid === 'live-user-turn' ||
        tid.indexOf('code-block') !== -1 ||
        tid.indexOf('file-tree-item') !== -1
      ) {
        return true;
      }
    }

    cur = cur.parentNode;
    depth++;
  }
  return false;
}

function processTextNode(node) {
  if (!node || node.nodeType !== 3 || !origTextMap) return;
  var parent = node.parentNode;
  if (!parent || parent.nodeType !== 1) return;
  if (isIconOrCodeAncestor(parent)) return;

  var val = node.data;
  if (!val || !val.trim()) return;

  var rec = origTextMap.get(node);
  var orig;
  if (!rec) {
    orig = val;
  } else if (val === rec.trans) {
    orig = rec.orig;
  } else {
    orig = val;
  }

  var next = translateStringForLang(orig, currentLang);
  if (next !== orig || rec) {
    origTextMap.set(node, { orig: orig, trans: next });
    if (node.data !== next) {
      node.data = next;
    }
  }
}

function processElementAttrs(el) {
  if (!el || el.nodeType !== 1 || !origAttrMap) return;
  if (SKIP_ATTR_TAGS[el.tagName] || el.hasAttribute('data-no-i18n') || el.getAttribute('translate') === 'no') {
    return;
  }

  if (!el.hasAttribute('dir')) {
    var tn = el.tagName;
    if (tn === 'TEXTAREA') {
      if (!el.closest || !el.closest('.monaco-editor, .xterm, .cm-editor')) {
        el.setAttribute('dir', 'auto');
      }
    } else if (tn === 'INPUT') {
      var it = (el.getAttribute('type') || 'text').toLowerCase();
      if ((it === 'text' || it === 'search') && (!el.closest || !el.closest('.monaco-editor, .xterm, .cm-editor'))) {
        el.setAttribute('dir', 'auto');
      }
    }
  }

  var saved = origAttrMap.get(el);
  for (var i = 0; i < TRANSLATED_ATTRS.length; i++) {
    var attr = TRANSLATED_ATTRS[i];
    if (!el.hasAttribute(attr)) continue;
    var curVal = el.getAttribute(attr);
    if (!curVal) continue;

    var rec = saved && saved[attr];
    var orig;
    if (!rec) {
      orig = curVal;
    } else if (curVal === rec.trans) {
      orig = rec.orig;
    } else {
      orig = curVal;
    }

    var next = translateStringForLang(orig, currentLang);
    if (next !== orig || rec) {
      if (!saved) {
        saved = {};
        origAttrMap.set(el, saved);
      }
      saved[attr] = { orig: orig, trans: next };
      if (curVal !== next) {
        el.setAttribute(attr, next);
      }
    }
  }
}

function translateSubtree(root) {
  if (!root || typeof document === 'undefined') return;
  isMutatingDom = true;
  try {
    if (root.nodeType === 3) {
      processTextNode(root);
      return;
    }
    if (root.nodeType !== 1 && root.nodeType !== 9 && root.nodeType !== 11) {
      return;
    }
    if (root.nodeType === 1) {
      processElementAttrs(root);
      if (SKIP_TAGS[root.tagName]) return;
    }

    var tw = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, null, false);
    var n = tw.nextNode();
    while (n) {
      if (n.nodeType === 3) {
        processTextNode(n);
      } else if (n.nodeType === 1) {
        processElementAttrs(n);
      }
      n = tw.nextNode();
    }
  } catch (_) {
  } finally {
    isMutatingDom = false;
  }
}

function ensureComposerBidiStyles() {
  if (typeof document === 'undefined' || !document.head) return;
  var bidiEl = document.getElementById('agy-bidi-composer-style');
  if (!bidiEl) {
    bidiEl = document.createElement('style');
    bidiEl.id = 'agy-bidi-composer-style';
    bidiEl.textContent = [
      '[data-lexical-editor="true"] p,',
      '[data-lexical-editor="true"] li,',
      '.agy-lexical-composer p,',
      '.agy-lexical-composer li {',
      '  unicode-bidi: isolate !important;',
      '  text-align: start;',
      '}',
      '[data-lexical-editor="true"] [data-lexical-text],',
      '[data-lexical-editor="true"] span:not([data-lexical-decorator="true"]),',
      '[contenteditable="true"] [data-lexical-text],',
      '[contenteditable="true"] span:not([data-lexical-decorator="true"]) {',
      '  unicode-bidi: normal !important;',
      '}'
    ].join('\n');
    document.head.appendChild(bidiEl);
  }
}

function applyLangDocumentStyles() {
  if (typeof document === 'undefined' || !document.documentElement) return;
  ensureComposerBidiStyles();
  var htmlLang = currentLang === 'zh-cn' ? 'zh-Hans' : (currentLang === 'zh-tw' ? 'zh-Hant' : currentLang);
  document.documentElement.setAttribute('lang', htmlLang);
  document.documentElement.setAttribute('data-agy-lang', currentLang);

  var styleEl = document.getElementById('agy-i18n-rtl-style');
  if (currentLang === 'ar') {
    if (!styleEl && document.head) {
      styleEl = document.createElement('style');
      styleEl.id = 'agy-i18n-rtl-style';
      document.head.appendChild(styleEl);
    }
    if (styleEl) {
      styleEl.textContent = [
        'html[data-agy-lang="ar"] body:not([data-agy-font]) {',
        '  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Noto Sans Arabic", Tahoma, Arial, sans-serif;',
        '}',
        'html[data-agy-lang="ar"] body[data-agy-font="google-sans"] {',
        '  --font-sans: "Google Sans Flex", "Google Sans", "Noto Sans Arabic", system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Tahoma, Arial, sans-serif;',
        '}',
        'html[data-agy-lang="ar"] body[data-agy-font="inter"] {',
        '  --font-sans: "Inter", "Noto Sans Arabic", system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Tahoma, Arial, sans-serif;',
        '}',
        'html[data-agy-lang="ar"] h1, html[data-agy-lang="ar"] h2, html[data-agy-lang="ar"] h3, html[data-agy-lang="ar"] h4 {',
        '  line-height: 1.5 !important;',
        '  padding-top: 2px;',
        '  unicode-bidi: plaintext;',
        '}',
        'html[data-agy-lang="ar"] p:not([data-lexical-editor="true"] p):not([contenteditable="true"] p),',
        'html[data-agy-lang="ar"] label,',
        'html[data-agy-lang="ar"] option,',
        'html[data-agy-lang="ar"] span:not(.google-symbols):not(.material-symbols-outlined):not(.codicon):not([data-lexical-text]):not([data-lexical-editor="true"] span):not([contenteditable="true"] span),',
        'html[data-agy-lang="ar"] div[class*="text-muted-foreground"]:not([contenteditable="true"]),',
        'html[data-agy-lang="ar"] div[class*="font-medium"]:not([contenteditable="true"]) {',
        '  unicode-bidi: plaintext;',
        '}',
        'html[data-agy-lang="ar"] [data-lexical-editor="true"],',
        'html[data-agy-lang="ar"] [data-lexical-placeholder="true"] {',
        '  direction: rtl;',
        '  text-align: start;',
        '}',
        'html[data-agy-lang="ar"] [data-lexical-editor="true"] p:has(> br:only-child) {',
        '  direction: rtl;',
        '}',
        'html[data-agy-lang="ar"] [class*="truncate"] {',
        '  line-height: 1.45 !important;',
        '}',
        'html[data-agy-lang="ar"] pre, html[data-agy-lang="ar"] code, html[data-agy-lang="ar"] kbd,',
        'html[data-agy-lang="ar"] .monaco-editor, html[data-agy-lang="ar"] .xterm, html[data-agy-lang="ar"] .cm-editor,',
        'html[data-agy-lang="ar"] [data-no-i18n="1"] {',
        '  direction: ltr !important;',
        '  unicode-bidi: isolate !important;',
        '}'
      ].join('\n');
    }
  } else if (currentLang === 'zh-cn' || currentLang === 'zh-tw') {
    if (!styleEl && document.head) {
      styleEl = document.createElement('style');
      styleEl.id = 'agy-i18n-rtl-style';
      document.head.appendChild(styleEl);
    }
    if (styleEl) {
      var cjkFallback = currentLang === 'zh-tw'
        ? '"PingFang TC", "Noto Sans CJK TC", "Microsoft JhengHei"'
        : '"PingFang SC", "Noto Sans CJK SC", "Microsoft YaHei"';
      styleEl.textContent = [
        'html[data-agy-lang="' + currentLang + '"] body:not([data-agy-font]) {',
        '  font-family: -apple-system, BlinkMacSystemFont, ' + cjkFallback + ', "Segoe UI", Roboto, sans-serif;',
        '}',
        'html[data-agy-lang="' + currentLang + '"] body[data-agy-font="google-sans"] {',
        '  --font-sans: "Google Sans Flex", "Google Sans", ' + cjkFallback + ', system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;',
        '}',
        'html[data-agy-lang="' + currentLang + '"] body[data-agy-font="inter"] {',
        '  --font-sans: "Inter", ' + cjkFallback + ', system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;',
        '}'
      ].join('\n');
    }
  } else if (styleEl && styleEl.parentNode) {
    styleEl.parentNode.removeChild(styleEl);
  }
}

function scheduleFlushPending() {
  if (flushScheduled || typeof window === 'undefined') return;
  flushScheduled = true;
  var raf = window.requestAnimationFrame || function(fn) { return setTimeout(fn, 16); };
  raf(function() {
    flushScheduled = false;
    var roots = pendingRoots.slice();
    pendingRoots.length = 0;
    for (var i = 0; i < roots.length; i++) {
      translateSubtree(roots[i]);
    }
  });
}

function ensureObserverInstalled() {
  if (i18nObserver || typeof MutationObserver === 'undefined' || typeof document === 'undefined' || !document.body) {
    return;
  }
  i18nObserver = new MutationObserver(function(mutations) {
    if (isMutatingDom) return;
    for (var i = 0; i < mutations.length; i++) {
      var m = mutations[i];
      if (m.type === 'characterData') {
        if (m.target) pendingRoots.push(m.target);
      } else if (m.type === 'attributes') {
        if (m.target) processElementAttrs(m.target);
      } else if (m.type === 'childList' && m.addedNodes && m.addedNodes.length > 0) {
        for (var j = 0; j < m.addedNodes.length; j++) {
          var an = m.addedNodes[j];
          if (an && (an.nodeType === 1 || an.nodeType === 3)) {
            pendingRoots.push(an);
          }
        }
      }
    }
    if (pendingRoots.length > 0) {
      scheduleFlushPending();
    }
  });
  i18nObserver.observe(document.body, {
    childList: true,
    subtree: true,
    characterData: true,
    attributes: true,
    attributeFilter: TRANSLATED_ATTRS
  });
}
