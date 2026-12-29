package com.killer560.hub.partyfinder;

import net.minecraft.network.chat.MutableComponent;
import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import com.killer560.hub.util.FeatureGuard;
import com.google.gson.JsonObject;
import com.killer560.hub.interop.DetectedMods;
import com.killer560.hub.partyfinder.PartyFinderOverlayConfig.CompactMode;
import com.killer560.hub.blacklist.PlayerBlacklist;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.partyfinder.PartyFinderParser.Party;
import com.killer560.hub.partyfinder.PartyFinderParser.Status;
import com.killer560.hub.partyfinder.PartyFinderStatsApi.PlayerStats;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ChatColors;

/**
 * Party Finder Overlay:
 * <ul>
 * <li><b>Highlight</b>: fills each party head green when you can join it and red when you can't (low Catacombs or
 * class level, previous floor not completed, or your selected class already in the party).
 * <li><b>Member Count</b>: the party's member count drawn on its head.
 * <li><b>Tooltip Stats</b>: each member line gains Catacombs level, secrets, average secrets and S/S+ personal best
 * for the floor (from {@link PartyFinderStatsApi}), optionally compact or custom, plus a "Missing:" line.
 * </ul>
 * Your selected class comes from the Catacombs Gate menu or the "You have selected the X Dungeon Class!" chat line.
 * <p>
 * Custom style placeholders: {@code $RoleColor $RoleSingle $RoleShort $Role
 * $RoleName $NameColor $Name $RoleLevel $Cata $Secrets $SecretsShort $SecretAvg $SecretShortAvg $PB}; '&amp;' is a
 * color code prefix. Style 1 as a custom string:
 * {@code &8[$RoleColor$RoleSingle&8] $NameColor$Name &8[&e$RoleLevel &7| &6$Cata&8] &8[&3$SecretsShort &7| &b$SecretShortAvg&8] &8[$PB&8]}
 */
public final class PartyFinderOverlay {

    private static final int SCAN_SLOTS = 46; // container indices 0..45
    private static final int REQUEST_INTERVAL_TICKS = 20;
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$(\\w+)");

    private static DungeonClass currentRole;

    private static AbstractContainerScreen<?> scannedScreen;
    private static final ItemStack[] scannedStacks = new ItemStack[SCAN_SLOTS];
    private static final Party[] parties = new Party[SCAN_SLOTS];
    /** Parties with a player from Player Blacklist in them. */
    private static final boolean[] listed = new boolean[SCAN_SLOTS];
    private static DungeonClass scannedRole;
    private static int ticksUntilRequest = 0;
    /** The world the last tick saw; a different one drops every unanswered stats lookup. */
    private static Object lastLevel;
    /** Set once per screen-open, not read every tick (it means a file read). See {@link #rewriteTooltip} and {@link com.killer560.hub.interop.DetectedMods#isDevonianPartyFinderOverviewOn}. */
    private static boolean devonianConflict = false;

    private PartyFinderOverlay() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PartyFinderOverlay.tick", PartyFinderOverlay::tick));
        ChatObserver.subscribe(message -> {
            Matcher m = PartyFinderParser.CHAT_CLASS_SELECTED.matcher(ChatObserver.strip(message).trim());
            if (m.matches()) {
                currentRole = DungeonClass.from(m.group(1));
            }
        });
    }


    private static void tick(Minecraft client) {
        // Background lookups outlive the menu, but not the world it was opened in (dungeon start, lobby swap).
        if (client.level != lastLevel) {
            if (lastLevel != null) {
                PartyFinderStatsApi.onWorldChange();
            }
            lastLevel = client.level;
        }
        if (client.player == null) {
            currentRole = null;
            clearScan();
            return;
        }
        PartyFinderOverlayConfig cfg = PartyFinderOverlayConfig.getInstance();
        if (!cfg.isEnabled() && !marksListed() || !(McCompat.screen(client) instanceof AbstractContainerScreen<?> screen)) {
            clearScan();
            return;
        }
        String title = com.killer560.hub.util.ScreenTitles.text(screen);
        if (title.equals(PartyFinderParser.CATACOMBS_GATE_TITLE)) {
            if (screen.getMenu().slots.size() > PartyFinderParser.GATE_CLASS_SLOT) {
                DungeonClass selected = PartyFinderParser.selectedClass(
                        screen.getMenu().getSlot(PartyFinderParser.GATE_CLASS_SLOT).getItem());
                if (selected != null) {
                    currentRole = selected;
                }
            }
            clearScan();
            return;
        }
        if (!title.equals(PartyFinderParser.PARTY_FINDER_TITLE)) {
            clearScan();
            return;
        }
        if (screen != scannedScreen || scannedRole != currentRole) {
            clearScan();
            scannedScreen = screen;
            scannedRole = currentRole;
            devonianConflict = DetectedMods.isDevonianPartyFinderOverviewOn();
        }

        boolean changed = false;
        for (Slot slot : screen.getMenu().slots) {
            if (slot.container == client.player.getInventory() || slot.index < 0 || slot.index >= SCAN_SLOTS) continue;
            ItemStack stack = slot.getItem();
            if (stack == scannedStacks[slot.index]) continue;
            scannedStacks[slot.index] = stack;
            Party party = PartyFinderParser.parse(slot.index, stack, currentRole);
            parties[slot.index] = party;
            listed[slot.index] = Modules.installed("blacklist") && party != null
                    && party.members().stream().anyMatch(m -> PlayerBlacklist.find(m.name()) != null);
            changed = true;
        }

        // Skip when devonianConflict: the other mod has overwritten every member line, so no name can be parsed and lookups would be wasted.
        if (cfg.isEnabled() && cfg.isTooltip() && !devonianConflict && (changed || --ticksUntilRequest <= 0)) {
            ticksUntilRequest = REQUEST_INTERVAL_TICKS;
            Set<String> names = new LinkedHashSet<>();
            for (Party party : parties) {
                if (party != null) {
                    party.members().forEach(m -> names.add(m.name()));
                }
            }
            if (!names.isEmpty()) {
                PartyFinderStatsApi.request(names);
            }
        }
    }

    private static void clearScan() {
        if (scannedScreen == null) return;
        scannedScreen = null;
        scannedRole = null;
        devonianConflict = false;
        Arrays.fill(scannedStacks, null);
        Arrays.fill(parties, null);
        Arrays.fill(listed, false);
        ticksUntilRequest = 0;
    }

    /** Player Blacklist marks its players in this menu whether the overlay is on or not. */
    private static boolean marksListed() {
        return Modules.installed("blacklist") && PlayerBlacklist.CFG.isEnabled();
    }

    private static Party partyAt(AbstractContainerScreen<?> screen, Slot slot) {
        if (screen != scannedScreen || slot.index < 0 || slot.index >= SCAN_SLOTS) return null;
        Minecraft client = Minecraft.getInstance();
        if (client.player != null && slot.container == client.player.getInventory()) return null;
        return parties[slot.index];
    }


    /** Highlight: called right before the slot's item is drawn. */
    public static void drawSlotBackground(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics, Slot slot) {
        Party party = partyAt(screen, slot);
        if (party == null) return;
        PartyFinderOverlayConfig cfg = PartyFinderOverlayConfig.getInstance();
        if (!listed[slot.index] && !(cfg.isEnabled() && cfg.isHighlight())
                || !SlotHighlights.claim(SlotHighlights.Layer.PARTY_FINDER, slot)) return;
        EnumSet<Status> blockers = EnumSet.noneOf(Status.class);
        blockers.addAll(party.blockers());
        if (cfg.isIgnoreCataRequirement()) {
            blockers.remove(Status.LOW_CATA);
        }
        if (cfg.isIgnoreRoleLevel()) {
            blockers.remove(Status.LOW_ROLE);
        }
        if (cfg.isIgnoreOwnRole()) {
            blockers.remove(Status.DUPE_CLASS);
        }
        int color = SlotHighlights.drew(SlotHighlights.Layer.PARTY_FINDER,
                blockers.isEmpty() && !listed[slot.index] ? cfg.drawnJoinableColor() : cfg.getBlockedColor());
        if (SlotStyles.fills(SlotHighlights.Layer.PARTY_FINDER)) {
            graphics.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, color);
        }
        if (SlotStyles.outlines(SlotHighlights.Layer.PARTY_FINDER)) {
            graphics.outline(slot.x - 1, slot.y - 1, 18, 18, 0xFF000000 | color);
        }
    }

    /** Member Count: called after the slot's item is drawn. */
    public static void drawSlotForeground(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics, Slot slot) {
        PartyFinderOverlayConfig cfg = PartyFinderOverlayConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isMemberCount()) return;
        Party party = partyAt(screen, slot);
        if (party == null) return;
        graphics.centeredText(Minecraft.getInstance().font, String.valueOf(party.members().size()),
                slot.x + 14, slot.y + 8, cfg.getCountColor());
    }


    /** @return the rewritten tooltip for a Party Finder party head, or null to leave it unchanged. */
    public static List<Component> rewriteTooltip(AbstractContainerScreen<?> screen, ItemStack stack, List<Component> lines) {
        PartyFinderOverlayConfig cfg = PartyFinderOverlayConfig.getInstance();
        boolean stats = cfg.isEnabled() && cfg.isTooltip();
        if (!stats && !marksListed() || lines == null || screen != scannedScreen) return null;
        Party party = PartyFinderParser.parse(-1, stack, currentRole);
        if (party == null) return null;
        if (!stats) return listedLines(lines);

        if (!devonianConflict && !party.members().isEmpty()) {
            // The party he is looking at goes to the front of both lookup paths.
            List<String> hot = new ArrayList<>(party.members().size());
            party.members().forEach(m -> hot.add(m.name()));
            PartyFinderStatsApi.requestHot(hot);
        }
        List<Component> out = new ArrayList<>(lines.size() + 3);
        if (devonianConflict) {
            // The join-once chat warning is easy to miss, so the conflict is shown on every head's tooltip.
            out.add(literal("&c⚠ Devonian's Party Finder Overview is on"));
            out.add(literal("&7It overwrites this menu, so our stats can't show - turn one off."));
        }
        List<String> withoutStats = new ArrayList<>();
        out.addAll(styleLines(cfg, party, lines, PartyFinderStatsApi::get, currentRole, withoutStats));
        if (!withoutStats.isEmpty()) {
            out.add(literal(statsStatusLine(withoutStats)));
        }
        return out;
    }

    /**
     * The one place a Party Finder tooltip's lines are styled; the real tooltip ({@link #rewriteTooltip}) and the
     * settings preview ({@link #renderPreviewLines}) both use it. A member line is always in the chosen style, with
     * {@code ?} for stats that have not arrived.
     *
     * @param statsFor      stats for a player name, or null when there are none (yet)
     * @param withoutStats  receives every member name rendered without stats; may be null
     */
    static List<Component> styleLines(PartyFinderOverlayConfig cfg, Party party, List<Component> lines,
                                      Function<String, PlayerStats> statsFor, DungeonClass role,
                                      List<String> withoutStats) {
        List<Component> out = new ArrayList<>(lines.size() + 1);
        boolean missingAdded = false;
        for (Component line : lines) {
            String text = line.getString();
            if (text.contains("Click to join!") || text.contains("Requires ")) {
                // A full party has nothing to list - an empty "Missing:" line was all it got.
                if (cfg.isShowMissing() && !missingAdded && !party.missing().isEmpty()) {
                    out.add(literal(missingLine(party, role)));
                    missingAdded = true;
                }
                out.add(line);
                continue;
            }
            if (text.contains("Missing: ")) continue;
            Matcher m = PartyFinderParser.USER_ROLE.matcher(text);
            if (!m.find()) {
                out.add(line);
                continue;
            }
            PlayerStats stats = statsFor.apply(m.group(1));
            if (stats == null && withoutStats != null) {
                withoutStats.add(m.group(1));
            }
            out.add(memberLine(cfg, party, line, m.group(1), DungeonClass.from(m.group(2)), m.group(3), stats));
            addListed(out, m.group(1));
        }
        return out;
    }

    /** Hypixel's own lines, with a line under each member who is on Player Blacklist. */
    private static List<Component> listedLines(List<Component> lines) {
        List<Component> out = new ArrayList<>(lines.size() + 1);
        for (Component line : lines) {
            out.add(line);
            Matcher m = PartyFinderParser.USER_ROLE.matcher(line.getString());
            if (m.find()) addListed(out, m.group(1));
        }
        return out;
    }

    private static void addListed(List<Component> out, String name) {
        if (!Modules.installed("blacklist")) return;
        PlayerBlacklist.Entry e = PlayerBlacklist.find(name);
        if (e != null) out.add(ModChat.bad("   On your blacklist" + (e.reason().isEmpty() ? "" : ": " + e.reason())));
    }

    /** Why some member lines show {@code ?}: still loading, or the lookup failed (the reason goes only to the log). */
    private static String statsStatusLine(List<String> withoutStats) {
        for (String name : withoutStats) {
            if (PartyFinderStatsApi.hasFailed(name)) {
                return "&8? = no stats for " + name;
            }
        }
        return "&8? = loading stats...";
    }

    private static String missingLine(Party party, DungeonClass currentRole) {
        StringBuilder sb = new StringBuilder("&eMissing: ");
        for (int i = 0; i < party.missing().size(); i++) {
            DungeonClass c = party.missing().get(i);
            if (i > 0) {
                sb.append("&7, ");
            }
            sb.append(c == currentRole ? "&a" : "&7").append(c.displayName);
        }
        return sb.toString();
    }

    /** One member line in the chosen style. {@code stats} may be null: every stat then reads {@code ?} (never "NO PB", which would claim something unknown). */
    private static Component memberLine(PartyFinderOverlayConfig cfg, Party party, Component original, String name,
                                        DungeonClass role, String roleLevel, PlayerStats stats) {
        boolean known = stats != null;
        String[] pb = known ? personalBest(cfg, party, stats) : new String[]{null, null};
        String pbTime = pb[0];
        String pbType = pb[1];
        // The PB as each style shows it: "&a4:12" (S+ or S), "&74:12" (Both, a clear below S), "&cNO PB" (never cleared), "&7?" while unknown.
        String pbCell = !known ? "&7?" : pbTime == null ? "&cNO PB" : (PartyFinderStatsApi.ANY.equals(pbType) ? "&7" : "&a") + pbTime;
        String nameColor = role.colorCode;
        if (cfg.isRankNameColors()) {
            String rank = rankColorCode(original, name);
            if (rank != null) {
                nameColor = rank;
            }
        }
        String cata = known ? String.valueOf((int) stats.level()) : "?";
        String secrets = known ? String.valueOf(stats.secrets()) : "?";
        String avg1 = known ? String.format(Locale.US, "%.1f", stats.averageSecrets()) : "?";
        String avg2 = known ? String.format(Locale.US, "%.2f", stats.averageSecrets()) : "?";
        String secretsShort = known ? shortenNumber(stats.secrets()) : "?";

        CompactMode mode = cfg.getCompactMode();
        // Every style but None is a template in the placeholder language, so "Load Built-in" can copy it into the Custom editor.
        if (mode != CompactMode.NONE) {
            Map<String, String> keys = new HashMap<>();
            keys.put("RoleColor", role.colorCode);
            keys.put("RoleSingle", String.valueOf(role.letter));
            keys.put("RoleShort", role.shortName);
            keys.put("Role", role.displayName);
            keys.put("RoleName", role.displayName);
            keys.put("NameColor", nameColor);
            keys.put("Name", name);
            keys.put("RoleLevel", PartyFinderStatsApi.classLevel(roleLevel, role, stats));
            keys.put("Cata", cata);
            keys.put("Secrets", secrets);
            keys.put("SecretsShort", secretsShort);
            keys.put("SecretAvg", avg2);
            keys.put("SecretShortAvg", avg1);
            keys.put("PB", pbCell);
            return literal(applyTemplate(mode == CompactMode.CUSTOM ? cfg.getCustomStyle() : mode.template, keys));
        }
        return switch (mode) {
            case NONE -> {
                // NONE prints the whole-number Cata level, as Style 1/2 and CUSTOM's $Cata do.
                String suffix = " &8(&6" + cata + "&8) &8[&3"
                        + (known ? NumberFormat.getNumberInstance(Locale.US).format(stats.secrets()) : "?")
                        + " &7| &b" + avg2 + "&8]";
                if (known && pbTime != null && cfg.getPbMode() == PartyFinderOverlayConfig.PbMode.BOTH) {
                    suffix += " &8[" + (PartyFinderStatsApi.ANY.equals(pbType) ? "&7" : "&a") + pbType + " " + pbTime + "&8]";
                } else {
                    suffix += " &8[" + pbCell + "&8]";
                }
                yield withLevel(original, roleLevel, PartyFinderStatsApi.classLevel(roleLevel, role, stats)).append(literal(suffix));
            }
            default -> throw new IllegalStateException("templated style handled above");
        };
    }

    /** A copy of the line with the last {@code from} in it (the class level) written as {@code to}, each piece keeping its style. */
    private static MutableComponent withLevel(Component line, String from, String to) {
        if (from.equals(to)) return line.copy();
        List<String> texts = new ArrayList<>();
        List<Style> styles = new ArrayList<>();
        line.visit((style, text) -> {
            styles.add(style);
            texts.add(text);
            return Optional.empty();
        }, Style.EMPTY);
        for (int i = texts.size() - 1; i >= 0; i--) {
            int at = texts.get(i).lastIndexOf(from);
            if (at < 0) continue;
            texts.set(i, texts.get(i).substring(0, at) + to + texts.get(i).substring(at + from.length()));
            break;
        }
        MutableComponent out = Component.empty();
        for (int i = 0; i < texts.size(); i++) {
            out.append(Component.literal(texts.get(i)).withStyle(styles.get(i)));
        }
        return out;
    }

    /** The placeholders a style template may use, in the order the Custom editor offers them. */
    public static final List<String> PLACEHOLDERS = List.of("Name", "NameColor", "Role", "RoleShort", "RoleSingle",
            "RoleColor", "RoleLevel", "Cata", "Secrets", "SecretsShort", "SecretAvg", "SecretShortAvg", "PB");

    /** {@code template} with every known {@code $Placeholder} replaced; an unknown one is left as typed. */
    static String applyTemplate(String template, Map<String, String> keys) {
        Matcher pm = PLACEHOLDER.matcher(template == null ? "" : template);
        StringBuilder sb = new StringBuilder();
        while (pm.find()) {
            String value = keys.get(pm.group(1));
            pm.appendReplacement(sb, Matcher.quoteReplacement(value != null ? value : pm.group()));
        }
        pm.appendTail(sb);
        return sb.toString();
    }

    /** The {@code $Words} in a template that are not placeholders (a typo prints as typed, so the editor flags it). */
    public static List<String> unknownPlaceholders(String template) {
        List<String> out = new ArrayList<>();
        Matcher pm = PLACEHOLDER.matcher(template == null ? "" : template);
        while (pm.find()) {
            if (!PLACEHOLDERS.contains(pm.group(1)) && !pm.group(1).equals("RoleName") && !out.contains(pm.group())) {
                out.add(pm.group());
            }
        }
        return out;
    }

    /** @return {time or null, "S"/"S+"/"Any"} for the party's floor, per the PB mode; only Both shows a clear below S ("Any"). */
    private static String[] personalBest(PartyFinderOverlayConfig cfg, Party party, PlayerStats stats) {
        JsonObject map = party.masterMode() ? stats.pbMaster() : stats.pbNormal();
        return switch (cfg.getPbMode()) {
            case S -> new String[]{PartyFinderStatsApi.best(map, "s", party.floor()), "S"};
            case S_PLUS -> new String[]{PartyFinderStatsApi.best(map, "s_plus", party.floor()), "S+"};
            case BOTH -> PartyFinderStatsApi.bestClear(stats, party.masterMode(), party.floor());
        };
    }

    /** The legacy color code ("&b") of the styled segment holding {@code name} (the player's rank color). */
    private static String rankColorCode(Component line, String name) {
        Optional<String> code = line.visit((style, text) -> {
            if (!text.contains(name)) return Optional.empty();
            TextColor color = style.getColor();
            if (color == null) return Optional.empty();
            for (ChatFormatting f : ChatFormatting.values()) {
                if (ChatColors.isColor(f) && ChatColors.RGB[f.ordinal()] == color.getValue()) {
                    return Optional.of("&" + ChatColors.code(f));
                }
            }
            return Optional.empty();
        }, Style.EMPTY);
        return code.orElse(null);
    }

    /** The reference {@code StringUtils.shortenNumber}. */
    static String shortenNumber(int num) {
        if (num < 0) return "-" + shortenNumber(-num);
        if (num < 1000) return Integer.toString(num);
        double n = num / 1000.0;
        if (n < 10.0) return String.format(Locale.US, "%.2fK", n);
        if (n < 100.0) return String.format(Locale.US, "%.1fK", n);
        if (n < 1000.0) return String.format(Locale.US, "%.0fK", n);
        n /= 1000.0;
        if (n < 10.0) return String.format(Locale.US, "%.2fM", n);
        if (n < 100.0) return String.format(Locale.US, "%.1fM", n);
        return n < 1000.0 ? String.format(Locale.US, "%.0fM", n) : String.format(Locale.US, "%.2fB", n / 1000.0);
    }

    private static Component literal(String text) { return Component.literal(text.replace('&', '§')); }

    /** Selected dungeon class as last seen, or null. */
    public static DungeonClass getCurrentRole() { return currentRole; }


    /** Fixed sample data for the style preview: one player per dungeon class in a floor 7 Master Mode party, with a mix of S/S+/no PB so every PB branch shows.
     *  Their lore goes through the same {@link PartyFinderParser} and {@link #styleLines} as a real head's. Some PBs and averages are joke numbers. */
    private record PreviewPlayer(String name, DungeonClass role, int level, PlayerStats stats) {
    }

    private static JsonObject pbEntry(String s, String sPlus) {
        if (s == null && sPlus == null) return null;
        JsonObject root = new JsonObject();
        if (s != null) {
            JsonObject sObj = new JsonObject();
            sObj.addProperty("floor_7", s);
            root.add("s", sObj);
        }
        if (sPlus != null) {
            JsonObject spObj = new JsonObject();
            spObj.addProperty("floor_7", sPlus);
            root.add("s_plus", spObj);
        }
        return root;
    }

    private static PlayerStats previewStats(double level, int secrets, double avg, JsonObject pbMaster) {
        return new PlayerStats(level, secrets, avg, pbMaster, pbMaster, null, System.currentTimeMillis());
    }

    private static final List<PreviewPlayer> PREVIEW_PLAYERS = List.of(
            new PreviewPlayer("killer560", DungeonClass.TANK, 50,
                    previewStats(50, 210_000, 133.7, pbEntry(null, "13:37"))),
            new PreviewPlayer("aut0balls", DungeonClass.HEALER, 45,
                    previewStats(45, 150_000, 69.0, pbEntry(null, "6:09"))),
            new PreviewPlayer("agreencatgirl", DungeonClass.ARCHER, 40,
                    previewStats(40, 95_000, -42.0, pbEntry(null, "-4:20"))),
            new PreviewPlayer("femboy_recruiter", DungeonClass.BERSERK, 35,
                    previewStats(35, 52_000, 39.7, pbEntry(null, null))),
            new PreviewPlayer("latinomommy", DungeonClass.MAGE, 30,
                    previewStats(30, 21_000, 42.0, pbEntry(null, "4:20"))));

    /** Rank colors for the sample names, so Rank Name Colors visibly does something in the preview too. */
    private static final ChatFormatting[] PREVIEW_RANKS = {
            ChatFormatting.GOLD, ChatFormatting.AQUA, ChatFormatting.GREEN, ChatFormatting.GRAY, ChatFormatting.AQUA};

    /** Number of sample rows {@link #renderPreviewLines} returns, so the settings tab can size its preview box. */
    public static final int PREVIEW_LINE_COUNT = PREVIEW_PLAYERS.size();

    /** The sample party's member lines as Hypixel sends them on a head: " Name: Class (level)", the name in its rank color. */
    public static List<Component> previewMemberLore() {
        List<Component> out = new ArrayList<>(PREVIEW_PLAYERS.size());
        for (int i = 0; i < PREVIEW_PLAYERS.size(); i++) {
            PreviewPlayer p = PREVIEW_PLAYERS.get(i);
            out.add(Component.literal(" ")
                    .append(Component.literal(p.name()).withStyle(PREVIEW_RANKS[i % PREVIEW_RANKS.length]))
                    .append(Component.literal(": ").withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(p.role().displayName + " ").withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal("(").withStyle(ChatFormatting.AQUA))
                    .append(Component.literal(String.valueOf(p.level())).withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal(")").withStyle(ChatFormatting.AQUA)));
        }
        return out;
    }

    /** Stats for a sample name, or null. */
    private static PlayerStats previewStatsFor(String name) {
        for (PreviewPlayer p : PREVIEW_PLAYERS) {
            if (p.name().equalsIgnoreCase(name)) return p.stats();
        }
        return null;
    }

    /** @return the fixed sample roster rendered with {@code cfg}'s current style, PB mode, rank colors and custom style; cheap, so call it every frame. It goes through the same parser and {@link #styleLines} as a real head. */
    public static List<Component> renderPreviewLines(PartyFinderOverlayConfig cfg) {
        List<Component> members = previewMemberLore();
        List<String> lore = new ArrayList<>(members.size() + 2);
        lore.add("Dungeon: Master Mode The Catacombs");
        lore.add("Floor: Floor VII");
        members.forEach(c -> lore.add(c.getString()));
        Party party = PartyFinderParser.parse(-1, lore, null);
        return styleLines(cfg, party, members, PartyFinderOverlay::previewStatsFor, null, null);
    }
}
