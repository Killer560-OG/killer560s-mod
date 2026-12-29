package com.killer560.hub.spiritleap;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.gui.OverlayPalette;
import com.killer560.hub.gui.OverlayThemes;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.leapmenu.LeapMenuFeature;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.leveraura.P3SectionTracker;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.splittimers.CoreArea;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Show Who Is In Core: from F7/M7 P3 section 4 until you are inside the Core yourself, which teammates are already
 * there, for the Custom Leap Menu ("Only Show Players In Core") and a filled, outlined panel on the screen quarter where
 * each one's leap button sits ("Highlight Core Quadrant").
 * <p>
 * A teammate counts only when their player entity is loaded, is not dead on the tab list and stands inside
 * {@link CoreArea}: one outside the server's tracking range has no position, and is never guessed at (no map marker
 * carries a height, so none can say "in core"). The quarter is the spot {@link LeapMenuFeature#layout} gives that
 * teammate for the class you play, from every teammate and not only those in Core, so a button never moves because
 * others are hidden. Everything is read once a tick while it is active and cached; a frame only draws the cached
 * flags and colors. It never touches {@code LeapMenuFeature.layout}, so Fast Leap, Auto Leap, Queue Leap and AP3 leaps keep
 * their targets.
 */
public final class CoreWho {

    private static final Set<String> IN_CORE = new HashSet<>();
    private static final Set<String> NOW = new HashSet<>();
    private static final boolean[] LIT = new boolean[4];
    private static final int[] FILL = new int[4];
    private static final int[] LINE = new int[4];
    private static boolean anyLit;
    private static int ticks;
    /** You have been in the Core this run: it stays off, even if you leave again. */
    private static boolean entered;
    private static int run = -1;

    private CoreWho() {
    }

    public static void register() {
        P3SectionTracker.register();
        ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("CoreWho.tick", CoreWho::tick));
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("killer560smod", "leap_core_quadrant"),
                (graphics, deltaTracker) -> draw(graphics));
    }

    /** The switch is on, P3 reached section 4 (or the core opened), the run goes on and you have not been in the Core. */
    public static boolean active() {
        int section = P3SectionTracker.section();
        return SpiritLeapOverlayConfig.getInstance().isShowCore() && com.killer560.hub.util.SkyblockGate.allows()
                && DungeonState.isF7OrM7() && !entered && !DungeonRun.ended()
                && (section == 5 || section == 4 && P3SectionTracker.running());
    }

    private static void clear() {
        if (!IN_CORE.isEmpty() || anyLit) {
            IN_CORE.clear();
            java.util.Arrays.fill(LIT, false);
            anyLit = false;
        }
    }

    private static void tick(Minecraft client) {
        if (client.level == null || client.player == null || !SpiritLeapOverlayConfig.getInstance().isShowCore()
                || !com.killer560.hub.modules.Modules.installed("splittimers")) {   // the core box is Split Timers'
            clear();
            return;
        }
        P3SectionTracker.poll(client);
        if (run != P3SectionTracker.generation()) {
            run = P3SectionTracker.generation();
            entered = false;
            clear();
        }
        // You are in: nothing left to decide (a ghost flying through does not count).
        if (active() && CoreArea.contains(client.player.position())
                && !PartyTracker.isDead(client.player.getGameProfile().name())) {
            entered = true;
        }
        if (!active()) {
            clear();
            return;
        }
        Set<String> now = NOW;
        now.clear();
        // With the core open, whoever was seen there has gone through, though the fight then takes them out of the box.
        if (P3SectionTracker.section() == 5) {
            for (String n : IN_CORE) {
                if (!PartyTracker.isDead(n)) {
                    now.add(n);
                }
            }
        }
        for (Player p : LeapMenuFeature.currentPartyMembers()) {
            String name = p.getGameProfile().name();
            if (com.killer560.hub.util.PlayerKind.isPersonId(p.getUUID()) && !PartyTracker.isDead(name) && CoreArea.contains(p.position())) {
                now.add(name.toLowerCase(Locale.ROOT));
            }
        }
        // The layout also moves with a class or order change: look again once a second even when nobody moved.
        if (!now.equals(IN_CORE) || ++ticks % 20 == 0) {
            IN_CORE.clear();
            IN_CORE.addAll(now);
            relight();
        }
    }

    private static void relight() {
        java.util.Arrays.fill(LIT, false);
        anyLit = false;
        if (!SpiritLeapOverlayConfig.getInstance().isCoreHighlight() || IN_CORE.isEmpty()) {
            return;
        }
        SpiritLeapOverlayConfig cfg = SpiritLeapOverlayConfig.getInstance();
        OverlayPalette menu = OverlayThemes.of(OverlayThemes.LEAP_MENU);
        int theme = menu == null ? ThemeAccent.accent(0xFFCC6600) : menu.accent();
        int alpha = Math.round((100 - cfg.getCoreFillTransparency()) * 2.55f) << 24;
        String[] spots = LeapMenuFeature.layout(PartyTracker.teammatesInLeapOrder(), LeapMenuFeature.playingClass());
        for (int i = 0; i < 4; i++) {
            LIT[i] = spots[i] != null && IN_CORE.contains(spots[i].toLowerCase(Locale.ROOT));
            anyLit |= LIT[i];
            if (LIT[i]) {
                FILL[i] = alpha | color(cfg, true, i, spots[i], theme) & 0xFFFFFF;
                LINE[i] = 0xFF000000 | color(cfg, false, i, spots[i], theme);
            }
        }
    }

    private static int color(SpiritLeapOverlayConfig cfg, boolean fill, int spot, String name, int theme) {
        if (cfg.getCoreColorMode() == SpiritLeapOverlayConfig.CoreColorMode.CLASS) {
            DungeonClass cls = PartyTracker.classOf(name);
            return cls == null ? theme : cls.color();
        }
        int picked = cfg.getCoreColor(fill,
                cfg.getCoreColorMode() == SpiritLeapOverlayConfig.CoreColorMode.PER_SPOT ? spot + 1 : 0);
        return picked == 0 ? theme : picked;
    }

    /** Who the custom menu keeps from {@code names}: null keeps all (switch or "Only Show" off, not active, or nobody known in
     *  Core, where an empty menu would help no one). */
    public static Predicate<String> keeper(List<String> names) {
        if (!SpiritLeapOverlayConfig.getInstance().isCoreOnly() || !active() || IN_CORE.isEmpty()
                || names.stream().noneMatch(n -> IN_CORE.contains(n.toLowerCase(Locale.ROOT)))) {
            return null;
        }
        return n -> IN_CORE.contains(n.toLowerCase(Locale.ROOT));
    }

    private static void draw(GuiGraphicsExtractor graphics) {
        Minecraft client = Minecraft.getInstance();
        if (!anyLit || McCompat.hasScreen(client) || McCompat.hudHidden(client)) {
            return;
        }
        int w = client.getWindow().getGuiScaledWidth();
        int h = client.getWindow().getGuiScaledHeight();
        for (int i = 0; i < 4; i++) {
            if (LIT[i]) {
                // The same halves the leap menu clicks by (spotFor): column = x past the middle, row = y past it.
                int x0 = i % 2 == 0 ? 0 : w / 2;
                int y0 = i < 2 ? 0 : h / 2;
                int pw = (i % 2 == 0 ? w / 2 : w - w / 2) - 2;
                int ph = (i < 2 ? h / 2 : h - h / 2) - 2;
                graphics.fill(x0 + 1, y0 + 1, x0 + 1 + pw, y0 + 1 + ph, FILL[i]);
                graphics.outline(x0 + 1, y0 + 1, pw, ph, LINE[i]);
            }
        }
    }

    /** Test hook: the four lit flags, top-left, top-right, bottom-left, bottom-right. */
    public static boolean[] litForTest() {
        return LIT.clone();
    }
}
