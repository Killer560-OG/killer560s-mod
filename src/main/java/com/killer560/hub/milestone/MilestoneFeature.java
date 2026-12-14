package com.killer560.hub.milestone;

import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudEditorScreen;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.TabText;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Milestone Display (featF-1108): a small HUD "Milestone: N (xx.x%)" with the milestone level of this run. The tab list is
 * the live source ("Your Milestone: ❻" with "(22.7% to ❼)" on the next entry); the chat line ("Healer Milestone ❻: You have
 * done a total of 37,500,000 healing and damage so far! 01m 10s", any class) is the fallback and gives the total and time.
 * The level is per world: a new dungeon starts at 0. The HUD is drawn by {@code hud/HudInGameRenderer}.
 */
public final class MilestoneFeature {

    /** A class prefix ("Healer ", "Berserk "), the level glyph, then dealt / tanked / healed / "done a total of". A player's chat ("Eve: Milestone ...", "[MVP+] Eve: ...") has a colon or bracket in the prefix and never matches. */
    static final Pattern MILESTONE = Pattern.compile("^\\[?(?:[A-Za-z]+ )?Milestone ([^\\s:\\]]+)\\]?:? You have (?:tanked and |done a total of )?(?:dealt |healed )?(.*?) ?(?:healing and damage|damage|healing)? so far!(?: (\\S.*))?$");
    private static final Pattern TAB_LEVEL = Pattern.compile("^\\s*Your Milestone:\\s*\\S*?([\\d\u2460-\u2473\u2776-\u277E\u278A-\u2792\u24EA\u24FF]+)\\s*(?:\\(([\\d.]+)% to .*\\))?\\s*$");
    private static final Pattern TAB_PERCENT = Pattern.compile("^\\s*\\(([\\d.]+)% to .+\\)\\s*$");

    public static final HudElement HUD = new MilestoneHud();

    private static final int MAX = 9;
    private static int level;
    private static String percent;
    private static String total;
    private static String time;
    private static Object world;
    private static int ticks;

    private MilestoneFeature() {
    }

    public static void register() {
        MilestoneConfig.getInstance();
        ChatObserver.subscribe(MilestoneFeature::onChat);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("MilestoneFeature", client -> tick(client)));
    }

    private static void onChat(Component message) {
        if (!MilestoneConfig.getInstance().isEnabled() || !DungeonState.isInDungeon()) {
            return;
        }
        String plain = ChatObserver.strip(message);
        if (plain.length() < 200 && plain.contains("Milestone ")) {
            acceptChat(plain);
        }
    }

    /** The tab list, twice a second while a dungeon is on; TabText hands back the same String until an entry changes. */
    private static void tick(Minecraft client) {
        if (client.getConnection() == null || ++ticks % 10 != 0 || !MilestoneConfig.getInstance().isEnabled()
                || !DungeonState.isInDungeon()) {
            return;
        }
        for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
            String plain = TabText.plain(info);
            if (plain != null && (plain.contains("Milestone") || plain.contains("% to "))) {
                acceptTab(plain);
            }
        }
    }

    /** One chat line (colors stripped): the level glyph counts, the total and time are kept. Public for the testkit. */
    public static void acceptChat(String plain) {
        Matcher m = MILESTONE.matcher(plain);
        if (!m.matches()) {
            return;
        }
        sync();
        int n = levelOf(m.group(1));
        level = Math.min(MAX, Math.max(n < 0 ? level + 1 : n, level));
        total = m.group(2).isBlank() ? total : m.group(2);
        time = m.group(3);
        percent = null;
    }

    /** One tab list entry (colors stripped): "Your Milestone: ❻", with or without "(22.7% to ❼)", or the percent line alone. */
    public static void acceptTab(String plain) {
        Matcher m = TAB_LEVEL.matcher(plain);
        if (m.matches()) {
            int n = levelOf(m.group(1));
            if (n >= 0) {
                sync();
                if (n != level) {
                    percent = null;
                }
                level = n;
                if (m.group(2) != null) {
                    percent = m.group(2);
                }
            }
            return;
        }
        m = TAB_PERCENT.matcher(plain);
        if (m.matches()) {
            sync();
            percent = m.group(1);
        }
    }

    /** 1..20 for a circled digit, the number for plain digits, -1 for anything else. */
    static int levelOf(String s) {
        if (s.length() == 1) {
            char c = s.charAt(0);
            if (c >= '\u2776' && c <= '\u277E') return c - '\u2775';
            if (c >= '\u278A' && c <= '\u2792') return c - '\u2789';
            if (c >= '\u2460' && c <= '\u2473') return c - '\u245F';
            if (c == '\u24EA' || c == '\u24FF') return 0;
        }
        try {
            return s.length() <= 3 ? Integer.parseInt(s) : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** A new world (a new run) starts at zero. */
    private static void sync() {
        Object now = Minecraft.getInstance().level;
        if (now != world) {
            world = now;
            level = 0;
            percent = null;
            total = null;
            time = null;
        }
    }

    /** The milestone level this run; 0 before the first. Public for the testkit. */
    public static int count() {
        sync();
        return level;
    }

    /** Progress to the next level from the tab list ("22.7"), or null. Public for the testkit. */
    public static String percent() {
        sync();
        return percent;
    }

    /** The last chat line's total ("37,500,000") and time ("01m 10s"), or null. Public for the testkit. */
    public static String total() {
        sync();
        return total;
    }

    public static String time() {
        sync();
        return time;
    }

    /** Test hook: back to zero. */
    public static void resetForTest() {
        world = new Object();
        sync();
    }

    private static final class MilestoneHud extends BasicHud {
        MilestoneHud() {
            super("milestone", "Milestone", 10, 380);
        }

        @Override
        public int width() {
            return Minecraft.getInstance().font.width("Milestone: 2");
        }

        @Override
        public int height() {
            return 9;
        }

        @Override
        public boolean isEnabledInSettings() {
            return MilestoneConfig.getInstance().isEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            Minecraft client = Minecraft.getInstance();
            boolean editor = McCompat.screen(client) instanceof HudEditorScreen;
            int n = editor ? 2 : count();
            if (!editor && (!MilestoneConfig.getInstance().isEnabled() || !DungeonState.isInDungeon())) {
                return;
            }
            int color = n >= 3 ? 0xFF55FF55 : n == 2 ? 0xFFFFAA00 : 0xFFFF5555;
            graphics.text(client.font, "Milestone: " + n, x, y, color, true);
            HudSeen.markDrawn(id());
        }
    }
}
