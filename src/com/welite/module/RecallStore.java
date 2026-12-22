package com.welite.module;

import android.content.Context;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Persists intercepted recalled message server IDs (msgSvrId) in WeChat's filesDir.
 * Zero WCDB/database schema dependency; keeps the most recent MAX_ENTRIES records.
 */
final class RecallStore {
    private static final String FILE_NAME = "welite_recalled.txt";
    private static final int MAX_ENTRIES = 2000;
    private static final Object LOCK = new Object();

    private static volatile File storeFile;
    private static volatile Set<String> cache = Collections.emptySet();
    private static final LinkedHashSet<String> ordered = new LinkedHashSet<>();

    private RecallStore() {}

    static void init(Context context) {
        synchronized (LOCK) {
            storeFile = new File(context.getFilesDir(), FILE_NAME);
            ordered.clear();
            if (storeFile.isFile()) {
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(new FileInputStream(storeFile), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        String id = line.trim();
                        if (!id.isEmpty() && !"0".equals(id)) {
                            ordered.add(id);
                        }
                    }
                } catch (Throwable t) {
                    Logger.e("failed to load recall store", t);
                }
            }
            trimLocked();
            cache = Collections.unmodifiableSet(new LinkedHashSet<>(ordered));
            Logger.i("RecallStore loaded " + cache.size() + " records");
        }
    }

    static boolean isRecalled(String msgSvrId) {
        if (msgSvrId == null || msgSvrId.isEmpty() || "0".equals(msgSvrId)) return false;
        return cache.contains(msgSvrId);
    }

    static void markRecalled(String msgSvrId) {
        if (msgSvrId == null || msgSvrId.isEmpty() || "0".equals(msgSvrId)) return;
        synchronized (LOCK) {
            if (!ordered.add(msgSvrId)) {
                return;
            }
            trimLocked();
            cache = Collections.unmodifiableSet(new LinkedHashSet<>(ordered));
            saveLocked();
        }
    }

    private static void trimLocked() {
        while (ordered.size() > MAX_ENTRIES) {
            String first = ordered.iterator().next();
            ordered.remove(first);
        }
    }

    private static void saveLocked() {
        File f = storeFile;
        if (f == null) return;
        File tmp = new File(f.getParentFile(), FILE_NAME + ".tmp");
        try (BufferedWriter bw = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8))) {
            for (String id : ordered) {
                bw.write(id);
                bw.newLine();
            }
            bw.flush();
        } catch (Throwable t) {
            Logger.e("failed to write recall store temp", t);
            return;
        }
        if (!tmp.renameTo(f)) {
            try (BufferedWriter bw = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8))) {
                for (String id : ordered) {
                    bw.write(id);
                    bw.newLine();
                }
                bw.flush();
            } catch (Throwable t) {
                Logger.e("failed to overwrite recall store", t);
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }
}
