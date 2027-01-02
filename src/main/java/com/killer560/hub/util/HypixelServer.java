package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;

import java.util.Locale;

/**
 * Whether the server is Hypixel: by the address joined, or by the brand the server itself sends (an alias, an IP or a
 * proxy). The brand is read off the live connection, so it may arrive late and is gone with the connection. Whatever
 * decides where a login or key goes stays on the address alone.
 */
public final class HypixelServer {

    /** Hypixel's proxy, main and alpha alike: "Hypixel BungeeCord (version) <- Hygot version"; a relay in front puts its own name first. */
    private static final String BRAND = "Hypixel BungeeCord";

    private HypixelServer() {
    }

    public static boolean is(Minecraft client) {
        return byAddress(client.getCurrentServer()) || byBrand(client);
    }

    public static boolean byAddress(ServerData server) {
        return server != null && server.ip != null && server.ip.toLowerCase(Locale.ROOT).contains("hypixel.net");
    }

    public static boolean byBrand(Minecraft client) {
        String brand = brand(client);
        return brand != null && brand.contains(BRAND);
    }

    /** What the server calls itself, or null when not connected. */
    public static String brand(Minecraft client) {
        ClientPacketListener connection = client.getConnection();
        return connection == null ? null : connection.serverBrand();
    }

    /** The kind of address, for reports: never the address itself. */
    public static String addressType(String address) {
        if (address == null || address.isBlank()) {
            return "none";
        }
        String host = address.strip().toLowerCase(Locale.ROOT);
        int colon = host.lastIndexOf(':');
        if (host.startsWith("[") || colon != host.indexOf(':')) {
            return "IP";
        }
        if (colon >= 0) {
            host = host.substring(0, colon);
        }
        if (host.matches("[0-9.]+")) {
            return "IP";
        }
        String[] labels = host.split("\\.");
        if (labels.length >= 2 && labels[labels.length - 2].equals("hypixel")) {
            return labels[labels.length - 1].equals("net") ? "hypixel.net" : "other hypixel.*";
        }
        return "other domain";
    }
}
