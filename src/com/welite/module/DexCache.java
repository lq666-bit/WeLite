package com.welite.module;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Process;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.ClassDataList;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.MethodDataList;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Resolves obfuscated WeChat classes/methods via DexKit and caches their descriptors
 * per WeChat version so subsequent launches skip native scanning completely.
 */
final class DexCache {
    private static final String CACHE_FILE = "welite_dex_cache.properties";
    private static final String SCHEMA_VERSION = "v3";
    private static final String KEY_FINGERPRINT = "_fingerprint";
    private static final String MISSING = "__MISSING__";

    private static volatile boolean nativeLoaded = false;
    private static final Object NATIVE_LOCK = new Object();

    private final Context context;
    private final String modulePath;
    private final String hostApkPath;
    private final String fingerprint;
    private final File cacheFile;
    private final Properties props = new Properties();
    private boolean dirty = false;
    private DexKitBridge bridge;

    DexCache(Context context, String modulePath) {
        this.context = context;
        this.modulePath = modulePath;
        this.hostApkPath = context.getApplicationInfo().sourceDir;
        this.fingerprint = computeFingerprint(context);
        this.cacheFile = new File(context.getFilesDir(), CACHE_FILE);
        loadCache();
    }

    private static String computeFingerprint(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            long vc = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            return SCHEMA_VERSION + "_" + vc + "_" + pi.lastUpdateTime;
        } catch (Throwable t) {
            return SCHEMA_VERSION + "_unknown";
        }
    }

    private void loadCache() {
        if (!cacheFile.exists()) return;
        Properties loaded = new Properties();
        try (FileInputStream in = new FileInputStream(cacheFile)) {
            loaded.load(in);
        } catch (Throwable t) {
            Logger.w("failed to read dex cache: " + t.getMessage());
            return;
        }
        if (fingerprint.equals(loaded.getProperty(KEY_FINGERPRINT))) {
            props.putAll(loaded);
            Logger.i("dex cache hit (" + fingerprint + ")");
        } else {
            Logger.i("dex cache invalidated, old=" + loaded.getProperty(KEY_FINGERPRINT) + " new=" + fingerprint);
            props.setProperty(KEY_FINGERPRINT, fingerprint);
            dirty = true;
        }
    }

    private DexKitBridge getBridge() {
        if (bridge != null) return bridge;
        ensureNativeLoaded(context, modulePath);
        long t0 = System.currentTimeMillis();
        bridge = DexKitBridge.create(hostApkPath);
        Logger.i("DexKit initialized in " + (System.currentTimeMillis() - t0) + "ms");
        return bridge;
    }

    String resolveClassName(String key, ClassQuery query) {
        String cached = props.getProperty(key);
        if (cached != null) {
            return MISSING.equals(cached) ? null : cached;
        }
        try {
            ClassDataList list = getBridge().findClass(query.build());
            if (!list.isEmpty()) {
                ClassData cd = list.get(0);
                String name = cd.getName();
                props.setProperty(key, name);
                dirty = true;
                Logger.i("resolved class " + key + " -> " + name);
                return name;
            }
            props.setProperty(key, MISSING);
            dirty = true;
            Logger.w("class not found for " + key);
            return null;
        } catch (Throwable t) {
            Logger.e("dex class lookup failed for " + key, t);
            return null;
        }
    }

    String resolveMethodDescriptor(String key, MethodQuery query) {
        String cached = props.getProperty(key);
        if (cached != null) {
            return MISSING.equals(cached) ? null : cached;
        }
        try {
            MethodDataList list = getBridge().findMethod(query.build());
            if (!list.isEmpty()) {
                MethodData md = list.get(0);
                String desc = md.getDescriptor();
                props.setProperty(key, desc);
                dirty = true;
                Logger.i("resolved method " + key + " -> " + desc);
                return desc;
            }
            props.setProperty(key, MISSING);
            dirty = true;
            Logger.w("method not found for " + key);
            return null;
        } catch (Throwable t) {
            Logger.e("dex method lookup failed for " + key, t);
            return null;
        }
    }

    String getCached(String key) {
        String v = props.getProperty(key);
        return (v == null || MISSING.equals(v)) ? null : v;
    }

    void putCached(String key, String value) {
        props.setProperty(key, value == null ? MISSING : value);
        dirty = true;
    }

    DexKitBridge rawBridge() {
        return getBridge();
    }

    void flush() {
        if (!dirty) return;
        props.setProperty(KEY_FINGERPRINT, fingerprint);
        File tmp = new File(cacheFile.getParentFile(), CACHE_FILE + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            props.store(out, "WeLite DexKit cache");
            out.getFD().sync();
        } catch (Throwable t) {
            Logger.e("failed to write dex cache temp", t);
        }
        if (!tmp.renameTo(cacheFile)) {
            try (FileOutputStream out = new FileOutputStream(cacheFile)) {
                props.store(out, "WeLite DexKit cache");
                out.getFD().sync();
            } catch (Throwable t) {
                Logger.e("failed to overwrite dex cache", t);
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
        dirty = false;
    }

    void saveAndClose() {
        flush();
        if (bridge != null) {
            try {
                bridge.close();
            } catch (Throwable ignored) {}
            bridge = null;
        }
    }

    interface ClassQuery {
        FindClass build();
    }

    interface MethodQuery {
        FindMethod build();
    }

    private static void ensureNativeLoaded(Context context, String modulePath) {
        if (nativeLoaded) return;
        synchronized (NATIVE_LOCK) {
            if (nativeLoaded) return;
            String iset = Process.is64Bit() ? "arm64" : "arm";
            String abi = Process.is64Bit() ? "arm64-v8a" : "armeabi-v7a";
            if (modulePath != null) {
                File direct = new File(new File(modulePath).getParentFile(), "lib/" + iset + "/libdexkit.so");
                if (direct.isFile() && direct.canRead()) {
                    System.load(direct.getAbsolutePath());
                    nativeLoaded = true;
                    Logger.i("loaded libdexkit.so from " + direct.getAbsolutePath());
                    return;
                }
                // Fallback: extract from module APK into WeChat's codeCacheDir
                File outDir = new File(context.getCodeCacheDir(), "welite_native");
                if (!outDir.exists()) //noinspection ResultOfMethodCallIgnored
                    outDir.mkdirs();
                File outFile = new File(outDir, "libdexkit.so");
                try (ZipFile zf = new ZipFile(modulePath)) {
                    ZipEntry entry = zf.getEntry("lib/" + abi + "/libdexkit.so");
                    if (entry == null) {
                        throw new IllegalStateException("missing lib/" + abi + "/libdexkit.so in " + modulePath);
                    }
                    if (!outFile.isFile() || outFile.length() != entry.getSize()) {
                        try (InputStream in = zf.getInputStream(entry);
                             FileOutputStream out = new FileOutputStream(outFile)) {
                            byte[] buf = new byte[16384];
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                out.write(buf, 0, n);
                            }
                        }
                        //noinspection ResultOfMethodCallIgnored
                        outFile.setReadable(true, true);
                        //noinspection ResultOfMethodCallIgnored
                        outFile.setExecutable(true, true);
                    }
                    System.load(outFile.getAbsolutePath());
                    nativeLoaded = true;
                    Logger.i("loaded extracted libdexkit.so from " + outFile.getAbsolutePath());
                    return;
                } catch (Throwable t) {
                    throw new RuntimeException("failed to load libdexkit.so", t);
                }
            }
            throw new IllegalStateException("modulePath is null, cannot load libdexkit.so");
        }
    }

    /**
     * Resolves a DEX method descriptor such as "Lcom/example/Foo;->bar(Ljava/lang/String;I)V".
     */
    static Method loadMethod(ClassLoader cl, String descriptor) {
        if (descriptor == null) return null;
        try {
            int arrow = descriptor.indexOf("->");
            int open = descriptor.indexOf('(', arrow);
            int close = descriptor.indexOf(')', open);
            if (arrow < 0 || open < 0 || close < 0) return null;
            String classDesc = descriptor.substring(0, arrow);
            String name = descriptor.substring(arrow + 2, open);
            String paramsDesc = descriptor.substring(open + 1, close);

            Class<?> cls = loadType(cl, classDesc);
            Class<?>[] paramTypes = parseParams(cl, paramsDesc);
            Method m = cls.getDeclaredMethod(name, paramTypes);
            m.setAccessible(true);
            return m;
        } catch (Throwable t) {
            Logger.e("failed to load method from descriptor: " + descriptor, t);
            return null;
        }
    }

    static Class<?> loadClass(ClassLoader cl, String className) {
        if (className == null) return null;
        try {
            return cl.loadClass(className);
        } catch (Throwable t) {
            Logger.e("failed to load class: " + className, t);
            return null;
        }
    }

    private static Class<?>[] parseParams(ClassLoader cl, String desc) throws ClassNotFoundException {
        List<Class<?>> list = new ArrayList<>();
        int i = 0;
        while (i < desc.length()) {
            int start = i;
            while (desc.charAt(i) == '[') i++;
            char c = desc.charAt(i);
            if (c == 'L') {
                int semi = desc.indexOf(';', i);
                i = semi + 1;
            } else {
                i++;
            }
            list.add(loadType(cl, desc.substring(start, i)));
        }
        return list.toArray(new Class<?>[0]);
    }

    private static Class<?> loadType(ClassLoader cl, String typeDesc) throws ClassNotFoundException {
        if (typeDesc.length() == 1) {
            switch (typeDesc.charAt(0)) {
                case 'Z': return boolean.class;
                case 'B': return byte.class;
                case 'C': return char.class;
                case 'S': return short.class;
                case 'I': return int.class;
                case 'J': return long.class;
                case 'F': return float.class;
                case 'D': return double.class;
                case 'V': return void.class;
            }
        }
        if (typeDesc.startsWith("[")) {
            return Class.forName(typeDesc.replace('/', '.'), false, cl);
        }
        if (typeDesc.startsWith("L") && typeDesc.endsWith(";")) {
            String dotName = typeDesc.substring(1, typeDesc.length() - 1).replace('/', '.');
            return cl.loadClass(dotName);
        }
        return cl.loadClass(typeDesc.replace('/', '.'));
    }
}
