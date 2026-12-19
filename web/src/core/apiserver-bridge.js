/**
 * core/apiserver-bridge.js - Multi-provider APIServer settings section,
 * native bridge wrapper, and model-selector integration for AntiGravity.
 *
 * Mounts natively inside #agy-application-settings-anchor (matching AntiGravity's
 * native card/typography tokens) or into any custom settings host container.
 * Raw API keys are NEVER held in persistent JS state or logged; only masked
 * prefixes/suffixes returned by CredentialVault are displayed.
 */

var apiServerState = {
  activeModelRef: 'native::gemini-4-carbon',
  autoFallbackEnabled: false,
  fallbackOrder: [],
  nativeBinaryRunning: false,
  servers: [],
  selectorModels: []
};

var apiServerListeners = [];
var apiServerUi = {
  showForm: false,
  editingServerId: '',
  advancedOpen: false,
  expandedServerIds: {},
  modelFormServerId: '',
  editingModelId: '',
  busyMap: {},
  toastMessage: '',
  toastType: 'info',
  lastDetection: null
};

function apiServerBridgeCall(method, args) {
  try {
    if (window.Android && typeof window.Android[method] === 'function') {
      return window.Android[method].apply(window.Android, args || []);
    }
  } catch (e) {
    warn('apiserver.' + method, e);
  }
  return null;
}

function parseJsonSafe(raw, fallback) {
  if (!raw || typeof raw !== 'string') return fallback;
  try {
    return JSON.parse(raw);
  } catch (e) {
    return fallback;
  }
}

function refreshApiServerState() {
  var raw = apiServerBridgeCall('apiServerGetState', []);
  var parsed = parseJsonSafe(raw, null);
  if (parsed && typeof parsed === 'object') {
    apiServerState = parsed;
  }
  return apiServerState;
}

function notifyApiServerListeners(ev) {
  for (var i = 0; i < apiServerListeners.length; i++) {
    try {
      apiServerListeners[i](ev, apiServerState);
    } catch (e) {}
  }
}

window.__agOnApiServerEvent = function(ev) {
  if (!ev || typeof ev !== 'object') return;
  if (ev.state && typeof ev.state === 'object') {
    apiServerState = ev.state;
  }
  if (ev.type === 'server_test_result') {
    delete apiServerUi.busyMap['test_' + ev.serverId];
    apiServerUi.toastMessage = ev.message || (ev.ok ? 'Conexão verificada.' : 'Falha no teste de conexão.');
    apiServerUi.toastType = ev.ok ? 'success' : 'error';
    renderSettingsApiServerSection();
  } else if (ev.type === 'models_discovered') {
    delete apiServerUi.busyMap['disc_' + ev.serverId];
    apiServerUi.toastMessage = ev.message || 'Atualização de modelos concluída.';
    apiServerUi.toastType = ev.ok ? 'success' : 'warning';
    if (ev.serverId) apiServerUi.expandedServerIds[ev.serverId] = true;
    renderSettingsApiServerSection();
  } else if (ev.type === 'model_test_result') {
    delete apiServerUi.busyMap['mtest_' + ev.serverId + '::' + ev.modelId];
    apiServerUi.toastMessage = ev.message || (ev.ok ? 'Modelo testado com sucesso.' : 'Erro ao testar modelo.');
    apiServerUi.toastType = ev.ok ? 'success' : 'error';
    renderSettingsApiServerSection();
  } else if (ev.type === 'state_updated') {
    renderSettingsApiServerSection();
  }
  notifyApiServerListeners(ev);
};

function escHtml(s) {
  return String(s == null ? '' : s)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function statusBadgeStyle(status) {
  switch (status) {
    case 'connected':
      return 'background:rgba(16,185,129,0.16);color:#10b981;border:1px solid rgba(16,185,129,0.35);';
    case 'auth_failed':
    case 'invalid_endpoint':
    case 'unavailable':
      return 'background:rgba(239,68,68,0.15);color:#ef4444;border:1px solid rgba(239,68,68,0.35);';
    case 'discovery_unsupported':
    case 'connected_no_models':
    case 'pending_test':
      return 'background:rgba(245,158,11,0.16);color:#f59e0b;border:1px solid rgba(245,158,11,0.35);';
    default:
      return 'background:rgba(148,163,184,0.16);color:#94a3b8;border:1px solid rgba(148,163,184,0.3);';
  }
}

function capLabel(val) {
  if (val === 'supported') return 'Suportado';
  if (val === 'unsupported') return 'Não suportado';
  return 'Não verificado';
}

function protocolDisplayName(proto) {
  switch (proto) {
    case 'openai_compatible': return 'OpenAI-compatível';
    case 'anthropic': return 'Anthropic Messages';
    case 'gemini_rest': return 'Google Gemini REST';
    case 'ollama': return 'Ollama Local';
    default: return 'HTTP Personalizado';
  }
}

function buildSwitchHtml(id, testId, checked, extraAttrs) {
  var on = !!checked;
  return '<button type="button" role="switch" id="' + escHtml(id) + '" data-testid="' + escHtml(testId) + '" '
    + 'aria-checked="' + (on ? 'true' : 'false') + '" ' + (extraAttrs || '')
    + ' style="width:38px;height:22px;border-radius:9999px;padding:2px;display:inline-flex;align-items:center;cursor:pointer;flex-shrink:0;transition:background-color 150ms ease;'
    + (on ? 'background:#3b82f6;border:1px solid #3b82f6;' : 'background:rgba(128,128,128,0.28);border:1px solid rgba(128,128,128,0.35);') + '">'
    + '<span style="display:block;width:16px;height:16px;border-radius:9999px;background:#fff;box-shadow:0 1px 2px rgba(0,0,0,0.35);transition:transform 150ms ease;'
    + (on ? 'transform:translateX(16px);' : 'transform:translateX(0);') + '"></span></button>';
}

function parseHeadersText(raw) {
  var out = {};
  var lines = String(raw || '').split(/\r?\n/);
  for (var i = 0; i < lines.length; i++) {
    var line = lines[i].trim();
    if (!line) continue;
    var idx = line.indexOf(':');
    if (idx > 0) {
      var k = line.slice(0, idx).trim();
      var v = line.slice(idx + 1).trim();
      if (k) out[k] = v;
    }
  }
  return out;
}

function formatHeadersText(obj) {
  if (!obj || typeof obj !== 'object') return '';
  var keys = Object.keys(obj);
  var lines = [];
  for (var i = 0; i < keys.length; i++) {
    lines.push(keys[i] + ': ' + obj[keys[i]]);
  }
  return lines.join('\n');
}

function renderServerFormHtml(editing) {
  var s = editing || {
    id: '',
    name: '',
    providerId: 'custom',
    protocol: 'openai_compatible',
    baseUrl: '',
    chatEndpoint: '',
    modelsEndpoint: '',
    authType: 'bearer',
    authHeaderName: 'Authorization',
    authQueryParam: 'key',
    customHeaders: {},
    allowLocalHttp: false,
    enabled: true,
    hasApiKey: false,
    maskedApiKey: ''
  };
  var isEdit = !!s.id;
  var showAdv = apiServerUi.advancedOpen || isEdit;
  var inputStyle = 'width:100%;padding:8px 10px;border-radius:8px;font-size:13px;background:rgba(128,128,128,0.1);color:inherit;border:1px solid rgba(128,128,128,0.28);outline:none;';

  var html = '<div id="agy-apiserver-form" class="p-3 space-y-3" style="background:rgba(128,128,128,0.05);">';
  html += '<div class="flex items-center justify-between">';
  html += '<strong class="text-sm">' + (isEdit ? 'Editar servidor: ' + escHtml(s.name) : 'Novo servidor de IA (APIServer)') + '</strong>';
  html += '<button type="button" data-agy-action="close-form" class="px-2.5 py-1 rounded-lg text-xs bg-secondary text-secondary-foreground border border-border cursor-pointer">Cancelar</button>';
  html += '</div>';

  // Simplified key input with live local offline detection
  html += '<div class="space-y-1">';
  html += '<label class="text-xs font-medium block">Chave de API ' + (isEdit && s.hasApiKey ? '<span class="text-muted-foreground">(atual: ' + escHtml(s.maskedApiKey) + ' — deixe em branco para manter)</span>' : '<span class="text-muted-foreground">(detecção local automática de provedor; opcional para Ollama local)</span>') + '</label>';
  html += '<input type="password" autocomplete="off" id="agy-as-apikey" data-testid="apiserver_apikey_input" placeholder="Cole sua chave de API (ex.: sk-ant-..., sk-or-..., AIza..., gsk_...)" style="' + inputStyle + '" />';
  html += '<div id="agy-as-detect-hint" class="text-xs text-muted-foreground" style="min-height:16px;"></div>';
  html += '</div>';

  html += '<div class="grid grid-cols-1 gap-2" style="display:grid;grid-template-columns:repeat(auto-fit,minmax(190px,1fr));gap:8px;">';
  html += '<div><label class="text-xs block mb-1">Nome do servidor</label><input type="text" id="agy-as-name" data-testid="apiserver_name_input" value="' + escHtml(s.name) + '" placeholder="Ex.: OpenRouter Pessoal, Anthropic Trabalho" style="' + inputStyle + '" /></div>';
  html += '<div><label class="text-xs block mb-1">Protocolo</label><select id="agy-as-protocol" data-testid="apiserver_protocol_select" style="' + inputStyle + '">';
  var protos = [
    ['openai_compatible', 'OpenAI-compatível (OpenAI, OpenRouter, DeepSeek, Groq, xAI, Mistral...)'],
    ['anthropic', 'Anthropic Messages (/v1/messages)'],
    ['gemini_rest', 'Google Gemini REST (v1beta)'],
    ['ollama', 'Ollama Local (/api/chat)'],
    ['custom_http', 'HTTP / REST Personalizado']
  ];
  for (var p = 0; p < protos.length; p++) {
    html += '<option value="' + protos[p][0] + '"' + (s.protocol === protos[p][0] ? ' selected' : '') + '>' + escHtml(protos[p][1]) + '</option>';
  }
  html += '</select></div>';
  html += '</div>';

  html += '<div><label class="text-xs block mb-1">URL-base (HTTPS obrigatório para servidores remotos)</label><input type="url" id="agy-as-baseurl" data-testid="apiserver_baseurl_input" value="' + escHtml(s.baseUrl) + '" placeholder="https://api.openai.com/v1" style="' + inputStyle + '" /></div>';

  html += '<div class="flex items-center justify-between pt-1">';
  html += '<button type="button" data-agy-action="toggle-advanced" class="text-xs underline cursor-pointer" style="background:none;border:none;color:#38bdf8;padding:4px 0;">' + (showAdv ? 'Ocultar opções avançadas' : 'Mostrar opções avançadas (endpoints, autenticação, headers, HTTP local)') + '</button>';
  html += '</div>';

  if (showAdv) {
    html += '<div class="space-y-2 pt-1" style="border-top:1px dashed rgba(128,128,128,0.25);padding-top:10px;">';
    html += '<div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:8px;">';
    html += '<div><label class="text-xs block mb-1">Identificador do provedor</label><input type="text" id="agy-as-providerid" value="' + escHtml(s.providerId) + '" placeholder="openai, anthropic, ollama, custom" style="' + inputStyle + '" /></div>';
    html += '<div><label class="text-xs block mb-1">Método de autenticação</label><select id="agy-as-authtype" style="' + inputStyle + '">';
    var auths = [
      ['bearer', 'Bearer Token (Authorization: Bearer ...)'],
      ['header', 'Header customizado (ex.: x-api-key)'],
      ['query', 'Query param (ex.: ?key=...)'],
      ['none', 'Sem autenticação (ex.: Ollama local)']
    ];
    for (var a = 0; a < auths.length; a++) {
      html += '<option value="' + auths[a][0] + '"' + (s.authType === auths[a][0] ? ' selected' : '') + '>' + escHtml(auths[a][1]) + '</option>';
    }
    html += '</select></div>';
    html += '</div>';

    html += '<div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:8px;">';
    html += '<div><label class="text-xs block mb-1">Header de auth (se Header)</label><input type="text" id="agy-as-authheader" value="' + escHtml(s.authHeaderName || 'Authorization') + '" placeholder="x-api-key" style="' + inputStyle + '" /></div>';
    html += '<div><label class="text-xs block mb-1">Query param (se Query)</label><input type="text" id="agy-as-authquery" value="' + escHtml(s.authQueryParam || 'key') + '" placeholder="key" style="' + inputStyle + '" /></div>';
    html += '</div>';

    html += '<div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(180px,1fr));gap:8px;">';
    html += '<div><label class="text-xs block mb-1">Endpoint de chat (opcional)</label><input type="text" id="agy-as-chat-ep" value="' + escHtml(s.chatEndpoint || '') + '" placeholder="/chat/completions" style="' + inputStyle + '" /></div>';
    html += '<div><label class="text-xs block mb-1">Endpoint de modelos (opcional)</label><input type="text" id="agy-as-models-ep" value="' + escHtml(s.modelsEndpoint || '') + '" placeholder="/models" style="' + inputStyle + '" /></div>';
    html += '</div>';

    html += '<div><label class="text-xs block mb-1">Headers customizados (um por linha: Nome: Valor)</label><textarea id="agy-as-headers" rows="2" placeholder="HTTP-Referer: https://antigravity.local" style="' + inputStyle + 'resize:vertical;">' + escHtml(formatHeadersText(s.customHeaders)) + '</textarea></div>';

    html += '<label class="flex items-center gap-2 text-xs cursor-pointer"><input type="checkbox" id="agy-as-localhttp"' + (s.allowLocalHttp ? ' checked' : '') + ' /> Permitir HTTP apenas em rede local / localhost (ex.: Ollama/LM Studio/vLLM local)</label>';
    html += '</div>';
  }

  html += '<div class="flex flex-wrap gap-2 pt-2">';
  html += '<button type="button" data-agy-action="save-server" data-testid="apiserver_save_btn" class="px-3 py-1.5 rounded-lg text-xs font-medium cursor-pointer" style="background:#3b82f6;color:#fff;border:none;">Salvar servidor</button>';
  html += '<button type="button" data-agy-action="save-and-test" data-testid="apiserver_save_test_btn" class="px-3 py-1.5 rounded-lg text-xs font-medium bg-secondary text-secondary-foreground border border-border cursor-pointer">Salvar e testar conexão</button>';
  html += '</div>';
  html += '</div>';
  return html;
}

function renderModelFormHtml(server, editingModel) {
  var m = editingModel || {
    modelId: '',
    displayName: '',
    enabled: true,
    capabilities: {
      text: 'supported',
      streaming: 'unknown',
      imageInput: 'unknown',
      imageAnalysis: 'unknown',
      files: 'unknown',
      toolCalls: 'unknown',
      functionCalling: 'unknown',
      structuredOutputs: 'unknown',
      contextWindow: 0
    }
  };
  var caps = m.capabilities || {};
  var inputStyle = 'width:100%;padding:7px 9px;border-radius:8px;font-size:12px;background:rgba(128,128,128,0.1);color:inherit;border:1px solid rgba(128,128,128,0.28);outline:none;';

  function triSelect(id, label, val) {
    return '<div><label class="text-xs block mb-1">' + escHtml(label) + '</label><select id="' + id + '" style="' + inputStyle + '">'
      + '<option value="unknown"' + (val !== 'supported' && val !== 'unsupported' ? ' selected' : '') + '>Não verificado</option>'
      + '<option value="supported"' + (val === 'supported' ? ' selected' : '') + '>Suportado</option>'
      + '<option value="unsupported"' + (val === 'unsupported' ? ' selected' : '') + '>Não suportado</option>'
      + '</select></div>';
  }

  var html = '<div class="p-3 rounded-lg space-y-2 mt-2" style="background:rgba(59,130,246,0.06);border:1px solid rgba(59,130,246,0.25);">';
  html += '<div class="flex items-center justify-between"><strong class="text-xs">' + (editingModel ? 'Editar modelo' : 'Cadastrar modelo manualmente') + '</strong>'
    + '<button type="button" data-agy-action="close-model-form" class="text-xs px-2 py-0.5 rounded bg-secondary text-secondary-foreground border border-border cursor-pointer">Fechar</button></div>';
  html += '<div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(160px,1fr));gap:8px;">';
  html += '<div><label class="text-xs block mb-1">ID do modelo na API</label><input type="text" id="agy-am-id" data-testid="apiserver_model_id_input" value="' + escHtml(m.modelId) + '"' + (editingModel ? ' readonly' : '') + ' placeholder="Ex.: gpt-4.1, claude-sonnet-4-20250514" style="' + inputStyle + '" /></div>';
  html += '<div><label class="text-xs block mb-1">Nome de exibição</label><input type="text" id="agy-am-name" value="' + escHtml(m.displayName) + '" placeholder="Nome exibido no seletor" style="' + inputStyle + '" /></div>';
  html += '<div><label class="text-xs block mb-1">Janela de contexto (tokens, 0 = desconh.)</label><input type="number" id="agy-am-ctx" value="' + escHtml(caps.contextWindow || 0) + '" min="0" style="' + inputStyle + '" /></div>';
  html += '</div>';

  html += '<div style="display:grid;grid-template-columns:repeat(auto-fit,minmax(130px,1fr));gap:6px;">';
  html += triSelect('agy-am-cap-stream', 'Streaming', caps.streaming);
  html += triSelect('agy-am-cap-img', 'Entrada de imagem', caps.imageInput);
  html += triSelect('agy-am-cap-files', 'Arquivos', caps.files);
  html += triSelect('agy-am-cap-tools', 'Tool calls / Funções', caps.toolCalls);
  html += triSelect('agy-am-cap-struct', 'Saída estruturada', caps.structuredOutputs);
  html += '</div>';

  html += '<div class="flex items-center justify-between pt-1">';
  html += '<label class="text-xs flex items-center gap-2 cursor-pointer"><input type="checkbox" id="agy-am-enabled"' + (m.enabled ? ' checked' : '') + ' /> Habilitar no seletor de modelos do chat</label>';
  html += '<button type="button" data-agy-action="save-model" data-server-id="' + escHtml(server.id) + '" data-testid="apiserver_model_save_btn" class="px-3 py-1 rounded-lg text-xs font-medium cursor-pointer" style="background:#3b82f6;color:#fff;border:none;">Salvar modelo</button>';
  html += '</div></div>';
  return html;
}

function renderServerCardHtml(server) {
  var expanded = !!apiServerUi.expandedServerIds[server.id];
  var testing = !!apiServerUi.busyMap['test_' + server.id];
  var discovering = !!apiServerUi.busyMap['disc_' + server.id];
  var enabledModelsCount = 0;
  var models = server.models || [];
  for (var i = 0; i < models.length; i++) {
    if (models[i].enabled) enabledModelsCount++;
  }

  var html = '<div class="py-3 px-3 space-y-2" data-server-card="' + escHtml(server.id) + '">';
  html += '<div class="flex flex-wrap items-start justify-between gap-2">';
  html += '<div class="flex-1 min-w-[200px] space-y-1">';
  html += '<div class="flex flex-wrap items-center gap-2">';
  html += '<span class="font-medium text-sm">' + escHtml(server.name) + '</span>';
  html += '<span class="text-xs px-2 py-0.5 rounded-full" style="' + statusBadgeStyle(server.status) + '">' + escHtml(server.statusLabel || 'Aguardando teste') + '</span>';
  html += '<span class="text-xs px-2 py-0.5 rounded-full" style="background:rgba(128,128,128,0.14);">' + escHtml(protocolDisplayName(server.protocol)) + '</span>';
  html += '</div>';
  html += '<div class="text-xs text-muted-foreground" style="word-break:break-all;">' + escHtml(server.baseUrl || 'URL-base não configurada')
    + (server.hasApiKey ? ' · Chave: ' + escHtml(server.maskedApiKey) : (server.authType === 'none' ? ' · Sem autenticação' : ' · Sem chave')) + '</div>';
  if (server.statusMessage) {
    html += '<div class="text-xs text-muted-foreground">' + escHtml(server.statusMessage) + '</div>';
  }
  html += '</div>';

  html += '<div class="flex items-center gap-2 shrink-0">';
  html += buildSwitchHtml('agy-srv-sw-' + server.id, 'apiserver_toggle_' + server.id, server.enabled, 'data-agy-action="toggle-server" data-server-id="' + escHtml(server.id) + '"');
  html += '</div>';
  html += '</div>';

  // Action bar
  html += '<div class="flex flex-wrap gap-1.5 pt-1">';
  html += '<button type="button" data-agy-action="test-server" data-server-id="' + escHtml(server.id) + '" class="px-2.5 py-1 rounded-lg text-xs bg-secondary text-secondary-foreground border border-border cursor-pointer"' + (testing ? ' disabled' : '') + '>' + (testing ? 'Testando...' : 'Testar conexão') + '</button>';
  html += '<button type="button" data-agy-action="discover-models" data-server-id="' + escHtml(server.id) + '" class="px-2.5 py-1 rounded-lg text-xs bg-secondary text-secondary-foreground border border-border cursor-pointer"' + (discovering ? ' disabled' : '') + '>' + (discovering ? 'Descobrindo...' : 'Descobrir / Atualizar modelos') + '</button>';
  html += '<button type="button" data-agy-action="toggle-models-list" data-server-id="' + escHtml(server.id) + '" class="px-2.5 py-1 rounded-lg text-xs bg-secondary text-secondary-foreground border border-border cursor-pointer">' + (expanded ? 'Ocultar' : 'Modelos') + ' (' + enabledModelsCount + '/' + models.length + ' ativos)</button>';
  html += '<button type="button" data-agy-action="edit-server" data-server-id="' + escHtml(server.id) + '" class="px-2.5 py-1 rounded-lg text-xs bg-secondary text-secondary-foreground border border-border cursor-pointer">Editar</button>';
  html += '<button type="button" data-agy-action="delete-server" data-server-id="' + escHtml(server.id) + '" class="px-2.5 py-1 rounded-lg text-xs cursor-pointer" style="background:rgba(239,68,68,0.12);color:#ef4444;border:1px solid rgba(239,68,68,0.3);">Remover</button>';
  html += '</div>';

  if (expanded) {
    html += '<div class="pt-2 space-y-2" style="border-top:1px solid rgba(128,128,128,0.18);">';
    html += '<div class="flex items-center justify-between">';
    html += '<span class="text-xs font-medium text-muted-foreground">Modelos cadastrados neste servidor</span>';
    html += '<button type="button" data-agy-action="open-model-form" data-server-id="' + escHtml(server.id) + '" data-testid="apiserver_add_model_btn" class="px-2.5 py-1 rounded-lg text-xs font-medium cursor-pointer" style="background:rgba(59,130,246,0.15);color:#38bdf8;border:1px solid rgba(59,130,246,0.35);">+ Adicionar modelo manual</button>';
    html += '</div>';

    if (apiServerUi.modelFormServerId === server.id) {
      var editingModel = null;
      if (apiServerUi.editingModelId) {
        for (var em = 0; em < models.length; em++) {
          if (models[em].modelId === apiServerUi.editingModelId) editingModel = models[em];
        }
      }
      html += renderModelFormHtml(server, editingModel);
    }

    if (models.length === 0) {
      html += '<div class="text-xs text-muted-foreground py-2">Nenhum modelo listado ainda. Clique em "Descobrir / Atualizar modelos" ou cadastre manualmente.</div>';
    } else {
      for (var mIdx = 0; mIdx < models.length; mIdx++) {
        var m = models[mIdx];
        var mBusy = !!apiServerUi.busyMap['mtest_' + server.id + '::' + m.modelId];
        var caps = m.capabilities || {};
        html += '<div class="p-2.5 rounded-lg space-y-1.5" style="background:rgba(128,128,128,0.06);border:1px solid rgba(128,128,128,0.16);">';
        html += '<div class="flex items-center justify-between gap-2">';
        html += '<div class="min-w-0 flex-1">';
        html += '<div class="text-xs font-medium truncate">' + escHtml(m.displayName) + ' <span class="text-muted-foreground font-normal">(' + escHtml(m.modelId) + ')</span></div>';
        html += '<div class="flex flex-wrap gap-1 mt-1">';
        html += '<span class="text-[11px] px-1.5 py-0.5 rounded" style="background:rgba(128,128,128,0.14);">' + (m.discovered ? 'Descoberto' : 'Manual') + '</span>';
        if (m.tested) {
          html += '<span class="text-[11px] px-1.5 py-0.5 rounded" style="' + (m.accessible === 'supported' ? 'background:rgba(16,185,129,0.16);color:#10b981;' : 'background:rgba(239,68,68,0.16);color:#ef4444;') + '">' + (m.accessible === 'supported' ? 'Acessível (Testado)' : 'Falhou no teste') + '</span>';
        }
        if (caps.contextWindow > 0) {
          html += '<span class="text-[11px] px-1.5 py-0.5 rounded" style="background:rgba(128,128,128,0.14);">Contexto: ' + Math.round(caps.contextWindow / 1000) + 'k</span>';
        }
        html += '<span class="text-[11px] px-1.5 py-0.5 rounded" style="background:rgba(128,128,128,0.12);">Stream: ' + capLabel(caps.streaming) + '</span>';
        html += '<span class="text-[11px] px-1.5 py-0.5 rounded" style="background:rgba(128,128,128,0.12);">Imagem: ' + capLabel(caps.imageInput) + '</span>';
        html += '</div>';
        if (m.lastError) {
          html += '<div class="text-[11px] mt-1" style="color:#ef4444;">' + escHtml(m.lastError) + '</div>';
        }
        html += '</div>';
        html += buildSwitchHtml('agy-mod-sw-' + server.id + '-' + mIdx, 'apiserver_model_toggle_' + m.modelId, m.enabled, 'data-agy-action="toggle-model" data-server-id="' + escHtml(server.id) + '" data-model-id="' + escHtml(m.modelId) + '"');
        html += '</div>';

        html += '<div class="flex flex-wrap gap-1.5">';
        html += '<button type="button" data-agy-action="test-model" data-server-id="' + escHtml(server.id) + '" data-model-id="' + escHtml(m.modelId) + '" class="px-2 py-0.5 rounded text-[11px] bg-secondary text-secondary-foreground border border-border cursor-pointer"' + (mBusy ? ' disabled' : '') + '>' + (mBusy ? 'Testando...' : 'Testar modelo') + '</button>';
        html += '<button type="button" data-agy-action="edit-model" data-server-id="' + escHtml(server.id) + '" data-model-id="' + escHtml(m.modelId) + '" class="px-2 py-0.5 rounded text-[11px] bg-secondary text-secondary-foreground border border-border cursor-pointer">Editar</button>';
        html += '<button type="button" data-agy-action="delete-model" data-server-id="' + escHtml(server.id) + '" data-model-id="' + escHtml(m.modelId) + '" class="px-2 py-0.5 rounded text-[11px] cursor-pointer" style="background:rgba(239,68,68,0.12);color:#ef4444;border:1px solid rgba(239,68,68,0.3);">Remover</button>';
        html += '</div>';
        html += '</div>';
      }
    }
    html += '</div>';
  }

  html += '</div>';
  return html;
}

function renderFallbackSectionHtml() {
  var enabled = !!apiServerState.autoFallbackEnabled;
  var order = apiServerState.fallbackOrder || [];
  var allModels = apiServerState.selectorModels || [];

  var html = '<div class="py-3 px-3 space-y-2">';
  html += '<div class="flex items-center justify-between gap-3">';
  html += '<div class="flex-1"><div class="text-sm font-medium">Fallback automático opcional</div>'
    + '<div class="text-xs text-muted-foreground">Desativado por padrão. Quando ativado, tenta automaticamente o próximo modelo habilitado na ordem definida se ocorrer erro de cota, limite ou indisponibilidade.</div></div>';
  html += buildSwitchHtml('agy-apiserver-fallback-sw', 'apiserver_fallback_toggle', enabled, 'data-agy-action="toggle-fallback"');
  html += '</div>';

  if (enabled) {
    html += '<div class="space-y-1.5 pt-1">';
    if (order.length === 0) {
      html += '<div class="text-xs text-muted-foreground">Nenhum modelo na fila de fallback ainda. Adicione modelos habilitados abaixo.</div>';
    } else {
      for (var i = 0; i < order.length; i++) {
        var ref = order[i];
        var label = ref;
        for (var j = 0; j < allModels.length; j++) {
          if (allModels[j].ref === ref) {
            label = allModels[j].displayName + ' (' + allModels[j].serverName + ')';
            break;
          }
        }
        html += '<div class="flex items-center justify-between gap-2 px-2.5 py-1.5 rounded-lg text-xs" style="background:rgba(128,128,128,0.08);">';
        html += '<span>' + (i + 1) + '. ' + escHtml(label) + '</span>';
        html += '<div class="flex gap-1">';
        if (i > 0) html += '<button type="button" data-agy-action="fb-up" data-idx="' + i + '" class="px-1.5 py-0.5 rounded bg-secondary border border-border cursor-pointer">↑</button>';
        if (i < order.length - 1) html += '<button type="button" data-agy-action="fb-down" data-idx="' + i + '" class="px-1.5 py-0.5 rounded bg-secondary border border-border cursor-pointer">↓</button>';
        html += '<button type="button" data-agy-action="fb-remove" data-idx="' + i + '" class="px-1.5 py-0.5 rounded cursor-pointer" style="color:#ef4444;">✕</button>';
        html += '</div></div>';
      }
    }

    var availableToAdd = [];
    for (var k = 0; k < allModels.length; k++) {
      if (order.indexOf(allModels[k].ref) === -1) availableToAdd.push(allModels[k]);
    }
    if (availableToAdd.length > 0) {
      html += '<div class="flex gap-2 pt-1">';
      html += '<select id="agy-fb-add-select" class="flex-1 px-2 py-1 rounded-lg text-xs bg-secondary text-secondary-foreground border border-border">';
      for (var m = 0; m < availableToAdd.length; m++) {
        html += '<option value="' + escHtml(availableToAdd[m].ref) + '">' + escHtml(availableToAdd[m].displayName + ' · ' + availableToAdd[m].serverName) + '</option>';
      }
      html += '</select>';
      html += '<button type="button" data-agy-action="fb-add" class="px-2.5 py-1 rounded-lg text-xs bg-secondary text-secondary-foreground border border-border cursor-pointer">Adicionar</button>';
      html += '</div>';
    }
    html += '</div>';
  }
  html += '</div>';
  return html;
}

function findServerById(id) {
  var list = apiServerState.servers || [];
  for (var i = 0; i < list.length; i++) {
    if (list[i].id === id) return list[i];
  }
  return null;
}

function collectServerFormPayload(existingId) {
  var keyEl = document.getElementById('agy-as-apikey');
  var nameEl = document.getElementById('agy-as-name');
  var protoEl = document.getElementById('agy-as-protocol');
  var urlEl = document.getElementById('agy-as-baseurl');
  var provEl = document.getElementById('agy-as-providerid');
  var authEl = document.getElementById('agy-as-authtype');
  var authHdrEl = document.getElementById('agy-as-authheader');
  var authQEl = document.getElementById('agy-as-authquery');
  var chatEpEl = document.getElementById('agy-as-chat-ep');
  var modEpEl = document.getElementById('agy-as-models-ep');
  var hdrsEl = document.getElementById('agy-as-headers');
  var localEl = document.getElementById('agy-as-localhttp');

  var payload = {
    id: existingId || '',
    name: nameEl ? nameEl.value.trim() : '',
    protocol: protoEl ? protoEl.value : 'openai_compatible',
    baseUrl: urlEl ? urlEl.value.trim() : ''
  };
  if (keyEl && keyEl.value.trim()) {
    payload.apiKey = keyEl.value.trim();
  }
  if (provEl) payload.providerId = provEl.value.trim();
  if (authEl) payload.authType = authEl.value;
  if (authHdrEl) payload.authHeaderName = authHdrEl.value.trim();
  if (authQEl) payload.authQueryParam = authQEl.value.trim();
  if (chatEpEl) payload.chatEndpoint = chatEpEl.value.trim();
  if (modEpEl) payload.modelsEndpoint = modEpEl.value.trim();
  if (hdrsEl) payload.customHeaders = parseHeadersText(hdrsEl.value);
  if (localEl) payload.allowLocalHttp = !!localEl.checked;
  return payload;
}

function bindApiServerSectionEvents(sec) {
  if (sec.getAttribute('data-agy-bound') === '1') return;
  sec.setAttribute('data-agy-bound', '1');

  sec.addEventListener('input', function(e) {
    if (e.target && (e.target.id === 'agy-as-apikey' || e.target.id === 'agy-as-baseurl')) {
      var keyEl = document.getElementById('agy-as-apikey');
      var urlEl = document.getElementById('agy-as-baseurl');
      var hintEl = document.getElementById('agy-as-detect-hint');
      var keyVal = keyEl ? keyEl.value.trim() : '';
      var urlVal = urlEl ? urlEl.value.trim() : '';
      if (!keyVal && !urlVal) {
        if (hintEl) hintEl.textContent = '';
        return;
      }
      var det = parseJsonSafe(apiServerBridgeCall('apiServerDetectProvider', [keyVal, urlVal]), null);
      if (det && hintEl) {
        apiServerUi.lastDetection = det;
        var detName = det.suggestedName || det.displayName || 'Servidor Personalizado';
        var detUrl = det.baseUrl || det.suggestedBaseUrl || '';
        hintEl.textContent = 'Detecção local (' + det.confidence + '): ' + detName + ' — ' + det.note;
        var nameEl = document.getElementById('agy-as-name');
        var protoEl = document.getElementById('agy-as-protocol');
        var provEl = document.getElementById('agy-as-providerid');
        var authEl = document.getElementById('agy-as-authtype');
        var authHdrEl = document.getElementById('agy-as-authheader');
        var chatEpEl = document.getElementById('agy-as-chat-ep');
        var modEpEl = document.getElementById('agy-as-models-ep');
        if (det.detected) {
          if (nameEl && !nameEl.value.trim()) nameEl.value = detName;
          if (protoEl && det.protocol) protoEl.value = det.protocol;
          if (urlEl && !urlEl.value.trim() && detUrl) urlEl.value = detUrl;
          if (provEl && det.providerId) provEl.value = det.providerId;
          if (authEl && det.authType) authEl.value = det.authType;
          if (authHdrEl && det.authHeaderName) authHdrEl.value = det.authHeaderName;
          if (chatEpEl && !chatEpEl.value.trim() && det.chatEndpoint) chatEpEl.value = det.chatEndpoint;
          if (modEpEl && !modEpEl.value.trim() && det.modelsEndpoint) modEpEl.value = det.modelsEndpoint;
        }
      }
    }
  });

  sec.addEventListener('click', function(e) {
    var btn = e.target && e.target.closest ? e.target.closest('[data-agy-action]') : null;
    if (!btn) return;
    var act = btn.getAttribute('data-agy-action');
    var serverId = btn.getAttribute('data-server-id') || '';
    var modelId = btn.getAttribute('data-model-id') || '';

    if (act === 'open-new-form') {
      apiServerUi.showForm = true;
      apiServerUi.editingServerId = '';
      apiServerUi.advancedOpen = false;
      apiServerUi.toastMessage = '';
      renderSettingsApiServerSection();
      return;
    }
    if (act === 'close-form') {
      apiServerUi.showForm = false;
      apiServerUi.editingServerId = '';
      renderSettingsApiServerSection();
      return;
    }
    if (act === 'toggle-advanced') {
      apiServerUi.advancedOpen = !apiServerUi.advancedOpen;
      renderSettingsApiServerSection();
      return;
    }
    if (act === 'edit-server') {
      apiServerUi.showForm = true;
      apiServerUi.editingServerId = serverId;
      apiServerUi.advancedOpen = true;
      renderSettingsApiServerSection();
      return;
    }
    if (act === 'save-server' || act === 'save-and-test') {
      var payload = collectServerFormPayload(apiServerUi.editingServerId);
      var res = parseJsonSafe(apiServerBridgeCall('apiServerSaveServer', [JSON.stringify(payload)]), { ok: false, error: 'Falha na ponte nativa' });
      if (!res.ok) {
        apiServerUi.toastMessage = res.error || 'Erro ao salvar servidor.';
        apiServerUi.toastType = 'error';
        renderSettingsApiServerSection();
        return;
      }
      if (res.state) apiServerState = res.state;
      apiServerUi.showForm = false;
      apiServerUi.editingServerId = '';
      apiServerUi.expandedServerIds[res.serverId] = true;
      apiServerUi.toastMessage = 'Servidor salvo com credencial criptografada.';
      apiServerUi.toastType = 'success';
      if (act === 'save-and-test' && res.serverId) {
        apiServerUi.busyMap['test_' + res.serverId] = true;
        apiServerBridgeCall('apiServerTestServer', [res.serverId, 'req_' + Date.now()]);
      }
      renderSettingsApiServerSection();
      notifyApiServerListeners({ type: 'state_updated', state: apiServerState });
      return;
    }
    if (act === 'delete-server') {
      var srv = findServerById(serverId);
      if (typeof window.confirm === 'function' && !window.confirm('Remover o servidor "' + (srv ? srv.name : serverId) + '"?\nAs chaves armazenadas serão apagadas imediatamente. Seu histórico de conversas será preservado.')) {
        return;
      }
      var dres = parseJsonSafe(apiServerBridgeCall('apiServerDeleteServer', [serverId]), {});
      if (dres.state) apiServerState = dres.state;
      apiServerUi.toastMessage = 'Servidor e credenciais removidos. Histórico de conversas preservado.';
      apiServerUi.toastType = 'info';
      renderSettingsApiServerSection();
      notifyApiServerListeners({ type: 'state_updated', state: apiServerState });
      return;
    }
    if (act === 'toggle-server') {
      var target = findServerById(serverId);
      if (!target) return;
      var tres = parseJsonSafe(apiServerBridgeCall('apiServerToggleServer', [serverId, !target.enabled]), {});
      if (tres.state) apiServerState = tres.state;
      renderSettingsApiServerSection();
      notifyApiServerListeners({ type: 'state_updated', state: apiServerState });
      return;
    }
    if (act === 'test-server') {
      apiServerUi.busyMap['test_' + serverId] = true;
      renderSettingsApiServerSection();
      apiServerBridgeCall('apiServerTestServer', [serverId, 'req_' + Date.now()]);
      return;
    }
    if (act === 'discover-models') {
      apiServerUi.busyMap['disc_' + serverId] = true;
      apiServerUi.expandedServerIds[serverId] = true;
      renderSettingsApiServerSection();
      apiServerBridgeCall('apiServerDiscoverModels', [serverId, 'req_' + Date.now()]);
      return;
    }
    if (act === 'toggle-models-list') {
      apiServerUi.expandedServerIds[serverId] = !apiServerUi.expandedServerIds[serverId];
      renderSettingsApiServerSection();
      return;
    }
    if (act === 'open-model-form') {
      apiServerUi.modelFormServerId = serverId;
      apiServerUi.editingModelId = '';
      renderSettingsApiServerSection();
      return;
    }
    if (act === 'edit-model') {
      apiServerUi.modelFormServerId = serverId;
      apiServerUi.editingModelId = modelId;
      renderSettingsApiServerSection();
      return;
    }
    if (act === 'close-model-form') {
      apiServerUi.modelFormServerId = '';
      apiServerUi.editingModelId = '';
      renderSettingsApiServerSection();
      return;
    }
    if (act === 'save-model') {
      var mId = (document.getElementById('agy-am-id') || {}).value || '';
      var mName = (document.getElementById('agy-am-name') || {}).value || '';
      var mCtx = parseInt((document.getElementById('agy-am-ctx') || {}).value || '0', 10) || 0;
      var mEn = !!(document.getElementById('agy-am-enabled') || {}).checked;
      var imgState = (document.getElementById('agy-am-cap-img') || {}).value || 'unknown';
      var toolState = (document.getElementById('agy-am-cap-tools') || {}).value || 'unknown';
      var mPayload = {
        modelId: mId.trim(),
        displayName: mName.trim() || mId.trim(),
        enabled: mEn,
        capabilities: {
          text: 'supported',
          streaming: (document.getElementById('agy-am-cap-stream') || {}).value || 'unknown',
          imageInput: imgState,
          imageAnalysis: imgState,
          files: (document.getElementById('agy-am-cap-files') || {}).value || 'unknown',
          toolCalls: toolState,
          functionCalling: toolState,
          structuredOutputs: (document.getElementById('agy-am-cap-struct') || {}).value || 'unknown',
          contextWindow: mCtx
        }
      };
      var mres = parseJsonSafe(apiServerBridgeCall('apiServerUpsertModel', [serverId, JSON.stringify(mPayload)]), { ok: false });
      if (!mres.ok) {
        apiServerUi.toastMessage = mres.error || 'Erro ao salvar modelo.';
        apiServerUi.toastType = 'error';
      } else {
        if (mres.state) apiServerState = mres.state;
        apiServerUi.modelFormServerId = '';
        apiServerUi.editingModelId = '';
        apiServerUi.toastMessage = 'Modelo salvo com sucesso.';
        apiServerUi.toastType = 'success';
      }
      renderSettingsApiServerSection();
      notifyApiServerListeners({ type: 'state_updated', state: apiServerState });
      return;
    }
    if (act === 'toggle-model') {
      var srv2 = findServerById(serverId);
      if (!srv2) return;
      var curEn = false;
      for (var mi = 0; mi < (srv2.models || []).length; mi++) {
        if (srv2.models[mi].modelId === modelId) { curEn = !!srv2.models[mi].enabled; break; }
      }
      var tmRes = parseJsonSafe(apiServerBridgeCall('apiServerToggleModel', [serverId, modelId, !curEn]), {});
      if (tmRes.state) apiServerState = tmRes.state;
      renderSettingsApiServerSection();
      notifyApiServerListeners({ type: 'state_updated', state: apiServerState });
      return;
    }
    if (act === 'delete-model') {
      var dmRes = parseJsonSafe(apiServerBridgeCall('apiServerDeleteModel', [serverId, modelId]), {});
      if (dmRes.state) apiServerState = dmRes.state;
      renderSettingsApiServerSection();
      notifyApiServerListeners({ type: 'state_updated', state: apiServerState });
      return;
    }
    if (act === 'test-model') {
      apiServerUi.busyMap['mtest_' + serverId + '::' + modelId] = true;
      renderSettingsApiServerSection();
      apiServerBridgeCall('apiServerTestModel', [serverId, modelId, 'req_' + Date.now()]);
      return;
    }
    if (act === 'toggle-fallback') {
      var nextFb = !apiServerState.autoFallbackEnabled;
      var fbRes = parseJsonSafe(apiServerBridgeCall('apiServerSetFallback', [nextFb, JSON.stringify(apiServerState.fallbackOrder || [])]), {});
      if (fbRes.state) apiServerState = fbRes.state;
      renderSettingsApiServerSection();
      return;
    }
    if (act === 'fb-add') {
      var sel = document.getElementById('agy-fb-add-select');
      if (!sel || !sel.value) return;
      var nextOrder = (apiServerState.fallbackOrder || []).slice();
      if (nextOrder.indexOf(sel.value) === -1) nextOrder.push(sel.value);
      var r1 = parseJsonSafe(apiServerBridgeCall('apiServerSetFallback', [!!apiServerState.autoFallbackEnabled, JSON.stringify(nextOrder)]), {});
      if (r1.state) apiServerState = r1.state;
      renderSettingsApiServerSection();
      return;
    }
    if (act === 'fb-remove' || act === 'fb-up' || act === 'fb-down') {
      var idx = parseInt(btn.getAttribute('data-idx'), 10);
      var arr = (apiServerState.fallbackOrder || []).slice();
      if (act === 'fb-remove') arr.splice(idx, 1);
      else if (act === 'fb-up' && idx > 0) { var t1 = arr[idx - 1]; arr[idx - 1] = arr[idx]; arr[idx] = t1; }
      else if (act === 'fb-down' && idx < arr.length - 1) { var t2 = arr[idx + 1]; arr[idx + 1] = arr[idx]; arr[idx] = t2; }
      var r2 = parseJsonSafe(apiServerBridgeCall('apiServerSetFallback', [!!apiServerState.autoFallbackEnabled, JSON.stringify(arr)]), {});
      if (r2.state) apiServerState = r2.state;
      renderSettingsApiServerSection();
      return;
    }
  });
}

function renderSettingsApiServerSection(explicitContainer) {
  if (typeof document === 'undefined') return;
  var container = explicitContainer || document.getElementById('agy-apiserver-dedicated-mount') || document.getElementById('agy-application-settings-anchor');
  if (!container) return;

  refreshApiServerState();

  var sec = document.getElementById('agy-settings-apiserver-section');
  if (!sec) {
    sec = document.createElement('div');
    sec.id = 'agy-settings-apiserver-section';
    sec.className = 'space-y-2';
    sec.setAttribute('data-testid', 'apiserver_settings_section');
  }
  if (sec.parentElement !== container) {
    var langSec = document.getElementById('agy-settings-language-section');
    if (langSec && langSec.parentElement === container) {
      container.insertBefore(sec, langSec.nextSibling);
    } else {
      container.insertBefore(sec, container.firstChild);
    }
  }
  bindApiServerSectionEvents(sec);

  var servers = apiServerState.servers || [];
  var html = '<div class="flex items-center justify-between gap-2">';
  html += '<div><h3 class="m-0 font-medium text-base">APIServer</h3>'
    + '<p class="text-xs text-muted-foreground m-0">Configure provedores de IA externos (OpenAI, Anthropic, OpenRouter, Gemini REST, Ollama, DeepSeek, Groq e servidores personalizados) com chaves criptografadas.</p></div>';
  if (!apiServerUi.showForm) {
    html += '<button type="button" data-agy-action="open-new-form" data-testid="apiserver_add_server_btn" class="px-3 py-1.5 rounded-full text-xs font-medium cursor-pointer shrink-0" style="background:#3b82f6;color:#fff;border:none;">+ Novo servidor</button>';
  }
  html += '</div>';

  if (apiServerUi.toastMessage) {
    var tBg = apiServerUi.toastType === 'error'
      ? 'background:rgba(239,68,68,0.14);color:#ef4444;border:1px solid rgba(239,68,68,0.35);'
      : (apiServerUi.toastType === 'warning'
        ? 'background:rgba(245,158,11,0.14);color:#f59e0b;border:1px solid rgba(245,158,11,0.35);'
        : 'background:rgba(16,185,129,0.14);color:#10b981;border:1px solid rgba(16,185,129,0.35);');
    html += '<div class="px-3 py-2 rounded-lg text-xs" style="' + tBg + '">' + escHtml(apiServerUi.toastMessage) + '</div>';
  }

  html += '<div class="agy-card bg-transparent rounded-xl border border-border overflow-hidden divide-y divide-border">';
  if (apiServerUi.showForm) {
    var editing = apiServerUi.editingServerId ? findServerById(apiServerUi.editingServerId) : null;
    html += renderServerFormHtml(editing);
  }
  if (servers.length === 0 && !apiServerUi.showForm) {
    html += '<div class="py-4 px-3 text-xs text-muted-foreground">Nenhum servidor externo configurado. O Gemini nativo do AntiGravity continua preservado. Clique em "+ Novo servidor" para adicionar uma chave de API ou servidor local.</div>';
  } else {
    for (var i = 0; i < servers.length; i++) {
      html += renderServerCardHtml(servers[i]);
    }
  }
  html += renderFallbackSectionHtml();
  html += '</div>';

  sec.innerHTML = html;
}

window.__agApiServer = {
  getState: function() { return refreshApiServerState(); },
  renderSettings: renderSettingsApiServerSection,
  subscribe: function(fn) {
    if (typeof fn === 'function' && apiServerListeners.indexOf(fn) === -1) {
      apiServerListeners.push(fn);
    }
  },
  unsubscribe: function(fn) {
    var i = apiServerListeners.indexOf(fn);
    if (i >= 0) apiServerListeners.splice(i, 1);
  },
  setActiveModel: function(modelRef, conversationId) {
    var res = parseJsonSafe(apiServerBridgeCall('apiServerSetActiveModel', [modelRef, conversationId || '']), {});
    if (res.state) apiServerState = res.state;
    notifyApiServerListeners({ type: 'state_updated', state: apiServerState });
    return res;
  },
  listConversations: function() {
    return parseJsonSafe(apiServerBridgeCall('apiServerListConversations', []), []);
  },
  createConversation: function(title, systemInstruction, initialModelRef) {
    return parseJsonSafe(apiServerBridgeCall('apiServerCreateConversation', [title || 'Nova conversa', systemInstruction || '', initialModelRef || apiServerState.activeModelRef]), null);
  },
  getConversation: function(id) {
    return parseJsonSafe(apiServerBridgeCall('apiServerGetConversation', [id]), null);
  },
  deleteConversation: function(id) {
    return parseJsonSafe(apiServerBridgeCall('apiServerDeleteConversation', [id]), { ok: false });
  },
  updateSystemInstruction: function(id, text) {
    return parseJsonSafe(apiServerBridgeCall('apiServerUpdateSystemInstruction', [id, text || '']), { ok: false });
  },
  sendChat: function(payload) {
    return parseJsonSafe(apiServerBridgeCall('apiServerSendChat', [JSON.stringify(payload || {})]), { ok: false });
  },
  cancelChat: function(requestId) {
    return !!apiServerBridgeCall('apiServerCancelChat', [requestId]);
  }
};

refreshApiServerState();
