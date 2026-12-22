package com.welite.module;

/**
 * Blocks WeChat Moments (朋友圈) ads by short-circuiting ADInfo(String) constructor
 * (mirroring WeKit's RemoveMomentsAds).
 */
final class MomentsAdHook {
    private MomentsAdHook() {}

    static void installStaticHooks(ClassLoader cl) {
        try {
            Class<?> adInfoClass = XposedCompat.findClassIfExists(
                    "com.tencent.mm.plugin.sns.storage.ADInfo", cl);
            if (adInfoClass == null) {
                Logger.w("ADInfo class not found, skipping Moments ad hook");
                return;
            }
            XposedCompat.findAndHookConstructor(adInfoClass, String.class, new XposedCompat.MethodHook() {
                @Override
                protected void beforeHookedMethod(XposedCompat.HookParam param) {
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
