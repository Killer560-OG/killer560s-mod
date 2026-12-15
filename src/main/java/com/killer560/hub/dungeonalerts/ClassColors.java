package com.killer560.hub.dungeonalerts;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.dungeonclass.ClassOverrides;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Class Colors: teammates colored by dungeon class ({@link DungeonClass}). The class comes from a tab-list regex on each
 * entry's display name ("DEAD" keeps the known class); nametags show a class-colored name see-through for every teammate
 * but you (the vanilla one is hidden, {@link #replacesVanillaNametag}); tab names are recolored ({@link #recolorTabName}).
 */
public final class ClassColors {

    private static final Pattern TAB_REGEX = Pattern.compile("^\\[\\d+] (?:\\[[^]]+] )*([A-Za-z0-9_]{1,16}) .*\\((\\w+)(?: (\\w+))?\\)$");

    private static final Map<String, DungeonClass> CLASSES = new HashMap<>();
    private static int tickCounter = 0;

    /** One player's cached nametag {@link Component}, plus the class it was built for. */
    private record NametagEntry(DungeonClass clazz, Component text) {
    }

    // The nametag Component only depends on the player's name and resolved class, so it is cached per name and rebuilt
    // only when that player's class changes, not every frame.
    private static final Map<String, NametagEntry> NAMETAG_CACHE = new HashMap<>();

    private ClassColors() {
    }

    static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ClassColors", client -> {
            if (++tickCounter < 10) {
                return;
            }
            tickCounter = 0;
            DungeonAlertsConfig cfg = DungeonAlertsConfig.getInstance();
            if (!cfg.classColorsEnabled || client.getConnection() == null || !DungeonState.isInDungeon() || !com.killer560.hub.util.SkyblockGate.allows()) {
                return;
            }
            for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
                String plain = com.killer560.hub.util.TabText.plain(info);
                if (plain != null) {
                    parse(plain);
                }
            }
        }));
    }

    /** @return [name, class] if the line is a dungeon teammate tab entry. */
    private static String[] parse(String plain) {
        if (plain == null) {
            return null;
        }
        Matcher m = TAB_REGEX.matcher(plain.trim());
        if (!m.matches()) {
            return null;
        }
        String name = m.group(1);
        String clazz = m.group(2);
        if (!"DEAD".equalsIgnoreCase(clazz)) {
            DungeonClass parsed = "Berserk".equalsIgnoreCase(clazz) ? DungeonClass.BERSERKER : DungeonClass.byName(clazz);
            if (parsed != null) {
                CLASSES.put(name, parsed);
            } else {
                CLASSES.remove(name);
            }
        }
        return new String[]{name, clazz};
    }

    static void onWorldChange() {
        CLASSES.clear();
        TAB_NAMES.clear();
        NAMETAG_CACHE.clear();
    }

    static DungeonClass selfClass() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return null;
        }
        String name = client.player.getGameProfile().name();
        // Your own class: the tab list first, a pick on your own name only while it does not know.
        DungeonClass shown = CLASSES.get(name);
        return shown != null ? shown : ClassOverrides.classOf(name, null);
    }

    /** "Not a teammate row" in {@link #TAB_NAMES}. */
    private static final String NO_NAME = new String("");
    /** Tab display name object -> the teammate name its text matches {@link #TAB_REGEX} with, or {@link #NO_NAME}. */
    private static final Map<Component, String> TAB_NAMES = new java.util.IdentityHashMap<>();

    /**
     * The teammate name in a tab row's display name, or null. Asked for every row every frame, so the strip and regex run
     * once per display name object (Hypixel sends a new one when a row changes). Render thread only.
     */
    private static String teammateName(Component displayName) {
        String known = TAB_NAMES.get(displayName);
        if (known == null) {
            Matcher m = TAB_REGEX.matcher(com.killer560.hub.util.ChatObserver.strip(displayName).trim());
            known = m.matches() ? m.group(1) : NO_NAME;
            if (TAB_NAMES.size() >= 512) {
                TAB_NAMES.clear();
            }
            TAB_NAMES.put(displayName, known);
        }
        return known == NO_NAME ? null : known;
    }

    /** Called from the PlayerTabOverlay#getNameForDisplay mixin. Returns {@code original} untouched unless this
     *  entry is a known teammate - then the name text is re-colored with the class color. */
    public static Component recolorTabName(PlayerInfo info, Component original) {
        DungeonAlertsConfig cfg = DungeonAlertsConfig.getInstance();
        // The two switches before SkyblockGate.allows(), which looks at the open screen's class name per tab row per frame.
        if (original == null || info == null || !cfg.classColorsEnabled || !cfg.classColorsTab || !com.killer560.hub.util.SkyblockGate.allows() || !DungeonState.isInDungeon()
                || info.getTabListDisplayName() == null) {
            return original;
        }
        String name = teammateName(info.getTabListDisplayName());
        if (name == null) {
            return original;
        }
        DungeonClass clazz = ClassOverrides.classOf(name, CLASSES.get(name));
        if (clazz == null) {
            return original;
        }
        TextColor color = TextColor.fromRgb(clazz.color() & 0xFFFFFF);
        MutableComponent rebuilt = Component.empty();
        boolean[] done = {false};
        original.visit((style, text) -> {
            int idx = done[0] ? -1 : indexOfName(text, name);
            if (idx < 0) {
                rebuilt.append(Component.literal(text).withStyle(style));
            } else {
                done[0] = true;
                if (idx > 0) {
                    rebuilt.append(Component.literal(text.substring(0, idx)).withStyle(style));
                }
                rebuilt.append(Component.literal(name).withStyle(style.withColor(color)));
                String rest = text.substring(idx + name.length());
                if (!rest.isEmpty()) {
                    rebuilt.append(Component.literal(rest).withStyle(style));
                }
            }
            return Optional.empty();
        }, Style.EMPTY);
        return done[0] ? rebuilt : original;
    }

    /** Whole-word match so "Bob" doesn't match inside "Bobby". */
    private static int indexOfName(String text, String name) {
        int from = 0;
        while (true) {
            int idx = text.indexOf(name, from);
            if (idx < 0) {
                return -1;
            }
            int end = idx + name.length();
            // A color code before the name ("§aName") ends in a letter but is still a word start.
            boolean startOk = idx == 0 || !isNameChar(text.charAt(idx - 1)) || idx >= 2 && text.charAt(idx - 2) == '§';
            boolean endOk = end >= text.length() || !isNameChar(text.charAt(end));
            if (startOk && endOk) {
                return idx;
            }
            from = idx + 1;
        }
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /**
     * True when this mod draws the class-color nametag for {@code player}, so the vanilla one must not be drawn too. Same
     * conditions as {@link #onWorldRender}'s per-player skip. Called from AvatarRenderer.shouldShowName, render thread.
     */
    public static boolean replacesVanillaNametag(Player player) {
        DungeonAlertsConfig cfg = DungeonAlertsConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (player == null || !cfg.classColorsEnabled || !cfg.classColorsNametags || CLASSES.isEmpty()
                || client.level == null || client.player == null || !DungeonState.isInDungeon()) {
            return false;
        }
        String name = player.getGameProfile().name();
        return name != null && !name.equals(client.player.getGameProfile().name())
                && com.killer560.hub.util.PlayerKind.isPersonId(player.getUUID())
                && ClassOverrides.classOf(name, CLASSES.get(name)) != null
                && com.killer560.hub.util.SkyblockGate.allows();
    }

    static void onWorldRender(LevelRenderContext context) {
        DungeonAlertsConfig cfg = DungeonAlertsConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (!cfg.classColorsEnabled || !cfg.classColorsNametags || CLASSES.isEmpty() || client.level == null
                || client.player == null || !DungeonState.isInDungeon()) {
            return;
        }
        float partial = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Vec3 self = client.player.getPosition(partial);
        String selfName = client.player.getGameProfile().name();
        for (Player player : client.level.players()) {
            String name = player.getGameProfile().name();
            // The two cheap tests first: the class lookup goes through the leap-menu picks and the name cache, and the
            // local player and every NPC were paying it each frame only to be skipped.
            if (name == null || name.equals(selfName) || !com.killer560.hub.util.PlayerKind.isPersonId(player.getUUID())) {
                continue;
            }
            DungeonClass clazz = ClassOverrides.classOf(name, CLASSES.get(name));
            if (clazz == null) {
                continue;
            }
            Vec3 pos = player.getPosition(partial);
            double distance = pos.distanceTo(self);
            float scale = (float) Math.max(distance * 0.12, 1.0);
            NametagEntry cachedTag = NAMETAG_CACHE.get(name);
            Component text;
            if (cachedTag != null && cachedTag.clazz() == clazz) {
                text = cachedTag.text();
            } else {
                text = Component.literal("[" + clazz.displayName().charAt(0) + "] ").withStyle(ChatFormatting.YELLOW)
                        .append(Component.literal(name).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(clazz.color() & 0xFFFFFF))));
                NAMETAG_CACHE.put(name, new NametagEntry(clazz, text));
            }
            DungeonAlertsFeature.renderWorldText(context, text, pos.x,
                    pos.y + player.getBbHeight() + 0.7 + distance * 0.015, pos.z, scale);
        }
    }

}
