package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * alpha.hypixel.net, whose game data differs from main's. Its mayor is not in Hypixel's election API, so it is read from
 * what alpha itself shows: the tab list's "Mayor: X" line, or the "Mayor X" name tag in the hub (during an election the
 * tab has only the candidates). Neither is there inside a dungeon, so the last one seen is kept for the session.
 */
public final class AlphaServer {

    private static final Pattern MAYOR = Pattern.compile(
            "\\s*Mayor:? (Aatrox|Aura|Cole|Derpy|Diana|Diaz|Finnegan|Foxy|Jerry|Marina|Nancy|Paul|Scorpius)\\s*");
    private static int ticks;
    private static String mayor;

    private AlphaServer() {
    }

    /** The sidebar says it where it can, else the address joined. */
    public static boolean isHere() {
        Boolean named = com.killer560.hub.modules.Modules.installed("lib-dungeon")
                ? com.killer560.hub.secrets.DungeonState.alphaBySidebar() : null;
        if (named != null) return named;
        ServerData server = Minecraft.getInstance().getCurrentServer();
        return server != null && server.ip != null && server.ip.toLowerCase(Locale.ROOT).contains("alpha.hypixel.net");
    }

    /** Alpha's mayor, or null while none has been seen there. */
    public static String mayor() {
        return mayor;
    }

    /** Every 2 s on alpha, outside dungeons. */
    public static void tick(Minecraft client) {
        if (++ticks < 40) return;
        ticks = 0;
        if (client.level == null || client.getConnection() == null || !isHere()
                || com.killer560.hub.modules.Modules.installed("lib-dungeon")
                && com.killer560.hub.secrets.DungeonState.isInDungeon()) {
            return;
        }
        for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
            if (note(TabText.plain(info))) return;
        }
        for (Entity e : client.level.entitiesForRendering()) {
            if (e instanceof ArmorStand && e.getCustomName() != null
                    && note(ChatObserver.stripCodes(e.getCustomName().getString()))) {
                return;
            }
        }
    }

    private static boolean note(String text) {
        if (text == null) return false;
        Matcher m = MAYOR.matcher(text);
        if (!m.matches()) return false;
        if (!m.group(1).equals(mayor)) {
            mayor = m.group(1);
            ModLog.get("killer560smod-alpha").info("[Alpha] mayor: {}", mayor);
        }
        return true;
    }
}
