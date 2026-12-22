package com.welite.module;

import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * Lightweight adapter wrapping libxposed API 102 HookBuilder/Chain into concise Java helpers.
 */
final class XposedCompat {
    private static volatile XposedModule module;
    private static volatile String processName = "";

    private XposedCompat() {}

    static void init(XposedModule mod, String procName) {
        module = mod;
        processName = procName == null ? "" : procName;
    }

    static XposedModule module() {
        return module;
    }

    static String processName() {
        return processName;
    }

    static void logInfo(String msg) {
        XposedModule m = module;
        if (m != null) {
            m.log(Log.INFO, "WeLite", msg);
        }
    }

    static void logWarn(String msg) {
        XposedModule m = module;
        if (m != null) {
            m.log(Log.WARN, "WeLite", msg);
        }
    }

    static void logError(String msg, Throwable t) {
        XposedModule m = module;
        if (m != null) {
            m.log(Log.ERROR, "WeLite", msg, t);
        }
    }

    static final class HookParam {
        final Executable executable;
        final Object thisObject;
        final Object[] args;
        private Object result;
        private boolean hasResult = false;
        private Throwable throwable;

        HookParam(Executable executable, Object thisObject, Object[] args) {
            this.executable = executable;
            this.thisObject = thisObject;
            this.args = args;
        }

        Object getResult() {
            return result;
        }

        void setResult(Object r) {
            this.result = r;
            this.hasResult = true;
            this.throwable = null;
        }

        boolean hasResult() {
            return hasResult;
        }

        Throwable getThrowable() {
            return throwable;
        }

        void setThrowable(Throwable t) {
            this.throwable = t;
            this.hasResult = true;
        }
    }

    abstract static class MethodHook {
        protected void beforeHookedMethod(HookParam param) throws Throwable {}
        protected void afterHookedMethod(HookParam param) throws Throwable {}
    }

    interface Unhook {
        void unhook();
    }

    static Unhook hookMethod(final Executable target, final MethodHook hook) {
        XposedModule m = module;
        if (m == null || target == null) {
            return () -> {};
        }
        final XposedInterface.HookHandle handle = m.hook(target)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object[] args = chain.getArgs().toArray(new Object[0]);
                    HookParam param = new HookParam(chain.getExecutable(), chain.getThisObject(), args);
                    hook.beforeHookedMethod(param);
                    if (param.hasResult()) {
                        if (param.getThrowable() != null) {
                            throw param.getThrowable();
                        }
                        return param.getResult();
                    }
                    try {
                        Object ret = chain.proceed(param.args);
                        param.setResult(ret);
                    } catch (Throwable t) {
                        param.setThrowable(t);
                    }
                    hook.afterHookedMethod(param);
                    if (param.getThrowable() != null) {
                        throw param.getThrowable();
                    }
                    return param.getResult();
                });
        return handle::unhook;
    }

    static List<Unhook> hookAllConstructors(Class<?> cls, MethodHook hook) {
        List<Unhook> list = new ArrayList<>();
        if (cls == null) return list;
        for (Constructor<?> c : cls.getDeclaredConstructors()) {
            c.setAccessible(true);
            list.add(hookMethod(c, hook));
        }
        return list;
    }

    static List<Unhook> hookAllMethods(Class<?> cls, String name, MethodHook hook) {
        List<Unhook> list = new ArrayList<>();
        if (cls == null) return list;
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getName().equals(name)) {
                m.setAccessible(true);
                list.add(hookMethod(m, hook));
            }
        }
        return list;
    }

    static Unhook findAndHookMethod(Class<?> cls, String name, Object... parameterTypesAndCallback) {
        MethodHook hook = (MethodHook) parameterTypesAndCallback[parameterTypesAndCallback.length - 1];
        Class<?>[] params = new Class<?>[parameterTypesAndCallback.length - 1];
        for (int i = 0; i < params.length; i++) {
            params[i] = (Class<?>) parameterTypesAndCallback[i];
        }
        try {
            Method m = cls.getDeclaredMethod(name, params);
            m.setAccessible(true);
            return hookMethod(m, hook);
        } catch (NoSuchMethodException e) {
            throw new RuntimeException(e);
        }
    }

    static Unhook findAndHookConstructor(Class<?> cls, Object... parameterTypesAndCallback) {
        MethodHook hook = (MethodHook) parameterTypesAndCallback[parameterTypesAndCallback.length - 1];
        Class<?>[] params = new Class<?>[parameterTypesAndCallback.length - 1];
        for (int i = 0; i < params.length; i++) {
            params[i] = (Class<?>) parameterTypesAndCallback[i];
        }
        try {
            Constructor<?> c = cls.getDeclaredConstructor(params);
            c.setAccessible(true);
            return hookMethod(c, hook);
        } catch (NoSuchMethodException e) {
            throw new RuntimeException(e);
        }
    }

    static Class<?> findClassIfExists(String className, ClassLoader cl) {
        try {
            return cl.loadClass(className);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static Object callMethod(Object obj, String methodName, Object... args) {
        try {
            for (Class<?> c = obj.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getName().equals(methodName) && m.getParameterTypes().length == args.length) {
                        m.setAccessible(true);
                        return m.invoke(obj, args);
                    }
                }
            }
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
        throw new RuntimeException("method not found: " + methodName);
    }
}
