/**
 * AntiGravity Workbench Host (v2.42.0 Multi-Provider Edition)
 * AGY_STANDALONE_WORKBENCH_HOST
 *
 * Renders the native AntiGravity chat workspace, original model selector
 * ([data-testid="model-selector-trigger"] / [data-testid="model-selector-panel"]),
 * persistent provider-neutral conversations, and Settings modal hosting
 * #agy-application-settings-anchor (Language, APIServer, Updates, Backup, Power).
 */
(function() {
  'use strict';

  var root = document.getElementById('root');
  if (!root) return;

  var api = window.__agApiServer;
  var state = {
    apiState: api ? api.getState() : { activeModelRef: 'native::gemini-4-carbon', selectorModels: [], servers: [] },
    conversations: api ? api.listConversations() : [],
    activeConversationId: '',
    activeConversation: null,
    sidebarOpen: false,
    modelMenuOpen: false,
    settingsOpen: false,
    settingsTab: 'application', // 'application' | 'apiserver'
    systemPromptOpen: false,
    pendingAttachments: [],
    streamingRequestId: '',
    streamingText: '',
    contextWarning: '',
    fallbackNotice: '',
    lastError: null // { code, message, retryableWithAnotherModel }
  };

  function esc(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function formatMarkdownLite(text) {
    var safe = esc(text || '');
    // Code blocks ```...```
    safe = safe.replace(/```([a-zA-Z0-9_-]*)\n([\s\S]*?)```/g, function(_, lang, code) {
      return '<pre style="margin:8px 0;padding:10px 12px;border-radius:10px;overflow-x:auto;background:rgba(0,0,0,0.32);border:1px solid rgba(128,128,128,0.25);font-size:12px;line-height:1.45;"><code>' + code + '</code></pre>';
    });
    // Inline code `...`
    safe = safe.replace(/`([^`\n]+)`/g, '<code style="padding:1px 5px;border-radius:5px;background:rgba(128,128,128,0.2);font-size:0.9em;">$1</code>');
    // Bold **...**
    safe = safe.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
    return safe.replace(/\n/g, '<br/>');
  }

  function getSelectedModelMeta(ref) {
    var list = (state.apiState && state.apiState.selectorModels) || [];
    for (var i = 0; i < list.length; i++) {
      if (list[i].ref === ref) return list[i];
    }
    return list[0] || {
      ref: 'native::gemini-4-carbon',
      isNative: true,
      displayName: 'Gemini (Nativo AntiGravity)',
      serverName: 'AntiGravity Nativo',
      providerId: 'gemini_native'
    };
  }

  function ensureActiveConversation() {
    if (!api) return;
    state.conversations = api.listConversations() || [];
    if (state.activeConversationId) {
      var loaded = api.getConversation(state.activeConversationId);
      if (loaded && !loaded.error) {
        state.activeConversation = loaded;
        return;
      }
    }
    if (state.conversations.length > 0) {
      state.activeConversationId = state.conversations[0].id;
      state.activeConversation = api.getConversation(state.activeConversationId);
    } else {
      var created = api.createConversation('Nova conversa', '', state.apiState.activeModelRef);
      if (created && created.id) {
        state.activeConversationId = created.id;
        state.activeConversation = created;
        state.conversations = api.listConversations() || [];
      }
    }
  }

  function openSettings(tab) {
    state.settingsOpen = true;
    state.settingsTab = tab || 'application';
    state.modelMenuOpen = false;
    state.sidebarOpen = false;
    render();
    setTimeout(function() {
      if (state.settingsTab === 'apiserver') {
        var mount = document.getElementById('agy-apiserver-dedicated-mount');
        if (mount && api) api.renderSettings(mount);
      } else {
        if (typeof window.__agRefreshApplicationBridgeSections === 'function') {
          window.__agRefreshApplicationBridgeSections();
        }
        if (api) api.renderSettings();
      }
    }, 20);
  }

  function closeSettings() {
    state.settingsOpen = false;
    if (api) state.apiState = api.getState();
    render();
  }

  function switchModel(newRef) {
    if (!api || !newRef) return;
    var res = api.setActiveModel(newRef, state.activeConversationId);
    if (res && res.state) state.apiState = res.state;
    if (state.activeConversation) {
      state.activeConversation.lastModelRef = state.apiState.activeModelRef;
    }
    state.modelMenuOpen = false;
    render();
  }

  function sendCurrentMessage(retryMode, overrideModelRef) {
    if (!api || state.streamingRequestId) return;
    ensureActiveConversation();
    var targetRef = overrideModelRef || state.apiState.activeModelRef;
    if (overrideModelRef) {
      switchModel(overrideModelRef);
    }

    var text = '';
    if (!retryMode) {
      var input = document.getElementById('agy-chat-input');
      text = input ? input.value.trim() : '';
      if (!text && state.pendingAttachments.length === 0) return;
      if (input) input.value = '';
    }

    state.lastError = null;
    state.contextWarning = '';
    state.fallbackNotice = '';
    state.streamingText = '';

    var reqId = 'req_' + Date.now() + '_' + Math.random().toString(36).slice(2, 6);
    state.streamingRequestId = reqId;

    var attachmentsCopy = state.pendingAttachments.slice();
    if (!retryMode) {
      state.pendingAttachments = [];
      // Optimistically render user turn immediately in UI before native callback returns
      if (state.activeConversation) {
        state.activeConversation.messages = (state.activeConversation.messages || []).concat([{
          id: 'tmp_' + reqId,
          role: 'user',
          content: text,
          attachments: attachmentsCopy,
          timestamp: Date.now()
        }]);
      }
    }

    render();
    scrollMessagesToBottom();

    var ack = api.sendChat({
      requestId: reqId,
      conversationId: state.activeConversationId,
      modelRef: targetRef,
      text: text,
      attachments: attachmentsCopy,
      retry: !!retryMode,
      stream: true
    });
    if (!ack || !ack.ok) {
      state.streamingRequestId = '';
      state.lastError = {
        code: 'network_error',
        message: (ack && ack.error) || 'Não foi possível iniciar o envio da mensagem.',
        retryableWithAnotherModel: true
      };
      render();
    }
  }

  function scrollMessagesToBottom() {
    setTimeout(function() {
      var scroller = document.getElementById('agy-chat-messages');
      if (scroller) scroller.scrollTop = scroller.scrollHeight;
    }, 20);
  }

  function cycleTheme() {
    var cur = window.__AG_HOST_THEME__ || 'system';
    var next = cur === 'dark' ? 'light' : (cur === 'light' ? 'system' : 'dark');
    window.__AG_HOST_THEME__ = next;
    try {
      if (window.Android && typeof window.Android.setThemeByUser === 'function') {
        window.Android.setThemeByUser(next);
      }
    } catch (e) {}
    if (next === 'light') {
      document.documentElement.classList.add('light');
      document.documentElement.classList.remove('dark');
    } else if (next === 'dark') {
      document.documentElement.classList.remove('light');
      document.documentElement.classList.add('dark');
    }
    render();
  }

  function handleFileSelection(files) {
    if (!files || !files.length) return;
    Array.prototype.slice.call(files).forEach(function(file) {
      var reader = new FileReader();
      var isImage = file.type && file.type.indexOf('image/') === 0;
      reader.onload = function() {
        var result = String(reader.result || '');
        if (isImage) {
          var comma = result.indexOf(',');
          state.pendingAttachments.push({
            name: file.name,
            mimeType: file.type || 'image/png',
            base64Data: comma >= 0 ? result.slice(comma + 1) : result,
            textExcerpt: ''
          });
        } else {
          state.pendingAttachments.push({
            name: file.name,
            mimeType: file.type || 'text/plain',
            base64Data: '',
            textExcerpt: result.slice(0, 8000)
          });
        }
        render();
      };
      if (isImage) reader.readAsDataURL(file);
      else reader.readAsText(file);
    });
  }

  function renderModelSelectorPanelHtml() {
    if (!state.modelMenuOpen) return '';
    var models = (state.apiState && state.apiState.selectorModels) || [];
    var activeRef = state.apiState.activeModelRef;

    // Group models by serverName
    var groups = {};
    var groupOrder = [];
    for (var i = 0; i < models.length; i++) {
      var m = models[i];
      var gKey = m.isNative ? 'AntiGravity Nativo' : (m.serverName + ' · ' + m.providerId);
      if (!groups[gKey]) {
        groups[gKey] = [];
        groupOrder.push(gKey);
      }
      groups[gKey].push(m);
    }

    var html = '<div data-testid="model-selector-panel" style="position:absolute;top:52px;left:12px;right:12px;max-width:420px;max-height:70vh;overflow-y:auto;z-index:60;border-radius:14px;background:var(--bg-main);border:1px solid rgba(128,128,128,0.32);box-shadow:0 16px 40px rgba(0,0,0,0.45);padding:8px;">';
    html += '<div style="display:flex;align-items:center;justify-content:space-between;padding:4px 8px 8px;border-bottom:1px solid rgba(128,128,128,0.2);">';
    html += '<span style="font-size:12px;font-weight:600;opacity:0.8;">Selecionar modelo (preserva contexto)</span>';
    html += '<button type="button" data-wb-action="open-apiserver" style="font-size:11px;padding:4px 8px;border-radius:8px;background:rgba(59,130,246,0.16);color:#38bdf8;border:1px solid rgba(59,130,246,0.35);cursor:pointer;">+ APIServer</button>';
    html += '</div>';

    for (var g = 0; g < groupOrder.length; g++) {
      var gName = groupOrder[g];
      html += '<div style="font-size:11px;font-weight:600;opacity:0.65;padding:8px 8px 4px;text-transform:uppercase;letter-spacing:0.03em;">' + esc(gName) + '</div>';
      var items = groups[gName];
      for (var j = 0; j < items.length; j++) {
        var item = items[j];
        var isSel = item.ref === activeRef;
        html += '<button type="button" data-testid="model-selector-item" data-wb-action="select-model" data-model-ref="' + esc(item.ref) + '" '
          + 'style="width:100%;text-align:left;padding:9px 10px;border-radius:10px;display:flex;align-items:center;justify-content:space-between;gap:8px;cursor:pointer;margin-bottom:2px;'
          + (isSel ? 'background:rgba(59,130,246,0.18);border:1px solid rgba(59,130,246,0.45);' : 'background:transparent;border:1px solid transparent;') + 'color:inherit;">';
        html += '<div style="min-width:0;flex:1;">';
        html += '<div style="font-size:13px;font-weight:500;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;">' + esc(item.displayName) + '</div>';
        html += '<div style="font-size:11px;opacity:0.68;">' + esc(item.serverName) + ' · ' + esc(item.modelId) + (item.isNative && item.status === 'unavailable' ? ' · Requer núcleo nativo' : '') + '</div>';
        html += '</div>';
        html += isSel ? '<span style="font-size:11px;color:#38bdf8;font-weight:600;">Ativo</span>' : '';
        html += '</button>';
      }
    }
    html += '</div>';
    return html;
  }

  function renderErrorCardHtml() {
    if (!state.lastError) return '';
    var models = (state.apiState && state.apiState.selectorModels) || [];
    var currentRef = state.apiState.activeModelRef;
    var html = '<div data-testid="chat_error_banner" style="margin:10px 0;padding:12px 14px;border-radius:12px;background:rgba(239,68,68,0.12);border:1px solid rgba(239,68,68,0.38);">';
    html += '<div style="font-size:13px;font-weight:600;color:#ef4444;margin-bottom:4px;">Erro na resposta do provedor (' + esc(state.lastError.code || 'erro') + ')</div>';
    html += '<div style="font-size:13px;margin-bottom:8px;">' + esc(state.lastError.message) + '</div>';
    html += '<div style="font-size:11px;opacity:0.8;margin-bottom:10px;">Sua conversa e a última mensagem foram preservadas integralmente. Você pode trocar de modelo abaixo e tentar novamente sem perder o contexto.</div>';
    html += '<div style="display:flex;flex-wrap:wrap;gap:8px;align-items:center;">';
    html += '<select id="agy-error-retry-model" style="flex:1;min-width:180px;padding:7px 9px;border-radius:8px;font-size:12px;background:var(--bg-main);color:inherit;border:1px solid rgba(128,128,128,0.35);">';
    for (var i = 0; i < models.length; i++) {
      var m = models[i];
      html += '<option value="' + esc(m.ref) + '"' + (m.ref !== currentRef ? '' : ' selected') + '>' + esc(m.displayName + ' · ' + m.serverName) + '</option>';
    }
    html += '</select>';
    html += '<button type="button" data-wb-action="retry-with-model" data-testid="retry_with_other_model_btn" style="padding:7px 12px;border-radius:8px;font-size:12px;font-weight:600;background:#3b82f6;color:#fff;border:none;cursor:pointer;">Tentar novamente</button>';
    html += '<button type="button" data-wb-action="open-apiserver" style="padding:7px 10px;border-radius:8px;font-size:12px;background:rgba(128,128,128,0.18);color:inherit;border:1px solid rgba(128,128,128,0.3);cursor:pointer;">Abrir APIServer</button>';
    html += '</div></div>';
    return html;
  }

  function renderSettingsModalHtml() {
    if (!state.settingsOpen) return '';
    var tabApp = state.settingsTab === 'application';
    var html = '<div id="agy-settings-modal" style="position:fixed;inset:0;z-index:80;background:rgba(0,0,0,0.62);display:flex;align-items:center;justify-content:center;padding:12px;">';
    html += '<div style="width:100%;max-width:720px;height:90vh;max-height:860px;background:var(--bg-main);color:var(--text-primary);border:1px solid rgba(128,128,128,0.3);border-radius:16px;display:flex;flex-direction:column;overflow:hidden;box-shadow:0 24px 60px rgba(0,0,0,0.55);">';
    html += '<div style="display:flex;align-items:center;justify-content:space-between;padding:14px 16px;border-bottom:1px solid rgba(128,128,128,0.22);">';
    html += '<div style="display:flex;align-items:center;gap:10px;"><img src="./antigravity-icon.png" alt="AntiGravity" style="width:22px;height:22px;border-radius:6px;" /><strong style="font-size:15px;">Configurações do AntiGravity</strong></div>';
    html += '<button type="button" data-wb-action="close-settings" data-testid="close_settings_btn" style="min-width:36px;min-height:36px;border-radius:10px;background:rgba(128,128,128,0.16);color:inherit;border:1px solid rgba(128,128,128,0.28);cursor:pointer;">✕</button>';
    html += '</div>';

    // Settings navigation tabs
    html += '<div style="display:flex;gap:8px;padding:10px 16px;border-bottom:1px solid rgba(128,128,128,0.18);">';
    html += '<button type="button" data-wb-action="settings-tab" data-tab="application" style="padding:7px 14px;border-radius:9999px;font-size:12px;font-weight:600;cursor:pointer;'
      + (tabApp ? 'background:#3b82f6;color:#fff;border:none;' : 'background:rgba(128,128,128,0.14);color:inherit;border:1px solid rgba(128,128,128,0.25);') + '">Geral & Aplicativo</button>';
    html += '<button type="button" data-wb-action="settings-tab" data-tab="apiserver" data-testid="settings_apiserver_tab" style="padding:7px 14px;border-radius:9999px;font-size:12px;font-weight:600;cursor:pointer;'
      + (!tabApp ? 'background:#3b82f6;color:#fff;border:none;' : 'background:rgba(128,128,128,0.14);color:inherit;border:1px solid rgba(128,128,128,0.25);') + '">APIServer (Multi-Provedor)</button>';
    html += '</div>';

    html += '<div style="flex:1;overflow-y:auto;padding:16px;">';
    if (tabApp) {
      // Native anchor observed by AntiGravity bridges (Language, APIServer, Updates, Backup, Toolbar, Power)
      html += '<div id="agy-application-settings-anchor" class="space-y-4" style="display:flex;flex-direction:column;gap:18px;"></div>';
    } else {
      html += '<div id="agy-apiserver-dedicated-mount" class="space-y-4"></div>';
    }
    html += '</div>';
    html += '</div></div>';
    return html;
  }

  function render() {
    var activeModel = getSelectedModelMeta(state.apiState.activeModelRef);
    var conv = state.activeConversation || { id: '', title: 'Nova conversa', systemInstruction: '', messages: [] };
    var msgs = conv.messages || [];

    var html = '<div style="display:flex;width:100%;height:100%;overflow:hidden;position:relative;">';

    // Sidebar overlay on mobile
    if (state.sidebarOpen) {
      html += '<div data-wb-action="close-sidebar" style="position:fixed;inset:0;background:rgba(0,0,0,0.48);z-index:40;"></div>';
    }

    // Sidebar
    html += '<aside style="width:272px;max-width:82vw;height:100%;flex-shrink:0;display:flex;flex-direction:column;border-right:1px solid rgba(128,128,128,0.2);background:var(--bg-main);z-index:50;'
      + (state.sidebarOpen ? 'position:fixed;left:0;top:0;bottom:0;box-shadow:8px 0 32px rgba(0,0,0,0.45);' : 'display:none;') + '">';
    html += '<div style="display:flex;align-items:center;justify-content:space-between;padding:14px 12px;border-bottom:1px solid rgba(128,128,128,0.18);">';
    html += '<div style="display:flex;align-items:center;gap:8px;"><img src="./antigravity-icon.png" alt="AntiGravity" style="width:24px;height:24px;border-radius:6px;" /><strong style="font-size:15px;">Antigravity</strong><span style="font-size:10px;opacity:0.65;">v2.42</span></div>';
    html += '<button type="button" data-wb-action="close-sidebar" style="min-width:34px;min-height:34px;border-radius:8px;background:transparent;color:inherit;border:1px solid rgba(128,128,128,0.25);cursor:pointer;">✕</button>';
    html += '</div>';

    html += '<div style="padding:10px 12px;">';
    html += '<button type="button" data-wb-action="new-chat" data-testid="new_conversation_btn" style="width:100%;padding:9px 12px;border-radius:10px;font-size:13px;font-weight:600;background:#3b82f6;color:#fff;border:none;cursor:pointer;">+ Nova conversa</button>';
    html += '</div>';

    html += '<div style="flex:1;overflow-y:auto;padding:4px 10px;display:flex;flex-direction:column;gap:4px;">';
    for (var i = 0; i < state.conversations.length; i++) {
      var c = state.conversations[i];
      var isCur = c.id === state.activeConversationId;
      html += '<div style="display:flex;align-items:center;gap:4px;border-radius:10px;padding:6px 8px;'
        + (isCur ? 'background:rgba(59,130,246,0.16);border:1px solid rgba(59,130,246,0.35);' : 'border:1px solid transparent;') + '">';
      html += '<button type="button" data-wb-action="open-conv" data-conv-id="' + esc(c.id) + '" style="flex:1;min-width:0;text-align:left;background:none;border:none;color:inherit;cursor:pointer;padding:2px 0;">'
        + '<div style="font-size:13px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;">' + esc(c.title || 'Nova conversa') + '</div>'
        + '<div style="font-size:11px;opacity:0.62;">' + esc(c.messageCount || 0) + ' msgs</div></button>';
      html += '<button type="button" data-wb-action="delete-conv" data-conv-id="' + esc(c.id) + '" title="Excluir conversa" style="background:none;border:none;color:inherit;opacity:0.55;cursor:pointer;padding:4px;">🗑</button>';
      html += '</div>';
    }
    html += '</div>';

    html += '<div style="padding:10px 12px;border-top:1px solid rgba(128,128,128,0.18);display:flex;flex-direction:column;gap:6px;">';
    html += '<button type="button" data-wb-action="open-apiserver" data-testid="sidebar_apiserver_btn" style="width:100%;text-align:left;padding:9px 10px;border-radius:10px;font-size:13px;background:rgba(59,130,246,0.12);color:#38bdf8;border:1px solid rgba(59,130,246,0.3);cursor:pointer;">⚡ APIServer (Provedores)</button>';
    html += '<button type="button" data-wb-action="open-settings" data-testid="sidebar_settings_btn" style="width:100%;text-align:left;padding:9px 10px;border-radius:10px;font-size:13px;background:rgba(128,128,128,0.12);color:inherit;border:1px solid rgba(128,128,128,0.24);cursor:pointer;">⚙ Configurações</button>';
    html += '<button type="button" data-wb-action="cycle-theme" style="width:100%;text-align:left;padding:8px 10px;border-radius:10px;font-size:12px;background:transparent;color:inherit;border:1px solid rgba(128,128,128,0.22);cursor:pointer;">Tema: ' + esc(window.__AG_HOST_THEME__ || 'system') + '</button>';
    html += '</div>';
    html += '</aside>';

    // Main Workspace
    html += '<main style="flex:1;min-width:0;height:100%;display:flex;flex-direction:column;position:relative;">';

    // Top Header Bar
    html += '<header style="display:flex;align-items:center;justify-content:space-between;gap:8px;padding:10px 12px;border-bottom:1px solid rgba(128,128,128,0.2);min-height:56px;">';
    html += '<div style="display:flex;align-items:center;gap:8px;min-width:0;flex:1;">';
    html += '<button type="button" data-wb-action="open-sidebar" data-testid="menu_drawer_btn" aria-label="Menu" style="min-width:40px;min-height:40px;border-radius:10px;background:rgba(128,128,128,0.12);color:inherit;border:1px solid rgba(128,128,128,0.24);cursor:pointer;font-size:16px;">☰</button>';

    // Original Model Selector Trigger
    html += '<button type="button" data-testid="model-selector-trigger" data-wb-action="toggle-model-menu" '
      + 'style="min-height:40px;max-width:260px;padding:6px 12px;border-radius:12px;display:flex;align-items:center;gap:8px;background:rgba(128,128,128,0.12);color:inherit;border:1px solid rgba(128,128,128,0.28);cursor:pointer;min-width:0;">';
    html += '<span style="width:8px;height:8px;border-radius:9999px;flex-shrink:0;background:' + (activeModel.isNative ? '#38bdf8' : '#10b981') + ';"></span>';
    html += '<span style="min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:13px;font-weight:600;">' + esc(activeModel.displayName) + '</span>';
    html += '<span style="font-size:11px;opacity:0.7;flex-shrink:0;">▾</span>';
    html += '</button>';
    html += '</div>';

    html += '<div style="display:flex;align-items:center;gap:6px;shrink:0;">';
    html += '<button type="button" data-wb-action="toggle-sysprompt" title="Instrução de sistema" style="min-width:38px;min-height:38px;padding:0 10px;border-radius:10px;font-size:12px;background:rgba(128,128,128,0.12);color:inherit;border:1px solid rgba(128,128,128,0.24);cursor:pointer;">Sys</button>';
    html += '<button type="button" data-wb-action="open-apiserver" data-testid="header_apiserver_btn" title="APIServer" style="min-height:38px;padding:0 10px;border-radius:10px;font-size:12px;font-weight:600;background:rgba(59,130,246,0.14);color:#38bdf8;border:1px solid rgba(59,130,246,0.34);cursor:pointer;">APIServer</button>';
    html += '<button type="button" data-wb-action="open-settings" data-testid="header_settings_btn" aria-label="Configurações" style="min-width:38px;min-height:38px;border-radius:10px;background:rgba(128,128,128,0.12);color:inherit;border:1px solid rgba(128,128,128,0.24);cursor:pointer;">⚙</button>';
    html += '</div>';
    html += '</header>';

    html += renderModelSelectorPanelHtml();

    // Optional System Prompt bar
    if (state.systemPromptOpen) {
      html += '<div style="padding:10px 14px;border-bottom:1px solid rgba(128,128,128,0.2);background:rgba(128,128,128,0.06);display:flex;flex-direction:column;gap:6px;">';
      html += '<label style="font-size:11px;font-weight:600;opacity:0.8;">Instrução de sistema (preservada ao trocar de modelo nesta conversa)</label>';
      html += '<div style="display:flex;gap:8px;">';
      html += '<input type="text" id="agy-sys-prompt-input" value="' + esc(conv.systemInstruction || '') + '" placeholder="Ex.: Responda de forma objetiva em português." style="flex:1;padding:7px 10px;border-radius:8px;font-size:12px;background:var(--bg-main);color:inherit;border:1px solid rgba(128,128,128,0.3);" />';
      html += '<button type="button" data-wb-action="save-sysprompt" style="padding:7px 12px;border-radius:8px;font-size:12px;background:#3b82f6;color:#fff;border:none;cursor:pointer;">Salvar</button>';
      html += '</div></div>';
    }

    // Messages Feed
    html += '<div id="agy-chat-messages" style="flex:1;overflow-y:auto;padding:16px 14px;display:flex;flex-direction:column;gap:12px;max-width:860px;width:100%;margin:0 auto;">';
    if (msgs.length === 0 && !state.streamingRequestId) {
      html += '<div style="margin:auto 0;text-align:center;padding:28px 16px;">';
      html += '<img src="./antigravity-icon.png" alt="AntiGravity" style="width:56px;height:56px;border-radius:16px;margin:0 auto 14px;display:block;" />';
      html += '<h1 style="font-size:20px;font-weight:600;margin:0 0 8px;">Antigravity Multi-Provedor</h1>';
      html += '<p style="font-size:13px;opacity:0.75;max-width:440px;margin:0 auto 16px;line-height:1.5;">Converse com o Gemini nativo ou adicione seus próprios servidores de IA em <strong>Configurações → APIServer</strong> (OpenAI, Anthropic, OpenRouter, Gemini REST, Ollama, DeepSeek, Groq e endpoints customizados). Troque de modelo a qualquer momento preservando todo o contexto.</p>';
      html += '<div style="display:flex;flex-wrap:wrap;justify-content:center;gap:8px;">';
      html += '<button type="button" data-wb-action="open-apiserver" style="padding:9px 16px;border-radius:9999px;font-size:13px;font-weight:600;background:#3b82f6;color:#fff;border:none;cursor:pointer;">Configurar APIServer</button>';
      html += '<button type="button" data-wb-action="toggle-model-menu" style="padding:9px 16px;border-radius:9999px;font-size:13px;background:rgba(128,128,128,0.16);color:inherit;border:1px solid rgba(128,128,128,0.3);cursor:pointer;">Escolher modelo</button>';
      html += '</div></div>';
    } else {
      for (var mIdx = 0; mIdx < msgs.length; mIdx++) {
        var msg = msgs[mIdx];
        var isUser = msg.role === 'user';
        html += '<div style="display:flex;flex-direction:column;align-items:' + (isUser ? 'flex-end' : 'flex-start') + ';">';
        if (!isUser && (msg.modelDisplayName || msg.modelId)) {
          html += '<div style="font-size:11px;opacity:0.65;margin:0 0 4px 4px;">' + esc(msg.modelDisplayName || msg.modelId) + (msg.providerId ? ' · ' + esc(msg.providerId) : '') + '</div>';
        }
        html += '<div style="max-width:88%;padding:11px 14px;border-radius:14px;font-size:14px;line-height:1.55;word-break:break-word;'
          + (isUser
            ? 'background:#2563eb;color:#ffffff;border-bottom-right-radius:4px;'
            : 'background:rgba(128,128,128,0.12);border:1px solid rgba(128,128,128,0.22);border-bottom-left-radius:4px;') + '">';
        html += formatMarkdownLite(msg.content || '');
        if (msg.attachments && msg.attachments.length > 0) {
          html += '<div style="display:flex;flex-wrap:wrap;gap:6px;margin-top:8px;">';
          for (var a = 0; a < msg.attachments.length; a++) {
            html += '<span style="font-size:11px;padding:3px 8px;border-radius:8px;background:rgba(0,0,0,0.2);">📎 ' + esc(msg.attachments[a].name) + '</span>';
          }
          html += '</div>';
        }
        html += '</div>';
        if (msg.contextWarning) {
          html += '<div style="font-size:11px;color:#f59e0b;margin-top:4px;max-width:88%;">⚠ ' + esc(msg.contextWarning) + '</div>';
        }
        html += '</div>';
      }

      if (state.streamingRequestId) {
        html += '<div style="display:flex;flex-direction:column;align-items:flex-start;">';
        html += '<div style="font-size:11px;opacity:0.65;margin:0 0 4px 4px;">' + esc(activeModel.displayName) + ' · gerando...</div>';
        html += '<div style="max-width:88%;padding:11px 14px;border-radius:14px;font-size:14px;line-height:1.55;background:rgba(128,128,128,0.12);border:1px solid rgba(128,128,128,0.22);">'
          + (state.streamingText ? formatMarkdownLite(state.streamingText) : '<span style="opacity:0.65;">Pensando...</span>') + '</div>';
        html += '</div>';
      }
    }

    if (state.contextWarning) {
      html += '<div style="padding:8px 12px;border-radius:10px;font-size:12px;background:rgba(245,158,11,0.14);color:#f59e0b;border:1px solid rgba(245,158,11,0.34);">⚠ ' + esc(state.contextWarning) + '</div>';
    }
    if (state.fallbackNotice) {
      html += '<div style="padding:8px 12px;border-radius:10px;font-size:12px;background:rgba(59,130,246,0.14);color:#38bdf8;border:1px solid rgba(59,130,246,0.34);">↻ ' + esc(state.fallbackNotice) + '</div>';
    }
    html += renderErrorCardHtml();
    html += '</div>';

    // Composer
    html += '<footer style="padding:10px 12px 14px;border-top:1px solid rgba(128,128,128,0.2);background:var(--bg-main);">';
    html += '<div style="max-width:860px;margin:0 auto;display:flex;flex-direction:column;gap:8px;">';

    if (state.pendingAttachments.length > 0) {
      html += '<div style="display:flex;flex-wrap:wrap;gap:6px;">';
      for (var pa = 0; pa < state.pendingAttachments.length; pa++) {
        html += '<span style="font-size:11px;padding:4px 8px;border-radius:8px;background:rgba(59,130,246,0.16);border:1px solid rgba(59,130,246,0.35);display:inline-flex;align-items:center;gap:6px;">📎 '
          + esc(state.pendingAttachments[pa].name)
          + '<button type="button" data-wb-action="rm-att" data-idx="' + pa + '" style="background:none;border:none;color:inherit;cursor:pointer;padding:0;">✕</button></span>';
      }
      html += '</div>';
    }

    html += '<div style="display:flex;align-items:flex-end;gap:8px;">';
    html += '<label title="Anexar arquivo ou imagem" style="min-width:42px;min-height:42px;border-radius:12px;display:inline-flex;align-items:center;justify-content:center;background:rgba(128,128,128,0.12);border:1px solid rgba(128,128,128,0.26);cursor:pointer;font-size:16px;">📎<input id="agy-chat-file" type="file" multiple style="display:none;" /></label>';
    html += '<textarea id="agy-chat-input" data-testid="chat_message_input" rows="1" placeholder="Digite sua mensagem para ' + esc(activeModel.displayName) + '..." '
      + 'style="flex:1;min-height:42px;max-height:140px;padding:10px 12px;border-radius:12px;font-size:14px;background:rgba(128,128,128,0.1);color:inherit;border:1px solid rgba(128,128,128,0.28);outline:none;resize:none;font-family:inherit;"></textarea>';
    if (state.streamingRequestId) {
      html += '<button type="button" data-wb-action="cancel-chat" style="min-width:44px;min-height:42px;padding:0 12px;border-radius:12px;font-size:12px;font-weight:600;background:#ef4444;color:#fff;border:none;cursor:pointer;">Parar</button>';
    } else {
      html += '<button type="button" data-wb-action="send-chat" data-testid="chat_send_btn" style="min-width:44px;min-height:42px;padding:0 14px;border-radius:12px;font-size:13px;font-weight:600;background:#3b82f6;color:#fff;border:none;cursor:pointer;">Enviar</button>';
    }
    html += '</div></div></footer>';

    html += '</main>';
    html += renderSettingsModalHtml();
    html += '</div>';

    root.innerHTML = html;

    var fileInput = document.getElementById('agy-chat-file');
    if (fileInput) {
      fileInput.addEventListener('change', function() {
        handleFileSelection(fileInput.files);
        fileInput.value = '';
      });
    }
    var chatInput = document.getElementById('agy-chat-input');
    if (chatInput) {
      chatInput.addEventListener('keydown', function(ev) {
        if (ev.key === 'Enter' && !ev.shiftKey) {
          ev.preventDefault();
          sendCurrentMessage(false);
        }
      });
    }
  }

  root.addEventListener('click', function(e) {
    var btn = e.target && e.target.closest ? e.target.closest('[data-wb-action]') : null;
    if (!btn) return;
    var act = btn.getAttribute('data-wb-action');

    if (act === 'open-sidebar') { state.sidebarOpen = true; state.modelMenuOpen = false; render(); return; }
    if (act === 'close-sidebar') { state.sidebarOpen = false; render(); return; }
    if (act === 'toggle-model-menu') { state.modelMenuOpen = !state.modelMenuOpen; render(); return; }
    if (act === 'select-model') { switchModel(btn.getAttribute('data-model-ref')); return; }
    if (act === 'open-settings') { openSettings('application'); return; }
    if (act === 'open-apiserver') { openSettings('apiserver'); return; }
    if (act === 'close-settings') { closeSettings(); return; }
    if (act === 'settings-tab') { openSettings(btn.getAttribute('data-tab')); return; }
    if (act === 'cycle-theme') { cycleTheme(); return; }
    if (act === 'toggle-sysprompt') { state.systemPromptOpen = !state.systemPromptOpen; render(); return; }
    if (act === 'save-sysprompt') {
      var sp = document.getElementById('agy-sys-prompt-input');
      if (api && state.activeConversationId && sp) {
        api.updateSystemInstruction(state.activeConversationId, sp.value);
        state.activeConversation = api.getConversation(state.activeConversationId);
      }
      state.systemPromptOpen = false;
      render();
      return;
    }
    if (act === 'new-chat') {
      if (api) {
        var created = api.createConversation('Nova conversa', '', state.apiState.activeModelRef);
        if (created && created.id) {
          state.activeConversationId = created.id;
          state.activeConversation = created;
          state.conversations = api.listConversations() || [];
        }
      }
      state.lastError = null;
      state.contextWarning = '';
      state.fallbackNotice = '';
      state.sidebarOpen = false;
      render();
      return;
    }
    if (act === 'open-conv') {
      var cid = btn.getAttribute('data-conv-id');
      if (api && cid) {
        state.activeConversationId = cid;
        state.activeConversation = api.getConversation(cid);
        state.lastError = null;
        state.contextWarning = '';
        state.fallbackNotice = '';
        state.sidebarOpen = false;
        render();
        scrollMessagesToBottom();
      }
      return;
    }
    if (act === 'delete-conv') {
      var delId = btn.getAttribute('data-conv-id');
      if (api && delId) {
        api.deleteConversation(delId);
        if (state.activeConversationId === delId) {
          state.activeConversationId = '';
          state.activeConversation = null;
        }
        ensureActiveConversation();
        render();
      }
      return;
    }
    if (act === 'rm-att') {
      var idx = parseInt(btn.getAttribute('data-idx'), 10);
      state.pendingAttachments.splice(idx, 1);
      render();
      return;
    }
    if (act === 'send-chat') { sendCurrentMessage(false); return; }
    if (act === 'cancel-chat') {
      if (api && state.streamingRequestId) {
        api.cancelChat(state.streamingRequestId);
      }
      return;
    }
    if (act === 'retry-with-model') {
      var sel = document.getElementById('agy-error-retry-model');
      var chosen = sel ? sel.value : state.apiState.activeModelRef;
      sendCurrentMessage(true, chosen);
      return;
    }
  });

  if (api && typeof api.subscribe === 'function') {
    api.subscribe(function(ev, latestState) {
      if (latestState) state.apiState = latestState;
      if (!ev) return;
      if (ev.type === 'chat_delta' && ev.requestId === state.streamingRequestId) {
        state.streamingText += (ev.delta || '');
        render();
        scrollMessagesToBottom();
      } else if (ev.type === 'chat_context_warning' && ev.requestId === state.streamingRequestId) {
        state.contextWarning = ev.warning || '';
        render();
      } else if (ev.type === 'chat_fallback_notice' && ev.requestId === state.streamingRequestId) {
        state.fallbackNotice = 'Fallback automático ativado (' + (ev.fromModelRef || '') + ' → ' + (ev.toModelRef || '') + '): ' + (ev.reason || '');
        render();
      } else if (ev.type === 'chat_done' && ev.requestId === state.streamingRequestId) {
        state.streamingRequestId = '';
        state.streamingText = '';
        if (ev.conversation) {
          state.activeConversation = ev.conversation;
          state.activeConversationId = ev.conversation.id;
        } else if (state.activeConversationId) {
          state.activeConversation = api.getConversation(state.activeConversationId);
        }
        state.conversations = api.listConversations() || [];
        if (ev.success) {
          state.lastError = null;
          if (ev.usedFallback) {
            state.fallbackNotice = 'Resposta obtida via fallback automático: ' + (ev.answeredModelDisplayName || ev.answeredModelRef) + ' (' + (ev.answeredServerName || '') + ').';
          }
        } else {
          state.lastError = ev.error || { code: 'error', message: 'Erro ao consultar o modelo.', retryableWithAnotherModel: true };
        }
        render();
        scrollMessagesToBottom();
      } else if (ev.type === 'state_updated' && !state.settingsOpen) {
        render();
      }
    });
  }

  ensureActiveConversation();
  render();

  // Notify native Android host immediately so splash dismisses cleanly
  try {
    if (window.Android && typeof window.Android.onUiReady === 'function') {
      window.Android.onUiReady();
    }
  } catch (e) {}
})();
