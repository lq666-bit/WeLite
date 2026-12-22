package com.welite.module;

/**
 * ClassLoader bridging host (WeChat) classes and module classes (such as DexMaker marker interfaces).
 */
final class HybridClassLoader extends ClassLoader {
    private final ClassLoader hostLoader;
    private final ClassLoader moduleLoader;

    HybridClassLoader(ClassLoader hostLoader, ClassLoader moduleLoader) {
        super(hostLoader);
        this.hostLoader = hostLoader;
        this.moduleLoader = moduleLoader;
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (name.startsWith("com.welite.module.")) {
            try {
                Class<?> c = moduleLoader.loadClass(name);
                if (resolve) resolveClass(c);
                return c;
            } catch (ClassNotFoundException ignored) {}
        }
        try {
            Class<?> c = hostLoader.loadClass(name);
            if (resolve) resolveClass(c);
            return c;
        } catch (ClassNotFoundException ignored) {
            Class<?> c = moduleLoader.loadClass(name);
            if (resolve) resolveClass(c);
            return c;
        }
    }
}
