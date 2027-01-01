package com.killer560.hub.bugreport;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.mixin.BossHealthOverlayAccessor;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.SkyblockGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * What a bug report holds about the live game, read once on the client thread (the zip is written elsewhere). Each text
 * file is bounded; a reader that throws writes its error instead of losing the file. Only sidebar and tab INFO lines
 * (lines with a ": ", plus the footer) are kept, never the player list.
 */
public final class ReportSnapshot {
    public static final int MAX_LINES = 120;

    private record Line(int order, String label, Supplier<?> value) {
    }

    private record Section(int order, String name, Function<Minecraft, String> body) {
    }

    private static final List<Line> LINES = new ArrayList<>();
    private static final List<Line> STATE = new ArrayList<>();
    private static final List<Section> SECTIONS = new ArrayList<>();

    static {
        file(20, "state.txt", mc -> render(STATE));
        file(40, "hud.txt", mc -> hud());
        file(50, "automation.txt", mc -> render(LINES));
        state(10, "Build variant", () -> BuildVariant.CHEAT_FEATURES_ENABLED ? "cheat" : "legit");
        state(10, "Language", () -> Minecraft.getInstance().getLanguageManager().getSelected());
        state(10, "GUI scale setting", () -> {
            Minecraft mc = Minecraft.getInstance();
            return mc.options.guiScale().get() + ", in use: " + mc.getWindow().getGuiScale() + ", window "
                    + mc.getWindow().getWidth() + 'x' + mc.getWindow().getHeight();
        });
        state(10, "Resource packs", () -> new TreeSet<>(Minecraft.getInstance().getResourcePackRepository().getSelectedIds()));
        state(30, "Skyblock Only gate", () -> "on Skyblock=" + SkyblockGate.isOnSkyblock() + ", allows=" + SkyblockGate.allows());
        state(40, "Boss bars", () -> bossBars(Minecraft.getInstance()));
        state(40, "Open screen", () -> {
            Minecraft mc = Minecraft.getInstance();
            Screen screen = McCompat.screen(mc);
            return screen == null ? "none" : screen.getClass().getSimpleName() + " '" + screen.getTitle().getString() + "'";
        });
        state(40, "Held item Skyblock id", () -> {
            Minecraft mc = Minecraft.getInstance();
            ItemStack held = mc.player == null ? ItemStack.EMPTY : mc.player.getMainHandItem();
            return com.killer560.hub.util.ItemNbt.skyblockId(held);
        });
        state(40, "Features disabled by their guard", () -> new TreeSet<>(FeatureGuard.disabled()));
        line(15, "Server address type", () -> {
            var server = Minecraft.getInstance().getCurrentServer();
            return com.killer560.hub.util.HypixelServer.addressType(server == null ? null : server.ip);
        });
        line(15, "Server brand", () -> com.killer560.hub.util.HypixelServer.brand(Minecraft.getInstance()));
        line(15, "Hypixel check", () -> {
            Minecraft mc = Minecraft.getInstance();
            return com.killer560.hub.util.HypixelServer.byAddress(mc.getCurrentServer()) ? "passed (address)"
                    : com.killer560.hub.util.HypixelServer.byBrand(mc) ? "passed (brand)" : "failed";
        });
        line(20, "Ping measured (ms)", () -> com.killer560.hub.util.PingTracker.hasMeasurement()
                ? com.killer560.hub.util.PingTracker.measuredMs() + ", best " + com.killer560.hub.util.PingTracker.bestMs()
                + ", automation " + com.killer560.hub.util.PingTracker.automationMs() : "no measurement yet");
        line(40, "Server corrections this session", com.killer560.hub.util.ServerCorrections::reports);
        line(40, "Last server correction", com.killer560.hub.util.ServerCorrections::lastReport);
        line(40, "Last server move (blocks)", com.killer560.hub.util.ServerCorrections::lastMoveDistance);
    }

    private ReportSnapshot() {
    }

    /** A feature's line in automation.txt, read once per report. Lines print by {@code order}, then as added. */
    public static synchronized void line(int order, String label, Supplier<?> value) {
        LINES.add(new Line(order, label, value));
    }

    /** A line of state.txt, read once per report; lines print by {@code order}, then as added. */
    public static synchronized void state(int order, String label, Supplier<?> value) {
        STATE.add(new Line(order, label, value));
    }

    /** A text file of the report (zip order by {@code order}, after note.txt); {@code body} runs once on the client thread. */
    public static synchronized void file(int order, String name, Function<Minecraft, String> body) {
        SECTIONS.add(new Section(order, name, body));
    }

    /** File name to content, in zip order. {@code title} and {@code description} may be empty. */
    static Map<String, String> take(String title, String description) {
        Minecraft mc = Minecraft.getInstance();
        Map<String, String> out = new LinkedHashMap<>();
        out.put("note.txt", "Title: " + (title == null ? "" : title.strip()) + "\n\nDescription:\n"
                + (description == null || description.isBlank() ? "(none)" : description.strip()) + "\n");
        List<Section> sections;
        synchronized (ReportSnapshot.class) {
            sections = new ArrayList<>(SECTIONS);
        }
        sections.sort(java.util.Comparator.comparingInt(Section::order));
        for (Section sec : sections) {
            out.put(sec.name(), guard(() -> sec.body().apply(mc)));
        }
        return out;
    }

    /** One line each, read once (nothing per tick). */
    private static String render(List<Line> all) {
        List<Line> lines;
        synchronized (ReportSnapshot.class) {
            lines = new ArrayList<>(all);
        }
        lines.sort(java.util.Comparator.comparingInt(Line::order));
        StringBuilder sb = new StringBuilder();
        for (Line l : lines) {
            line(sb, l.label(), l.value());
        }
        return sb.toString();
    }

    private static void line(StringBuilder sb, String label, Supplier<?> value) {
        sb.append(label).append(": ");
        try {
            sb.append(value.get());
        } catch (RuntimeException | LinkageError e) {
            sb.append("error reading it: ").append(e);
        }
        sb.append('\n');
    }

    private static String guard(Supplier<String> s) {
        try {
            return s.get();
        } catch (RuntimeException | LinkageError e) {
            return "error reading this section: " + e + "\n";
        }
    }

    /** Section codes shown as {@code §} text, so a report shows the exact line shape. */
    public static String esc(String s) {
        return s == null ? "" : s.replace("§", "\\u00a7");
    }

    private static String bossBars(Minecraft mc) {
        var overlay = McCompat.bossOverlay(mc);
        if (overlay == null) return "none";
        StringBuilder sb = new StringBuilder();
        for (LerpingBossEvent e : ((BossHealthOverlayAccessor) overlay).killer560smod$getEvents().values()) {
            sb.append('[').append(ChatObserver.stripCodes(e.getName().getString())).append("] ");
        }
        return sb.length() == 0 ? "none" : sb.toString();
    }

    private static String hud() {
        StringBuilder sb = new StringBuilder("id | enabled in settings | drawn in the last 10 s | position | why hidden\n");
        for (HudElement e : HudElementRegistry.all()) {
            boolean enabled;
            try {
                enabled = e.isEnabledInSettings();
            } catch (RuntimeException ex) {
                enabled = true;
            }
            boolean drawn = HudSeen.drawnRecently(e.id());
            int[] p = HudElementRegistry.resolvePosition(e);
            sb.append(e.id()).append(" | ").append(enabled).append(" | ").append(drawn).append(" | ")
                    .append(p == null ? "?" : p[0] + "," + p[1]).append(" | ")
                    .append(!enabled ? "its setting is off" : drawn ? "-" : "on, but it has not drawn (not in its area or state)").append('\n');
        }
        return sb.toString();
    }
}
