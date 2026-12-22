package com.welite.module;

import android.app.Application;
import android.content.Context;

import java.util.concurrent.atomic.AtomicBoolean;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.IXposedHookZygoteInit;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class XposedEntry implements IXposedHookZygoteInit, IXposedHookLoadPackage {
    private static final String WECHAT_PKG = "com.tencent.mm";
    private static String modulePath;
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);

    @Override
    public void initZygote(StartupParam startupParam) {
        modulePath = startupParam.modulePath;
    }

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) {
        if (!WECHAT_PKG.equals(lpparam.packageName)) return;

        final String processName = lpparam.processName == null ? "" : lpparam.processName;
        final boolean isMain = WECHAT_PKG.equals(processName);
        final boolean isAppBrand = processName.startsWith(WECHAT_PKG + ":appbrand");
        if (!isMain && !isAppBrand) return;

        XposedHelpers.findAndHookMethod(
                Application.class,
                "attach",
                Context.class,
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!INITIALIZED.compareAndSet(false, true)) return;
                        final Context appContext = (Context) param.args[0];
                        final ClassLoader cl = lpparam.classLoader;

                        Config.init(appContext);
                        if (isMain) {
                            RecallStore.init(appContext);
                        }
                        Logger.i("attached process=" + processName);

                        // Fast unobfuscated hooks installed synchronously
                        MiniAppAdHook.installStaticHooks(cl);
                        if (isMain) {
                            MomentsAdHook.installStaticHooks(cl);
                        }

                        // DexKit-resolved hooks run on a background thread (instant after first cache)
                        new Thread(() -> {
                            DexCache cache = null;
                            try {
                                cache = new DexCache(appContext, modulePath);
                                MiniAppAdHook.installDexHooks(cl, cache);
                                if (isMain) {
                                    AntiRecallHook.installDexHooks(cl, cache, appContext);
                                    cache.flush();
                                    SettingsInjector.install(cl, cache, appContext);
                                }
                            } catch (Throwable t) {
                                Logger.e("failed during DexKit hook setup", t);
                            } finally {
                                if (cache != null) {
                                    cache.saveAndClose();
                                }
                                Logger.i("WeLite-Init finished process=" + processName);
                            }
                        }, "WeLite-Init").start();
                    }
                }
        );
    }
}
