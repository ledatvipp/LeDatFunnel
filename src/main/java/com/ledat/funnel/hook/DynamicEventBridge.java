package com.ledat.funnel.hook;

import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Zero-dependency bytecode/MethodHandle bridge for subscribing to third-party Bukkit events
 * and reading cached fields/methods without compile-time JAR dependencies.
 */
public final class DynamicEventBridge {

    private final Plugin ownerPlugin;
    private final Listener markerListener = new Listener() {
    };
    private final ConcurrentHashMap<String, Long> lastWarnEpochSec = new ConcurrentHashMap<>();

    public DynamicEventBridge(Plugin ownerPlugin) {
        this.ownerPlugin = ownerPlugin;
    }

    /**
     * Loads a class from the given ClassLoader without running static initializers prematurely.
     */
    public static Class<?> loadClass(ClassLoader loader, String className) {
        if (loader == null || className == null || className.isBlank()) {
            return null;
        }
        try {
            return Class.forName(className, false, loader);
        } catch (ClassNotFoundException | LinkageError ignored) {
            return null;
        }
    }

    /**
     * Resolves a public virtual method handle (or null if missing/inaccessible).
     */
    public static MethodHandle findVirtual(Class<?> target, String name, Class<?> returnType, Class<?>... params) {
        if (target == null || name == null || returnType == null) {
            return null;
        }
        try {
            return MethodHandles.publicLookup().findVirtual(target, name, MethodType.methodType(returnType, params));
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    /**
     * Resolves a virtual method handle across inheritance/module boundaries using full lookup fallback.
     */
    public static MethodHandle findAnyVirtual(Class<?> target, String name, Class<?> returnType, Class<?>... params) {
        if (target == null || name == null || returnType == null) {
            return null;
        }
        MethodHandle mh = findVirtual(target, name, returnType, params);
        if (mh != null) {
            return mh;
        }
        try {
            var method = target.getMethod(name, params);
            if (!returnType.isAssignableFrom(method.getReturnType())) {
                return null;
            }
            return MethodHandles.lookup().unreflect(method);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    /**
     * Resolves a public static method handle (or null if missing).
     */
    public static MethodHandle findStatic(Class<?> target, String name, Class<?> returnType, Class<?>... params) {
        if (target == null || name == null || returnType == null) {
            return null;
        }
        try {
            return MethodHandles.publicLookup().findStatic(target, name, MethodType.methodType(returnType, params));
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    /**
     * Resolves a declared field (walking superclasses if needed) and makes it readable.
     */
    public static Field findField(Class<?> target, String fieldName) {
        Class<?> cursor = target;
        while (cursor != null && cursor != Object.class) {
            try {
                Field f = cursor.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                cursor = cursor.getSuperclass();
            } catch (RuntimeException ignored) {
                return null;
            }
        }
        return null;
    }

    /**
     * Dynamically subscribes a Bukkit {@link Event} subclass on {@link EventPriority#MONITOR}.
     *
     * @return {@code true} if registered, {@code false} if the event class does not exist
     */
    @SuppressWarnings("unchecked")
    public boolean registerEvent(
            String hookId,
            ClassLoader targetLoader,
            String eventClassName,
            boolean ignoreCancelled,
            Consumer<Event> handler
    ) {
        Class<?> rawClass = loadClass(targetLoader, eventClassName);
        if (rawClass == null || !Event.class.isAssignableFrom(rawClass)) {
            return false;
        }
        Class<? extends Event> eventClass = (Class<? extends Event>) rawClass;
        Bukkit.getPluginManager().registerEvent(
                eventClass,
                markerListener,
                EventPriority.MONITOR,
                (listener, event) -> {
                    if (!eventClass.isInstance(event)) {
                        return;
                    }
                    try {
                        handler.accept(event);
                    } catch (Throwable t) {
                        warnThrottled(hookId, t);
                    }
                },
                ownerPlugin,
                ignoreCancelled
        );
        return true;
    }

    public void warnThrottled(String hookId, Throwable error) {
        long now = Instant.now().getEpochSecond();
        Long prev = lastWarnEpochSec.get(hookId);
        if (prev == null || now - prev >= 60L) {
            lastWarnEpochSec.put(hookId, now);
            String msg = error != null && error.getMessage() != null
                    ? error.getMessage()
                    : (error != null ? error.getClass().getSimpleName() : "unknown");
            ownerPlugin.getLogger().warning("[hook:" + hookId + "] Runtime bridge error: " + msg);
        }
    }
}
