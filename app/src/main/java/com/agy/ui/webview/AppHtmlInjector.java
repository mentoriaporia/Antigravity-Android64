package com.agy.ui.webview;

import android.util.Log;

import com.agy.bridge.AndroidBridge;
import com.agy.theme.ThemeManager;

import org.json.JSONObject;

/**
 * Injects the boot config, capability-wrapped {@code window.Android} facade,
 * and the {@code startup_ready} script ahead of the top-level app UI.
 */
public final class AppHtmlInjector {

    private static final String TAG = "WebViewHost";

    /** Web layer generates the ready signal under generated/patches. */
    private static final String READY_SCRIPT = "./generated/patches/startup_ready.js";

    private AppHtmlInjector() {
    }

    public static String inject(String html, AndroidBridge bridge, ThemeManager theme) {
        String boot;
        try {
            JSONObject config = new JSONObject(bridge.getConfigInternal());
            JSONObject endpoints = new JSONObject();
            String base = bridge.getEngineBaseUrl();
            endpoints.put("core", base);
            endpoints.put("core_http", base);
            endpoints.put("enginePort", bridge.getEnginePort());
            String nbKey = JSONObject.quote(bridge.getNativeBindingName());
            String bTok = JSONObject.quote(bridge.getBridgeAuthToken());
            boot = "<script>(function(){"
                    + "var _nb=window[" + nbKey + "];"
                    + "var _bt=" + bTok + ";"
                    + "try{delete window[" + nbKey + "];}catch(_e){}"
                    + "if(_nb){"
                    + "var _api=Object.freeze({"
                    + "onUiReady:function(){return _nb.onUiReady(_bt);},"
                    + "onUiError:function(m){return _nb.onUiError(_bt,String(m||''));},"
                    + "setTheme:function(m){return _nb.setTheme(_bt,String(m||''));},"
                    + "setThemeByUser:function(m){return _nb.setThemeByUser(_bt,String(m||''));},"
                    + "onVisualThemeChanged:function(v){return _nb.onVisualThemeChanged(_bt,String(v||''));},"
                    + "getTheme:function(){return _nb.getTheme();},"
                    + "isDesktopMode:function(){return _nb.isDesktopMode();},"
                    + "setDesktopMode:function(e){return _nb.setDesktopMode(_bt,!!e);},"
                    + "isEngineReady:function(){return _nb.isEngineReady();},"
                    + "getEnginePort:function(){return _nb.getEnginePort();},"
                    + "getEngineBaseUrl:function(){return _nb.getEngineBaseUrl();},"
                    + "getCsrfToken:function(){return _nb.getCsrfTokenAuth(_bt);},"
                    + "getConfig:function(){return _nb.getConfigAuth(_bt);},"
                    + "openUrl:function(u){return _nb.openUrlAuth(_bt,String(u||''));},"
                    + "exec:function(c){return _nb.execAuth(_bt,String(c||''));},"
                    + "shizuku:function(c){return _nb.execAuth(_bt,String(c||''));},"
                    + "shizukuAvailable:function(){return _nb.shizukuAvailableAuth(_bt);},"
                    + "postNotification:function(t,m,g){return _nb.postNotificationAuth(_bt,String(t||''),String(m||''),String(g||''));},"
                    + "notificationsEnabled:function(){return _nb.notificationsEnabledAuth(_bt);},"
                    + "cancelNotification:function(g){return _nb.cancelNotificationAuth(_bt,String(g||''));},"
                    + "listNotifications:function(){return _nb.listNotificationsAuth(_bt);},"
                    + "saveBlob:function(d,f,m){return _nb.saveBlobAuth(_bt,String(d||''),String(f||''),String(m||''));},"
                    + "installMarketplacePlugin:function(n,u,c,m,v){return _nb.installMarketplacePluginAuth(_bt,n||'',u||'',c||'',m||'',v||'');},"
                    + "postProcessInstalledPlugin:function(n){return _nb.postProcessInstalledPluginAuth(_bt,n||'');},"
                    + "uninstallMarketplacePlugin:function(n){return _nb.uninstallMarketplacePluginAuth(_bt,n||'');},"
                    + "getMicAccessStatus:function(){return _nb.getMicAccessStatus();},"
                    + "requestMicAccess:function(id){return _nb.requestMicAccessAuth(_bt,String(id||''));},"
                    + "openAppSettings:function(){return _nb.openAppSettingsAuth(_bt);},"
                    + "getAppVersion:function(){return _nb.getAppVersion();},"
                    + "getUpdateStateJson:function(){return _nb.getUpdateStateJson();},"
                    + "checkForAppUpdates:function(m){return _nb.checkForAppUpdatesAuth(_bt,!!m);},"
                    + "applyAppUpdate:function(){return _nb.applyAppUpdateAuth(_bt);},"
                    + "getBackupStateJson:function(){return _nb.getBackupStateJson();},"
                    + "setBackupOptions:function(c,s,p){return _nb.setBackupOptionsAuth(_bt,!!c,!!s,!!p);},"
                    + "exportBackup:function(c,s,p){return _nb.exportBackupAuth(_bt,!!c,!!s,!!p);},"
                    + "restoreBackup:function(){return _nb.restoreBackupAuth(_bt);},"
                    + "refreshBackupStats:function(f){return _nb.refreshBackupStatsAuth(_bt,!!f);},"
                    + "getAppLanguage:function(){return _nb.getAppLanguage();},"
                    + "getResolvedAppLanguage:function(){return _nb.getResolvedAppLanguage();},"
                    + "setAppLanguage:function(m){return _nb.setAppLanguageAuth(_bt,String(m||'auto'));},"
                    + "getPowerSettingsJson:function(){return _nb.getPowerSettingsJson();},"
                    + "setPowerSettings:function(k,s,m){return _nb.setPowerSettingsAuth(_bt,!!k,!!s,Number(m)||0);},"
                    + "stopCoreAndExit:function(){return _nb.stopCoreAndExitAuth(_bt);},"
                    + "relaunchApp:function(){return _nb.relaunchAppAuth(_bt);},"
                    + "reportAgentActivity:function(){return _nb.reportAgentActivityAuth(_bt);},"
                    + "apiServerGetState:function(){return _nb.apiServerGetStateAuth(_bt);},"
                    + "apiServerDetectProvider:function(k,u){return _nb.apiServerDetectProviderAuth(_bt,String(k||''),String(u||''));},"
                    + "apiServerSaveServer:function(p){return _nb.apiServerSaveServerAuth(_bt,String(p||'{}'));},"
                    + "apiServerDeleteServer:function(id){return _nb.apiServerDeleteServerAuth(_bt,String(id||''));},"
                    + "apiServerToggleServer:function(id,e){return _nb.apiServerToggleServerAuth(_bt,String(id||''),!!e);},"
                    + "apiServerTestServer:function(id,r){return _nb.apiServerTestServerAuth(_bt,String(id||''),String(r||''));},"
                    + "apiServerDiscoverModels:function(id,r){return _nb.apiServerDiscoverModelsAuth(_bt,String(id||''),String(r||''));},"
                    + "apiServerUpsertModel:function(sid,m){return _nb.apiServerUpsertModelAuth(_bt,String(sid||''),String(m||'{}'));},"
                    + "apiServerToggleModel:function(sid,mid,e){return _nb.apiServerToggleModelAuth(_bt,String(sid||''),String(mid||''),!!e);},"
                    + "apiServerDeleteModel:function(sid,mid){return _nb.apiServerDeleteModelAuth(_bt,String(sid||''),String(mid||''));},"
                    + "apiServerTestModel:function(sid,mid,r){return _nb.apiServerTestModelAuth(_bt,String(sid||''),String(mid||''),String(r||''));},"
                    + "apiServerSetActiveModel:function(ref,cid){return _nb.apiServerSetActiveModelAuth(_bt,String(ref||''),String(cid||''));},"
                    + "apiServerSetFallback:function(e,o){return _nb.apiServerSetFallbackAuth(_bt,!!e,String(o||'[]'));},"
                    + "apiServerListConversations:function(){return _nb.apiServerListConversationsAuth(_bt);},"
                    + "apiServerCreateConversation:function(t,s,m){return _nb.apiServerCreateConversationAuth(_bt,String(t||''),String(s||''),String(m||''));},"
                    + "apiServerGetConversation:function(id){return _nb.apiServerGetConversationAuth(_bt,String(id||''));},"
                    + "apiServerDeleteConversation:function(id){return _nb.apiServerDeleteConversationAuth(_bt,String(id||''));},"
                    + "apiServerUpdateSystemInstruction:function(id,s){return _nb.apiServerUpdateSystemInstructionAuth(_bt,String(id||''),String(s||''));},"
                    + "apiServerSendChat:function(p){return _nb.apiServerSendChatAuth(_bt,String(p||'{}'));},"
                    + "apiServerCancelChat:function(r){return _nb.apiServerCancelChatAuth(_bt,String(r||''));}"
                    + "});"
                    + "try{Object.defineProperty(window,'Android',{value:_api,writable:false,configurable:false});}catch(_e2){window.Android=_api;}"
                    + "window.AndroidBridge=window.Android;"
                    + "}"
                    + "window.__APP_CONFIG__=" + config.toString() + ";"
                    + "window.__AG_ENDPOINTS__=" + endpoints.toString() + ";"
                    + "window.__AG_CSRF__=" + JSONObject.quote(bridge.getCsrfTokenInternal()) + ";"
                    + "window.__AG_LANG__=" + JSONObject.quote(bridge.getAppLanguage()) + ";"
                    + "window.__AG_RESOLVED_LANG__=" + JSONObject.quote(bridge.getResolvedAppLanguage()) + ";"
                    + "window.__AG_HOST_THEME__="
                    + JSONObject.quote(theme != null && theme.mode() == com.agy.theme.ThemeColors.MODE_DARK ? "dark"
                            : (theme != null && theme.mode() == com.agy.theme.ThemeColors.MODE_LIGHT ? "light" : "system")) + ";"
                    + "window.__AG_RESOLVED_THEME__="
                    + JSONObject.quote(theme != null ? theme.getTheme() : "light") + ";"
                    + "window.__agMicCallbacks={};"
                    + "window.__agResolveMicAccess=function(id,st){var fn=window.__agMicCallbacks[id];if(fn){delete window.__agMicCallbacks[id];fn(st);}};"
                    + "window.desktopMic={"
                    + "getAccessStatus:function(){try{if(window.Android&&typeof window.Android.getMicAccessStatus==='function')return Promise.resolve(window.Android.getMicAccessStatus());}catch(e){}return Promise.resolve('granted');},"
                    + "requestAccess:function(){return new Promise(function(resolve){try{if(window.Android&&typeof window.Android.getMicAccessStatus==='function'){if(window.Android.getMicAccessStatus()==='granted'){resolve('granted');return;}var id='mic_'+Date.now()+'_'+Math.random().toString(36).slice(2);window.__agMicCallbacks[id]=resolve;window.Android.requestMicAccess(id);return;}}catch(e){}resolve('granted');});},"
                    + "openSystemPreferences:function(){try{if(window.Android&&typeof window.Android.openAppSettings==='function')window.Android.openAppSettings();}catch(e){}return Promise.resolve();}"
                    + "};"
                    + "if(navigator.permissions&&typeof navigator.permissions.query==='function'){"
                    + "var _agOrigPermQuery=navigator.permissions.query.bind(navigator.permissions);"
                    + "navigator.permissions.query=function(d){try{if(d&&d.name==='microphone'&&window.Android&&typeof window.Android.getMicAccessStatus==='function'&&window.Android.getMicAccessStatus()==='granted'){return Promise.resolve({state:'granted',onchange:null,addEventListener:function(){},removeEventListener:function(){}});}}catch(e){}return _agOrigPermQuery(d);};"
                    + "}"
                    + "})();</script>"
                    // Signals first paint back to native (AndroidBridge.onUiReady)
                    // so the splash is dismissed on real content, not a timer.
                    + "<script src=\"" + READY_SCRIPT + "\"></script>";
        } catch (Exception e) {
            Log.w(TAG, "config injection failed", e);
            return html;
        }
        int head = html.indexOf("<head>");
        if (head >= 0) {
            int at = head + "<head>".length();
            return html.substring(0, at) + "\n" + boot + html.substring(at);
        }
        return boot + html;
    }
}
