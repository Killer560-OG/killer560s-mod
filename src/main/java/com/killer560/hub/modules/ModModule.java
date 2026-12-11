package com.killer560.hub.modules;

/** One module's registration point: listed as a {@code killer560smod:module} entrypoint (see docs/MODULES.md). */
public interface ModModule {

    /** The module's id, as in its modules/&lt;id&gt;.json; the class name without "Module", lower case, by default. */
    default String id() {
        String n = getClass().getSimpleName();
        return (n.endsWith("Module") && n.length() > 6 ? n.substring(0, n.length() - 6) : n).toLowerCase(java.util.Locale.ROOT);
    }

    /** Adds the module's rows to the core tables. Runs once at boot on the client thread; nothing heavy here. */
    void register(ModuleContext ctx);

    /** A later step of the module's boot, run where core's boot calls {@code Modules.at(id, point)} (an event handler that
     *  must keep its old place against the features registered between). */
    default void at(String point) {
    }
}
