package com.welite.module;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Properties;

/**
 * Cross-process configuration backed by a properties file inside WeChat's filesDir.
 * Shared transparently across com.tencent.mm and com.tencent.mm:appbrand* processes
 * (same Linux UID) without requiring root or process restart.
 */
final class Config {
    static final String KEY_MINIAPP_AD = "miniapp_remove_splash_ad";
    static final String KEY_MINIAPP_SKIP_SPLASH = "miniapp_skip_splash";
    static final String KEY_MOMENTS_AD = "moments_remove_ad";
    static final String KEY_ANTI_RECALL = "anti_recall";
    static final String KEY_ANTI_RECALL_BADGE = "anti_recall_badge";
    static final String KEY_ANTI_RECALL_SELF = "anti_recall_self";
    static final String KEY_ANTI_RECALL_TOAST = "anti_recall_toast";

    private static final String FILE_NAME = "welite_config.properties";
    private static volatile File configFile;
    private static volatile long lastLoadedMod = -1L;
    private static volatile long lastCheckMs = 0L;
    private static volatile Properties cache = new Properties();
    private static final Object LOCK = new Object();

    private Config() {}

    static void init(Context context) {
        File dir = context.getFilesDir();
        configFile = new File(dir, FILE_NAME);
        reloadIfNeeded(true);
    }

    static boolean isMiniAppAdBlockEnabled() {
        return getBoolean(KEY_MINIAPP_AD, true);
    }

    static boolean isMiniAppSkipSplashEnabled() {
        return getBoolean(KEY_MINIAPP_SKIP_SPLASH, false);
    }

    static boolean isMomentsAdBlockEnabled() {
        return getBoolean(KEY_MOMENTS_AD, true);
    }

    static boolean isAntiRecallEnabled() {
        return getBoolean(KEY_ANTI_RECALL, true);
    }

    static boolean isAntiRecallBadgeEnabled() {
        return getBoolean(KEY_ANTI_RECALL_BADGE, true);
    }

    static boolean isAntiRecallSelfEnabled() {
        return getBoolean(KEY_ANTI_RECALL_SELF, false);
    }

    static boolean isAntiRecallToastEnabled() {
        return getBoolean(KEY_ANTI_RECALL_TOAST, true);
    }

    static boolean getBoolean(String key, boolean defaultValue) {
        reloadIfNeeded(false);
        String val = cache.getProperty(key);
        if (val == null) return defaultValue;
        return Boolean.parseBoolean(val);
    }

    static void setBoolean(String key, boolean value) {
        synchronized (LOCK) {
            reloadIfNeeded(true);
            Properties next = new Properties();
            next.putAll(cache);
            next.setProperty(key, Boolean.toString(value));
            saveLocked(next);
        }
    }

    private static void reloadIfNeeded(boolean force) {
        File f = configFile;
        if (f == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastCheckMs < 500L) return;
        lastCheckMs = now;
        if (!f.exists()) return;
        long mod = f.lastModified();
        if (!force && mod == lastLoadedMod) return;
        synchronized (LOCK) {
            if (!f.exists()) return;
            long currentMod = f.lastModified();
            if (!force && currentMod == lastLoadedMod) return;
            Properties props = new Properties();
            try (FileInputStream in = new FileInputStream(f)) {
                props.load(in);
                cache = props;
                lastLoadedMod = currentMod;
            } catch (Throwable t) {
                Logger.e("failed to load config", t);
            }
        }
    }

    private static void saveLocked(Properties props) {
        File f = configFile;
        if (f == null) return;
        File tmp = new File(f.getParentFile(), FILE_NAME + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            props.store(out, "WeLite configuration");
            out.getFD().sync();
        } catch (Throwable t) {
            Logger.e("failed to write temp config", t);
            return;
        }
        if (!tmp.renameTo(f)) {
            // Fallback copy/overwrite on filesystems where renameTo fails
            try (FileOutputStream out = new FileOutputStream(f)) {
                props.store(out, "WeLite configuration");
                out.getFD().sync();
            } catch (Throwable t) {
                Logger.e("failed to overwrite config", t);
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
        cache = props;
        lastLoadedMod = f.lastModified();
        lastCheckMs = System.currentTimeMillis();
    }
}
