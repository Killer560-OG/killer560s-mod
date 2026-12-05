package com.killer560.hub.modules;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Optional cross-module data: an interface in core (or a library) that a module implements; empty while its provider is absent. */
public final class Services {

    private static final Map<Class<?>, Object> BY_TYPE = new ConcurrentHashMap<>();

    private Services() {
    }

    static void put(Class<?> type, Object impl) {
        BY_TYPE.put(type, impl);
    }

    static void remove(Class<?> type) {
        BY_TYPE.remove(type);
    }

    public static <T> Optional<T> get(Class<T> type) {
        return Optional.ofNullable(type.cast(BY_TYPE.get(type)));
    }
}
