package com.killer560.hub.dungeonqueue;

import com.killer560.hub.autokick.QueuedFloorDetector;
import com.killer560.hub.joinerstats.JoinerStats;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SkyblockGate;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PV Link on Join: on Hypixel's "Party Finder > Name joined the dungeon group! (Class Level N)" and on "[Rank] Name joined the
 * party." in a dungeon (or with a Party Finder queue known), prints one local clickable "[PV] Name" line running {@code /pv Name}.
 * Both patterns are whole anchored lines with a {@code [A-Za-z0-9_]{1,16}} name, so no player's chat can make one; a throw is
 * caught because a raw chat listener's throw would disconnect him.
 */
public final class PvJoinLink {

    private static final Logger LOGGER = ModLog.get("killer560smod-pvjoin");

    public static final Pattern PF_JOINED = Pattern.compile(
            "^Party Finder > ([A-Za-z0-9_]{1,16}) joined the dungeon group! \\(([A-Za-z]{1,12}) Level (\\d{1,3})\\)$");
    static final Pattern PARTY_JOINED = Pattern.compile(
            "^(?:\\[[A-Za-z+]{1,12}] )?([A-Za-z0-9_]{1,16}) joined the party\\.$");

    /** Every name a link was printed for, newest last (the testkit reads it). */
    private static final List<String> shown = new ArrayList<>();

    private PvJoinLink() {
    }

    public static void register() {
        ChatObserver.subscribe(PvJoinLink::onChat);
    }

    public static List<String> shown() {
        synchronized (shown) {
            return List.copyOf(shown);
        }
    }

    private static void onChat(Component message) {
        try {
            String plain = ChatObserver.strip(message);
            if (plain != null) {
                onLine(plain.trim());
            }
        } catch (RuntimeException e) {
            LOGGER.warn("[PvJoin] line failed", e);
        }
    }

    /** Someone who joined the dungeon party; {@code role} and {@code level} are null when the line did not say. */
    public record Joiner(String name, String role, String level) {
    }

    /** Who a chat line (color codes stripped) says just joined the dungeon party; null for any other line and for the player. */
    public static Joiner joiner(String plain) {
        Matcher m = PF_JOINED.matcher(plain);
        boolean finder = m.matches();
        if (!finder) {
            m = PARTY_JOINED.matcher(plain);
            if (!m.matches() || !(DungeonState.isInDungeon()
                    || Modules.installed("autokick") && QueuedFloorDetector.hasDetection())) {
                return null;
            }
        }
        Minecraft client = Minecraft.getInstance();
        String self = client.player == null ? null : client.player.getGameProfile().name();
        return self == null || self.equalsIgnoreCase(m.group(1)) ? null
                : new Joiner(m.group(1), finder ? m.group(2) : null, finder ? m.group(3) : null);
    }

    /** One chat line (color codes already stripped). Joiner Stats' own line has the link, so it takes this one's place. */
    public static void onLine(String plain) {
        if (!DungeonQueueConfig.getInstance().isPvLinkOnJoin() || !SkyblockGate.allows()
                || Modules.installed("joinerstats") && JoinerStats.CFG.isEnabled()) {
            return;
        }
        Joiner joined = joiner(plain);
        if (joined == null) {
            return;
        }
        String name = joined.name();
        Minecraft client = Minecraft.getInstance();
        // One component carries the click and hover, so the whole line opens the viewer; the children inherit it.
        int accent = com.killer560.hub.gui.ThemeAccent.onDark(com.killer560.hub.gui.ThemeAccent.light(0xFFAA00)) & 0xFFFFFF;
        MutableComponent line = Component.literal(">> [PV] ").withStyle(s -> s.withColor(accent).withBold(true)
                .withClickEvent(new ClickEvent.RunCommand("/pv " + name))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to open " + name + "'s profile"))))
                .append(Component.literal(name + " - click to open their profile").withStyle(st -> st.withBold(false)));
        synchronized (shown) {
            if (shown.size() >= 64) shown.remove(0);
            shown.add(name);
        }
        client.execute(() -> {
            if (client.player != null) {
                client.player.sendSystemMessage(line);
            }
        });
    }
}
