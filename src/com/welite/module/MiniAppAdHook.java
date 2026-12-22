package com.welite.module;

import android.app.Activity;
import android.os.Bundle;

import org.json.JSONObject;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Removes WeChat mini-program splash ads (mirroring WeKit's RemoveSplashAds & optional SkipSplash).
 * Runs in both main process and :appbrand* processes.
 */
final class MiniAppAdHook {
    private static final String KEY_IS_AD_CONTACT = "mp_is_ad_contact";
    private static final String KEY_CHECK_CAN_SHOW = "mp_check_can_show_ad";
    private static final String KEY_AD_DATA_CALLBACK = "mp_ad_data_callback";
    private static final String KEY_SEND_SHOULD_SHOW = "mp_send_should_show_ad";
    private static final String KEY_SHOW_SPLASH_AD = "mp_show_splash_ad";
    private static final String KEY_SKIP_SPLASH = "mp_skip_splash";

    private MiniAppAdHook() {}

    static void installStaticHooks(ClassLoader cl) {
        try {
            Class<?> adUi = XposedHelpers.findClassIfExists(
                    "com.tencent.mm.plugin.appbrand.ad.ui.AppBrandAdUI", cl);
            if (adUi != null) {
                XposedHelpers.findAndHookMethod(adUi, "onCreate", Bundle.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!Config.isMiniAppAdBlockEnabled()) return;
                        Activity activity = (Activity) param.thisObject;
                        activity.finish();
                        param.setResult(null);
                        Logger.i("finished AppBrandAdUI");
                    }
                });
                Logger.i("hooked AppBrandAdUI.onCreate");
            }
        } catch (Throwable t) {
            Logger.e("failed to hook AppBrandAdUI", t);
        }
    }

    static void installDexHooks(ClassLoader cl, DexCache cache) {
        hookReturnValue(cl, cache, KEY_IS_AD_CONTACT,
                () -> FindMethod.create().matcher(
                        MethodMatcher.create().usingEqStrings(
                                "MicroMsg.AppBrandAdUtils[AppBrandSplashAd]",
                                "isAdContact, appId:%s, canShowAd:%s"
                        )
                ),
                false,
                "isAdContact");

        hookReturnValue(cl, cache, KEY_CHECK_CAN_SHOW,
                () -> FindMethod.create()
                        .searchPackages("com.tencent.mm.plugin.appbrand")
                        .matcher(MethodMatcher.create().usingEqStrings(
                                "MicroMsg.AppBrandAdUtils[AppBrandSplashAd]",
                                "checkCanShowAd, show ad (splash ad debug mode open)"
                        )),
                false,
                "checkCanShowAd");

        hookReturnValue(cl, cache, KEY_AD_DATA_CALLBACK,
                () -> FindMethod.create()
                        .searchPackages("com.tencent.mm.plugin.appbrand.jsapi.auth")
                        .matcher(MethodMatcher.create().usingEqStrings(
                                "MicroMsg.AppBrand.JsApiAdOperateWXData[AppBrandSplashAd]",
                                "cgi callback, callbackId:%s, service not running or preloaded"
                        )),
                null,
                "JsApiAdOperateWXData callback");

        // Hot-start / foreground resume uses displayMode=2; avoid blocking cold-start lifecycle setup.
        try {
            String desc = cache.resolveMethodDescriptor(KEY_SEND_SHOULD_SHOW,
                    () -> FindMethod.create().matcher(
                            MethodMatcher.create().usingEqStrings(
                                    "MicroMsg.AppBrandSplashAdLogic[AppBrandSplashAd]",
                                    "sendShouldShowAdWhenLaunchIfNeed, can not show ad, reason: %d, appId:%s",
                                    "sendShouldShowAdIfNeed, displayMode:%s  appId:%s, may show ad, preloadedService:%s"
                            )
                    ));
            Method m = DexCache.loadMethod(cl, desc);
            if (m != null) {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!Config.isMiniAppAdBlockEnabled()) return;
                        if (param.args != null && param.args.length > 0
                                && param.args[0] instanceof Integer
                                && ((Integer) param.args[0]) == 2) {
                            param.setResult(null);
                        }
                    }
                });
                Logger.i("hooked sendShouldShowAdWhenLaunchIfNeed");
            }
        } catch (Throwable t) {
            Logger.e("failed to hook sendShouldShowAdWhenLaunchIfNeed", t);
        }

        // Flip "show" to false instead of returning early so WeChat runs closeSplashAdImmediately()
        // cleanly and never stalls on the loading screen.
        try {
            String desc = cache.resolveMethodDescriptor(KEY_SHOW_SPLASH_AD,
                    () -> FindMethod.create()
                            .searchPackages("com.tencent.mm.plugin.appbrand.ad.jsapi")
                            .matcher(MethodMatcher.create().usingEqStrings(
                                    "MicroMsg.AppBrand.JsApiShowSplashAd[AppBrandSplashAd]",
                                    "showSplashAd, show splash ad"
                            )));
            Method m = DexCache.loadMethod(cl, desc);
            if (m != null) {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!Config.isMiniAppAdBlockEnabled()) return;
                        if (param.args != null && param.args.length > 1
                                && param.args[1] instanceof JSONObject) {
                            try {
                                ((JSONObject) param.args[1]).put("show", false);
                            } catch (Throwable ignored) {}
                        }
                    }
                });
                Logger.i("hooked JsApiShowSplashAd");
            }
        } catch (Throwable t) {
            Logger.e("failed to hook JsApiShowSplashAd", t);
        }

        // Optional: skip mini-program loading/splash page entirely.
        try {
            String desc = cache.resolveMethodDescriptor(KEY_SKIP_SPLASH,
                    () -> FindMethod.create()
                            .searchPackages("com.tencent.mm.plugin.appbrand")
                            .matcher(MethodMatcher.create()
                                    .declaredClass("com.tencent.mm.plugin.appbrand.AppBrandRuntime")
                                    .returnType("void")
                                    .paramCount(0)
                                    .usingEqStrings(
                                            "public:prepare",
                                            "Loading页展示",
                                            "MicroMsg.AppBrandRuntime",
                                            "showSplash[AppBrandSplashAd], appId:%s, splash:%s"
                                    )));
            Method m = DexCache.loadMethod(cl, desc);
            if (m != null) {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!Config.isMiniAppSkipSplashEnabled()) return;
                        param.setResult(null);
                    }
                });
                Logger.i("hooked AppBrandRuntime.showSplash (optional skip)");
            }
        } catch (Throwable t) {
            Logger.e("failed to hook AppBrandRuntime.showSplash", t);
        }
    }

    private static void hookReturnValue(
            ClassLoader cl,
            DexCache cache,
            String key,
            DexCache.MethodQuery query,
            final Object returnValue,
            String label
    ) {
        try {
            String desc = cache.resolveMethodDescriptor(key, query);
            Method m = DexCache.loadMethod(cl, desc);
            if (m == null) return;
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!Config.isMiniAppAdBlockEnabled()) return;
                    param.setResult(returnValue);
                }
            });
            Logger.i("hooked " + label);
        } catch (Throwable t) {
            Logger.e("failed to hook " + label, t);
        }
    }
}
