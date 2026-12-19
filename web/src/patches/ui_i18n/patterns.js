/**
 * patches/ui_i18n/patterns.js - comprehensive dynamic template patterns
 * (ES, RU, AR, ZH-CN, ZH-TW) covering interpolated strings (${...}), dynamic
 * server quota refresh timers, and model thinking effort suffixes.
 */

function ruPlural(n, one, few, many) {
  var num = Math.abs(parseInt(n, 10)) || 0;
  var mod100 = num % 100;
  var mod10 = num % 10;
  if (mod100 >= 11 && mod100 <= 19) return many;
  if (mod10 === 1) return one;
  if (mod10 >= 2 && mod10 <= 4) return few;
  return many;
}

function translateEffortWord(lvl, lang) {
  var k = String(lvl || '').trim().toLowerCase();
  if (lang === 'es') {
    if (k === 'extra high') return 'Muy alto';
    if (k === 'high') return 'Alto';
    if (k === 'medium') return 'Medio';
    if (k === 'low') return 'Bajo';
  } else if (lang === 'ru') {
    if (k === 'extra high') return 'Макс.';
    if (k === 'high') return 'Высокий';
    if (k === 'medium') return 'Средний';
    if (k === 'low') return 'Низкий';
  } else if (lang === 'ar') {
    if (k === 'extra high') return 'فائق جدًا';
    if (k === 'high') return 'مرتفع';
    if (k === 'medium') return 'متوسط';
    if (k === 'low') return 'منخفض';
  } else if (lang === 'zh-cn' || lang === 'zh-tw') {
    if (k === 'extra high') return '超高';
    if (k === 'high') return '高';
    if (k === 'medium') return '中';
    if (k === 'low') return '低';
  }
  return lvl;
}

function translateQuotaPeriod(period, lang) {
  var p = String(period || '').trim().toLowerCase();
  var hMatch = p.match(/^(\d+)[ -]?hour$/);
  if (p === 'five-hour' || p === 'five hour') hMatch = [p, '5'];
  if (lang === 'es') {
    if (p === 'weekly') return 'semanal';
    if (p === 'daily') return 'diario';
    if (p === 'monthly') return 'mensual';
    if (p === 'hourly') return 'por hora';
    if (hMatch) return 'de ' + hMatch[1] + ' horas';
  } else if (lang === 'ru') {
    if (p === 'weekly') return 'недельного';
    if (p === 'daily') return 'дневного';
    if (p === 'monthly') return 'месячного';
    if (p === 'hourly') return 'часового';
    if (hMatch) return hMatch[1] + '-часового';
  } else if (lang === 'ar') {
    if (p === 'weekly') return 'الأسبوعي';
    if (p === 'daily') return 'اليومي';
    if (p === 'monthly') return 'الشهري';
    if (p === 'hourly') return 'الساعي';
    if (hMatch) return 'الـ ' + hMatch[1] + ' ساعات';
  } else if (lang === 'zh-cn') {
    if (p === 'weekly') return '每周';
    if (p === 'daily') return '每日';
    if (p === 'monthly') return '每月';
    if (p === 'hourly') return '每小时';
    if (hMatch) return ' ' + hMatch[1] + ' 小时';
  } else if (lang === 'zh-tw') {
    if (p === 'weekly') return '每週';
    if (p === 'daily') return '每日';
    if (p === 'monthly') return '每月';
    if (p === 'hourly') return '每小時';
    if (hMatch) return ' ' + hMatch[1] + ' 小時';
  }
  return period;
}

function translateQuotaDuration(dur, lang) {
  var s = String(dur || '').trim();
  if (!s) return s;
  if (lang === 'es') {
    if (/^less than a minute$/i.test(s)) return 'menos de un minuto';
    return s
      .replace(/(\d+)\s+days?/gi, function(_, n) { return n + (n === '1' ? ' día' : ' días'); })
      .replace(/(\d+)\s+hours?/gi, function(_, n) { return n + (n === '1' ? ' hora' : ' horas'); })
      .replace(/(\d+)\s+minutes?/gi, function(_, n) { return n + (n === '1' ? ' minuto' : ' minutos'); })
      .replace(/(\d+)\s+seconds?/gi, function(_, n) { return n + (n === '1' ? ' segundo' : ' segundos'); })
      .replace(/\s+and\s+/gi, ' y ');
  }
  if (lang === 'ru') {
    if (/^less than a minute$/i.test(s)) return 'менее минуты';
    return s
      .replace(/(\d+)\s+days?/gi, function(_, n) { return n + ' ' + ruPlural(n, 'день', 'дня', 'дней'); })
      .replace(/(\d+)\s+hours?/gi, function(_, n) { return n + ' ' + ruPlural(n, 'час', 'часа', 'часов'); })
      .replace(/(\d+)\s+minutes?/gi, function(_, n) { return n + ' ' + ruPlural(n, 'минуту', 'минуты', 'минут'); })
      .replace(/(\d+)\s+seconds?/gi, function(_, n) { return n + ' ' + ruPlural(n, 'секунду', 'секунды', 'секунд'); })
      .replace(/\s+and\s+/gi, ' и ');
  }
  if (lang === 'ar') {
    if (/^less than a minute$/i.test(s)) return 'أقل من دقيقة';
    return s
      .replace(/(\d+)\s+days?/gi, function(_, n) { return n + (n === '1' ? ' يوم' : ' أيام'); })
      .replace(/(\d+)\s+hours?/gi, function(_, n) { return n + (n === '1' ? ' ساعة' : ' ساعات'); })
      .replace(/(\d+)\s+minutes?/gi, function(_, n) { return n + (n === '1' ? ' دقيقة' : ' دقائق'); })
      .replace(/(\d+)\s+seconds?/gi, function(_, n) { return n + (n === '1' ? ' ثانية' : ' ثوانٍ'); })
      .replace(/,\s*/g, ' و')
      .replace(/\s+and\s+/gi, ' و');
  }
  if (lang === 'zh-cn') {
    if (/^less than a minute$/i.test(s)) return '不到 1 分钟';
    return s
      .replace(/(\d+)\s+days?/gi, '$1 天')
      .replace(/(\d+)\s+hours?/gi, '$1 小时')
      .replace(/(\d+)\s+minutes?/gi, '$1 分钟')
      .replace(/(\d+)\s+seconds?/gi, '$1 秒')
      .replace(/,\s*/g, ' ')
      .replace(/\s+and\s+/gi, ' ');
  }
  if (lang === 'zh-tw') {
    if (/^less than a minute$/i.test(s)) return '不到 1 分鐘';
    return s
      .replace(/(\d+)\s+days?/gi, '$1 天')
      .replace(/(\d+)\s+hours?/gi, '$1 小時')
      .replace(/(\d+)\s+minutes?/gi, '$1 分鐘')
      .replace(/(\d+)\s+seconds?/gi, '$1 秒')
      .replace(/,\s*/g, ' ')
      .replace(/\s+and\s+/gi, ' ');
  }
  return s;
}

var PATTERNS_ES = [
  // Quota & Model Effort Suffixes
  [/^((?:Gemini|Claude|GPT|Orchestrator)[0-9A-Za-z .()+-]*?)\s+(Extra High|High|Medium|Low)(\s*·\s*.+)?$/i, function(_, mdl, lvl, tail) {
    return mdl + ' ' + translateEffortWord(lvl, 'es') + (tail || '');
  }],
  [/^(Extra High|High|Medium|Low)(\s*·\s*.+)$/i, function(_, lvl, tail) {
    return translateEffortWord(lvl, 'es') + tail;
  }],
  [/^Select model, current:\s*(.+)$/i, function(_, cur) {
    return 'Seleccionar modelo, actual: ' + translateStringForLang(cur, 'es');
  }],
  [/^(\d+)[ -]Hour Limit Remaining$/i, 'Límite de $1 horas restante'],
  [/^You have used some of your (.+?) limit, it will (?:fully )?refresh in (.+)\.$/i, function(_, per, dur) {
    return 'Has usado parte de tu límite ' + translateQuotaPeriod(per, 'es') + '; se restablecerá por completo en ' + translateQuotaDuration(dur, 'es') + '.';
  }],
  [/^You have (?:reached|used all of|exhausted) your (.+?) limit, it will (?:fully )?refresh in (.+)\.$/i, function(_, per, dur) {
    return 'Has alcanzado tu límite ' + translateQuotaPeriod(per, 'es') + '; se restablecerá por completo en ' + translateQuotaDuration(dur, 'es') + '.';
  }],
  [/^You haven't used any of your (.+?) limit\.?$/i, function(_, per) {
    return 'Aún no has usado tu límite ' + translateQuotaPeriod(per, 'es') + '.';
  }],
  [/^(?:Fully )?[Rr]efreshes in (.+?)\.?$/, function(_, dur) {
    return 'Se restablece en ' + translateQuotaDuration(dur, 'es');
  }],
  [/^[Rr]esets in (.+?)\.?$/, function(_, dur) {
    return 'Se reinicia en ' + translateQuotaDuration(dur, 'es');
  }],

  // App, OTA & Backup
  [/^Manage (.+) app settings\.$/, 'Administra los ajustes de la aplicación $1.'],
  [/^Update v([0-9A-Za-z._-]+) is ready$/, 'La actualización v$1 está lista'],
  [/^Update v([0-9A-Za-z._-]+) ready$/, 'Actualización v$1 lista'],
  [/^Update v([0-9A-Za-z._-]+) is downloaded and ready to install\.$/, 'La actualización v$1 está descargada y lista para instalar.'],
  [/^Downloading update(?: v([0-9A-Za-z._-]+))? in background…$/, function(_, v) {
    return 'Descargando actualización' + (v ? ' v' + v : '') + ' en segundo plano…';
  }],
  [/^Conversations & Artifacts \((.+)\)$/, 'Conversaciones y artefactos ($1)'],
  [/^Skills, Rules & Plugins \((.+)\)$/, 'Skills, reglas y plugins ($1)'],
  [/^Projects & Settings \((.+)\)$/, 'Proyectos y ajustes ($1)'],
  [/^Selected: (.+) uncompressed \((\d+) files\) · compressed into \.zip on save\.$/, 'Seleccionado: $1 sin comprimir ($2 archivos) · se comprime en .zip al guardar.'],
  [/^Exporting backup \((\d+)%\)…$/, 'Exportando copia de seguridad ($1%)…'],
  [/^Restoring backup \((\d+)%\)…$/, 'Restaurando copia de seguridad ($1%)…'],

  // Models, Plans, Credits & Telemetry
  [/^Your Plan: (.+)$/, 'Tu plan: $1'],
  [/^Available AI [Cc]redits: (.+)$/, 'Créditos de IA disponibles: $1'],
  [/^When toggled on, (.+) will use your AI credits to fulfill model requests once you're out of model quota\. (.+) will always use your model quota first before using AI credits\.$/, 'Al activarlo, $1 usará tus créditos de IA para completar solicitudes cuando se agote tu cuota de modelos. $2 siempre usará primero tu cuota antes de consumir créditos de IA.'],
  [/^When toggled on, (.+) collects usage data to help Google enhance performance and features\.$/, 'Al activarlo, $1 recopila datos de uso para ayudar a Google a mejorar el rendimiento y las funciones.'],
  [/^Receive product updates, tips, and promotions from Google (.+) via email\.$/, 'Recibe novedades, consejos y promociones de Google $1 por correo electrónico.'],
  [/^Compare responses from (\d+) models side-by-side to find the best result\.$/, 'Compara respuestas de $1 modelos lado a lado para elegir el mejor resultado.'],
  [/^(.+): ([0-9.,]+) tokens$/, '$1: $2 tokens'],
  [/^Cost summary: (.+)$/, 'Resumen de costo: $1'],

  // Greetings, Onboarding & Version
  [/^Welcome to (.+)!$/, '¡Bienvenido a $1!'],
  [/^Welcome to (.+)$/, 'Bienvenido a $1'],
  [/^Welcome back, (.+)\. Where should we pick up\?$/, 'Bienvenido de nuevo, $1. ¿Por dónde seguimos?'],
  [/^Good to see you, (.+)\. What's next\?$/, 'Qué gusto verte, $1. ¿Qué hacemos ahora?'],
  [/^Hey (.+), what should we build today\?$/, 'Hola $1, ¿qué construimos hoy?'],
  [/^Help us improve (.+)\.$/, 'Ayúdanos a mejorar $1.'],
  [/^Version ([0-9A-Za-z._+-]+)$/, 'Versión $1'],
  [/^Sorry, this account is ineligible to use (.+)$/, 'Lo sentimos, esta cuenta no cumple los requisitos para usar $1'],
  [/^Further action is required to use (.+)$/, 'Se requiere una acción adicional para usar $1'],

  // Agent Steps, Thinking, Turns & Execution
  [/^Thinking for (\d+)s$/, 'Pensando durante $1 s'],
  [/^Thought for (\d+)s$/, 'Pensó durante $1 s'],
  [/^Worked for (.+)$/, 'Trabajó durante $1'],
  [/^Running for (.+)$/, 'En ejecución durante $1'],
  [/^Waiting for command completion \(up to (\d+) seconds\)$/, 'Esperando a que termine el comando (hasta $1 segundos)'],
  [/^Wants to run: (.+)$/, 'Quiere ejecutar: $1'],
  [/^Step (\d+) of (\d+)$/, 'Paso $1 de $2'],
  [/^Turn (\d+) of (\d+)$/, 'Turno $1 de $2'],
  [/^Turn (\d+)$/, 'Turno $1'],
  [/^Question (\d+) of (\d+)$/, 'Pregunta $1 de $2'],
  [/^Plan, (\d+) of (\d+) steps done$/, 'Plan: $1 de $2 pasos completados'],
  [/^Show (\d+) earlier steps$/, 'Mostrar $1 pasos anteriores'],
  [/^Show (\d+) more subagents?$/, 'Mostrar $1 subagentes más'],
  [/^Showing latest (\d+) browser steps$/, 'Mostrando los últimos $1 pasos del navegador'],
  [/^Showing first (\d+) references$/, 'Mostrando las primeras $1 referencias'],
  [/^Cancel Questionnaire and Stop the Agent \((.+)\)$/, 'Cancelar cuestionario y detener al agente ($1)'],
  [/^Open Subagent: (.+)$/, 'Abrir subagente: $1'],
  [/^Side Question: (.+)$/, 'Pregunta rápida: $1'],
  [/^Fix with Agent: (.+)$/, 'Corregir con el agente: $1'],
  [/^Unnamed Agent (\d+)$/, 'Agente sin nombre $1'],
  [/^Unnamed skill (\d+)$/, 'Skill sin nombre $1'],
  [/^Automation (\d+)$/, 'Automatización $1'],
  [/^Rule (\d+)$/, 'Regla $1'],
  [/^Source (\d+)$/, 'Fuente $1'],
  [/^Image (\d+)$/, 'Imagen $1'],
  [/^UI Plugin (\d+)$/, 'Plugin de interfaz $1'],

  // Permissions, Settings & Workspaces
  [/^System default \((.+)\)$/, 'Predeterminado del sistema ($1)'],
  [/^(.+) \(Remote\)$/, '$1 (Remoto)'],
  [/^(Workspace|Worktree) Name$/, 'Nombre del espacio de trabajo'],
  [/^Environment: (.+)$/, 'Entorno: $1'],
  [/^Switch environment \((.+)\)$/, 'Cambiar entorno ($1)'],
  [/^Where the agent runs, current: (.+)$/, 'Dónde se ejecuta el agente, actual: $1'],
  [/^Agent permissions preset selector, current: (.+)$/, 'Selector de permisos del agente, actual: $1'],
  [/^Agent permissions preset: (.+)$/, 'Preajuste de permisos del agente: $1'],
  [/^Inherits your Global Permissions when working (.+)\.$/, 'Hereda tus permisos globales al trabajar $1.'],
  [/^Review permissions for (.+)$/, 'Revisar permisos de $1'],
  [/^Hidden by policy \((.+)\)\.$/, 'Oculto por política ($1).'],
  [/^Blocked: (.+)$/, 'Bloqueado: $1'],
  [/^(\d+) Files? With Changes$/, '$1 archivos con cambios'],
  [/^\+(\d+) more \(Show all\)$/, '+$1 más (Mostrar todo)'],
  [/^See (\d+) more(.*)$/, 'Ver $1 más$2'],
  [/^See all \((.+)\)$/, 'Ver todo ($1)'],
  [/^Send all \((\d+)\)$/, 'Enviar todo ($1)'],
  [/^Stop (\d+) selected$/, 'Detener $1 seleccionados'],
  [/^Sort and filter conversations \((\d+) active\)$/, 'Ordenar y filtrar conversaciones ($1 activas)'],
  [/^(.+) Queues after the turn$/, '$1 Pone en cola tras el turno'],
  [/^(.+) Sends immediately$/, '$1 Envía de inmediato'],
  [/^Select (.+) Theme$/, 'Seleccionar tema $1'],
  [/^Choose (.+)'s Voice$/, 'Elegir la voz de $1'],
  [/^Playback speed ([0-9.]+)x$/, 'Velocidad de reproducción $1x'],
  [/^Zoom (\d+)%, reset to fit$/, 'Zoom $1%, restablecer ajuste'],
  [/^Downloads, (\d+)% complete$/, 'Descargas, $1% completado'],

  // Plugins, Marketplace, Accounts & Actions
  [/^Build with (.+) Plugins$/, 'Construye con plugins de $1'],
  [/^Plugins in (.+)$/, 'Plugins en $1'],
  [/^Adding plugins from (.+)$/, 'Añadiendo plugins de $1'],
  [/^Search for "(.+)" in the Marketplace$/, 'Buscar "$1" en la Tienda'],
  [/^Search Google for "(.+)"$/, 'Buscar "$1" en Google'],
  [/^See more in (.+)$/, 'Ver más en $1'],
  [/^See less in (.+)$/, 'Ver menos en $1'],
  [/^Open the (.+) plugin$/, 'Abrir el plugin $1'],
  [/^Open (.+) skill$/, 'Abrir skill $1'],
  [/^Review (.+) before installing$/, 'Revisar $1 antes de instalar'],
  [/^Account this MCP server uses: (.+)$/, 'Cuenta que usa este servidor MCP: $1'],
  [/^The (.+) MCP server requires configuration parameters before it can be started\.$/, 'El servidor MCP $1 requiere parámetros de configuración antes de iniciarse.'],
  [/^Sign in from the (.+) panel\.$/, 'Inicia sesión desde el panel $1.'],
  [/^Sign in to use (.+)!$/, '¡Inicia sesión para usar $1!'],
  [/^Sign in to (.+) remotely$/, 'Iniciar sesión en $1 de forma remota'],
  [/^Sign in to (.+)$/, 'Iniciar sesión en $1'],
  [/^Connected to (.+)$/, 'Conectado a $1'],
  [/^Couldn't connect to (.+)$/, 'No se pudo conectar a $1'],
  [/^Configure (.+), values missing$/, 'Configurar $1 (faltan valores)'],
  [/^Configure (.+)$/, 'Configurar $1'],
  [/^Reconnect (.+)$/, 'Reconectar $1'],
  [/^Disconnect (.+)$/, 'Desconectar $1'],
  [/^Connect (.+)$/, 'Conectar $1'],
  [/^Install (.+)$/, 'Instalar $1'],
  [/^Enable (.+)$/, 'Activar $1'],
  [/^Loading (.+)\.\.\.$/, 'Cargando $1...'],
  [/^Details for (.+)$/, 'Detalles de $1'],
  [/^More actions for (.+)$/, 'Más acciones para $1'],
  [/^More options for (.+)$/, 'Más opciones para $1'],
  [/^Reset (.+) to default$/, 'Restablecer $1 al valor predeterminado'],
  [/^Created automation "(.+)"\.$/, 'Se creó la automatización "$1".'],
  [/^Deleted "(.+)"\.$/, 'Se eliminó "$1".'],
  [/^Enabled "(.+)"\.$/, 'Se activó "$1".'],
  [/^Started "(.+)"\.$/, 'Se inició "$1".'],
  [/^Restarted "(.+)"\.$/, 'Se reinició "$1".'],
  [/^Failed to start "(.+)"\.$/, 'No se pudo iniciar "$1".'],
  [/^Failed to save "(.+)"$/, 'No se pudo guardar "$1"'],
  [/^Failed to delete "(.+)"$/, 'No se pudo eliminar "$1"'],
  [/^Failed to update "(.+)"$/, 'No se pudo actualizar "$1"'],
  [/^Failed to load (.+)$/, 'No se pudo cargar $1'],
  [/^You have (\d+) conversations in progress\. Updating will interrupt them, and they will automatically resume once the update completes\.$/, 'Tienes $1 conversaciones en curso. Actualizar las pausará y se reanudarán automáticamente al terminar.'],
  [/^You have (\d+) conversations in progress\. Updating will cancel them and you'll need to manually restart them\.$/, 'Tienes $1 conversaciones en curso. Actualizar las cancelará y tendrás que reiniciarlas manualmente.']
];

var PATTERNS_AR = [
  // Quota & Model Effort Suffixes
  [/^((?:Gemini|Claude|GPT|Orchestrator)[0-9A-Za-z .()+-]*?)\s+(Extra High|High|Medium|Low)(\s*·\s*.+)?$/i, function(_, mdl, lvl, tail) {
    return mdl + ' ' + translateEffortWord(lvl, 'ar') + (tail || '');
  }],
  [/^(Extra High|High|Medium|Low)(\s*·\s*.+)$/i, function(_, lvl, tail) {
    return translateEffortWord(lvl, 'ar') + tail;
  }],
  [/^Select model, current:\s*(.+)$/i, function(_, cur) {
    return 'اختيار النموذج، الحالي: ' + translateStringForLang(cur, 'ar');
  }],
  [/^(\d+)[ -]Hour Limit Remaining$/i, 'حد الـ $1 ساعات المتبقي'],
  [/^You have used some of your (.+?) limit, it will (?:fully )?refresh in (.+)\.$/i, function(_, per, dur) {
    return 'لقد استخدمت جزءًا من حدك ' + translateQuotaPeriod(per, 'ar') + '، وسيتم تجديده بالكامل خلال ' + translateQuotaDuration(dur, 'ar') + '.';
  }],
  [/^You have (?:reached|used all of|exhausted) your (.+?) limit, it will (?:fully )?refresh in (.+)\.$/i, function(_, per, dur) {
    return 'لقد وصلت إلى حدك ' + translateQuotaPeriod(per, 'ar') + '، وسيتم تجديده بالكامل خلال ' + translateQuotaDuration(dur, 'ar') + '.';
  }],
  [/^You haven't used any of your (.+?) limit\.?$/i, function(_, per) {
    return 'لم تستخدم أي جزء من حدك ' + translateQuotaPeriod(per, 'ar') + ' بعد.';
  }],
  [/^(?:Fully )?[Rr]efreshes in (.+?)\.?$/, function(_, dur) {
    return 'يتجدد خلال ' + translateQuotaDuration(dur, 'ar');
  }],
  [/^[Rr]esets in (.+?)\.?$/, function(_, dur) {
    return 'يُعاد ضبطه خلال ' + translateQuotaDuration(dur, 'ar');
  }],

  // App, OTA & Backup
  [/^Manage (.+) app settings\.$/, 'إدارة إعدادات تطبيق $1.'],
  [/^Update v([0-9A-Za-z._-]+) is ready$/, 'التحديث v$1 جاهز'],
  [/^Update v([0-9A-Za-z._-]+) ready$/, 'التحديث v$1 جاهز'],
  [/^Update v([0-9A-Za-z._-]+) is downloaded and ready to install\.$/, 'تم تنزيل التحديث v$1 وهو جاهز للتثبيت.'],
  [/^Downloading update(?: v([0-9A-Za-z._-]+))? in background…$/, function(_, v) {
    return 'جارٍ تنزيل التحديث' + (v ? ' v' + v : '') + ' في الخلفية…';
  }],
  [/^Conversations & Artifacts \((.+)\)$/, 'المحادثات والمخرجات ($1)'],
  [/^Skills, Rules & Plugins \((.+)\)$/, 'المهارات والقواعد والإضافات ($1)'],
  [/^Projects & Settings \((.+)\)$/, 'المشاريع والإعدادات ($1)'],
  [/^Selected: (.+) uncompressed \((\d+) files\) · compressed into \.zip on save\.$/, 'المحدد: $1 غير مضغوط ($2 ملف) · يُضغط بصيغة .zip عند الحفظ.'],
  [/^Exporting backup \((\d+)%\)…$/, 'جارٍ تصدير النسخة الاحتياطية ($1%)…'],
  [/^Restoring backup \((\d+)%\)…$/, 'جارٍ استعادة النسخة الاحتياطية ($1%)…'],

  // Models, Plans, Credits & Telemetry
  [/^Your Plan: (.+)$/, 'خطتك الحالية: $1'],
  [/^Available AI [Cc]redits: (.+)$/, 'رصيد الذكاء الاصطناعي المتاح: $1'],
  [/^When toggled on, (.+) will use your AI credits to fulfill model requests once you're out of model quota\. (.+) will always use your model quota first before using AI credits\.$/, 'عند التفعيل، سيستخدم $1 رصيد الذكاء الاصطناعي الخاص بك لتنفيذ الطلبات بعد نفاد حصة النماذج. سيستخدم $2 دائمًا حصتك الأساسية أولاً قبل استهلاك الرصيد.'],
  [/^When toggled on, (.+) collects usage data to help Google enhance performance and features\.$/, 'عند التفعيل، يجمع $1 بيانات الاستخدام لمساعدة Google على تحسين الأداء والميزات.'],
  [/^Receive product updates, tips, and promotions from Google (.+) via email\.$/, 'تلقَّ تحديثات المنتج والنصائح والعروض من Google $1 عبر البريد الإلكتروني.'],
  [/^Compare responses from (\d+) models side-by-side to find the best result\.$/, 'قارن ردود $1 نماذج جنبًا إلى جنب لاختيار أفضل نتيجة.'],
  [/^(.+): ([0-9.,]+) tokens$/, '$1: $2 رمز (Token)'],
  [/^Cost summary: (.+)$/, 'ملخص التكلفة: $1'],

  // Greetings, Onboarding & Version
  [/^Welcome to (.+)!$/, 'مرحبًا بك في $1!'],
  [/^Welcome to (.+)$/, 'مرحبًا بك في $1'],
  [/^Welcome back, (.+)\. Where should we pick up\?$/, 'مرحبًا بعودتك، $1. من أين نكمل؟'],
  [/^Good to see you, (.+)\. What's next\?$/, 'سعيد برؤيتك، $1. ما الخطوة التالية؟'],
  [/^Hey (.+), what should we build today\?$/, 'أهلاً $1، ماذا سنبني اليوم؟'],
  [/^Help us improve (.+)\.$/, 'ساعدنا على تحسين $1.'],
  [/^Version ([0-9A-Za-z._+-]+)$/, 'الإصدار $1'],
  [/^Sorry, this account is ineligible to use (.+)$/, 'عذرًا، هذا الحساب غير مؤهل لاستخدام $1'],
  [/^Further action is required to use (.+)$/, 'يلزم اتخاذ إجراء إضافي لاستخدام $1'],

  // Agent Steps, Thinking, Turns & Execution
  [/^Thinking for (\d+)s$/, 'يفكّر منذ $1 ث'],
  [/^Thought for (\d+)s$/, 'فكّر لمدة $1 ث'],
  [/^Worked for (.+)$/, 'عمل لمدة $1'],
  [/^Running for (.+)$/, 'يعمل منذ $1'],
  [/^Waiting for command completion \(up to (\d+) seconds\)$/, 'بانتظار اكتمال الأمر (حتى $1 ثانية)'],
  [/^Wants to run: (.+)$/, 'يريد تشغيل: $1'],
  [/^Step (\d+) of (\d+)$/, 'الخطوة $1 من $2'],
  [/^Turn (\d+) of (\d+)$/, 'الجولة $1 من $2'],
  [/^Turn (\d+)$/, 'الجولة $1'],
  [/^Question (\d+) of (\d+)$/, 'السؤال $1 من $2'],
  [/^Plan, (\d+) of (\d+) steps done$/, 'الخطة: اكتملت $1 من $2 خطوات'],
  [/^Show (\d+) earlier steps$/, 'إظهار $1 خطوات سابقة'],
  [/^Show (\d+) more subagents?$/, 'إظهار $1 وكلاء فرعيين إضافيين'],
  [/^Showing latest (\d+) browser steps$/, 'عرض آخر $1 خطوات للمتصفح'],
  [/^Showing first (\d+) references$/, 'عرض أول $1 مراجع'],
  [/^Cancel Questionnaire and Stop the Agent \((.+)\)$/, 'إلغاء الاستبيان وإيقاف الوكيل ($1)'],
  [/^Open Subagent: (.+)$/, 'فتح الوكيل الفرعي: $1'],
  [/^Side Question: (.+)$/, 'سؤال جانبي: $1'],
  [/^Fix with Agent: (.+)$/, 'إصلاح بواسطة الوكيل: $1'],
  [/^Unnamed Agent (\d+)$/, 'وكيل بدون اسم $1'],
  [/^Unnamed skill (\d+)$/, 'مهارة بدون اسم $1'],
  [/^Automation (\d+)$/, 'أتمتة $1'],
  [/^Rule (\d+)$/, 'قاعدة $1'],
  [/^Source (\d+)$/, 'المصدر $1'],
  [/^Image (\d+)$/, 'صورة $1'],
  [/^UI Plugin (\d+)$/, 'إضافة واجهة $1'],

  // Permissions, Settings & Workspaces
  [/^System default \((.+)\)$/, 'افتراضي النظام ($1)'],
  [/^(.+) \(Remote\)$/, '$1 (بعيد)'],
  [/^(Workspace|Worktree) Name$/, 'اسم مساحة العمل'],
  [/^Environment: (.+)$/, 'البيئة: $1'],
  [/^Switch environment \((.+)\)$/, 'تبديل البيئة ($1)'],
  [/^Where the agent runs, current: (.+)$/, 'بيئة تشغيل الوكيل، الحالية: $1'],
  [/^Agent permissions preset selector, current: (.+)$/, 'محدد مستوى أذونات الوكيل، الحالي: $1'],
  [/^Agent permissions preset: (.+)$/, 'مستوى أذونات الوكيل: $1'],
  [/^Inherits your Global Permissions when working (.+)\.$/, 'يرث أذوناتك العامة عند العمل $1.'],
  [/^Review permissions for (.+)$/, 'مراجعة أذونات $1'],
  [/^Hidden by policy \((.+)\)\.$/, 'مخفي بموجب السياسة ($1).'],
  [/^Blocked: (.+)$/, 'محظور: $1'],
  [/^(\d+) Files? With Changes$/, '$1 ملفات تحتوي على تغييرات'],
  [/^\+(\d+) more \(Show all\)$/, '+$1 إضافية (عرض الكل)'],
  [/^See (\d+) more(.*)$/, 'عرض $1 إضافية$2'],
  [/^See all \((.+)\)$/, 'عرض الكل ($1)'],
  [/^Send all \((\d+)\)$/, 'إرسال الكل ($1)'],
  [/^Stop (\d+) selected$/, 'إيقاف $1 المحددة'],
  [/^Sort and filter conversations \((\d+) active\)$/, 'فرز وتصفية المحادثات ($1 نشطة)'],
  [/^(.+) Queues after the turn$/, '$1 يُضاف لقائمة الانتظار بعد الجولة'],
  [/^(.+) Sends immediately$/, '$1 يُرسل فورًا'],
  [/^Select (.+) Theme$/, 'اختيار سمة $1'],
  [/^Choose (.+)'s Voice$/, 'اختيار صوت $1'],
  [/^Playback speed ([0-9.]+)x$/, 'سرعة التشغيل $1x'],
  [/^Zoom (\d+)%, reset to fit$/, 'التكبير $1%، إعادة الضبط للملاءمة'],
  [/^Downloads, (\d+)% complete$/, 'التنزيلات، اكتمل $1%'],

  // Plugins, Marketplace, Accounts & Actions
  [/^Build with (.+) Plugins$/, 'البناء باستخدام إضافات $1'],
  [/^Plugins in (.+)$/, 'الإضافات في $1'],
  [/^Adding plugins from (.+)$/, 'جارٍ إضافة الإضافات من $1'],
  [/^Search for "(.+)" in the Marketplace$/, 'البحث عن "$1" في المتجر'],
  [/^Search Google for "(.+)"$/, 'البحث في Google عن "$1"'],
  [/^See more in (.+)$/, 'عرض المزيد في $1'],
  [/^See less in (.+)$/, 'عرض أقل في $1'],
  [/^Open the (.+) plugin$/, 'فتح إضافة $1'],
  [/^Open (.+) skill$/, 'فتح مهارة $1'],
  [/^Review (.+) before installing$/, 'مراجعة $1 قبل التثبيت'],
  [/^Account this MCP server uses: (.+)$/, 'الحساب الذي يستخدمه خادم MCP هذا: $1'],
  [/^The (.+) MCP server requires configuration parameters before it can be started\.$/, 'يتطلب خادم MCP ($1) إدخال إعدادات التكوين قبل بدء تشغيله.'],
  [/^Sign in from the (.+) panel\.$/, 'سجّل الدخول من لوحة $1.'],
  [/^Sign in to use (.+)!$/, 'سجّل الدخول لاستخدام $1!'],
  [/^Sign in to (.+) remotely$/, 'تسجيل الدخول إلى $1 عن بُعد'],
  [/^Sign in to (.+)$/, 'تسجيل الدخول إلى $1'],
  [/^Connected to (.+)$/, 'متصل بـ $1'],
  [/^Couldn't connect to (.+)$/, 'تعذّر الاتصال بـ $1'],
  [/^Configure (.+), values missing$/, 'ضبط $1 (توجد قيم ناقصة)'],
  [/^Configure (.+)$/, 'ضبط $1'],
  [/^Reconnect (.+)$/, 'إعادة الاتصال بـ $1'],
  [/^Disconnect (.+)$/, 'قطع الاتصال بـ $1'],
  [/^Connect (.+)$/, 'الاتصال بـ $1'],
  [/^Install (.+)$/, 'تثبيت $1'],
  [/^Enable (.+)$/, 'تفعيل $1'],
  [/^Loading (.+)\.\.\.$/, 'جارٍ تحميل $1...'],
  [/^Details for (.+)$/, 'تفاصيل $1'],
  [/^More actions for (.+)$/, 'إجراءات إضافية لـ $1'],
  [/^More options for (.+)$/, 'خيارات إضافية لـ $1'],
  [/^Reset (.+) to default$/, 'إعادة ضبط $1 إلى الافتراضي'],
  [/^Created automation "(.+)"\.$/, 'تم إنشاء الأتمتة "$1".'],
  [/^Deleted "(.+)"\.$/, 'تم حذف "$1".'],
  [/^Enabled "(.+)"\.$/, 'تم تفعيل "$1".'],
  [/^Started "(.+)"\.$/, 'تم بدء "$1".'],
  [/^Restarted "(.+)"\.$/, 'تمت إعادة تشغيل "$1".'],
  [/^Failed to start "(.+)"\.$/, 'تعذّر بدء "$1".'],
  [/^Failed to save "(.+)"$/, 'تعذّر حفظ "$1"'],
  [/^Failed to delete "(.+)"$/, 'تعذّر حذف "$1"'],
  [/^Failed to update "(.+)"$/, 'تعذّر تحديث "$1"'],
  [/^Failed to load (.+)$/, 'تعذّر تحميل $1'],
  [/^You have (\d+) conversations in progress\. Updating will interrupt them, and they will automatically resume once the update completes\.$/, 'لديك $1 محادثات جارية. سيؤدي التحديث إلى إيقافها مؤقتًا ثم استئنافها تلقائيًا فور انتهاء التحديث.'],
  [/^You have (\d+) conversations in progress\. Updating will cancel them and you'll need to manually restart them\.$/, 'لديك $1 محادثات جارية. سيؤدي التحديث إلى إلغائها وستحتاج إلى إعادة تشغيلها يدويًا.']
];

var PATTERNS_ZH_CN = [
  // Quota & Model Effort Suffixes
  [/^((?:Gemini|Claude|GPT|Orchestrator)[0-9A-Za-z .()+-]*?)\s+(Extra High|High|Medium|Low)(\s*·\s*.+)?$/i, function(_, mdl, lvl, tail) {
    return mdl + ' ' + translateEffortWord(lvl, 'zh-cn') + (tail || '');
  }],
  [/^(Extra High|High|Medium|Low)(\s*·\s*.+)$/i, function(_, lvl, tail) {
    return translateEffortWord(lvl, 'zh-cn') + tail;
  }],
  [/^Select model, current:\s*(.+)$/i, function(_, cur) {
    return '选择模型，当前：' + translateStringForLang(cur, 'zh-cn');
  }],
  [/^(\d+)[ -]Hour Limit Remaining$/i, '$1 小时剩余额度'],
  [/^You have used some of your (.+?) limit, it will (?:fully )?refresh in (.+)\.$/i, function(_, per, dur) {
    return '您已使用部分' + translateQuotaPeriod(per, 'zh-cn') + '额度，将在 ' + translateQuotaDuration(dur, 'zh-cn') + '后完全重置。';
  }],
  [/^You have (?:reached|used all of|exhausted) your (.+?) limit, it will (?:fully )?refresh in (.+)\.$/i, function(_, per, dur) {
    return '您已达到' + translateQuotaPeriod(per, 'zh-cn') + '额度上限，将在 ' + translateQuotaDuration(dur, 'zh-cn') + '后完全重置。';
  }],
  [/^You haven't used any of your (.+?) limit\.?$/i, function(_, per) {
    return '您尚未使用任何' + translateQuotaPeriod(per, 'zh-cn') + '额度。';
  }],
  [/^(?:Fully )?[Rr]efreshes in (.+?)\.?$/, function(_, dur) {
    return translateQuotaDuration(dur, 'zh-cn') + '后重置';
  }],
  [/^[Rr]esets in (.+?)\.?$/, function(_, dur) {
    return translateQuotaDuration(dur, 'zh-cn') + '后重置';
  }],

  // App, OTA & Backup
  [/^Manage (.+) app settings\.$/, '管理 $1 应用设置。'],
  [/^Update v([0-9A-Za-z._-]+) is ready$/, '更新 v$1 已就绪'],
  [/^Update v([0-9A-Za-z._-]+) ready$/, '更新 v$1 已就绪'],
  [/^Update v([0-9A-Za-z._-]+) is downloaded and ready to install\.$/, '更新 v$1 已下载完成，随时可安装。'],
  [/^Downloading update(?: v([0-9A-Za-z._-]+))? in background…$/, function(_, v) {
    return '正在后台下载更新' + (v ? ' v' + v : '') + '…';
  }],
  [/^Conversations & Artifacts \((.+)\)$/, '对话与产物 ($1)'],
  [/^Skills, Rules & Plugins \((.+)\)$/, '技能、规则与插件 ($1)'],
  [/^Projects & Settings \((.+)\)$/, '项目与设置 ($1)'],
  [/^Selected: (.+) uncompressed \((\d+) files\) · compressed into \.zip on save\.$/, '已选：$1 未压缩（$2 个文件）· 保存时压缩为 .zip。'],
  [/^Exporting backup \((\d+)%\)…$/, '正在导出备份 ($1%)…'],
  [/^Restoring backup \((\d+)%\)…$/, '正在恢复备份 ($1%)…'],

  // Models, Plans, Credits & Telemetry
  [/^Your Plan: (.+)$/, '当前套餐：$1'],
  [/^Available AI [Cc]redits: (.+)$/, '可用 AI 积分：$1'],
  [/^When toggled on, (.+) will use your AI credits to fulfill model requests once you're out of model quota\. (.+) will always use your model quota first before using AI credits\.$/, '开启后，当模型额度用尽时，$1 将使用您的 AI 积分继续响应请求。$2 始终优先使用您的模型额度，随后才会消耗 AI 积分。'],
  [/^When toggled on, (.+) collects usage data to help Google enhance performance and features\.$/, '开启后，$1 会收集使用数据，帮助 Google 改进性能和功能。'],
  [/^Receive product updates, tips, and promotions from Google (.+) via email\.$/, '通过电子邮件接收来自 Google $1 的产品更新、技巧与优惠信息。'],
  [/^Compare responses from (\d+) models side-by-side to find the best result\.$/, '并排对比 $1 个模型的回复以挑选最佳结果。'],
  [/^(.+): ([0-9.,]+) tokens$/, '$1：$2 tokens'],
  [/^Cost summary: (.+)$/, '费用汇总：$1'],

  // Greetings, Onboarding & Version
  [/^Welcome to (.+)!$/, '欢迎使用 $1！'],
  [/^Welcome to (.+)$/, '欢迎使用 $1'],
  [/^Welcome back, (.+)\. Where should we pick up\?$/, '欢迎回来，$1。我们从哪里继续？'],
  [/^Good to see you, (.+)\. What's next\?$/, '很高兴见到你，$1。接下来做什么？'],
  [/^Hey (.+), what should we build today\?$/, '嗨 $1，今天我们要构建什么？'],
  [/^Help us improve (.+)\.$/, '帮助我们改进 $1。'],
  [/^Version ([0-9A-Za-z._+-]+)$/, '版本 $1'],
  [/^Sorry, this account is ineligible to use (.+)$/, '抱歉，此账号不符合使用 $1 的条件'],
  [/^Further action is required to use (.+)$/, '需要执行进一步操作才能使用 $1'],

  // Agent Steps, Thinking, Turns & Execution
  [/^Thinking for (\d+)s$/, '已思考 $1 秒'],
  [/^Thought for (\d+)s$/, '思考了 $1 秒'],
  [/^Worked for (.+)$/, '已运行 $1'],
  [/^Running for (.+)$/, '正在运行 $1'],
  [/^Waiting for command completion \(up to (\d+) seconds\)$/, '正在等待命令完成（最多 $1 秒）'],
  [/^Wants to run: (.+)$/, '请求运行：$1'],
  [/^Step (\d+) of (\d+)$/, '第 $1 / $2 步'],
  [/^Turn (\d+) of (\d+)$/, '第 $1 / $2 轮'],
  [/^Turn (\d+)$/, '第 $1 轮'],
  [/^Question (\d+) of (\d+)$/, '问题 $1 / $2'],
  [/^Plan, (\d+) of (\d+) steps done$/, '计划：已完成 $1 / $2 步'],
  [/^Show (\d+) earlier steps$/, '显示前 $1 个步骤'],
  [/^Show (\d+) more subagents?$/, '显示另外 $1 个子智能体'],
  [/^Showing latest (\d+) browser steps$/, '正在显示最近 $1 个浏览器步骤'],
  [/^Showing first (\d+) references$/, '正在显示前 $1 个引用'],
  [/^Cancel Questionnaire and Stop the Agent \((.+)\)$/, '取消问卷并停止智能体 ($1)'],
  [/^Open Subagent: (.+)$/, '打开子智能体：$1'],
  [/^Side Question: (.+)$/, '旁支提问：$1'],
  [/^Fix with Agent: (.+)$/, '使用智能体修复：$1'],
  [/^Unnamed Agent (\d+)$/, '未命名智能体 $1'],
  [/^Unnamed skill (\d+)$/, '未命名技能 $1'],
  [/^Automation (\d+)$/, '自动化任务 $1'],
  [/^Rule (\d+)$/, '规则 $1'],
  [/^Source (\d+)$/, '来源 $1'],
  [/^Image (\d+)$/, '图片 $1'],
  [/^UI Plugin (\d+)$/, '界面插件 $1'],

  // Permissions, Settings & Workspaces
  [/^System default \((.+)\)$/, '系统默认 ($1)'],
  [/^(.+) \(Remote\)$/, '$1（远程）'],
  [/^(Workspace|Worktree) Name$/, '工作区名称'],
  [/^Environment: (.+)$/, '环境：$1'],
  [/^Switch environment \((.+)\)$/, '切换环境 ($1)'],
  [/^Where the agent runs, current: (.+)$/, '智能体运行位置，当前：$1'],
  [/^Agent permissions preset selector, current: (.+)$/, '智能体权限预设选择器，当前：$1'],
  [/^Agent permissions preset: (.+)$/, '智能体权限预设：$1'],
  [/^Inherits your Global Permissions when working (.+)\.$/, '在 $1 工作时继承您的全局权限。'],
  [/^Review permissions for (.+)$/, '查看 $1 的权限'],
  [/^Hidden by policy \((.+)\)\.$/, '因策略隐藏 ($1)。'],
  [/^Blocked: (.+)$/, '已拦截：$1'],
  [/^(\d+) Files? With Changes$/, '$1 个已更改文件'],
  [/^\+(\d+) more \(Show all\)$/, '+$1 项更多（显示全部）'],
  [/^See (\d+) more(.*)$/, '查看更多 $1 项$2'],
  [/^See all \((.+)\)$/, '查看全部 ($1)'],
  [/^Send all \((\d+)\)$/, '全部发送 ($1)'],
  [/^Stop (\d+) selected$/, '停止所选的 $1 项'],
  [/^Sort and filter conversations \((\d+) active\)$/, '排序与筛选对话（$1 个进行中）'],
  [/^(.+) Queues after the turn$/, '$1 在本轮结束后排队发送'],
  [/^(.+) Sends immediately$/, '$1 立即发送'],
  [/^Select (.+) Theme$/, '选择 $1 主题'],
  [/^Choose (.+)'s Voice$/, '选择 $1 的语音'],
  [/^Playback speed ([0-9.]+)x$/, '播放速度 $1x'],
  [/^Zoom (\d+)%, reset to fit$/, '缩放 $1%，点击重置自适应'],
  [/^Downloads, (\d+)% complete$/, '下载已完成 $1%'],

  // Plugins, Marketplace, Accounts & Actions
  [/^Build with (.+) Plugins$/, '使用 $1 插件构建'],
  [/^Plugins in (.+)$/, '$1 中的插件'],
  [/^Adding plugins from (.+)$/, '正在从 $1 添加插件'],
  [/^Search for "(.+)" in the Marketplace$/, '在插件市场中搜索“$1”'],
  [/^Search Google for "(.+)"$/, '在 Google 中搜索“$1”'],
  [/^See more in (.+)$/, '在 $1 中查看更多'],
  [/^See less in (.+)$/, '在 $1 中收起'],
  [/^Open the (.+) plugin$/, '打开 $1 插件'],
  [/^Open (.+) skill$/, '打开 $1 技能'],
  [/^Review (.+) before installing$/, '安装前检查 $1'],
  [/^Account this MCP server uses: (.+)$/, '此 MCP 服务器使用的账号：$1'],
  [/^The (.+) MCP server requires configuration parameters before it can be started\.$/, '$1 MCP 服务器需要先填写配置参数才能启动。'],
  [/^Sign in from the (.+) panel\.$/, '请从 $1 面板登录。'],
  [/^Sign in to use (.+)!$/, '登录即可使用 $1！'],
  [/^Sign in to (.+) remotely$/, '远程登录到 $1'],
  [/^Sign in to (.+)$/, '登录到 $1'],
  [/^Connected to (.+)$/, '已连接到 $1'],
  [/^Couldn't connect to (.+)$/, '无法连接到 $1'],
  [/^Configure (.+), values missing$/, '配置 $1（缺少参数）'],
  [/^Configure (.+)$/, '配置 $1'],
  [/^Reconnect (.+)$/, '重新连接 $1'],
  [/^Disconnect (.+)$/, '断开连接 $1'],
  [/^Connect (.+)$/, '连接 $1'],
  [/^Install (.+)$/, '安装 $1'],
  [/^Enable (.+)$/, '启用 $1'],
  [/^Loading (.+)\.\.\.$/, '正在加载 $1...'],
  [/^Details for (.+)$/, '$1 详情'],
  [/^More actions for (.+)$/, '$1 的更多操作'],
  [/^More options for (.+)$/, '$1 的更多选项'],
  [/^Reset (.+) to default$/, '将 $1 重置为默认值'],
  [/^Created automation "(.+)"\.$/, '已创建自动化任务“$1”。'],
  [/^Deleted "(.+)"\.$/, '已删除“$1”。'],
  [/^Enabled "(.+)"\.$/, '已启用“$1”。'],
  [/^Started "(.+)"\.$/, '已启动“$1”。'],
  [/^Restarted "(.+)"\.$/, '已重启“$1”。'],
  [/^Failed to start "(.+)"\.$/, '启动“$1”失败。'],
  [/^Failed to save "(.+)"$/, '保存“$1”失败'],
  [/^Failed to delete "(.+)"$/, '删除“$1”失败'],
  [/^Failed to update "(.+)"$/, '更新“$1”失败'],
  [/^Failed to load (.+)$/, '加载 $1 失败'],
  [/^You have (\d+) conversations in progress\. Updating will interrupt them, and they will automatically resume once the update completes\.$/, '您有 $1 个正在进行的对话。更新将暂时中断它们，并在更新完成后自动恢复。'],
  [/^You have (\d+) conversations in progress\. Updating will cancel them and you'll need to manually restart them\.$/, '您有 $1 个正在进行的对话。更新将取消它们，之后需要您手动重新开始。']
];

var PATTERNS_ZH_TW = [
  // Quota & Model Effort Suffixes
  [/^((?:Gemini|Claude|GPT|Orchestrator)[0-9A-Za-z .()+-]*?)\s+(Extra High|High|Medium|Low)(\s*·\s*.+)?$/i, function(_, mdl, lvl, tail) {
    return mdl + ' ' + translateEffortWord(lvl, 'zh-tw') + (tail || '');
  }],
  [/^(Extra High|High|Medium|Low)(\s*·\s*.+)$/i, function(_, lvl, tail) {
    return translateEffortWord(lvl, 'zh-tw') + tail;
  }],
  [/^Select model, current:\s*(.+)$/i, function(_, cur) {
    return '選擇模型，目前：' + translateStringForLang(cur, 'zh-tw');
  }],
  [/^(\d+)[ -]Hour Limit Remaining$/i, '$1 小時剩餘額度'],
  [/^You have used some of your (.+?) limit, it will (?:fully )?refresh in (.+)\.$/i, function(_, per, dur) {
    return '您已使用部分' + translateQuotaPeriod(per, 'zh-tw') + '額度，將在 ' + translateQuotaDuration(dur, 'zh-tw') + '後完全重置。';
  }],
  [/^You have (?:reached|used all of|exhausted) your (.+?) limit, it will (?:fully )?refresh in (.+)\.$/i, function(_, per, dur) {
    return '您已達到' + translateQuotaPeriod(per, 'zh-tw') + '額度上限，將在 ' + translateQuotaDuration(dur, 'zh-tw') + '後完全重置。';
  }],
  [/^You haven't used any of your (.+?) limit\.?$/i, function(_, per) {
    return '您尚未使用任何' + translateQuotaPeriod(per, 'zh-tw') + '額度。';
  }],
  [/^(?:Fully )?[Rr]efreshes in (.+?)\.?$/, function(_, dur) {
    return translateQuotaDuration(dur, 'zh-tw') + '後重置';
  }],
  [/^[Rr]esets in (.+?)\.?$/, function(_, dur) {
    return translateQuotaDuration(dur, 'zh-tw') + '後重置';
  }],

  // App, OTA & Backup
  [/^Manage (.+) app settings\.$/, '管理 $1 應用程式設定。'],
  [/^Update v([0-9A-Za-z._-]+) is ready$/, '更新 v$1 已就緒'],
  [/^Update v([0-9A-Za-z._-]+) ready$/, '更新 v$1 已就緒'],
  [/^Update v([0-9A-Za-z._-]+) is downloaded and ready to install\.$/, '更新 v$1 已下載完成，隨時可安裝。'],
  [/^Downloading update(?: v([0-9A-Za-z._-]+))? in background…$/, function(_, v) {
    return '正在背景下載更新' + (v ? ' v' + v : '') + '…';
  }],
  [/^Conversations & Artifacts \((.+)\)$/, '對話與產出物 ($1)'],
  [/^Skills, Rules & Plugins \((.+)\)$/, '技能、規則與外掛程式 ($1)'],
  [/^Projects & Settings \((.+)\)$/, '專案與設定 ($1)'],
  [/^Selected: (.+) uncompressed \((\d+) files\) · compressed into \.zip on save\.$/, '已選：$1 未壓縮（$2 個檔案）· 儲存時壓縮為 .zip。'],
  [/^Exporting backup \((\d+)%\)…$/, '正在匯出備份 ($1%)…'],
  [/^Restoring backup \((\d+)%\)…$/, '正在還原備份 ($1%)…'],

  // Models, Plans, Credits & Telemetry
  [/^Your Plan: (.+)$/, '目前方案：$1'],
  [/^Available AI [Cc]redits: (.+)$/, '可用 AI 點數：$1'],
  [/^When toggled on, (.+) will use your AI credits to fulfill model requests once you're out of model quota\. (.+) will always use your model quota first before using AI credits\.$/, '開啟後，當模型額度用盡時，$1 將使用您的 AI 點數繼續回應請求。$2 一律優先使用您的模型額度，之後才會消耗 AI 點數。'],
  [/^When toggled on, (.+) collects usage data to help Google enhance performance and features\.$/, '開啟後，$1 會收集使用資料，協助 Google 提升效能與功能。'],
  [/^Receive product updates, tips, and promotions from Google (.+) via email\.$/, '透過電子郵件接收來自 Google $1 的產品更新、實用技巧與優惠資訊。'],
  [/^Compare responses from (\d+) models side-by-side to find the best result\.$/, '並排比較 $1 個模型的回覆以找出最佳結果。'],
  [/^(.+): ([0-9.,]+) tokens$/, '$1：$2 tokens'],
  [/^Cost summary: (.+)$/, '費用摘要：$1'],

  // Greetings, Onboarding & Version
  [/^Welcome to (.+)!$/, '歡迎使用 $1！'],
  [/^Welcome to (.+)$/, '歡迎使用 $1'],
  [/^Welcome back, (.+)\. Where should we pick up\?$/, '歡迎回來，$1。我們從哪裡繼續？'],
  [/^Good to see you, (.+)\. What's next\?$/, '很高興見到你，$1。接下來做什麼？'],
  [/^Hey (.+), what should we build today\?$/, '嗨 $1，今天我們要打造什麼？'],
  [/^Help us improve (.+)\.$/, '協助我們改進 $1。'],
  [/^Version ([0-9A-Za-z._+-]+)$/, '版本 $1'],
  [/^Sorry, this account is ineligible to use (.+)$/, '抱歉，此帳號不符合使用 $1 的資格'],
  [/^Further action is required to use (.+)$/, '需要執行進一步操作才能使用 $1'],

  // Agent Steps, Thinking, Turns & Execution
  [/^Thinking for (\d+)s$/, '已思考 $1 秒'],
  [/^Thought for (\d+)s$/, '思考了 $1 秒'],
  [/^Worked for (.+)$/, '已執行 $1'],
  [/^Running for (.+)$/, '正在執行 $1'],
  [/^Waiting for command completion \(up to (\d+) seconds\)$/, '正在等待指令完成（最多 $1 秒）'],
  [/^Wants to run: (.+)$/, '請求執行：$1'],
  [/^Step (\d+) of (\d+)$/, '第 $1 / $2 步'],
  [/^Turn (\d+) of (\d+)$/, '第 $1 / $2 輪'],
  [/^Turn (\d+)$/, '第 $1 輪'],
  [/^Question (\d+) of (\d+)$/, '問題 $1 / $2'],
  [/^Plan, (\d+) of (\d+) steps done$/, '計畫：已完成 $1 / $2 步'],
  [/^Show (\d+) earlier steps$/, '顯示前 $1 個步驟'],
  [/^Show (\d+) more subagents?$/, '顯示另外 $1 個子代理程式'],
  [/^Showing latest (\d+) browser steps$/, '正在顯示最近 $1 個瀏覽器步驟'],
  [/^Showing first (\d+) references$/, '正在顯示前 $1 個參照'],
  [/^Cancel Questionnaire and Stop the Agent \((.+)\)$/, '取消問卷並停止代理程式 ($1)'],
  [/^Open Subagent: (.+)$/, '開啟子代理程式：$1'],
  [/^Side Question: (.+)$/, '旁支提問：$1'],
  [/^Fix with Agent: (.+)$/, '使用代理程式修復：$1'],
  [/^Unnamed Agent (\d+)$/, '未命名代理程式 $1'],
  [/^Unnamed skill (\d+)$/, '未命名技能 $1'],
  [/^Automation (\d+)$/, '自動化任務 $1'],
  [/^Rule (\d+)$/, '規則 $1'],
  [/^Source (\d+)$/, '來源 $1'],
  [/^Image (\d+)$/, '圖片 $1'],
  [/^UI Plugin (\d+)$/, '介面外掛程式 $1'],

  // Permissions, Settings & Workspaces
  [/^System default \((.+)\)$/, '系統預設 ($1)'],
  [/^(.+) \(Remote\)$/, '$1（遠端）'],
  [/^(Workspace|Worktree) Name$/, '工作區名稱'],
  [/^Environment: (.+)$/, '環境：$1'],
  [/^Switch environment \((.+)\)$/, '切換環境 ($1)'],
  [/^Where the agent runs, current: (.+)$/, '代理程式執行位置，目前：$1'],
  [/^Agent permissions preset selector, current: (.+)$/, '代理程式權限預設選擇器，目前：$1'],
  [/^Agent permissions preset: (.+)$/, '代理程式權限預設：$1'],
  [/^Inherits your Global Permissions when working (.+)\.$/, '在 $1 工作時繼承您的全域權限。'],
  [/^Review permissions for (.+)$/, '檢視 $1 的權限'],
  [/^Hidden by policy \((.+)\)\.$/, '因政策隱藏 ($1)。'],
  [/^Blocked: (.+)$/, '已封鎖：$1'],
  [/^(\d+) Files? With Changes$/, '$1 個已變更檔案'],
  [/^\+(\d+) more \(Show all\)$/, '+$1 項更多（顯示全部）'],
  [/^See (\d+) more(.*)$/, '查看更多 $1 項$2'],
  [/^See all \((.+)\)$/, '查看全部 ($1)'],
  [/^Send all \((\d+)\)$/, '全部傳送 ($1)'],
  [/^Stop (\d+) selected$/, '停止所選的 $1 項'],
  [/^Sort and filter conversations \((\d+) active\)$/, '排序與篩選對話（$1 個進行中）'],
  [/^(.+) Queues after the turn$/, '$1 在本輪結束後排隊傳送'],
  [/^(.+) Sends immediately$/, '$1 立即傳送'],
  [/^Select (.+) Theme$/, '選擇 $1 主題'],
  [/^Choose (.+)'s Voice$/, '選擇 $1 的語音'],
  [/^Playback speed ([0-9.]+)x$/, '播放速度 $1x'],
  [/^Zoom (\d+)%, reset to fit$/, '縮放 $1%，點擊重設為最適大小'],
  [/^Downloads, (\d+)% complete$/, '下載已完成 $1%'],

  // Plugins, Marketplace, Accounts & Actions
  [/^Build with (.+) Plugins$/, '使用 $1 外掛程式打造'],
  [/^Plugins in (.+)$/, '$1 中的外掛程式'],
  [/^Adding plugins from (.+)$/, '正在從 $1 新增外掛程式'],
  [/^Search for "(.+)" in the Marketplace$/, '在市集中搜尋「$1」'],
  [/^Search Google for "(.+)"$/, '在 Google 中搜尋「$1」'],
  [/^See more in (.+)$/, '在 $1 中查看更多'],
  [/^See less in (.+)$/, '在 $1 中收合'],
  [/^Open the (.+) plugin$/, '開啟 $1 外掛程式'],
  [/^Open (.+) skill$/, '開啟 $1 技能'],
  [/^Review (.+) before installing$/, '安裝前檢視 $1'],
  [/^Account this MCP server uses: (.+)$/, '此 MCP 伺服器使用的帳號：$1'],
  [/^The (.+) MCP server requires configuration parameters before it can be started\.$/, '$1 MCP 伺服器需要先填寫設定參數才能啟動。'],
  [/^Sign in from the (.+) panel\.$/, '請從 $1 面板登入。'],
  [/^Sign in to use (.+)!$/, '登入即可使用 $1！'],
  [/^Sign in to (.+) remotely$/, '遠端登入至 $1'],
  [/^Sign in to (.+)$/, '登入至 $1'],
  [/^Connected to (.+)$/, '已連線至 $1'],
  [/^Couldn't connect to (.+)$/, '無法連線至 $1'],
  [/^Configure (.+), values missing$/, '設定 $1（缺少參數）'],
  [/^Configure (.+)$/, '設定 $1'],
  [/^Reconnect (.+)$/, '重新連線 $1'],
  [/^Disconnect (.+)$/, '中斷連線 $1'],
  [/^Connect (.+)$/, '連線 $1'],
  [/^Install (.+)$/, '安裝 $1'],
  [/^Enable (.+)$/, '啟用 $1'],
  [/^Loading (.+)\.\.\.$/, '正在載入 $1...'],
  [/^Details for (.+)$/, '$1 詳細資訊'],
  [/^More actions for (.+)$/, '$1 的更多操作'],
  [/^More options for (.+)$/, '$1 的更多選項'],
  [/^Reset (.+) to default$/, '將 $1 重設為預設值'],
  [/^Created automation "(.+)"\.$/, '已建立自動化任務「$1」。'],
  [/^Deleted "(.+)"\.$/, '已刪除「$1」。'],
  [/^Enabled "(.+)"\.$/, '已啟用「$1」。'],
  [/^Started "(.+)"\.$/, '已啟動「$1」。'],
  [/^Restarted "(.+)"\.$/, '已重新啟動「$1」。'],
  [/^Failed to start "(.+)"\.$/, '啟動「$1」失敗。'],
  [/^Failed to save "(.+)"$/, '儲存「$1」失敗'],
  [/^Failed to delete "(.+)"$/, '刪除「$1」失敗'],
  [/^Failed to update "(.+)"$/, '更新「$1」失敗'],
  [/^Failed to load (.+)$/, '載入 $1 失敗'],
  [/^You have (\d+) conversations in progress\. Updating will interrupt them, and they will automatically resume once the update completes\.$/, '您有 $1 個正在進行的對話。更新將暫時中斷它們，並在更新完成後自動恢復。'],
  [/^You have (\d+) conversations in progress\. Updating will cancel them and you'll need to manually restart them\.$/, '您有 $1 個正在進行的對話。更新將取消它們，之後需要您手動重新開始。']
];

var PATTERNS_RU = [
  // Quota & Model Effort Suffixes
  [/^((?:Gemini|Claude|GPT|Orchestrator)[0-9A-Za-z .()+-]*?)\s+(Extra High|High|Medium|Low)(\s*·\s*.+)?$/i, function(_, mdl, lvl, tail) {
    return mdl + ' ' + translateEffortWord(lvl, 'ru') + (tail || '');
  }],
  [/^(Extra High|High|Medium|Low)(\s*·\s*.+)$/i, function(_, lvl, tail) {
    return translateEffortWord(lvl, 'ru') + tail;
  }],
  [/^Select model, current:\s*(.+)$/i, function(_, cur) {
    return 'Выбрать модель, текущая: ' + translateStringForLang(cur, 'ru');
  }],
  [/^(\d+)[ -]Hour Limit Remaining$/i, 'Остаток $1-часового лимита'],
  [/^You have used some of your (.+?) limit, it will (?:fully )?refresh in (.+)\.$/i, function(_, per, dur) {
    return 'Вы использовали часть ' + translateQuotaPeriod(per, 'ru') + ' лимита; полное обновление через ' + translateQuotaDuration(dur, 'ru') + '.';
  }],
  [/^You have (?:reached|used all of|exhausted) your (.+?) limit, it will (?:fully )?refresh in (.+)\.$/i, function(_, per, dur) {
    return 'Вы исчерпали ' + translateQuotaPeriod(per, 'ru') + ' лимит; полное обновление через ' + translateQuotaDuration(dur, 'ru') + '.';
  }],
  [/^You haven't used any of your (.+?) limit\.?$/i, function(_, per) {
    return 'Вы ещё не использовали свой ' + translateQuotaPeriod(per, 'ru') + ' лимит.';
  }],
  [/^(?:Fully )?[Rr]efreshes in (.+?)\.?$/, function(_, dur) {
    return 'Обновится через ' + translateQuotaDuration(dur, 'ru');
  }],
  [/^[Rr]esets in (.+?)\.?$/, function(_, dur) {
    return 'Сбросится через ' + translateQuotaDuration(dur, 'ru');
  }],

  // App, OTA & Backup
  [/^Manage (.+) app settings\.$/, 'Управление настройками приложения $1.'],
  [/^Update v([0-9A-Za-z._-]+) is ready$/, 'Обновление v$1 готово'],
  [/^Update v([0-9A-Za-z._-]+) ready$/, 'Обновление v$1 готово'],
  [/^Update v([0-9A-Za-z._-]+) is downloaded and ready to install\.$/, 'Обновление v$1 загружено и готово к установке.'],
  [/^Downloading update(?: v([0-9A-Za-z._-]+))? in background…$/, function(_, v) {
    return 'Загрузка обновления' + (v ? ' v' + v : '') + ' в фоне…';
  }],
  [/^Conversations & Artifacts \((.+)\)$/, 'Диалоги и артефакты ($1)'],
  [/^Skills, Rules & Plugins \((.+)\)$/, 'Навыки, правила и плагины ($1)'],
  [/^Projects & Settings \((.+)\)$/, 'Проекты и настройки ($1)'],
  [/^Selected: (.+) uncompressed \((\d+) files\) · compressed into \.zip on save\.$/, 'Выбрано: $1 без сжатия ($2 файлов) · сжимается в .zip при сохранении.'],
  [/^Exporting backup \((\d+)%\)…$/, 'Экспорт резервной копии ($1%)…'],
  [/^Restoring backup \((\d+)%\)…$/, 'Восстановление резервной копии ($1%)…'],

  // Models, Plans, Credits & Telemetry
  [/^Your Plan: (.+)$/, 'Ваш план: $1'],
  [/^Available AI [Cc]redits: (.+)$/, 'Доступно AI-кредитов: $1'],
  [/^When toggled on, (.+) will use your AI credits to fulfill model requests once you're out of model quota\. (.+) will always use your model quota first before using AI credits\.$/, 'Когда включено, $1 будет использовать ваши AI-кредиты для запросов после исчерпания квоты моделей. $2 всегда сначала расходует квоту моделей.'],
  [/^When toggled on, (.+) collects usage data to help Google enhance performance and features\.$/, 'Когда включено, $1 собирает данные об использовании, чтобы помочь Google улучшать производительность и функции.'],
  [/^Receive product updates, tips, and promotions from Google (.+) via email\.$/, 'Получать обновления продукта, советы и предложения от Google $1 по электронной почте.'],
  [/^Compare responses from (\d+) models side-by-side to find the best result\.$/, 'Сравните ответы $1 моделей рядом, чтобы выбрать лучший результат.'],
  [/^(.+): ([0-9.,]+) tokens$/, '$1: $2 токенов'],
  [/^Cost summary: (.+)$/, 'Сводка затрат: $1'],

  // Greetings, Onboarding & Version
  [/^Welcome to (.+)!$/, 'Добро пожаловать в $1!'],
  [/^Welcome to (.+)$/, 'Добро пожаловать в $1'],
  [/^Welcome back, (.+)\. Where should we pick up\?$/, 'С возвращением, $1. С чего продолжим?'],
  [/^Good to see you, (.+)\. What's next\?$/, 'Рады видеть вас, $1. Что дальше?'],
  [/^Hey (.+), what should we build today\?$/, 'Привет, $1! Что создадим сегодня?'],
  [/^Help us improve (.+)\.$/, 'Помогите нам улучшить $1.'],
  [/^Version ([0-9A-Za-z._+-]+)$/, 'Версия $1'],
  [/^Sorry, this account is ineligible to use (.+)$/, 'К сожалению, этот аккаунт не может использовать $1'],
  [/^Further action is required to use (.+)$/, 'Требуется дополнительное действие для использования $1'],

  // Agent Steps, Thinking, Turns & Execution
  [/^Thinking for (\d+)s$/, 'Думает $1 с'],
  [/^Thought for (\d+)s$/, 'Думал $1 с'],
  [/^Worked for (.+)$/, 'Работал $1'],
  [/^Running for (.+)$/, 'Выполняется $1'],
  [/^Waiting for command completion \(up to (\d+) seconds\)$/, 'Ожидание завершения команды (до $1 с)'],
  [/^Wants to run: (.+)$/, 'Хочет выполнить: $1'],
  [/^Step (\d+) of (\d+)$/, 'Шаг $1 из $2'],
  [/^Turn (\d+) of (\d+)$/, 'Ход $1 из $2'],
  [/^Turn (\d+)$/, 'Ход $1'],
  [/^Question (\d+) of (\d+)$/, 'Вопрос $1 из $2'],
  [/^Plan, (\d+) of (\d+) steps done$/, 'План: выполнено $1 из $2 шагов'],
  [/^Show (\d+) earlier steps$/, 'Показать ещё $1 ранних шагов'],
  [/^Show (\d+) more subagents?$/, 'Показать ещё $1 субагентов'],
  [/^Showing latest (\d+) browser steps$/, 'Показаны последние $1 шагов браузера'],
  [/^Showing first (\d+) references$/, 'Показаны первые $1 ссылок'],
  [/^Cancel Questionnaire and Stop the Agent \((.+)\)$/, 'Отменить опрос и остановить агента ($1)'],
  [/^Open Subagent: (.+)$/, 'Открыть субагента: $1'],
  [/^Side Question: (.+)$/, 'Быстрый вопрос: $1'],
  [/^Fix with Agent: (.+)$/, 'Исправить с помощью агента: $1'],
  [/^Unnamed Agent (\d+)$/, 'Безымянный агент $1'],
  [/^Unnamed skill (\d+)$/, 'Безымянный навык $1'],
  [/^Automation (\d+)$/, 'Автоматизация $1'],
  [/^Rule (\d+)$/, 'Правило $1'],
  [/^Source (\d+)$/, 'Источник $1'],
  [/^Image (\d+)$/, 'Изображение $1'],
  [/^UI Plugin (\d+)$/, 'UI-плагин $1'],

  // Permissions, Settings & Workspaces
  [/^System default \((.+)\)$/, 'По умолчанию в системе ($1)'],
  [/^(.+) \(Remote\)$/, '$1 (удалённо)'],
  [/^(Workspace|Worktree) Name$/, 'Название рабочей области'],
  [/^Environment: (.+)$/, 'Среда: $1'],
  [/^Switch environment \((.+)\)$/, 'Сменить среду ($1)'],
  [/^Where the agent runs, current: (.+)$/, 'Где выполняется агент, текущее: $1'],
  [/^Agent permissions preset selector, current: (.+)$/, 'Выбор профиля разрешений агента, текущий: $1'],
  [/^Agent permissions preset: (.+)$/, 'Профиль разрешений агента: $1'],
  [/^Inherits your Global Permissions when working (.+)\.$/, 'Наследует глобальные разрешения при работе $1.'],
  [/^Review permissions for (.+)$/, 'Проверить разрешения для $1'],
  [/^Hidden by policy \((.+)\)\.$/, 'Скрыто политикой ($1).'],
  [/^Blocked: (.+)$/, 'Заблокировано: $1'],
  [/^(\d+) Files? With Changes$/, '$1 изменённых файлов'],
  [/^\+(\d+) more \(Show all\)$/, '+$1 ещё (показать все)'],
  [/^See (\d+) more(.*)$/, 'Показать ещё $1$2'],
  [/^See all \((.+)\)$/, 'Показать все ($1)'],
  [/^Send all \((\d+)\)$/, 'Отправить все ($1)'],
  [/^Stop (\d+) selected$/, 'Остановить выбранные ($1)'],
  [/^Sort and filter conversations \((\d+) active\)$/, 'Сортировка и фильтр диалогов (активно: $1)'],
  [/^(.+) Queues after the turn$/, '$1 — в очередь после хода'],
  [/^(.+) Sends immediately$/, '$1 — отправить сразу'],
  [/^Select (.+) Theme$/, 'Выбрать тему $1'],
  [/^Choose (.+)'s Voice$/, 'Выбрать голос $1'],
  [/^Playback speed ([0-9.]+)x$/, 'Скорость воспроизведения $1x'],
  [/^Zoom (\d+)%, reset to fit$/, 'Масштаб $1%, сбросить по размеру'],
  [/^Downloads, (\d+)% complete$/, 'Загрузки: $1% завершено'],

  // Plugins, Marketplace, Accounts & Actions
  [/^Build with (.+) Plugins$/, 'Разработка с плагинами $1'],
  [/^Plugins in (.+)$/, 'Плагины в $1'],
  [/^Adding plugins from (.+)$/, 'Добавление плагинов из $1'],
  [/^Search for "(.+)" in the Marketplace$/, 'Найти «$1» в магазине'],
  [/^Search Google for "(.+)"$/, 'Найти «$1» в Google'],
  [/^See more in (.+)$/, 'Показать больше в $1'],
  [/^See less in (.+)$/, 'Свернуть в $1'],
  [/^Open the (.+) plugin$/, 'Открыть плагин $1'],
  [/^Open (.+) skill$/, 'Открыть навык $1'],
  [/^Review (.+) before installing$/, 'Проверить $1 перед установкой'],
  [/^Account this MCP server uses: (.+)$/, 'Аккаунт для этого MCP-сервера: $1'],
  [/^The (.+) MCP server requires configuration parameters before it can be started\.$/, 'Для запуска MCP-сервера $1 требуются параметры конфигурации.'],
  [/^Sign in from the (.+) panel\.$/, 'Войдите через панель $1.'],
  [/^Sign in to use (.+)!$/, 'Войдите, чтобы использовать $1!'],
  [/^Sign in to (.+) remotely$/, 'Удалённый вход в $1'],
  [/^Sign in to (.+)$/, 'Войти в $1'],
  [/^Connected to (.+)$/, 'Подключено к $1'],
  [/^Couldn't connect to (.+)$/, 'Не удалось подключиться к $1'],
  [/^Configure (.+), values missing$/, 'Настроить $1 (не хватает значений)'],
  [/^Configure (.+)$/, 'Настроить $1'],
  [/^Reconnect (.+)$/, 'Переподключить $1'],
  [/^Disconnect (.+)$/, 'Отключить $1'],
  [/^Connect (.+)$/, 'Подключить $1'],
  [/^Install (.+)$/, 'Установить $1'],
  [/^Enable (.+)$/, 'Включить $1'],
  [/^Loading (.+)\.\.\.$/, 'Загрузка $1...'],
  [/^Details for (.+)$/, 'Подробнее о $1'],
  [/^More actions for (.+)$/, 'Другие действия для $1'],
  [/^More options for (.+)$/, 'Дополнительные параметры для $1'],
  [/^Reset (.+) to default$/, 'Сбросить $1 по умолчанию'],
  [/^Created automation "(.+)"\.$/, 'Создана автоматизация «$1».'],
  [/^Deleted "(.+)"\.$/, 'Удалено: «$1».'],
  [/^Enabled "(.+)"\.$/, 'Включено: «$1».'],
  [/^Started "(.+)"\.$/, 'Запущено: «$1».'],
  [/^Restarted "(.+)"\.$/, 'Перезапущено: «$1».'],
  [/^Failed to start "(.+)"\.$/, 'Не удалось запустить «$1».'],
  [/^Failed to save "(.+)"$/, 'Не удалось сохранить «$1»'],
  [/^Failed to delete "(.+)"$/, 'Не удалось удалить «$1»'],
  [/^Failed to update "(.+)"$/, 'Не удалось обновить «$1»'],
  [/^Failed to load (.+)$/, 'Не удалось загрузить $1'],
  [/^You have (\d+) conversations in progress\. Updating will interrupt them, and they will automatically resume once the update completes\.$/, 'У вас есть активные диалоги ($1). Обновление приостановит их и автоматически возобновит после завершения.'],
  [/^You have (\d+) conversations in progress\. Updating will cancel them and you'll need to manually restart them\.$/, 'У вас есть активные диалоги ($1). Обновление отменит их, и потребуется перезапустить их вручную.']
];
