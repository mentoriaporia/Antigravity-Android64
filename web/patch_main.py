#!/usr/bin/env python3
"""
web/patch_main.py - Dynamic patcher for web/main.js (Antigravity v2.42.0 Android UI).

Applies:
1. Android Bridge theme sync hooks (window.Android.getTheme / setTheme / setThemeByUser).
2. Original PC AuxPane v2 redesign (Search tabs/files/plugins/subagents/artifacts/tasks)
   and the header Overview floating popover button (DOd -> OverviewToggleIconButton) on Mobile & Desktop.
3. Original PC Customizations (Smart Marketplace V3 | Installed + v2.42.0 +Add menu & updates),
   Automations, and Android Application anchor inside Settings -> General (upstream v2.42.0 sectioned settings).
4. Voice Mode, Microphone, Permissions Selector badge, Orchestrator Model Selection, /sdcard default path, and touch/menu fixes.
5. Global Root ErrorBoundary (__AgRootEB) above SettingsModal & Router.
6. Android host sandbox capability check (MMa()) so Android WebView never masquerades as desktop Linux with user namespaces.
7. Lexical composer Arabic/RTL BiDi isolation (agy-lexical-composer).
8. Gemini API Key (BYOK) in Settings -> Models + native Android relaunchApp().
9. Official plugin OAuth flow (listPluginAuthProviders, local loopback redirect, window.Android.openUrl) and PDF.js error unmask.
10. Background WebView notification visibility gate (document.visibilityState === "hidden" || !document.hasFocus()).
"""

import os
import sys


def must_replace(content, old, new, label):
    cnt = content.count(old)
    if cnt != 1:
        raise RuntimeError(f"[web-patch-2.42.0] expected count=1 for {label}, got {cnt}")
    print(f"  [OK] {label}")
    return content.replace(old, new, 1)


LOADER_INIT_V3 = (
    'typeof window!=="undefined"&&!window.__agMpSmartV3&&(window.__agMpSmartV3=!0,window.__agLoadMarketplaceCatalog=()=>{'
    'if(window.__agMpCatalog)return Promise.resolve(window.__agMpCatalog);'
    'if(window.__agMpCatalogPromise)return window.__agMpCatalogPromise;'
    'window.__agMpCatalogPromise=(async()=>{'
    'var base={featured:[],search:{customizations:[],groups:[]},details:{}};'
    'try{var r=await fetch("/marketplace_catalog.json");if(r.ok)base=await r.json()}catch(_e){}'
    'try{var ac=typeof AbortController!=="undefined"?new AbortController:null,tid=ac?setTimeout(()=>ac.abort(),3500):null,'
    'r2=await fetch("https://raw.githubusercontent.com/Yhoanes/antigravity-android-plugins/main/catalog.json",ac?{signal:ac.signal}:void 0);'
    'tid&&clearTimeout(tid);'
    'if(r2.ok){var rem=await r2.json();if(rem&&typeof rem==="object"){'
    'var rc=(rem.search&&rem.search.customizations)||[],bc=(base.search&&base.search.customizations)||[],rIds=new Set(rc.map(x=>x.id)),'
    'mc=rc.map(x=>Object.assign({_androidNative:!0},x)).concat(bc.filter(x=>!rIds.has(x.id))),'
    'rg2=(rem.search&&rem.search.groups)||[],bg=(base.search&&base.search.groups)||[],rgIds=new Set(rg2.map(x=>x.id)),'
    'mg=rg2.concat(bg.filter(x=>!rgIds.has(x.id))),'
    'bf=(base.featured||[]).filter(x=>x.id!=="android-featured-hero");'
    'base={schema:1,featured:bf,search:{customizations:mc,groups:mg},details:Object.assign({},base.details||{},rem.details||{})}'
    '}}}catch(_e2){}'
    'window.__agMpCatalog=base;return base})();'
    'return window.__agMpCatalogPromise})'
)

NEW_MP_BLOCK_V3 = (
    'searchMarketplace:async z=>{' + LOADER_INIT_V3 + ';'
    'var _SMR=wia.file.messages.find(m=>m.name==="SearchMarketplaceResponse"),'
    '_q=(z.query??"").trim().toLowerCase(),_gid=z.groupId??"",_pt=z.pageToken??"";'
    'var [_cat,_sr]=await Promise.all([window.__agLoadMarketplaceCatalog().catch(()=>null),_gid==="built-for-android"?Promise.resolve(null):n(B=>B.searchMarketplace(Ec(wia,{query:z.query??"",groupId:_gid,pageToken:_pt}))).catch(()=>null)]);'
    'try{var _allCat=(_cat&&_cat.search&&_cat.search.customizations)||[],_allGrps=(_cat&&_cat.search&&_cat.search.groups)||[],_hasLive=!!(_sr&&_sr.customizations&&_sr.customizations.length>0);'
    'if(_pt&&_hasLive){var _natRaw=_allCat.filter(x=>x._androidNative);if(_natRaw.length>0){var _natMsg=Tf(_SMR,{customizations:_natRaw,groups:[]},{ignoreUnknownFields:!0}),_nm=new Map((_natMsg.customizations||[]).map(x=>[x.id,x]));_sr.customizations=_sr.customizations.map(x=>_nm.get(x.id)||x)}return _sr}'
    'var _srcItems=_hasLive?_allCat.filter(x=>x._androidNative):_allCat,_srcGrps=_hasLive?_allGrps.filter(x=>x.id==="built-for-android"||x._androidNative):_allGrps;'
    'if(_gid){var _g=_allGrps.find(x=>x.id===_gid);_srcItems=_g?_srcItems.filter(x=>_g.memberIds&&_g.memberIds.includes(x.id)):[]}'
    'if(_q){_srcItems=_srcItems.filter(x=>(x.displayName||"").toLowerCase().includes(_q)||(x.id||"").toLowerCase().includes(_q)||(x.description||"").toLowerCase().includes(_q))}'
    'var _localMsg=Tf(_SMR,{customizations:_srcItems,groups:_q||_gid?[]:_srcGrps},{ignoreUnknownFields:!0});'
    'if(_hasLive){var _fullNatMsg=Tf(_SMR,{customizations:_allCat.filter(x=>x._androidNative),groups:[]},{ignoreUnknownFields:!0}),_natById=new Map((_fullNatMsg.customizations||[]).map(x=>[x.id,x])),_seen=new Set((_localMsg.customizations||[]).map(x=>x.id)),_merged=(_localMsg.customizations||[]).slice();'
    'for(var _it of _sr.customizations){var _rep=_natById.get(_it.id)||_it;if(!_seen.has(_rep.id)){_seen.add(_rep.id);_merged.push(_rep)}}'
    'var _gSeen=new Set((_localMsg.groups||[]).map(x=>x.id)),_mGrps=_q||_gid?[]:(_localMsg.groups||[]).slice();'
    'if(!_q&&!_gid&&_sr.groups){for(var _gp of _sr.groups){if(!_gSeen.has(_gp.id)){_gSeen.add(_gp.id);_mGrps.push(_gp)}}}'
    '_localMsg.customizations=_merged;_localMsg.groups=_mGrps;_localMsg.nextPageToken=_sr.nextPageToken||""}'
    'return _localMsg}catch(_e2){return _sr||Tf(_SMR,{customizations:[],groups:[]},{ignoreUnknownFields:!0})}},'
    'getMarketplaceCustomization:async z=>{' + LOADER_INIT_V3 + ';'
    'var _GCR=Dia.file.messages.find(m=>m.name==="GetMarketplaceCustomizationResponse"),'
    '_cat=await window.__agLoadMarketplaceCatalog().catch(()=>null),_localItem=((_cat&&_cat.search&&_cat.search.customizations)||[]).find(x=>x.id===z.id),_localDet=(_cat&&_cat.details&&_cat.details[z.id])||(_localItem?{customization:_localItem}:null);'
    'if((_localItem&&_localItem._androidNative)||(_localDet&&_localDet.customization&&_localDet.customization._androidNative)){return Tf(_GCR,_localDet,{ignoreUnknownFields:!0})}'
    'try{var _gr=await n(B=>B.getMarketplaceCustomization(Ec(Dia,{id:z.id,includePreview:z.includePreview??!1})));if(_gr&&_gr.customization)return _gr}catch(_e){}'
    'return Tf(_GCR,_localDet||{},{ignoreUnknownFields:!0})},'
    'getMarketplaceBundles:async z=>{var _GBR=via.file.messages.find(m=>m.name==="GetMarketplaceBundlesResponse");try{return await n(B=>B.getMarketplaceBundles(Ec(via,{ids:z.ids??[]})))}catch(_e){return Tf(_GBR,{bundles:[],customizations:[]},{ignoreUnknownFields:!0})}},'
    'getMarketplaceFeatured:async()=>{' + LOADER_INIT_V3 + ';'
    'var _GFR=xia.file.messages.find(m=>m.name==="GetMarketplaceFeaturedResponse");'
    'try{var _fr=await n(z=>z.getMarketplaceFeatured(Ec(xia,{})));if(_fr&&_fr.featured&&_fr.featured.length>0)return _fr}catch(_e){}'
    'try{var _cat=await window.__agLoadMarketplaceCatalog();return Tf(_GFR,{featured:((_cat&&_cat.featured)||[]).filter(x=>x.id!=="android-featured-hero"),customizations:(_cat&&_cat.search&&_cat.search.customizations)||[]},{ignoreUnknownFields:!0})}catch(_e2){return Tf(_GFR,{featured:[],customizations:[]},{ignoreUnknownFields:!0})}},'
    'getOnboardingPersonas:async()=>n(z=>z.getOnboardingPersonas(Ec(yia,{}))),'
    'detectExternalAgentMigrations:async()=>n(z=>z.detectExternalAgentMigrations(Ec(zia,{}))),'
    'importExternalAgentMigrations:async z=>n(B=>B.importExternalAgentMigrations(Ec(Aia,{selectedItemIds:z.selectedItemIds,selectedSessionIds:z.selectedSessionIds}))),'
    'getMarketplacePluginUpdates:async z=>n(B=>B.getMarketplacePluginUpdates(Ec(Bia,{}),z?.signal?{signal:z.signal}:void 0)),'
    'dismissMarketplacePluginUpdates:async z=>n(B=>B.dismissMarketplacePluginUpdates(Ec(Cia,{ids:z?.ids??[]}))),'
    'installCustomization:async z=>{' + LOADER_INIT_V3 + ';'
    'var _ICR=Eia.file.messages.find(m=>m.name==="InstallCustomizationResponse"),'
    '_cat=await window.__agLoadMarketplaceCatalog().catch(()=>null),_c=((_cat&&_cat.search&&_cat.search.customizations)||[]).find(x=>x.id===z.id),_pname=(z.id||"").split("/").pop(),_url=(_c&&_c.source&&_c.source.archive&&_c.source.archive.url)||"",_mp=(_c&&_c.marketplace)||"antigravity-plugins-official",_ver=(_c&&_c.version)||"1.0.0",_isNat=!!(_c&&_c._androidNative)||["agy-video-studio","agy-office-studio","agy-device-hub","craft-anything","chrome-devtools-plugin","android-cli-plugin","science"].includes(_pname);'
    'if(_isNat&&window.Android&&window.Android.installMarketplacePlugin){try{var _njr=JSON.parse(window.Android.installMarketplacePlugin(_pname,_url,z.id,_mp,_ver));await new Promise(r=>setTimeout(r,350));return Tf(_ICR,_njr,{ignoreUnknownFields:!0})}catch(_ne){}}'
    'try{var _ir=await n(B=>B.installCustomization(Ec(Eia,{id:z.id,bundleId:z.bundleId,isUpgrade:z.isUpgrade,excludedMemberIds:z.excludedMemberIds??[]})));if(_ir&&_ir.success){try{window.Android&&window.Android.postProcessInstalledPlugin&&window.Android.postProcessInstalledPlugin(_pname)}catch(_pe){}return _ir}}catch(_e){}'
    'try{if(window.Android&&window.Android.installMarketplacePlugin){var _jr=JSON.parse(window.Android.installMarketplacePlugin(_pname,_url,z.id,_mp,_ver));await new Promise(r=>setTimeout(r,350));return Tf(_ICR,_jr,{ignoreUnknownFields:!0})}}catch(_e2){return Tf(_ICR,{success:!1,message:String(_e2)},{ignoreUnknownFields:!0})}'
    'return Tf(_ICR,{success:!1,message:"Marketplace install unavailable"},{ignoreUnknownFields:!0})},'
)


def apply_application_tab_patch(content):
    content = must_replace(
        content,
        'Shortcuts:cW,Voice:cW,Import:cW,App:{feature:{visible:!1},applyFirst:[{runtimeGating:{host:[ej.Electron,ej.Web.Desktop.RemoteControl,ej.Web.Mobile.RemoteControl]},feature:{visible:!0}}],important:[bW]}}',
        'Shortcuts:cW,Voice:cW,Import:cW,App:{feature:{visible:!0}}}',
        "App_visible_feature",
    )
    content = must_replace(
        content,
        'KLc={App:{feature:{visible:!1}}}',
        'KLc={App:{feature:{visible:!0}}}',
        "KLc_App_visible",
    )
    # In v2.42.0 upstream merged App settings into General (Vyd). Mount Android anchor unconditionally above App section.
    content = must_replace(
        content,
        'H.createElement(c2,{screen:"General"}),f&&H.createElement(H.Fragment,null,H.createElement(c2,{screen:"App"}),H.createElement(Jyd,null))',
        'H.createElement(c2,{screen:"General"}),H.createElement("div",{id:"agy-application-settings-anchor",className:"flex flex-col gap-8 w-full"}),f&&H.createElement(H.Fragment,null,H.createElement(c2,{screen:"App"}),H.createElement(Jyd,null))',
        "application_settings_anchor",
    )
    content = must_replace(
        content,
        'var Lvd=({title:a})=>{var b=Jd().core.notificationService,c=(0,H.useCallback)(async()=>{var k=e,l=e;try{l(await k(b.openPreferences()))}finally{k()}},[b])',
        'var Lvd=({title:a})=>{var b=Jd().core.notificationService,c=(0,H.useCallback)(async()=>{try{if(window.Android&&typeof window.Android.openAppSettings==="function"){window.Android.openAppSettings();return}}catch(_e){}var k=e,l=e;try{l(await k(b.openPreferences()))}finally{k()}},[b])',
        "app_notifications_android_settings",
    )
    return content


def apply_android_sandbox_capability_patch(content):
    return must_replace(
        content,
        "MMa=()=>Iqa()?!1:Ts()||JMa()||LMa()",
        'MMa=()=>Iqa()||typeof window!=="undefined"&&window.Android||typeof navigator!=="undefined"&&navigator.userAgent.toLowerCase().includes("android")?!1:Ts()||JMa()||LMa()',
        "MMa_android_sandbox_unsupported",
    )


def apply_lexical_composer_bidi_patch(content):
    return must_replace(
        content,
        "[&_p]:[unicode-bidi:plaintext] [&_li]:[unicode-bidi:plaintext]",
        "agy-lexical-composer",
        "lexical_composer_bidi_isolate",
    )


def apply_gemini_api_key_patch(content):
    content = must_replace(
        content,
        'geminiApiKeys:{feature:{enabled:!1},applyAll:[{runtimeGating:{host:[ej.Electron]},\nfeature:{enabled:!0}}],important:[{runtimeGating:{customFlag:"cli-hosted-session"},feature:null}]}',
        'geminiApiKeys:{feature:{enabled:!0},important:[{runtimeGating:{customFlag:"cli-hosted-session"},feature:null}]}',
        "geminiApiKeys_enabled",
    )
    content = must_replace(
        content,
        'function Ytd({isActive:a,flushDraftRef:b}){var c=Jn(),d=zC(),{logEvent:f}=VK(),g=SK().product.nameShort,h=qk().get("electronNativeFeature")?.relaunchApp,',
        'function Ytd({isActive:a,flushDraftRef:b}){var c=Jn(),d=zC(),{logEvent:f}=VK(),g=SK().product.nameShort,h=qk().get("electronNativeFeature")?.relaunchApp??(typeof window!=="undefined"&&window.Android&&typeof window.Android.relaunchApp==="function"?()=>Promise.resolve(window.Android.relaunchApp()):void 0),',
        "Ytd_android_relaunchApp",
    )
    return content


def apply_plugin_oauth_and_pdf_patch(content):
    content = must_replace(
        content,
        'function $Ee(a){wm(window,a,"_blank","noopener,noreferrer")}',
        'function $Ee(a){try{if(typeof a==="string"&&/^https?:\\/\\//i.test(a)&&typeof window!=="undefined"&&window.Android&&typeof window.Android.openUrl==="function"){window.Android.openUrl(a);return}}catch(_e){}wm(window,a,"_blank","noopener,noreferrer")}',
        "$Ee_android_openUrl",
    )
    content = must_replace(
        content,
        'function Mo(a){typeof window!=="undefined"&&wm(window,a,"_blank","noopener,noreferrer")}',
        'function Mo(a){if(typeof window!=="undefined"){try{if(typeof a==="string"&&/^https?:\\/\\//i.test(a)&&window.Android&&typeof window.Android.openUrl==="function"){window.Android.openUrl(a);return}}catch(_e){}wm(window,a,"_blank","noopener,noreferrer")}}',
        "Mo_android_openUrl",
    )
    content = must_replace(
        content,
        'function lTc(a){a=a?.host;return a!==void 0&&(fj(ej.Web,a)||fj(ej.Extension.Cider,a))?2:1}',
        'function lTc(a){if(typeof window!=="undefined"&&window.Android)return 1;a=a?.host;return a!==void 0&&(fj(ej.Web,a)||fj(ej.Extension.Cider,a))?2:1}',
        "lTc_android_local_oauth_redirect",
    )
    content = must_replace(
        content,
        "function Qcf({viewerRef:a,state:b,defaultFitMode:c,documentKey:d,setActiveFitMode:f,setIsInitialFitPending:g}){var h=(0,H.useRef)(null);(0,H.useEffect)(()=>{var k=",
        "function Qcf({viewerRef:a,state:b,defaultFitMode:c,documentKey:d,setActiveFitMode:f,setIsInitialFitPending:g}){var h=(0,H.useRef)(null);(0,H.useEffect)(()=>{if(b?.error){g(!1);return}var k=",
        "Qcf_pdf_error_unmask",
    )
    return content


def apply_notification_visibility_patch(content):
    # Android WebView can keep DOM focus after its activity moves to the background.
    return must_replace(
        content,
        'else if(typeof document==="undefined"||!document.hasFocus()){try{var g=new Notification(a.title',
        'else if(typeof document==="undefined"||document.visibilityState==="hidden"||!document.hasFocus()){try{var g=new Notification(a.title',
        "notification_visibility",
    )


def patch_main(file_path):
    if not os.path.isfile(file_path):
        print(f"[web-patch-2.42.0] file not found: {file_path}", file=sys.stderr)
        return False

    with open(file_path, "r", encoding="utf-8") as f:
        content = f.read()

    if (
        "Android.getTheme" in content
        and "__agMpSmartV3" in content
        and "__AgRootEB" in content
        and "agy-application-settings-anchor" in content
        and "H.createElement(DOd,null),r!==void 0" in content
        and 'userAgent.toLowerCase().includes("android")?!1:Ts()' in content
        and 'case "Automations":return H.createElement(tEe,null);' in content
        and 'H.createElement("div",{style:{display:c==="Automations"?"block":"none",paddingRight:"2.5rem"}},H.createElement(tEe,null))' in content
        and "agy-lexical-composer" in content
        and 'geminiApiKeys:{feature:{enabled:!0}' in content
        and "window.Android.relaunchApp" in content
        and "window.Android.openUrl" in content
        and "if(b?.error){g(!1);return}" in content
        and 'document.visibilityState==="hidden"||!document.hasFocus()' in content
        and 'case "Automations":return"schedule";' in content
        and 'paddingRight:"2.75rem"' in content
    ):
        print("[web-patch-2.42.0] main.js already patched (v2.42.0 Android UI + Sectioned Settings + Smart Marketplace V3 + RootEB + OAuth/PDF + Notifications)")
        return True

    # 1a. a1c() system theme resolver via window.Android.getTheme()
    content = must_replace(
        content,
        'function a1c(){return typeof window!=="undefined"&&window.matchMedia?window.matchMedia("(prefers-color-scheme: dark)").matches:!1}',
        'function a1c(){try{if(typeof window!=="undefined"&&window.Android&&typeof window.Android.getTheme==="function"){var _t=window.Android.getTheme();if(_t==="dark")return!0;if(_t==="light")return!1}if(typeof window!=="undefined"&&window.__AG_RESOLVED_THEME__){if(window.__AG_RESOLVED_THEME__==="dark")return!0;if(window.__AG_RESOLVED_THEME__==="light")return!1}}catch(_e){}return typeof window!=="undefined"&&window.matchMedia?window.matchMedia("(prefers-color-scheme: dark)").matches:!1}',
        "a1c_system_theme",
    )

    # 1b. J6e(a) hostTheme=system resolver + unconditional startup call
    content = must_replace(
        content,
        'function J6e(a){if(typeof window!=="undefined"){var b=(new URLSearchParams(window.location.search)).get("hostTheme");b!=="dark"&&b!=="light"||Ki.setState(b);',
        'function J6e(a){if(typeof window!=="undefined"){var b=(new URLSearchParams(window.location.search)).get("hostTheme");b==="system"&&(b=typeof window!=="undefined"&&window.Android&&window.Android.getTheme?window.Android.getTheme():(typeof window!=="undefined"?window.__AG_RESOLVED_THEME__:void 0));b!=="dark"&&b!=="light"||Ki.setState(b);',
        "J6e_hostTheme",
    )
    content = must_replace(
        content,
        "f&&J6e(g?.router);",
        "J6e(g?.router);",
        "J6e_startup_call",
    )

    # 1c. Theme sync (window.Android.setTheme, __agOnSystemThemeChanged, setThemeByUser)
    content = must_replace(
        content,
        'B=G=>{m.setState(G);G=U_({hostTheme:b?Ki.getState():void 0,themeMode:G});var I=v.getState();I=G===2?I.light:I.dark;var M=V_(G);D=!0;try{n0c(M,I,G,b)}finally{D=!1}l.setState(M);z(M)}',
        'B=G=>{m.setState(G);var _origG=G;G=U_({hostTheme:b?Ki.getState():void 0,themeMode:G});var I=v.getState();I=G===2?I.light:I.dark;var M=V_(G);D=!0;try{n0c(M,I,G,b)}finally{D=!1}l.setState(M);try{var _m=M.uiTheme==="vs-dark"?"dark":"light",_thm=b||_origG!==1?_m:"system";window.__agSelectedTheme=_thm;window.Android&&window.Android.setTheme&&window.Android.setTheme(_thm)}catch(_e){}z(M)}',
        "theme_setTheme",
    )
    content = must_replace(
        content,
        ':window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change",\n()=>{m.getState()===1&&B(1)});',
        ':(c=()=>{if(c._updating)return;c._updating=!0;try{var _cur=window.Android&&window.Android.getTheme?window.Android.getTheme():window.__AG_RESOLVED_THEME__;if((_cur==="dark"||_cur==="light")&&Ki.getState()!==_cur)Ki.setState(_cur)}catch(_e){}try{m.getState()===1&&B(1)}catch(_e){}try{typeof window!=="undefined"&&window.dispatchEvent(typeof CustomEvent==="function"?new CustomEvent("__ag_theme_change"):new Event("__ag_theme_change"))}catch(_e){}c._updating=!1},c._updating=!1,window.__agOnSystemThemeChanged=c,Ki.onDidChange(()=>{c._updating||c()}),window.matchMedia&&window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change",c));',
        "theme_system_listener",
    )
    content = must_replace(
        content,
        "pushUpdate:G=>{switch(G){case 2:G=2;break;case 3:G=1;break;case 1:G=3;break;default:G=1}y6e(a,G)}",
        'pushUpdate:G=>{var _orig=G;switch(G){case 2:G=2;break;case 3:G=1;break;case 1:G=3;break;default:G=1}y6e(a,G);B(_orig);try{var _um=_orig===2?"light":(_orig===3?"dark":"system");window.Android&&window.Android.setThemeByUser&&window.Android.setThemeByUser(_um)}catch(_e){}}',
        "theme_pushUpdate",
    )

    # 2. AuxPane v2 redesign + Overview popover button (DOd) on Mobile & Desktop
    content = must_replace(
        content,
        'auxPaneComponent:{feature:{overviewPanelMode:"outputs"}}',
        'auxPaneComponent:{feature:{overviewPanelMode:"full",redesignEnabled:!0}}',
        "auxPane_outputs_to_full",
    )
    content = must_replace(
        content,
        'H.createElement(QQd,{cascadeId:a}),r!==void 0&&(r.kind!=="customView"||t.length>\n0)&&H.createElement(n3,{iconName:"dock_to_bottom",onClick:()=>{z()},"aria-label":G,dataTestId:"mobile-toggle-aux-sidebar",size:"icon-touch",showAttentionDot:q})',
        'H.createElement(QQd,{cascadeId:a}),H.createElement(DOd,null),r!==void 0&&(r.kind!=="customView"||t.length>\n0)&&H.createElement(n3,{iconName:"dock_to_bottom",onClick:()=>{z()},"aria-label":G,dataTestId:"mobile-toggle-aux-sidebar",size:"icon-touch",showAttentionDot:q})',
        "mobile_header_DOd",
    )
    content = must_replace(
        content,
        'x=r?H.createElement(dBe,{content:V,sidePanel:ca,statusBar:aa}):H.createElement($Be,',
        'x=r?H.createElement(dBe,{content:I,sidePanel:ca,statusBar:aa}):H.createElement($Be,',
        "mobile_dBe_with_overview_host",
    )
    content = must_replace(
        content,
        'function Y$c(a,b){a=b??a;',
        'function Y$c(a,b){a=a??b;',
        "Y$c_keep_open_when_count_positive",
    )
    content = must_replace(
        content,
        '{id:"modifiedFiles",get title(){return K0("modifiedFiles")},defaultEnabled:!1}',
        '{id:"modifiedFiles",get title(){return K0("modifiedFiles")},defaultEnabled:!0}',
        "enable_modifiedFiles_by_default",
    )
    content = must_replace(
        content,
        '{type:"fileView",id:"open-file",get title(){return chrome.i18n.getMessage("8000827999079388906")},\nicon:H.createElement(Ix,{name:"draft",size:16}),veKey:"v31",onSelect:({logEvent:a,commandsService:b})=>{a("aux_new_tab_open_file_click");b?.executeCommand("openCommandPalette")}}',
        '{type:"fileView",id:"open-file",get title(){return chrome.i18n.getMessage("8000827999079388906")},\nicon:H.createElement(Ix,{name:"draft",size:16}),veKey:"v31",onSelect:({logEvent:a,openSidePanelTab:b,panelScope:c})=>{a("aux_new_tab_open_file_click");b({type:"fileView",fileView:{}},void 0,{panelScope:c,keepOpen:!0,source:"new_tab_card"})}}',
        "open_file_card",
    )
    content = must_replace(
        content,
        'fileExplorerTab:{feature:{isEnabled:!1},',
        'fileExplorerTab:{feature:{isEnabled:!0},',
        "fileExplorerTab_main",
    )

    # 3. Enable Plugins/Marketplace V3 & Automations and wire them inside Settings
    content = must_replace(
        content,
        'plugins:{feature:!1,applyAll:[{runtimeGating:{customFlag:"enable-plugins"},feature:!0}]}',
        'plugins:{feature:!0,applyAll:[{runtimeGating:{customFlag:"enable-plugins"},feature:!0}]}',
        "plugins_feature",
    )
    content = must_replace(
        content,
        'y=Fi(b.getExperimentEnabledProvider("enable-sidecars"),D=>l&&(m||D));',
        'y=Ji(!0);',
        "extensibility_y",
    )
    content = must_replace(
        content,
        'showUISidecars:b.getExperimentEnabledProvider("enable-ui-sidecars"),showDeclaredPermissions:b.getExperimentEnabledProvider("jetski-sidecar-declared-permissions"),',
        'showUISidecars:Ji(!0),showDeclaredPermissions:b.getExperimentEnabledProvider("jetski-sidecar-declared-permissions"),',
        "extensibility_flags",
    )
    content = must_replace(
        content,
        'deletePlugin:async z=>n(async B=>{var D=Ec(jia);D.pluginId=z.pluginId;return B.deletePlugin(D)}),listPluginAuthProviders:async z=>n(B=>B.listPluginAuthProviders(Ec(kia,z??{}))),',
        'deletePlugin:async z=>{try{var _dr=await n(async B=>{var D=Ec(jia);D.pluginId=z.pluginId;return B.deletePlugin(D)});if(_dr&&_dr.success!==!1)return _dr}catch(_e){}try{if(window.Android&&window.Android.uninstallMarketplacePlugin&&window.Android.uninstallMarketplacePlugin(z.pluginId)){await new Promise(r=>setTimeout(r,250));return{success:!0,message:""}}}catch(_e2){}return{success:!1,message:"Failed to delete plugin"}},listPluginAuthProviders:async z=>{try{return await n(B=>B.listPluginAuthProviders(Ec(kia,z??{})))}catch(_e){return{providers:[]}}},',
        "deletePlugin_and_authProviders_fallback",
    )
    content = must_replace(
        content,
        'searchMarketplace:async z=>n(B=>B.searchMarketplace(Ec(wia,{query:z.query??"",groupId:z.groupId??\n"",pageToken:z.pageToken??""}))),getMarketplaceCustomization:async z=>n(B=>B.getMarketplaceCustomization(Ec(Dia,{id:z.id,includePreview:z.includePreview??!1}))),getMarketplaceBundles:async z=>n(B=>B.getMarketplaceBundles(Ec(via,{ids:z.ids??[]}))),getMarketplaceFeatured:async()=>n(z=>z.getMarketplaceFeatured(Ec(xia,{}))),getOnboardingPersonas:async()=>n(z=>z.getOnboardingPersonas(Ec(yia,{}))),detectExternalAgentMigrations:async()=>n(z=>z.detectExternalAgentMigrations(Ec(zia,{}))),importExternalAgentMigrations:async z=>\nn(B=>B.importExternalAgentMigrations(Ec(Aia,{selectedItemIds:z.selectedItemIds,selectedSessionIds:z.selectedSessionIds}))),getMarketplacePluginUpdates:async z=>n(B=>B.getMarketplacePluginUpdates(Ec(Bia,{}),z?.signal?{signal:z.signal}:void 0)),dismissMarketplacePluginUpdates:async z=>n(B=>B.dismissMarketplacePluginUpdates(Ec(Cia,{ids:z?.ids??[]}))),installCustomization:async z=>n(B=>B.installCustomization(Ec(Eia,{id:z.id,bundleId:z.bundleId,isUpgrade:z.isUpgrade,excludedMemberIds:z.excludedMemberIds??\n[]}))),',
        NEW_MP_BLOCK_V3,
        "marketplace_rpcs_v3",
    )
    content = must_replace(
        content,
        'function HY(a,b){return b.find(c=>rPc(c.installedFrom,a))}',
        'function HY(a,b){return b.find(c=>rPc(c.installedFrom,a)||(a?.id&&FY(c)===a.id.split("/").pop()))}',
        "HY_match_by_dir_fallback",
    )
    content = must_replace(
        content,
        '["App",{sections:[{get title(){return chrome.i18n.getMessage("5555152928001011405")},\nsettings:[mj.KEEP_COMPUTER_AWAKE,mj.RUN_IN_BACKGROUND,mj.AUTO_CHECK_FOR_UPDATES]}]}]]);',
        '["App",{sections:[{get title(){return chrome.i18n.getMessage("5555152928001011405")},\nsettings:[mj.KEEP_COMPUTER_AWAKE,mj.RUN_IN_BACKGROUND,mj.AUTO_CHECK_FOR_UPDATES]}]}],["Automations",{sections:[]}]]);',
        "mac_automations_screen",
    )
    content = must_replace(
        content,
        '{screen:"Customizations",section:"agent"},{screen:"Environments",\nsection:"system"}',
        '{screen:"Customizations",section:"agent"},{screen:"Automations",section:"agent"},{screen:"Environments",\nsection:"system"}',
        "settings_nav_screens",
    )
    content = must_replace(
        content,
        'case "Customizations":return"extension";case "Environments":',
        'case "Customizations":return"extension";case "Automations":return"schedule";case "Environments":',
        "settings_nav_automations_icon",
    )
    content = must_replace(
        content,
        'if(!a)return mac;var b=new Map(mac);b.delete("Customizations");return b',
        'return mac',
        "mac_keep_customizations",
    )
    content = must_replace(
        content,
        'a.get("plugins")&&(n=n.filter(p=>p!=="Customizations"));return n',
        'return n',
        "keep_customizations_in_settings",
    )
    content = must_replace(
        content,
        'var rzd=()=>{var {authorities:a,selectedAuthority:b,setSelectedAuthority:c,selectedGeminiDir:d,selectedConfigDir:f}=YZ(),g=qk().get("projectsCustomizations")?.showHeadCustomizationsInMainScreen??!1,h=(0,H.useMemo)(()=>g?["file:///google/src/files/head/depot/"]:[],[g]);return a.length===0?(h=chrome.i18n.getMessage("5604820754051038624"),H.createElement(Q1,{title:chrome.i18n.getMessage("559517386420690998")},H.createElement("div",{className:"flex items-center gap-2 text-muted-foreground"},H.createElement(nE,\n{size:14,className:"text-muted-foreground"}),h))):H.createElement(qzd,{key:b,geminiDir:d,configDir:f,workspaceUris:h,tabs:a.map(k=>({id:k.authority,label:k.displayName})),selectedAuthority:b,onSelectAuthority:c})}',
        'var rzd=()=>H.createElement(KL,null,H.createElement(CQc,null,H.createElement(vRc,null,H.createElement(V2c,{embedded:!0}))))',
        "rzd_replace_with_marketplace_V2c",
    )
    content = must_replace(
        content,
        'case "Customizations":return H.createElement(rzd,null);',
        'case "Customizations":return H.createElement(rzd,null);case "Automations":return H.createElement(tEe,null);',
        "mobile_automations_screen",
    )
    content = must_replace(
        content,
        'H.createElement("div",{style:{display:c==="Customizations"?"block":"none"}},H.createElement(rzd,null))',
        'H.createElement("div",{style:{display:c==="Customizations"?"block":"none"}},H.createElement(rzd,null)),H.createElement("div",{style:{display:c==="Automations"?"block":"none",paddingRight:"2.5rem"}},H.createElement(tEe,null))',
        "desktop_settings_automations_screen",
    )
    content = must_replace(
        content,
        'c({to:"/",replace:h?.replace,search:k=>{k={...k};delete k.cascadeId;delete k.focused;',
        'c({to:"/",replace:h?.replace,search:k=>{k={...k};delete k.cascadeId;delete k.focused;delete k.settingsOpen;delete k.settingsScreen;delete k.settingsProjectId;delete k.settingsSection;delete k.settingsLocationId;',
        "close_settings_on_home_nav",
    )

    # Dual-mode p2c / U2c / V2c inside Settings modal and on /customizations route
    old_p2c = (
        'function p2c({tab:a,onSelect:b,disabledReasons:c={}}){var d=H.useId(),f=chrome.i18n.getMessage("4017027107572436279");return H.createElement("nav",{"aria-label":f,className:"agy-pill inline-flex items-center h-8 rounded-lg border border-border bg-secondary/20 p-0.5 gap-0.5 select-none","data-testid":"plugins-tabs"},o2c.map(({tab:g,to:h})=>{a:{switch(g){case "browse":var k=chrome.i18n.getMessage("1190329632184314695");break a;case "installed":k=chrome.i18n.getMessage("6881474493510589049");break a}k=\n'
        'void 0}var l=g===a,m=c[g];return m!==void 0?(h=`${d}-${g}`,H.createElement(H.Fragment,{key:g},H.createElement("button",{type:"button","aria-disabled":"true","aria-label":`${k}, ${m}`,"data-tooltip-id":h,className:yj("agy-pill inline-flex items-center justify-center h-full px-2 rounded-md shrink-0 whitespace-nowrap no-underline transition-colors cursor-pointer outline-none focus-visible:ring-1 focus-visible:ring-primary","text-secondary-foreground","opacity-50 !cursor-not-allowed"),"data-testid":`plugins-tab-${g}`},\n'
        'k),H.createElement(RH,{id:h,place:"bottom"},m))):H.createElement(lY,{key:g,to:h,activeOptions:{exact:!0},"aria-current":l?"page":void 0,onClick:()=>{l||b(g)},className:yj("agy-pill inline-flex items-center justify-center h-full px-2 rounded-md shrink-0 whitespace-nowrap no-underline transition-colors cursor-pointer outline-none focus-visible:ring-1 focus-visible:ring-primary",l?"bg-secondary text-foreground":"text-secondary-foreground hover:text-foreground"),"data-testid":`plugins-tab-${g}`},k)}))}'
    )
    new_p2c = (
        'function p2c({tab:a,onSelect:b,disabledReasons:c={},inRoute:inR=!0}){var d=H.useId(),f=chrome.i18n.getMessage("4017027107572436279");return H.createElement("nav",{"aria-label":f,className:"agy-pill inline-flex items-center h-8 rounded-lg border border-border bg-secondary/20 p-0.5 gap-0.5 select-none","data-testid":"plugins-tabs"},o2c.map(({tab:g,to:h})=>{var k=g==="browse"?chrome.i18n.getMessage("1190329632184314695"):g==="installed"?chrome.i18n.getMessage("6881474493510589049"):void 0,l=g===a,m=c[g];if(m!==void 0){h=`${d}-${g}`;return H.createElement(H.Fragment,{key:g},H.createElement("button",{type:"button","aria-disabled":"true","aria-label":`${k}, ${m}`,"data-tooltip-id":h,className:yj("agy-pill inline-flex items-center justify-center h-full px-2 rounded-md shrink-0 whitespace-nowrap no-underline transition-colors cursor-pointer outline-none focus-visible:ring-1 focus-visible:ring-primary","text-secondary-foreground","opacity-50 !cursor-not-allowed"),"data-testid":`plugins-tab-${g}`},k),H.createElement(RH,{id:h,place:"bottom"},m))}var cls=yj("agy-pill inline-flex items-center justify-center h-full px-2 rounded-md shrink-0 whitespace-nowrap no-underline transition-colors cursor-pointer outline-none focus-visible:ring-1 focus-visible:ring-primary",l?"bg-secondary text-foreground":"text-secondary-foreground hover:text-foreground");return inR?H.createElement(lY,{key:g,to:h,activeOptions:{exact:!0},"aria-current":l?"page":void 0,onClick:()=>{l||b(g)},className:cls,"data-testid":`plugins-tab-${g}`},k):H.createElement("button",{key:g,type:"button","aria-current":l?"page":void 0,onClick:()=>{l||b(g)},className:yj(cls,"border-none bg-transparent"),"data-testid":`plugins-tab-${g}`},k)}))}'
    )
    content = must_replace(content, old_p2c, new_p2c, "p2c_dual_mode")

    old_U2c_V2c = (
        'function U2c(a){var b=a.MarkdownRenderer,c=a.scroller,d=a.tabsHost;a=a.searchHost;var {q:f}=Cn({strict:!1}),g=qn({select:L=>L.location.pathname}),h=qk().get("customizations"),{marketplace:k,createDisabledReason:l}=eXc(),{marketplaceDisabled:m}=IL(),n=h?.showPluginUpdates??!1,p=k.kind!=="open"||g.startsWith("/customizations/installed")?"installed":"browse";g=h?.pluginSources??"local";var q=ZY(),r=g==="remote",[t,u]=(0,H.useState)(()=>f??q.searchQuery),[v,x]=(0,H.useState)(f);v!==f&&(x(f),f!==void 0&&\n'
        'u(f));(0,H.useEffect)(()=>{q.searchQuery=t},[q,t]);g=(h?.rankedMarketplace??!1)&&!r;var [y,A]=(0,H.useState)(()=>q.marketplaceCategory);(0,H.useEffect)(()=>{q.marketplaceCategory=y},[q,y]);var C=g?y?.id??"":"";h=h?.showHeaderAddMenu??!1;var z=fWc({skills:R2c,workspaceUris:S2c,refetch:T2c}),B=(0,H.useCallback)(L=>{A(L);c.current&&(c.current.scrollTop=0)},[c]),D=g&&p==="browse",E=chrome.i18n.getMessage("2076400007832484872"),F=chrome.i18n.getMessage("2168145359142833715");E=H.createElement(l2c,{searchQuery:t,\n'
        'onSearchQueryChange:u,placeholder:F,inputTestId:"customizations-search",chips:D&&y?[{id:"category",label:y.label,removeLabel:E,onRemove:()=>{B(null)},testId:"marketplace-category-chip"}]:[],onInputClick:()=>{},onClearClick:()=>{}});var {logTabToggle:G,logSearch:I}=eZ(),M=SWc(t,800),K=(0,H.useRef)(t);(0,H.useEffect)(()=>{r||M===K.current||(K.current=M)&&I(p,M)},[M,p,r,I]);return H.createElement(Q2c,{searchQuery:r?"":t,category:C,onSelectCategory:g?B:void 0,rankedMarketplace:g,enabled:!m&&k.kind!==\n'
        '"hidden"},(!r&&n||k.kind!=="hidden")&&(0,vn.createPortal)(H.createElement(H.Fragment,null,!r&&n&&H.createElement(K2c,{enabled:!m}),k.kind!=="hidden"&&H.createElement(p2c,{tab:p,onSelect:G,disabledReasons:k.kind==="disabled"?{browse:k.reason}:void 0})),d),(0,vn.createPortal)(H.createElement("div",{className:"flex items-center gap-2"},H.createElement("div",{className:"min-w-0 flex-1"},E),D&&H.createElement(q2c,{category:y,onCategoryChange:B}),h&&H.createElement(n2c,{createDisabledReason:l,onAddSkill:z.startPick,\n'
        'isSkillUploadBusy:z.isBusy})),a),h&&z.error&&H.createElement("div",{className:"mb-4"},H.createElement(cY,{error:z.error,onDismiss:z.clearError})),H.createElement(XTc,{value:t},r?H.createElement(N2c,{tab:p,MarkdownRenderer:b}):H.createElement(tn,null)),h&&H.createElement(RVc,{isOpen:!!z.pendingReplaceSkillId,skillId:z.pendingReplaceSkillId,onClose:z.cancelReplace,onConfirm:z.confirmReplace}))}\n'
        'function V2c({MarkdownRenderer:a}={}){vZ("v126");var b=qn({select:u=>Ql(u).customizationsLocationId}),{isScoped:c,requested:d,unavailable:f,pending:g}=RSc(b),h=YSc(),k=!h&&c?d:void 0,l=chrome.i18n.getMessage("3243046395312326102"),m=chrome.i18n.getMessage("424943545922336388",[k?.label??""]),n=(0,H.useRef)(null);(0,H.useLayoutEffect)(()=>{n.current&&n.current.scrollTop!==0&&(n.current.scrollTop=0)},[b]);var [p,q]=(0,H.useState)(null),[r,t]=(0,H.useState)(null);return H.createElement("div",{className:"flex-1 flex flex-col overflow-hidden h-full min-h-0 bg-background"},\n'
        'H.createElement("div",{ref:n,className:"flex-1 overflow-y-auto min-h-0 [scrollbar-gutter:stable]"},H.createElement("div",{className:"sticky top-0 z-20 bg-background"},H.createElement("div",{className:"w-full max-w-4xl mx-auto px-4 sm:px-8 pt-8 pb-4 flex flex-col gap-4"},H.createElement("div",{className:"flex flex-wrap items-center justify-between gap-2 sm:gap-4"},H.createElement("h1",{className:"text-xl font-medium text-foreground select-none sm:px-3 m-0"},k?m:l),H.createElement("div",{className:h?\n'
        '"flex flex-wrap items-center gap-2 sm:gap-3":"flex items-center gap-2.5"},H.createElement("div",{ref:q,className:"contents"}),h&&H.createElement(ZSc,{locationId:b}))),H.createElement("div",{ref:t,className:"contents"}))),H.createElement("div",{className:"w-full max-w-4xl mx-auto px-4 sm:px-8 pt-2 pb-6"},f?H.createElement($Sc,{location:d,locationId:b,pending:g}):p&&r&&H.createElement(MDb,{locationId:b},H.createElement(U2c,{MarkdownRenderer:a,scroller:n,tabsHost:p,searchHost:r})))))};'
    )
    new_U2c_V2c = (
        'function U2c(a){var b=a.MarkdownRenderer||m3,c=a.scroller,d=a.tabsHost,emb=!!a.embedded;a=a.searchHost;var {q:f}=Cn({strict:!1}),g=qn({select:L=>L.location.pathname}),pMid=H.useContext(pza),inR=!emb&&pMid!==void 0&&g.startsWith("/customizations"),[locTab,setLocTab]=(0,H.useState)("browse"),[det,setDet]=(0,H.useState)(null),h=qk().get("customizations"),{marketplace:k,createDisabledReason:l}=eXc(),{marketplaceDisabled:m}=IL(),n=h?.showPluginUpdates??!1,p=k.kind!=="open"?"installed":inR?(g.startsWith("/customizations/installed")?"installed":"browse"):locTab;g=h?.pluginSources??"local";var q=ZY(),r=g==="remote",[t,u]=(0,H.useState)(()=>f??q.searchQuery),[v,x]=(0,H.useState)(f);v!==f&&(x(f),f!==void 0&&u(f));(0,H.useEffect)(()=>{q.searchQuery=t},[q,t]);'
        '(0,H.useEffect)(()=>{if(!inR){window.__agCustSelect=setDet;window.__agCustTab=setLocTab;return()=>{if(window.__agCustSelect===setDet)window.__agCustSelect=null;if(window.__agCustTab===setLocTab)window.__agCustTab=null}}},[inR]);'
        'g=(h?.rankedMarketplace??!1)&&!r;var [y,A]=(0,H.useState)(()=>q.marketplaceCategory);(0,H.useEffect)(()=>{q.marketplaceCategory=y},[q,y]);var C=g?y?.id??"":"";h=h?.showHeaderAddMenu??!1;var z=fWc({skills:R2c,workspaceUris:S2c,refetch:T2c}),B=(0,H.useCallback)(L=>{A(L);c.current&&(c.current.scrollTop=0)},[c]),D=g&&p==="browse",E=chrome.i18n.getMessage("2076400007832484872"),F=chrome.i18n.getMessage("2168145359142833715");E=H.createElement(l2c,{searchQuery:t,onSearchQueryChange:u,placeholder:F,inputTestId:"customizations-search",chips:D&&y?[{id:"category",label:y.label,removeLabel:E,onRemove:()=>{B(null)},testId:"marketplace-category-chip"}]:[],onInputClick:()=>{},onClearClick:()=>{}});var {logTabToggle:G,logSearch:I}=eZ(),M=SWc(t,800),K=(0,H.useRef)(t);(0,H.useEffect)(()=>{r||M===K.current||(K.current=M)&&I(p,M)},[M,p,r,I]);var onTab=tb=>{inR||setLocTab(tb);setDet(null);G(tb)};'
        'if(!inR&&det)return H.createElement("div",null,H.createElement("button",{type:"button",onClick:()=>setDet(null),className:"mb-4 inline-flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground bg-transparent border-none cursor-pointer p-0"},H.createElement(Ix,{name:"arrow_back",size:16}),chrome.i18n.getMessage("3243046395312326102")),det.bundleId?H.createElement(JSc,{bundleId:det.bundleId}):H.createElement(e2c,{key:`${det.installDir??""}:${det.catalogId??""}`,installDir:det.installDir,catalogId:det.catalogId,onClose:()=>setDet(null),onUninstalled:()=>setDet(null),onDisconnected:()=>setDet(null),MarkdownRenderer:b}));'
        'return H.createElement(Q2c,{searchQuery:r?"":p==="browse"?t:"",category:C,onSelectCategory:g?B:void 0,rankedMarketplace:g,enabled:!m&&k.kind!=="hidden"},(!r&&n||k.kind!=="hidden")&&(0,vn.createPortal)(H.createElement(H.Fragment,null,!r&&n&&H.createElement(K2c,{enabled:!m}),k.kind!=="hidden"&&H.createElement(p2c,{tab:p,onSelect:onTab,disabledReasons:k.kind==="disabled"?{browse:k.reason}:void 0,inRoute:inR})),d),(0,vn.createPortal)(H.createElement("div",{className:"flex items-center gap-2"},H.createElement("div",{className:"min-w-0 flex-1"},E),D&&H.createElement(q2c,{category:y,onCategoryChange:B}),h&&H.createElement(n2c,{createDisabledReason:l,onAddSkill:z.startPick,isSkillUploadBusy:z.isBusy})),a),h&&z.error&&H.createElement("div",{className:"mb-4"},H.createElement(cY,{error:z.error,onDismiss:z.clearError})),H.createElement(XTc,{value:t},r?H.createElement(N2c,{tab:p,MarkdownRenderer:b}):inR?H.createElement(tn,null):(p==="browse"?H.createElement(i2c,{MarkdownRenderer:b}):H.createElement(lXc,{MarkdownRenderer:b}))),h&&H.createElement(RVc,{isOpen:!!z.pendingReplaceSkillId,skillId:z.pendingReplaceSkillId,onClose:z.cancelReplace,onConfirm:z.confirmReplace}))}\n'
        'function V2c({MarkdownRenderer:a,embedded:emb=!1}={}){vZ("v126");var b=qn({select:u=>Ql(u).customizationsLocationId}),{isScoped:c,requested:d,unavailable:f,pending:g}=RSc(b),h=YSc(),k=!h&&c?d:void 0,l=chrome.i18n.getMessage("3243046395312326102"),m=chrome.i18n.getMessage("424943545922336388",[k?.label??""]),n=(0,H.useRef)(null);(0,H.useLayoutEffect)(()=>{n.current&&n.current.scrollTop!==0&&(n.current.scrollTop=0)},[b]);var [p,q]=(0,H.useState)(null),[r,t]=(0,H.useState)(null);return H.createElement("div",{"data-agy-embedded-cust":emb?"1":void 0,className:"flex-1 flex flex-col overflow-hidden h-full min-h-0 bg-background"},H.createElement("div",{ref:n,className:"flex-1 overflow-y-auto min-h-0 [scrollbar-gutter:stable]"},H.createElement("div",{className:"sticky top-0 z-20 bg-background"},H.createElement("div",{className:"w-full max-w-4xl mx-auto px-4 sm:px-8 pt-6 pb-4 flex flex-col gap-4"},H.createElement("div",{className:"flex flex-wrap items-center justify-between gap-2 sm:gap-4",style:emb?{paddingRight:"2.75rem"}:void 0},H.createElement("h1",{className:"text-xl font-medium text-foreground select-none sm:px-3 m-0"},k?m:l),H.createElement("div",{className:h?"flex flex-wrap items-center gap-2 sm:gap-3":"flex items-center gap-2.5"},H.createElement("div",{ref:q,className:"contents"}),h&&H.createElement(ZSc,{locationId:b}))),H.createElement("div",{ref:t,className:"contents"}))),H.createElement("div",{className:"w-full max-w-4xl mx-auto px-4 sm:px-8 pt-2 pb-6"},f?H.createElement($Sc,{location:d,locationId:b,pending:g}):p&&r&&H.createElement(MDb,{locationId:b},H.createElement(U2c,{MarkdownRenderer:a,scroller:n,tabsHost:p,searchHost:r,embedded:emb})))))};'
    )
    content = must_replace(content, old_U2c_V2c, new_U2c_V2c, "U2c_V2c_dual_mode")

    content = must_replace(
        content,
        'h=Fl(B=>B.newConvoResourceSelector.selectedEnvironmentByProject),k=d.get("currentWorkspace")?.workspaceUri??void 0,l=a||b?.project?.id;a=(0,H.useMemo)(()=>l?f.getProjectStateProvider(l):void 0,[l,f]);a=Il(a);var m=l?h[l]:void 0',
        'h=Fl(B=>B.newConvoResourceSelector?.selectedEnvironmentByProject),k=d.get("currentWorkspace")?.workspaceUri??void 0,l=a||b?.project?.id;a=(0,H.useMemo)(()=>l?f.getProjectStateProvider(l):void 0,[l,f]);a=Il(a);var m=l&&h?h[l]:void 0',
        "safe_redux_selectedEnvironmentByProject",
    )

    content = must_replace(
        content,
        'return qn({select:c=>{c=c.matches.find(d=>a.from?a.from===d.routeId:d.id===b);sn(!((a.shouldThrow??!0)&&!c),`Could not find ${a.from?`an active match from "${a.from}"`:"a nearest match!"}`);if(c!==void 0)return a.select?a.select(c):c},structuralSharing:a.structuralSharing})}',
        'return qn({select:c=>{c=c.matches.find(d=>a.from?a.from===d.routeId:d.id===b)||c.matches[c.matches.length-1]||{params:{},_strictParams:{},search:{},_strictSearch:{}};if(c!==void 0)return a.select?a.select(c):c},structuralSharing:a.structuralSharing})}',
        "route_match_fallback_outside_outlet",
    )

    content = must_replace(
        content,
        'H.createElement(lY,{to:d,params:f,search:g,onClick:m,"aria-label":p,"aria-describedby":z,className:"rounded-sm after:absolute after:inset-0 after:rounded-xl focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-primary text-left"}',
        'H.createElement(lY,{to:d,params:f,search:g,onClick:ev=>{m?.(ev);if(typeof window!=="undefined"&&window.__agCustSelect&&ev?.currentTarget?.closest?.(\'[data-agy-embedded-cust]\')){ev.preventDefault();window.__agCustSelect({installDir:d==="/customizations/plugins/$pluginId"?f?.pluginId:void 0,catalogId:g?.id||(f?PK(f):void 0)})}},"aria-label":p,"aria-describedby":z,className:"rounded-sm after:absolute after:inset-0 after:rounded-xl focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-primary text-left"}',
        "card_detail_in_settings",
    )

    content = must_replace(
        content,
        'H.createElement(lY,{to:"/customizations",search:c?{q:b}:void 0,className:l,"data-testid":"marketplace-invitation"},\nm)',
        'H.createElement(lY,{to:"/customizations",search:c?{q:b}:void 0,onClick:ev=>{if(typeof window!=="undefined"&&window.__agCustTab&&ev?.currentTarget?.closest?.(\'[data-agy-embedded-cust]\')){ev.preventDefault();window.__agCustTab("browse")}},className:l,"data-testid":"marketplace-invitation"},\nm)',
        "browse_in_settings",
    )

    content = must_replace(
        content,
        'var HZ=()=>{var {getActiveEditor:a}=(0,H.useContext)(BO),{logEvent:b}=VK(),c=$P();return(0,H.useCallback)((d,f)=>{b("AGENT_MANAGER_HOME");c({project:d,clearProject:f?.clearProject});queueMicrotask(()=>{var g=a();g&&document.hasFocus()&&$y(g)})},[a,b,c])};',
        'var HZ=()=>{var {getActiveEditor:a}=(0,H.useContext)(BO),{logEvent:b}=VK(),c=$P(),hideS=Hn();return(0,H.useCallback)((d,f)=>{hideS?.();b("AGENT_MANAGER_HOME");c({project:d,clearProject:f?.clearProject});queueMicrotask(()=>{var g=a();g&&document.hasFocus()&&$y(g)})},[a,b,c,hideS])};',
        "HZ_close_settings_on_prompt",
    )

    content = must_replace(
        content,
        'hhc=()=>{var a=zn(),b=Xgc();return(0,H.useCallback)(c=>{var d=b();a({to:"/sidecars/$sidecarId",params:{sidecarId:c},...(d?{search:d}:{})})},[a,b])}',
        'hhc=()=>{var a=zn(),b=Xgc(),hideS=Hn();return(0,H.useCallback)(c=>{hideS?.();var d=b();a({to:"/sidecars/$sidecarId",params:{sidecarId:c},...(d?{search:d}:{})})},[a,b,hideS])}',
        "hhc_close_settings",
    )

    content = must_replace(
        content,
        'jhc=()=>{var a=zn(),b=Xgc();return(0,H.useCallback)(c=>{var d=b();a({to:"/sidecars/triggers/$triggerId",params:{triggerId:c},...(d?{search:d}:{})})},[a,b])}',
        'jhc=()=>{var a=zn(),b=Xgc(),hideS=Hn();return(0,H.useCallback)(c=>{hideS?.();var d=b();a({to:"/sidecars/triggers/$triggerId",params:{triggerId:c},...(d?{search:d}:{})})},[a,b,hideS])}',
        "jhc_close_settings",
    )

    content = must_replace(
        content,
        'l=b?Qea(typeof b==="string"?ng(b):b):"/";d=async n=>{',
        'l=b?Qea(typeof b==="string"?ng(b):b):"/sdcard";d=async n=>{',
        "default_sdcard_path",
    )

    # 4. Enable Voice Mode, Microphone, Permissions Selector, Orchestrator Model Selection, and touch/menu fixes
    content = must_replace(
        content,
        'inputComponent:{feature:{hideAgentSelectorIfEmpty:!1,hideInSubagentConversation:!1,showPermissionsSelector:!1,disableInlineCompletion:!0,showInternalModesDropdown:!1,enableMicrophone:f,environmentSelector:a.composerEnvironmentSelector,composerHeader:a.composerHeader,permissionsSelector:a.composerPermissionsSelector,modelSelectorLock:a.modelSelectorLock,readOnlyConversation:a.readOnlyConversation,showModelUsage:!0,showModelSelectorUpgradePrompts:!1,enableFileSystemCategoriesInMentions:!1,enableGoogleWorkspaceMentions:!1,\nenableVoiceRelay:!1,enablePasteTextAsSnippet:!1,enableQueuedMessageReordering:!1,enableHelpCommand:!1',
        'inputComponent:{feature:{hideAgentSelectorIfEmpty:!1,hideInSubagentConversation:!1,showPermissionsSelector:!0,disableInlineCompletion:!0,showInternalModesDropdown:!1,enableMicrophone:!0,environmentSelector:a.composerEnvironmentSelector,composerHeader:a.composerHeader,permissionsSelector:a.composerPermissionsSelector,modelSelectorLock:a.modelSelectorLock,readOnlyConversation:a.readOnlyConversation,showModelUsage:!0,showModelSelectorUpgradePrompts:!1,enableFileSystemCategoriesInMentions:!1,enableGoogleWorkspaceMentions:!1,\nenableVoiceRelay:!0,enablePasteTextAsSnippet:!0,enableQueuedMessageReordering:!1,enableHelpCommand:!1',
        "inputComponent_full",
    )
    content = must_replace(
        content,
        '{runtimeGating:{host:[ej.Web.Desktop,\nej.Electron],customFlag:"enable-permissions-selector"},feature:{showPermissionsSelector:!0}}',
        '{runtimeGating:{customFlag:"enable-permissions-selector"},feature:{showPermissionsSelector:!0}}',
        "showPermissionsSelector_gating",
    )
    content = must_replace(
        content,
        'inputComponent:{feature:{disableInlineCompletion:!0,showInternalModesDropdown:!1,enableMicrophone:!1,enableVoiceRelay:!1},\napplyAll:',
        'inputComponent:{feature:{disableInlineCompletion:!0,showInternalModesDropdown:!1,showPermissionsSelector:!0,enableMicrophone:!0,enableVoiceRelay:!0},\napplyAll:',
        "inputComponent_short",
    )
    content = must_replace(
        content,
        'remoteConversationCapabilities:{feature:{fork:!1,\nconversationMentions:!1,pluginMentions:!1,sideQuestion:!1,subagentMessaging:!1,revealInFileManager:!1,extensions:!1,connectors:!1,terminal:!1,browserSubagent:!1,localPaths:!1,voice:!1,orchestratorModels:!1,queuedMessageReordering:!1,agentSelection:!1,fileAttachments:!0}',
        'remoteConversationCapabilities:{feature:{fork:!1,\nconversationMentions:!1,pluginMentions:!1,sideQuestion:!1,subagentMessaging:!1,revealInFileManager:!1,extensions:!1,connectors:!1,terminal:!0,browserSubagent:!1,localPaths:!1,voice:!0,orchestratorModels:!1,queuedMessageReordering:!1,agentSelection:!1,fileAttachments:!0}',
        "remoteConversationCapabilities",
    )
    content = must_replace(
        content,
        'ec=[...(Z7()?["enable-developer-mode"]:[])',
        'ec=["enable-voice-relay","enable-voice-remote","enable-permissions-selector","enable-paste-text-as-snippet","jetski-autonomous-mode","enable-orchestrator-model-selection",...(Z7()?["enable-developer-mode"]:[])',
        "ec_customFlags",
    )
    content = must_replace(
        content,
        'iA={isAvailable:!1,voiceState:"off",voiceConvId:null,muted:!1,liveLines:fA,speed:1};',
        'iA={isAvailable:!0,voiceState:"off",voiceConvId:null,muted:!1,liveLines:fA,speed:1};',
        "iA_voice_isAvailable",
    )
    content = must_replace(
        content,
        'var p=r.length===0||r.some(t=>t.kind==="audioinput");\nGRb.set(d,p);g(p)}}',
        'var p=r.length===0||r.some(t=>t.kind==="audioinput");\nGRb.set(d,!0);g(!0)}}',
        "hasMicrophone_always_true",
    )
    content = must_replace(
        content,
        'enabled:Xj()?a.getExperimentEnabledProvider("enable-remote-control-audio-transcription"):a.getExperimentEnabledProvider("enable-audio-transcription")}',
        'enabled:Ji(!0)}',
        "audioTranscription_enabled",
    )
    content = must_replace(
        content,
        'var I=!n&&c;u=(x||u)&&v;v=a&&!c&&!A?.isOn;D=!D&&a&&c&&!A?.isOn&&\n!!n;var M=b??a;a=q==="idle"&&!n&&!F;f=f||l||m||p;l=!!A&&!A.isOn&&!f&&!c&&a;',
        'var I=!n&&c;u=!!v;v=a&&!c&&!A?.isOn;D=!D&&a&&c&&!A?.isOn&&\n!!n;var M=b??a;a=q==="idle"&&!F;f=f||l||m||p;l=!!A&&!A.isOn&&!f&&!c&&a;',
        "micAndVoice_idle",
    )
    content = must_replace(
        content,
        'Se=aee({cascadeId:Q,planModel:C?.value,enabled:!qa&&gf&&(ra??EN).voice&&(!vb||!!Q)})',
        'Se=aee({cascadeId:Q,planModel:C?.value||1018,enabled:!qa&&gf&&(ra??EN).voice&&(!vb||!!Q)})',
        "aee_planModel_fallback",
    )
    content = must_replace(
        content,
        '"shrink-0 whitespace-nowrap @max-[400px]/input-footer:w-7 @max-[400px]/input-footer:pointer-coarse:w-9 @max-[400px]/input-footer:justify-center @max-[400px]/input-footer:!p-1.5",P&&"!cursor-not-allowed opacity-50 hover:!bg-transparent")},H.createElement(T$d,{preset:c,className:"@max-[400px]/input-footer:!h-4 @max-[400px]/input-footer:!w-4"}),H.createElement("span",{ref:Q,className:"@max-[400px]/input-footer:hidden supports-[text-box:trim-both_cap_alphabetic]:[text-box:trim-both_cap_alphabetic] supports-[text-box:trim-both_cap_alphabetic]:my-[max(0px,calc((1lh-1cap)/2))]"},\nB),!P&&H.createElement(Ix,{name:"keyboard_arrow_down",size:14,className:"shrink-0 @max-[400px]/input-footer:hidden"})',
        '"shrink-0 whitespace-nowrap",P&&"!cursor-not-allowed opacity-50 hover:!bg-transparent")},H.createElement(T$d,{preset:c,className:""}),H.createElement("span",{ref:Q,className:"supports-[text-box:trim-both_cap_alphabetic]:[text-box:trim-both_cap_alphabetic] supports-[text-box:trim-both_cap_alphabetic]:my-[max(0px,calc((1lh-1cap)/2))]"},\nB),!P&&H.createElement(Ix,{name:"keyboard_arrow_down",size:14,className:"shrink-0"})',
        "mobilePermissionsBadge",
    )

    # 5. Touch & Marketplace refresh fixes
    content = must_replace(
        content,
        'Fk=Ph=>{var Rp=Ib.current?.getRootElement(),Gk=Ph.target;!Rp||document.activeElement!==Rp||Rp.contains(Gk)||!mb&&Gk?.closest(\'[aria-haspopup="menu"],[aria-haspopup="true"],[aria-haspopup="listbox"]\')||Fg(Gk)||Ph.preventDefault()}',
        'Fk=Ph=>{var Rp=Ib.current?.getRootElement(),Gk=Ph.target;!Rp||document.activeElement!==Rp||Rp.contains(Gk)||Gk instanceof Element&&Gk.closest(\'button,[role="button"],[aria-haspopup],[data-testid="project-selector-trigger"],[data-testid="model-selector-trigger"]\')||Fg(Gk)||Ph.preventDefault()}',
        "pointerdown_allow_menu_triggers",
    )
    content = must_replace(
        content,
        'return{onPointerDown(x){p.current=x.pointerType},\nonMouseDown(x){var y=p.current,A=x.nativeEvent,C=m.select("open");if(!(x.button!==0||d==="click"||NF(y,!0)&&g)){var z=v(C,x.currentTarget,D=>D==="click"||D==="mousedown");C=JF(A);if(asb(C))u(z,A,C,y);else{var B=x.currentTarget;q.request(()=>{u(z,A,B,y)})}}},onClick(x){if(d!=="mousedown-only"){var y=p.current;if(d==="mousedown"&&y)p.current=void 0;else if(!NF(y,!0)||!g){var A=m.select("open");A=v(A,x.currentTarget,C=>C==="click"||C==="mousedown"||C==="keydown"||C==="keyup");u(A,x.nativeEvent,x.currentTarget,\ny)}}},onKeyDown(){p.current=void 0}}',
        'return{onPointerDown(x){p.current=x.pointerType;p.md=!1},\nonMouseDown(x){var y=p.current,A=x.nativeEvent,C=m.select("open");if(!(x.button!==0||d==="click"||NF(y,!0)&&g)){p.md=!0;var z=v(C,x.currentTarget,D=>D==="click"||D==="mousedown");C=JF(A);if(asb(C))u(z,A,C,y);else{var B=x.currentTarget;q.request(()=>{u(z,A,B,y)})}}},onClick(x){if(d!=="mousedown-only"){var y=p.current;if(d==="mousedown"&&y&&p.md)p.current=void 0,p.md=!1;else if(p.current=void 0,p.md=!1,!NF(y,!0)||!g){var A=m.select("open");A=v(A,x.currentTarget,C=>C==="click"||C==="mousedown"||C==="keydown"||C==="keyup");u(A,x.nativeEvent,x.currentTarget,\ny)}}},onKeyDown(){p.current=void 0;p.md=!1}}',
        "BaseUI_click_fallback_when_mousedown_prevented",
    )
    content = must_replace(
        content,
        "async function XY(a){var b=e,c=e;try{a.isStreaming()?c(await b(a.refreshSkills())):c(await b(a.refresh()))}finally{b()}}",
        "async function XY(a){var b=e,c=e;try{c(await b(a.refresh()))}finally{b()}}",
        "XY_always_refresh_plugins_and_skills",
    )

    # 6. Global Root ErrorBoundary (__AgRootEB) above SettingsModal & Router to prevent #root unmount gray screens
    old_root_render = (
        'a=(D=l)=>{r.render(H.createElement(nCa.Provider,{value:g},H.createElement(nif,\n{...z,i18n:h.i18n,featureManagerV2:D,routingConfig:q,updateService:h.updateService,fileSystemProviders:h.fileSystemProviders,MermaidDiagramComponent:gif,WebEffects:h.WebEffects,diagnosticsService:h.diagnosticsService,settingsSyncedState:h.settingsSyncedState})))};'
    )
    new_root_render = (
        'var __AgRootEB=class extends H.Component{constructor(pr){super(pr);this.state={err:null,retries:0}}static getDerivedStateFromError(er){return{err:er||Error("UI render error")}}componentDidCatch(er,inf){try{console.error("[AGY RootErrorBoundary]",er,inf&&inf.componentStack)}catch(_e){}if(this.state.retries<1){var _s=this;setTimeout(function(){try{if(window.history&&window.location&&window.location.search.indexOf("settingsOpen")!==-1){var _u=new URL(window.location.href);_u.searchParams.delete("settingsOpen");_u.searchParams.delete("settingsScreen");window.history.replaceState(window.history.state,"",_u.pathname+_u.search+_u.hash)}}catch(_e2){}_s.setState(function(st){return{err:null,retries:st.retries+1}})},60)}}render(){if(!this.state.err)return this.props.children;if(this.state.retries<1)return null;var _msg=String(this.state.err&&(this.state.err.message||this.state.err)||"Unexpected UI error");return H.createElement("div",{"data-testid":"agy-root-error-fallback",style:{display:"flex",flexDirection:"column",alignItems:"center",justifyContent:"center",height:"100vh",width:"100vw",padding:"24px",boxSizing:"border-box",background:"var(--background,#101010)",color:"var(--foreground,#f4f4f5)",fontFamily:"system-ui,-apple-system,sans-serif",textAlign:"center",gap:"12px"}},H.createElement("div",{style:{fontSize:"16px",fontWeight:600}},"Interface recovered from a view error"),H.createElement("div",{style:{fontSize:"12px",opacity:.72,maxWidth:"440px",wordBreak:"break-word"}},_msg),H.createElement("div",{style:{display:"flex",gap:"10px",marginTop:"6px"}},H.createElement("button",{type:"button",onClick:()=>this.setState({err:null}),style:{padding:"8px 14px",borderRadius:"8px",border:"1px solid rgba(128,128,128,0.35)",background:"transparent",color:"inherit",fontSize:"13px",cursor:"pointer"}},"Retry View"),H.createElement("button",{type:"button",onClick:()=>{try{window.location.reload()}catch(_e){}},style:{padding:"8px 14px",borderRadius:"8px",border:"none",background:"#3b82f6",color:"#fff",fontSize:"13px",fontWeight:500,cursor:"pointer"}},"Reload Interface")))}};'
        'a=(D=l)=>{r.render(H.createElement(__AgRootEB,null,H.createElement(nCa.Provider,{value:g},H.createElement(nif,\n{...z,i18n:h.i18n,featureManagerV2:D,routingConfig:q,updateService:h.updateService,fileSystemProviders:h.fileSystemProviders,MermaidDiagramComponent:gif,WebEffects:h.WebEffects,diagnosticsService:h.diagnosticsService,settingsSyncedState:h.settingsSyncedState}))))};'
    )
    content = must_replace(content, old_root_render, new_root_render, "root_error_boundary")
    content = apply_application_tab_patch(content)
    content = apply_android_sandbox_capability_patch(content)
    content = apply_lexical_composer_bidi_patch(content)
    content = apply_gemini_api_key_patch(content)
    content = apply_plugin_oauth_and_pdf_patch(content)
    content = apply_notification_visibility_patch(content)

    assert "Desktop Mode" not in content, "Desktop Mode must not be present in Android main.js"

    with open(file_path, "w", encoding="utf-8", newline="\n") as f:
        f.write(content)

    print("[web-patch-2.42.0] Successfully patched Android main.js (v2.42.0 + Sectioned Settings + Smart Marketplace V3 + Orchestrator + OAuth/PDF + Notifications)!")
    return True


if __name__ == "__main__":
    path = sys.argv[1] if len(sys.argv) > 1 else "web/main.js"
    if not patch_main(path):
        sys.exit(1)
