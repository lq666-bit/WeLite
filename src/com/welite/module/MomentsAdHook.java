package com.welite.module;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * Blocks WeChat Moments (朋友圈) ads by short-circuiting ADInfo(String) constructor
 * (mirroring WeKit's RemoveMomentsAds).
 */
final class MomentsAdHook {
    private MomentsAdHook() {}

    static void installStaticHooks(ClassLoader cl) {
        try {
            Class<?> adInfoClass = XposedHelpers.findClassIfExists(
                    "com.tencent.mm.plugin.sns.storage.ADInfo", cl);
            if (adInfoClass == null) {
                Logger.w("ADInfo class not found, skipping Moments ad hook");
                return;
            }
            XposedHelpers.findAndHookConstructor(adInfoClass, String.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!Config.isMomentsAdBlockEnabled()) return;
                    param.setResult(null);
                }
            });
            Logger.i("hooked ADInfo(String) for Moments ads");
        } catch (Throwable t) {
            Logger.e("failed to hook Moments ADInfo", t);
        }
    }
}
