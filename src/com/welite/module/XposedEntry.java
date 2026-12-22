package com.welite.module;

import android.app.Application;
import android.content.Context;

import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedModule;

public class XposedEntry extends XposedModule {
    private static final String WECHAT_PKG = "com.tencent.mm";
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private String currentProcessName = "";

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        currentProcessName = param.getProcessName() == null ? "" : param.getProcessName();
        XposedCompat.init(this, currentProcessName);
    }

    @Override
    public void onPackageReady(final PackageReadyParam param) {
        if (!WECHAT_PKG.equals(param.getPackageName())) return;
        if (!param.isFirstPackage()) return;

        final String processName = currentProcessName;
        final boolean isMain = WECHAT_PKG.equals(processName);
        final boolean isAppBrand = processName.startsWith(WECHAT_PKG + ":appbrand");
        if (!isMain && !isAppBrand) return;

        final String modulePath = getModuleApplicationInfo().sourceDir;
        final ClassLoader cl = param.getClassLoader();

        XposedCompat.findAndHookMethod(
                Application.class,
                "attach",
                Context.class,
                new XposedCompat.MethodHook() {
                    @Override
                    protected void afterHookedMethod(XposedCompat.HookParam hookParam) {
                        if (!INITIALIZED.compareAndSet(false, true)) return;
                        final Context appContext = (Context) hookParam.args[0];

                        Config.init(appContext);
                        if (isMain) {
                            RecallStore.init(appContext);
                        }
                        Logger.i("attached process=" + processName + " (API " + getApiVersion() + ")");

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
