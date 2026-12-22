package com.welite.module;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;

import com.android.dx.stock.ProxyBuilder;

import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.ClassDataList;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.MethodDataList;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Injects a "WeLite" entry into WeChat's Settings screen.
 * Supports both modern setting_new (WeChat 8.0.69+) and legacy SettingsUI,
 * mirroring WeKit's WeSettingsInjector + WeChatSettingsManager.
 */
final class SettingsInjector {
    private static final String PREFS_KEY = "welite_settings_entry";
    private static final String MODERN_KEY = "SettingGroup_Main_WeLite";
    private static final String ENTRY_TITLE = "WeLite 模块设置";
    private static final String GROUP_TITLE = "WeLite";
    private static final String PREF_CLASS = "com.tencent.mm.ui.base.preference.Preference";
    private static final String ICON_PREF_CLASS = "com.tencent.mm.ui.base.preference.IconPreference";
    private static final String LEGACY_SETTINGS_UI = "com.tencent.mm.plugin.setting.ui.setting.SettingsUI";
    private static final String SETTING_GROUP_MAIN = "com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupMain";
    private static final String SETTING_GROUP_ACCOUNT = "com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupAccountInfo";
    private static final String SETTING_GROUP_PERSONAL = "com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupPersonalInfo";
    private static final String SETTING_HEADER_SEARCH = "com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingAdditionHeaderSearch";
    private static final String BASE_SETTING_PREF_UI = "com.tencent.mm.plugin.setting.ui.setting_new.base.BaseSettingPrefUI";
    private static final String BASE_SETTING_UI = "com.tencent.mm.plugin.setting.ui.setting_new.base.BaseSettingUI";

    private static final int TITLE_RES_ID = -21001;
    private static final int GROUP_RES_ID = -21002;

    /** Unique marker interface so DexMaker caches our generated subclass cleanly. */
    public interface WeLiteSettingMarker {}

    private static final Map<Integer, String> STRING_POOL = new ConcurrentHashMap<>();
    private static final Set<Object> ACTIVE_SETTINGS_UIS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final Set<String> SEEN_UI_NAMES =
            Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final Object UI_LOCK = new Object();
    private static XposedCompat.Unhook contextGetStringUnhook;
    private static XposedCompat.Unhook resourcesGetStringUnhook;

    static {
        STRING_POOL.put(TITLE_RES_ID, ENTRY_TITLE);
        STRING_POOL.put(GROUP_RES_ID, GROUP_TITLE);
    }

    private SettingsInjector() {}

    static void install(ClassLoader hostCl, DexCache cache, Context hostContext) {
        try {
            injectLegacy(hostCl, cache);
        } catch (Throwable t) {
            Logger.w("legacy settings injector skipped: " + t.getMessage());
        }
        try {
            injectModern(hostCl, cache, hostContext);
        } catch (Throwable t) {
            Logger.e("modern settings injector failed", t);
        }
    }

    // ── Legacy SettingsUI (pre-8.0.69) ─────────────────────────────────────────

    private static void injectLegacy(ClassLoader cl, DexCache cache) {
        Class<?> clsSettingsUi = XposedCompat.findClassIfExists(LEGACY_SETTINGS_UI, cl);
        if (clsSettingsUi == null) {
            Logger.i("legacy SettingsUI not present");
            return;
        }

        String setKeyDesc = cache.resolveMethodDescriptor("ui_pref_set_key",
                () -> FindMethod.create()
                        .searchPackages("com.tencent.mm.ui.base.preference")
                        .matcher(MethodMatcher.create()
                                .declaredClass(PREF_CLASS)
                                .returnType("void")
                                .paramTypes("java.lang.String")
                                .usingStrings("Preference")));

        String setTitleDesc = cache.getCached("ui_pref_set_title");
        if (setTitleDesc == null) {
            try {
                ClassDataList list = cache.rawBridge().findClass(
                        FindClass.create().matcher(ClassMatcher.create().className(PREF_CLASS)));
                if (!list.isEmpty()) {
                    MethodDataList candidates = list.get(0).findMethod(
                            FindMethod.create().matcher(MethodMatcher.create()
                                    .returnType("void")
                                    .paramTypes("java.lang.CharSequence")));
                    if (!candidates.isEmpty()) {
                        setTitleDesc = candidates.get(candidates.size() - 1).getDescriptor();
                    }
                }
                cache.putCached("ui_pref_set_title", setTitleDesc);
            } catch (Throwable t) {
                Logger.e("failed to find Preference.setTitle", t);
            }
        }

        String getKeyDesc = cache.getCached("ui_pref_get_key");
        if (getKeyDesc == null) {
            try {
                ClassDataList list = cache.rawBridge().findClass(
                        FindClass.create().matcher(ClassMatcher.create().className(PREF_CLASS)));
                if (!list.isEmpty()) {
                    MethodDataList candidates = list.get(0).findMethod(
                            FindMethod.create().matcher(MethodMatcher.create()
                                    .paramCount(0)
                                    .returnType("java.lang.String")));
                    for (MethodData md : candidates) {
                        if (!"toString".equals(md.getName())) {
                            getKeyDesc = md.getDescriptor();
                            break;
                        }
                    }
                }
                cache.putCached("ui_pref_get_key", getKeyDesc);
            } catch (Throwable t) {
                Logger.e("failed to find Preference.getKey", t);
            }
        }

        String addPrefDesc = cache.getCached("ui_adapter_add_pref");
        if (addPrefDesc == null) {
            try {
                ClassDataList adapters = cache.rawBridge().findClass(
                        FindClass.create()
                                .searchPackages("com.tencent.mm.ui.base.preference")
                                .matcher(ClassMatcher.create()
                                        .superClass("android.widget.BaseAdapter")
                                        .addMethod(MethodMatcher.create()
                                                .modifiers(Modifier.PUBLIC)
                                                .name("getView")
                                                .paramCount(3))
                                        .addMethod(MethodMatcher.create()
                                                .name("<init>")
                                                .paramCount(3))));
                if (!adapters.isEmpty()) {
                    ClassData adapter = adapters.get(0);
                    MethodDataList adds = cache.rawBridge().findMethod(
                            FindMethod.create()
                                    .searchPackages("com.tencent.mm.ui.base.preference")
                                    .matcher(MethodMatcher.create()
                                            .declaredClass(adapter.getName())
                                            .paramTypes(PREF_CLASS, "int")
                                            .returnType("void")));
                    if (!adds.isEmpty()) {
                        addPrefDesc = adds.get(0).getDescriptor();
                    }
                }
                cache.putCached("ui_adapter_add_pref", addPrefDesc);
            } catch (Throwable t) {
                Logger.e("failed to find PreferenceScreen.addPreference", t);
            }
        }

        final Method mSetKey = DexCache.loadMethod(cl, setKeyDesc);
        final Method mSetTitle = DexCache.loadMethod(cl, setTitleDesc);
        final Method mGetKey = DexCache.loadMethod(cl, getKeyDesc);
        final Method mAddPref = DexCache.loadMethod(cl, addPrefDesc);
        final Class<?> clsIconPref = XposedCompat.findClassIfExists(ICON_PREF_CLASS, cl);

        if (mSetKey == null || mSetTitle == null || mGetKey == null || mAddPref == null || clsIconPref == null) {
            Logger.w("legacy SettingsUI methods incomplete, skipping");
            return;
        }

        XposedCompat.findAndHookMethod(clsSettingsUi, "initView", new XposedCompat.MethodHook() {
            @Override
            protected void afterHookedMethod(XposedCompat.HookParam param) {
                try {
                    Activity activity = (Activity) param.thisObject;
                    Object pref = clsIconPref.getConstructor(Context.class).newInstance(activity);
                    mSetKey.invoke(pref, PREFS_KEY);
                    mSetTitle.invoke(pref, ENTRY_TITLE);
                    Object screen = XposedCompat.callMethod(activity, "getPreferenceScreen");
                    mAddPref.invoke(screen, pref, 0);
                } catch (Throwable t) {
                    Logger.e("failed to add legacy preference item", t);
                }
            }
        });

        XposedCompat.hookAllMethods(clsSettingsUi, "onPreferenceTreeClick", new XposedCompat.MethodHook() {
            @Override
            protected void beforeHookedMethod(XposedCompat.HookParam param) {
                try {
                    if (param.args == null || param.args.length < 2 || param.args[1] == null) return;
                    Object key = mGetKey.invoke(param.args[1]);
                    if (PREFS_KEY.equals(key)) {
                        SettingsDialog.show((Activity) param.thisObject);
                        param.setResult(true);
                    }
                } catch (Throwable t) {
                    Logger.e("failed to handle legacy preference click", t);
                }
            }
        });

        Logger.i("installed legacy SettingsUI entry");
    }

    // ── Modern setting_new (WeChat 8.0.69+) ────────────────────────────────────

    private static void injectModern(ClassLoader cl, DexCache cache, Context hostContext) throws Exception {
        final Class<?> clsGroupMain = XposedCompat.findClassIfExists(SETTING_GROUP_MAIN, cl);
        if (clsGroupMain == null) {
            Logger.i("modern setting_new not present");
            return;
        }
        final Class<?> clsGroupAccount = XposedCompat.findClassIfExists(SETTING_GROUP_ACCOUNT, cl);
        final Class<?> clsGroupPersonal = XposedCompat.findClassIfExists(SETTING_GROUP_PERSONAL, cl);
        final Class<?> clsHeaderSearch = XposedCompat.findClassIfExists(SETTING_HEADER_SEARCH, cl);
        final Class<?> clsBasePrefUi = XposedCompat.findClassIfExists(BASE_SETTING_PREF_UI, cl);
        final Class<?> clsBaseSettingUi = XposedCompat.findClassIfExists(BASE_SETTING_UI, cl);
        final Class<?> clsAppCompatActivity = XposedCompat.findClassIfExists("androidx.appcompat.app.AppCompatActivity", cl);

        if (clsGroupAccount == null || clsGroupPersonal == null || clsHeaderSearch == null
                || clsBasePrefUi == null || clsBaseSettingUi == null || clsAppCompatActivity == null) {
            Logger.w("modern setting_new classes missing, skipping");
            return;
        }

        String providerName = cache.resolveClassName("ui_new_provider",
                () -> FindClass.create().matcher(ClassMatcher.create()
                        .usingEqStrings("Repairer_Setting")
                        .superClass(ClassMatcher.create().usingEqStrings("type"))));

        String locationName = cache.resolveClassName("ui_new_location",
                () -> FindClass.create().matcher(ClassMatcher.create()
                        .usingEqStrings("SettingLocation(parentGroup=", ", frontItem=")));

        String getKeyDesc = cache.resolveMethodDescriptor("ui_new_get_key",
                () -> FindMethod.create().matcher(MethodMatcher.create()
                        .declaredClass(SETTING_GROUP_ACCOUNT)
                        .usingEqStrings("SettingGroup_Main_AccountInfo")
                        .returnType("java.lang.String")));

        String getLevelDesc = cache.resolveMethodDescriptor("ui_new_get_level",
                () -> FindMethod.create().matcher(MethodMatcher.create()
                        .declaredClass(SETTING_GROUP_ACCOUNT)
                        .usingNumbers(1)
                        .returnType("int")));

        String getGroupNameResDesc = cache.resolveMethodDescriptor("ui_new_get_group_name_res",
                () -> FindMethod.create().matcher(MethodMatcher.create()
                        .declaredClass(SETTING_GROUP_PERSONAL)
                        .returnType("java.lang.Integer")));

        final Class<?> clsProvider = DexCache.loadClass(cl, providerName);
        final Class<?> clsBaseItem = resolveBaseSettingItem(clsGroupAccount, clsGroupPersonal, clsAppCompatActivity);
        final Class<?> clsLocation = DexCache.loadClass(cl, locationName);
        final Method mAccountGetKey = DexCache.loadMethod(cl, getKeyDesc);
        final Method mAccountGetLevel = DexCache.loadMethod(cl, getLevelDesc);
        final Method mPersonalGroupRes = DexCache.loadMethod(cl, getGroupNameResDesc);

        if (clsProvider == null || clsBaseItem == null || clsLocation == null
                || mAccountGetKey == null || mAccountGetLevel == null
                || mPersonalGroupRes == null) {
            Logger.w("modern setting_new descriptors incomplete: provider=" + clsProvider
                    + " baseItem=" + clsBaseItem + " location=" + clsLocation
                    + " getKey=" + mAccountGetKey + " getLevel=" + mAccountGetLevel
                    + " getGroupRes=" + mPersonalGroupRes);
            return;
        }
        Logger.i("resolved baseItem=" + clsBaseItem.getName() + " super=" + clsBaseItem.getSuperclass().getName());

        // Derive obfuscated method names from SettingGroupAccountInfo
        String getPageClass = null;
        String onClick = null;
        String getLocation = null;
        String getNameResId = null;
        String getLevel = mAccountGetLevel.getName();
        String getKey = mAccountGetKey.getName();
        String getGroupResId = mPersonalGroupRes.getName();

        for (Method m : clsGroupAccount.getDeclaredMethods()) {
            if (getPageClass == null && m.getReturnType() == Class.class) {
                getPageClass = m.getName();
            }
            if (onClick == null && m.getParameterCount() == 3) {
                onClick = m.getName();
            }
            if (m.getReturnType() == clsLocation) {
                getLocation = m.getName();
            }
            if (m.getReturnType() == int.class && !m.getName().equals(getLevel)) {
                getNameResId = m.getName();
            }
        }

        if (getPageClass == null || onClick == null || getLocation == null || getNameResId == null) {
            Logger.w("failed to derive all SettingGroupAccountInfo method names: page=" + getPageClass
                    + " onClick=" + onClick + " loc=" + getLocation + " nameRes=" + getNameResId);
            return;
        }
        Logger.i("derived setting methods: page=" + getPageClass + " level=" + getLevel
                + " onClick=" + onClick + " key=" + getKey + " loc=" + getLocation
                + " nameRes=" + getNameResId + " groupRes=" + getGroupResId);

        final String fGetPageClass = getPageClass;
        final String fGetLevel = getLevel;
        final String fOnClick = onClick;
        final String fGetKey = getKey;
        final String fGetLocation = getLocation;
        final String fGetNameResId = getNameResId;
        final String fGetGroupResId = getGroupResId;

        final Constructor<?> locationCtor = clsLocation.getDeclaredConstructor(Class.class, Class.class);
        locationCtor.setAccessible(true);

        final InvocationHandler handler = (proxy, method, args) -> {
            String name = method.getName();
            if (name.equals(fGetPageClass)) {
                return clsGroupMain;
            } else if (name.equals(fGetLevel)) {
                return 1;
            } else if (name.equals(fOnClick)) {
                if (args != null && args.length > 0 && args[0] instanceof Activity) {
                    SettingsDialog.show((Activity) args[0]);
                }
                return null;
            } else if (name.equals(fGetKey)) {
                return MODERN_KEY;
            } else if (name.equals(fGetLocation)) {
                return locationCtor.newInstance(clsGroupMain, clsHeaderSearch);
            } else if (name.equals(fGetNameResId)) {
                return TITLE_RES_ID;
            } else if (name.equals(fGetGroupResId)) {
                return GROUP_RES_ID;
            }
            return ProxyBuilder.callSuper(proxy, method, args == null ? new Object[0] : args);
        };

        File dexCacheDir = new File(hostContext.getCodeCacheDir(), "welite_proxy");
        if (!dexCacheDir.exists()) //noinspection ResultOfMethodCallIgnored
            dexCacheDir.mkdirs();

        ClassLoader hybrid = new HybridClassLoader(cl, SettingsInjector.class.getClassLoader());
        Logger.i("building ProxyBuilder subclass of " + clsBaseItem.getName());
        final Class<?> proxyClass = ProxyBuilder.forClass(clsBaseItem)
                .dexCache(dexCacheDir)
                .parentClassLoader(hybrid)
                .constructorArgTypes(clsAppCompatActivity)
                .implementing(WeLiteSettingMarker.class)
                .handler(handler)
                .buildProxyClass();
        Logger.i("built proxyClass=" + proxyClass.getName());

        // buildProxyClass() does not auto-bind the handler on newly instantiated objects
        XposedCompat.hookAllConstructors(proxyClass, new XposedCompat.MethodHook() {
            @Override
            protected void afterHookedMethod(XposedCompat.HookParam param) {
                ProxyBuilder.setInvocationHandler(param.thisObject, handler);
            }
        });

        // Position SettingGroupPersonalInfo after our item
        for (Method m : clsGroupPersonal.getDeclaredMethods()) {
            if (m.getReturnType() == clsLocation) {
                XposedCompat.hookMethod(m, new XposedCompat.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(XposedCompat.HookParam param) {
                        try {
                            param.setResult(locationCtor.newInstance(clsGroupMain, proxyClass));
                        } catch (Throwable t) {
                            Logger.e("failed to adjust SettingGroupPersonalInfo location", t);
                        }
                    }
                });
                break;
            }
        }

        // Register our proxy class into the provider map
        Method providerMethod = null;
        for (Method m : clsProvider.getDeclaredMethods()) {
            if (Map.class.isAssignableFrom(m.getReturnType())) {
                providerMethod = m;
                break;
            }
        }
        if (providerMethod == null) {
            Logger.w("SettingItemClassesProvider map method not found on " + clsProvider.getName());
            return;
        }
        Logger.i("hooking provider method " + clsProvider.getName() + "." + providerMethod.getName());
        XposedCompat.hookMethod(providerMethod, new XposedCompat.MethodHook() {
            @SuppressWarnings("unchecked")
            @Override
            protected void afterHookedMethod(XposedCompat.HookParam param) {
                Object res = param.getResult();
                if (!(res instanceof Map)) return;
                Map<Object, Object> mutMap = new LinkedHashMap<>((Map<Object, Object>) res);
                Object existing = mutMap.get(clsGroupMain);
                Set<Object> updated = new LinkedHashSet<>();
                if (existing instanceof Collection) {
                    updated.addAll((Collection<?>) existing);
                }
                updated.add(proxyClass);
                mutMap.put(clsGroupMain, updated);
                param.setResult(mutMap);
            }
        });

        // Add component class when MainSettingsUI imports UIComponents & hook getString temporarily
        XposedCompat.hookAllMethods(clsBasePrefUi, "superImportUIComponents", new XposedCompat.MethodHook() {
            @SuppressWarnings("unchecked")
            @Override
            protected void afterHookedMethod(XposedCompat.HookParam param) {
                Object ui = param.thisObject;
                if (ui != null) {
                    String uiName = ui.getClass().getName();
                    if (SEEN_UI_NAMES.add(uiName)) {
                        Logger.i("superImportUIComponents seen: " + uiName);
                    }
                }
                if (!isSupportedSettingsUi(ui)) return;
                if (param.args != null && param.args.length > 0 && param.args[0] instanceof HashSet) {
                    ((HashSet<Class<?>>) param.args[0]).add(proxyClass);
                    Logger.i("injected WeLite proxyClass into " + ui.getClass().getSimpleName());
                }
                onSettingsUiEntered(ui);
            }
        });

        XposedCompat.hookAllMethods(clsBaseSettingUi, "onDestroy", new XposedCompat.MethodHook() {
            @Override
            protected void afterHookedMethod(XposedCompat.HookParam param) {
                Object ui = param.thisObject;
                if (!isSupportedSettingsUi(ui)) return;
                onSettingsUiDestroyed(ui);
            }
        });

        Logger.i("installed modern setting_new entry");
    }

    private static Class<?> resolveBaseSettingItem(
            Class<?> clsGroupAccount,
            Class<?> clsGroupPersonal,
            Class<?> clsAppCompatActivity
    ) {
        Set<Class<?>> personalAncestors = new HashSet<>();
        StringBuilder sb = new StringBuilder("hierarchy personal=");
        for (Class<?> c = clsGroupPersonal.getSuperclass(); c != null && c != Object.class; c = c.getSuperclass()) {
            personalAncestors.add(c);
            sb.append(c.getName()).append(" -> ");
        }
        sb.append("account=");
        Class<?> fallbackCommon = null;
        Class<?> withNewTips = null;
        for (Class<?> c = clsGroupAccount.getSuperclass(); c != null && c != Object.class; c = c.getSuperclass()) {
            sb.append(c.getName()).append(" -> ");
            boolean hasCtor = false;
            try {
                c.getDeclaredConstructor(clsAppCompatActivity);
                hasCtor = true;
            } catch (NoSuchMethodException ignored) {}
            if (!hasCtor) continue;
            if (personalAncestors.contains(c) && fallbackCommon == null) {
                fallbackCommon = c;
            }
            for (Class<?> iface : c.getInterfaces()) {
                if (iface.getName().startsWith("com.tencent.mm.plugin.newtips.model")) {
                    withNewTips = c;
                    break;
                }
            }
        }
        Logger.i(sb.toString());
        return withNewTips != null ? withNewTips : fallbackCommon;
    }

    private static boolean isSupportedSettingsUi(Object ui) {
        if (ui == null) return false;
        String name = ui.getClass().getName();
        return name.endsWith("MainSettingsUI") || name.endsWith("CommonSettingsUI");
    }

    private static void onSettingsUiEntered(Object ui) {
        synchronized (UI_LOCK) {
            if (!ACTIVE_SETTINGS_UIS.add(ui)) return;
            if (ACTIVE_SETTINGS_UIS.size() != 1) return;
            if (contextGetStringUnhook != null || resourcesGetStringUnhook != null) return;

            contextGetStringUnhook = XposedCompat.findAndHookMethod(
                    Context.class, "getString", int.class, new XposedCompat.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(XposedCompat.HookParam param) {
                            Integer id = (Integer) param.args[0];
                            String s = STRING_POOL.get(id);
                            if (s != null) param.setResult(s);
                        }
                    });

            resourcesGetStringUnhook = XposedCompat.findAndHookMethod(
                    Resources.class, "getString", int.class, new XposedCompat.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(XposedCompat.HookParam param) {
                            Integer id = (Integer) param.args[0];
                            String s = STRING_POOL.get(id);
                            if (s != null) param.setResult(s);
                        }
                    });
        }
    }

    private static void onSettingsUiDestroyed(Object ui) {
        synchronized (UI_LOCK) {
            ACTIVE_SETTINGS_UIS.remove(ui);
            if (!ACTIVE_SETTINGS_UIS.isEmpty()) return;
            if (contextGetStringUnhook != null) {
                contextGetStringUnhook.unhook();
                contextGetStringUnhook = null;
            }
            if (resourcesGetStringUnhook != null) {
                resourcesGetStringUnhook.unhook();
                resourcesGetStringUnhook = null;
            }
        }
    }
}
