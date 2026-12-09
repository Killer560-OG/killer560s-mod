package com.killer560.hub.termism;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;

/** Termism's ON/OFF switch. OFF: no /termism command (hidden from auto-fill) and no practice screen. */
public final class TermismConfig {

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-termism.json");
    private static volatile boolean enabled = true;
    private static volatile boolean loaded;

    private TermismConfig() {
    }

    public static boolean isEnabled() {
        if (!loaded) {
            load();
        }
        return enabled;
    }

    public static void setEnabled(boolean v) {
        enabled = v;
        loaded = true;
        syncAutoFill();
    }

    /** Fabric copies the client commands into the server's tree once per join, so a switch flip puts /termism in or out of
     *  that copy by hand; the command's own {@code requires} covers running it. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void syncAutoFill() {
        try {
            net.minecraft.client.multiplayer.ClientPacketListener conn = net.minecraft.client.Minecraft.getInstance().getConnection();
            if (conn == null) {
                return;
            }
            com.mojang.brigadier.CommandDispatcher d = conn.getCommands();
            for (String field : new String[]{"children", "literals"}) {
                java.lang.reflect.Field f = com.mojang.brigadier.tree.CommandNode.class.getDeclaredField(field);
                f.setAccessible(true);
                ((java.util.Map) f.get(d.getRoot())).remove("termism");
            }
            if (enabled) {
                net.fabricmc.fabric.impl.command.client.ClientCommandInternals.addCommands(d,
                        (net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource) conn.getSuggestionsProvider());
            }
        } catch (Throwable ignored) {
        }
    }

    public static void load() {
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        enabled = obj == null || ConfigJson.getBool(obj, "enabled", true);
        loaded = true;
        syncAutoFill();
    }

    public static void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        ConfigJson.write(CONFIG_PATH, obj);
    }
}
