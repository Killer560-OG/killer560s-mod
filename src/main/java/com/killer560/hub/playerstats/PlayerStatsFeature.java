package com.killer560.hub.playerstats;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.network.chat.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hypixel Skyblock action-bar stat reader. Health, mana and defense are matched by icon-anchored patterns (explicit
 * unicode escapes; the icons tell health from mana). {@link #onActionBar} reads each line and, once it matches a
 * stat pattern, "Hypixel Stat Text" under Hide can strip the stat segments ({@link #actionBarReplacement}). Other
 * action-bar text is left alone. Persistence keys keep their pre-rename names.
 */
public final class PlayerStatsFeature {

    // Icons are written as escapes and accept the resource-pack or classic glyph: health U+E010/U+2764, defense U+E008/U+2748, mana U+E003/U+270E. Section-sign color codes may sit between number and icon.
    private static final String CODES = "(?:\u00A7.)*";
    // Overflow mana is "(3)200<U+02AC>" after the mana segment and has no max. Its color code is a digit, so the match must start where a number cannot continue (same guard on OTHER_REGEX).
    private static final String NUMBER_START = "(?<![\u00A7\\d,])" + CODES;
    // Health, mana and defense use the same guard: absorption colors health (6), a digit that a bare digit pattern read as part of the number.
    private static final Pattern HEALTH_REGEX =
            Pattern.compile(NUMBER_START + "([\\d,]+)/([\\d,]+)" + CODES + "[\uE010\u2764]");
    private static final Pattern MANA_REGEX =
            Pattern.compile(NUMBER_START + "([\\d,]+)/([\\d,]+)" + CODES + "[\uE003\u270E]");
    private static final Pattern DEFENSE_REGEX = Pattern.compile(NUMBER_START + "([\\d,]+)" + CODES + "[\uE008\u2748]");
    private static final Pattern OVERFLOW_REGEX = Pattern.compile(NUMBER_START + "([\\d,]+)" + CODES + "\u02AC");
    // Vitality: a combat resource shown as "current/max" plus the Vitality symbol U+E028; read from the confirmed stat line and never counted as Other.
    static final String VITALITY_ICONS = "\uE028";
    private static final Pattern VITALITY_REGEX =
            Pattern.compile(NUMBER_START + "([\\d,]+)/([\\d,]+)" + CODES + "[" + VITALITY_ICONS + "]");
    // What "Hide Hypixel Stat Text" removes; each takes its leading color codes and the trailing word ("Defense", "Mana").
    private static final Pattern[] STRIP = {
            Pattern.compile(CODES + "[\\d,]+/[\\d,]+" + CODES + "[\uE010\u2764]"),
            Pattern.compile(CODES + "[\\d,]+/[\\d,]+" + CODES + "[\uE003\u270E](?:" + CODES + " Mana)?"),
            Pattern.compile(CODES + "[\\d,]+" + CODES + "[\uE008\u2748](?:" + CODES + " Defense)?"),
            Pattern.compile(CODES + "[\\d,]+" + CODES + "\u02AC"),
            Pattern.compile(CODES + "[\\d,]+/[\\d,]+" + CODES + "[^\\x00-\\x7F\u00A7]"),
    };

    // Skill XP gain "+0.6 Mining (15.05%)"; nothing reads it, so only the strip exists.
    private static final Pattern SKILL_XP_STRIP = Pattern.compile(
            CODES + "\\+[\\d,.]+[kKmM]? [A-Za-z]+(?: XP)? \\((?:[\\d,.]+%|[\\d,.]+[kKmM]?/[\\d,.]+[kKmM]?)\\)");

    // Numeric copies for the custom bars and readouts (StatElements). -1 = not seen yet this session.
    static long healthCur = -1, healthMax = -1;
    static long manaCur = -1, manaMax = -1;
    static long defenceValue = -1;
    static long overflowMana = -1;
    static long vitalityCur = -1, vitalityMax = -1;
    /** Re-entry guard for the mixin, which re-sends a stripped line through setOverlayMessage. */
    private static boolean resending = false;


    /** ALLOW_GAME phase that runs before every default listener, so no other feature's drop hides a line from Stat Bars. */
    private static final net.minecraft.resources.Identifier READ_PHASE =
            net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "statbars_read");
    /** The line read last: a system-chat action bar reaches both ALLOW_GAME and setOverlayMessage as the same object and is parsed once. Client thread. */
    private static Component lastRead;

    private PlayerStatsFeature() {
    }

    public static void register() {
        // Hypixel's action bar packet calls Gui.setOverlayMessage directly (MODIFY_GAME never sees it); a system-chat one goes through ALLOW_GAME first, where Chat Hider's "Hide actionbar" can drop it. So the line is also read here, before every default listener, and always let through.
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.ALLOW_GAME
                .addPhaseOrdering(READ_PHASE, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.ALLOW_GAME.register(READ_PHASE,
                (message, overlay) -> {
                    if (overlay) {
                        onActionBar(message);
                    } else {
                        onChat(message.getString());
                    }
                    return true;
                });
        registerVanillaSuppression();
        // The mana reading belongs to the world it was read in: leaving on NOT ENOUGH MANA must not hold etherwarps in the next world.
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
                com.killer560.hub.util.FeatureGuard.end("PlayerStatsFeature", client -> {
                    if (client.level != manaLevel) {
                        manaLevel = client.level;
                        resetManaReading();
                        maniacUntil = 0;
                    }
                }));
        // Experience bar + level: INFO_BAR is the contextual bar slot (XP, locator, mount-jump), EXPERIENCE_LEVEL the number over it. Independent of the Stat Bars master toggle; Skyblock Only.
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement noOp = (graphics, deltaTracker) -> {
        };
        HudElementRegistry.replaceElement(VanillaHudElements.INFO_BAR, orig -> hidingXp() ? noOp : orig);
        HudElementRegistry.replaceElement(VanillaHudElements.EXPERIENCE_LEVEL, orig -> hidingXp() ? noOp : orig);
        // Held Item Name: the decision is made inside the HELD_ITEM_TOOLTIP wrapper every frame, so it never depends on when Fabric applies the replacement.
        HudElementRegistry.replaceElement(VanillaHudElements.HELD_ITEM_TOOLTIP,
                orig -> (graphics, deltaTracker) -> {
                    boolean hide;
                    try {
                        hide = hidesHeldItemName(graphics);
                    } catch (RuntimeException e) {
                        hide = false;
                    }
                    if (hide) {
                        heldNameHiddenFrames++;
                    } else {
                        heldNameShownFrames++;
                        orig.extractRenderState(graphics, deltaTracker);
                    }
                });
    }

    /** Frames the held-item name layer ran and was hidden / handed to vanilla - testkit evidence of which path ran. */
    public static volatile long heldNameHiddenFrames;
    public static volatile long heldNameShownFrames;
    /** The held item's name as last measured, and its width: a steady name is measured once, not every frame. Render thread. */
    private static Component heldNameSource;
    private static int heldNameWidth;

    /** Whether vanilla's held-item name is skipped this frame: always, never, or (default) only where it would land on a drawn Health and Mana Bars readout. Skyblock Only. */
    public static boolean hidesHeldItemName(net.minecraft.client.gui.GuiGraphicsExtractor graphics) {
        PlayerStatsConfig.HeldItemName mode = PlayerStatsConfig.getInstance().getHeldItemName();
        if (mode == PlayerStatsConfig.HeldItemName.SHOWN || !com.killer560.hub.util.SkyblockGate.allows()
                || !com.killer560.hub.util.SkyblockGate.isOnSkyblock()) return false;
        if (mode == PlayerStatsConfig.HeldItemName.HIDDEN) return true;
        // Auto hides the name only under a drawn readout; with the bars off skip measuring the name.
        if (!PlayerStatsConfig.getInstance().isEnabled()) return false;
        // Nothing drawn to cover: no need to look at the held item.
        if (!StatElements.anyDrawn()) return false;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return false;
        net.minecraft.network.chat.Component name = mc.player.getMainHandItem().getHoverName();
        if (name != heldNameSource) {
            heldNameSource = name;
            heldNameWidth = mc.font.width(name);
        }
        int w = heldNameWidth;
        int x = (graphics.guiWidth() - w) / 2;
        int y = graphics.guiHeight() - 59;
        if (mc.gameMode != null && !mc.gameMode.canHurtPlayer()) {
            y += 14;
        }
        return StatElements.drawnOver(x - 2, y - 2, x + w + 2, y + 9 + 2);
    }

    private static boolean hidingXp() {
        return PlayerStatsConfig.getInstance().isHideXpBar() && com.killer560.hub.util.SkyblockGate.allows()
                && com.killer560.hub.util.SkyblockGate.isOnSkyblock();
    }

    /** Hides the vanilla HUD bars our Stat Bars replace, per bar, via Fabric's {@code replaceElement} (re-run every frame, so a toggle or entering The Rift applies at once and nothing can stay hidden). */
    public static void registerVanillaSuppression() {
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement noOp = (graphics, deltaTracker) -> {
        };
        HudElementRegistry.replaceElement(VanillaHudElements.HEALTH_BAR, orig -> hidesVanillaHearts() ? noOp : orig);
        HudElementRegistry.replaceElement(VanillaHudElements.FOOD_BAR, orig -> hidesVanillaHunger() ? noOp : orig);
        HudElementRegistry.replaceElement(VanillaHudElements.ARMOR_BAR, orig -> hidesVanillaArmour() ? noOp : orig);
        HudElementRegistry.replaceElement(VanillaHudElements.AIR_BAR, orig -> hidesVanillaAir() ? noOp : orig);
    }

    // The one answer to "is this vanilla row hidden", read by the hides above and by StatLayout to keep Predefined areas clear.

    public static boolean hidesVanillaHearts() {
        return suppressing() && PlayerStatsConfig.getInstance().isHideVanillaHearts() && !heartsForcedByRift();
    }

    public static boolean hidesVanillaHunger() { return suppressing() && PlayerStatsConfig.getInstance().isHideVanillaHunger(); }

    public static boolean hidesVanillaArmour() { return suppressing() && PlayerStatsConfig.getInstance().isHideVanillaArmour(); }

    public static boolean hidesVanillaAir() { return suppressing() && PlayerStatsConfig.getInstance().isHideVanillaAir(); }

    /** Whether the vanilla XP bar and its level are hidden ({@code hideXpBar}, Skyblock Only). */
    public static boolean hidesVanillaXp() { return hidingXp(); }

    /** Vanilla rows are hidden only where the bars replacing them draw: on SkyBlock / p3sim. */
    private static boolean suppressing() {
        return PlayerStatsConfig.getInstance().isEnabled() && com.killer560.hub.util.SkyblockGate.isOnSkyblock();
    }

    /** True while the vanilla heart bar stays visible despite {@code hideVanillaHearts} (hearts mean real HP in The Rift). */
    private static boolean heartsForcedByRift() {
        return PlayerStatsConfig.getInstance().isShowHeartsInRift()
                && "THE_RIFT".equals(com.killer560.hub.pathfinding.IslandDetector.graphIsland());
    }

    /** Reads one action-bar line at {@code Gui.setOverlayMessage} HEAD (every action-bar path ends there). Read-only; see {@link #actionBarReplacement}. */
    private static final java.util.List<java.util.function.Consumer<String>> BAR_READERS = com.killer560.hub.util.ReaderHooks.ACTION_BAR;

    static {
        BAR_READERS.add(com.killer560.hub.livemap.LiveMapFeature::onActionBar);
        BAR_READERS.add(s -> com.killer560.hub.util.MiningHooks.actionBar.accept(s));
    }

    public static void onActionBar(Component message) {
        if (message == null || message == lastRead) return;
        // Marked first, so the second sighting of the same line (ALLOW_GAME, then setOverlayMessage) is skipped with the HUD off too.
        lastRead = message;
        String text = message.getString();
        // Read before the enabled gate: an etherwarp route needs to know about an empty mana bar even with the HUD off.
        noteManaShort(text);
        // The area on the action bar: the mining features' area check reads it with the HUD off too.
        com.killer560.hub.pathfinding.IslandDetector.noteActionBar(text);
        // The dungeon map's per-room secret count is the server's own "x/y Secrets" (its GAME listener never saw the packet path).
        // Same for every other feature that reads the bar (a plain GAME / MODIFY_GAME listener never sees it, or loses it to Hide actionbar).
        for (java.util.function.Consumer<String> reader : BAR_READERS) {
            try {
                reader.accept(text);
            } catch (RuntimeException e) {
                com.killer560.hub.util.FeatureGuard.caught("Action bar reader", e); // packet path: never throws
            }
        }
        try {
            com.killer560.hub.interop.SelfDerivation.onActionBar(message);
        } catch (RuntimeException e) {
            com.killer560.hub.util.FeatureGuard.caught("Action bar reader", e); // packet path: never throws
        }
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && com.killer560.hub.modules.Modules.installed("i4sensors")) {
            com.killer560.hub.i4sensors.TerrorAim.noteActionBar(text);
        }
        if (!PlayerStatsConfig.getInstance().isEnabled()) return;
        try {
            read(text);
        } catch (RuntimeException e) {
            // Packet path (ALLOW_GAME and setOverlayMessage): a throw here would disconnect him from Hypixel.
        }
    }

    /** Set while the action bar reads NOT ENOUGH MANA; cleared by the next line with a mana figure. An Aspect of the Void cast then fails on the server. */
    private static volatile boolean manaShort;
    private static volatile int manaRefusals;
    /** Mana an Aspect of the Void costs (its lore in roomsim/SimItemLore). */
    public static final long AOTV_MANA = com.killer560.hub.pathfinding.MoveHooks.AOTV_MANA;

    /** When NOT ENOUGH MANA first came: it hides the figure for about two seconds. */
    private static long shortAt;
    private static long shortLag;

    /** Mana surely back since then: the server gives 2% of the maximum every second. */
    private static long backSinceShort() {
        return !manaShort || manaSeenMax <= 0 ? 0
                : com.killer560.hub.util.ServerLag.serverMsSince(shortAt, shortLag) / 1000 * (manaSeenMax / 50);
    }

    private static void noteManaShort(String raw) {
        long now = System.currentTimeMillis();
        if (raw.contains("NOT ENOUGH MANA")) {
            if (!manaShort) {
                shortAt = now;
                shortLag = com.killer560.hub.util.ServerLag.mark();
                SPENT.clear();
            }
            manaShort = true;
            manaRefusals++;
            manaSeen = 0;
            manaOutAt = now;
            return;
        }
        Matcher m = MANA_REGEX.matcher(raw);
        if (m.find()) {
            long figure = num(m.group(1));
            long max = num(m.group(2));
            long up = (figure - manaSeen) * 1000;
            if (!manaShort && manaSeen >= 0 && up >= max * 15 && up <= max * 32) {
                pulseAt = now;
                pulse = figure - manaSeen;
            }
            manaShort = false;
            // A use the server had not heard when it sent this figure is not in it.
            long heard = now - Math.max(50, com.killer560.hub.util.PingTracker.automationMs() + 15);
            while (!SPENT.isEmpty() && SPENT.peekFirst()[0] <= heard) SPENT.pollFirst();
            manaSeen = figure;
            if (!ManaHand.idledLately()) manaSeenMax = max;
            else if (max > manaSeenMax) swordMax = max;
        }
        Matcher h = HEALTH_REGEX.matcher(raw);
        if (h.find() && com.killer560.hub.modules.Modules.installed("dungeonalerts")) {
            com.killer560.hub.dungeonalerts.LowHealthAlert.onSelfHealth(num(h.group(1)), num(h.group(2)));
        }
    }

    /** When the bar last rose by about a second's share of a maximum (2.2%): mana comes back in such pulses, 1000 ms apart. */
    private static long pulseAt;
    /** The mana that pulse gave back, 0 before one. */
    private static long pulse;
    private static final long PULSE_STALE_MS = 60_000; // one phase a run; a chain of warps hides the rises for a long while
    /** The maximum the bar printed for the sword the server alone held. */
    private static volatile long swordMax;

    /** What the sword's pulse gives over the held item's, on the figure shown now. */
    static long swordPulseExtra() {
        long max = manaSeenMax;
        long now = manaNow();
        return swordMax <= max || now < 0 ? 0 : Math.max(0, Math.min(now + swordMax * 22 / 1000, max) - Math.min(now + max * 22 / 1000, max));
    }

    /**
     * Ms until the server next reads the hand to size a pulse, -1 with none on the bar lately. It reads it about 630 ms ahead of
     * the line that shows the pulse at a 40 ms ping: a hand told 560 ms ahead of it counted once in six, 680 ms or more always.
     */
    static long msToManaPulse() {
        long now = System.currentTimeMillis();
        return now - pulseAt > PULSE_STALE_MS ? -1
                : Math.floorMod(pulseAt - 590 - com.killer560.hub.util.PingTracker.automationMs() - now, 1000L);
    }

    /** The last mana figure on the action bar, read with the HUD off too (0 while it says NOT ENOUGH MANA); -1 unseen. */
    private static volatile long manaSeen = -1;
    private static volatile long manaSeenMax = -1;
    /** The world the mana reading above was taken in; a different one (or none) clears it. Render thread. */
    private static Object manaLevel;

    // Maniac Miner costs 20 mana per block the server breaks within MANIAC_RANGE_SQ, and the bar prints no mana while a drill shows fuel,
    // so the Mana Bar takes 20 off per block from the USED line to its expiry line or 50 s, never below 0; the next printed figure wins.
    static final long MANIAC_MANA_PER_BLOCK = 20;
    static final long MANIAC_MAX_MS = 50_000;
    private static final Pattern MANIAC_END = Pattern.compile("^Your Maniac Miner (?:ability )?has (?:expired|ended|worn off)!?$");
    /** Wall-clock end of the drain, 0 while Maniac Miner is not running. Client thread. */
    static long maniacUntil;
    /** The mana figure the action bar last printed, -1 before one. */
    private static long manaPrinted = -1;
    /** Blocks the server breaks farther than this from him are not his Maniac Miner's. */
    static final double MANIAC_RANGE_SQ = 14 * 14;

    private static boolean maniacActive() {
        if (maniacUntil != 0 && System.currentTimeMillis() > maniacUntil) {
            maniacUntil = 0;
        }
        return maniacUntil != 0;
    }

    /** A chat line: Maniac Miner's use and end lines start and stop the drain. */
    static void onChat(String raw) {
        if (raw.indexOf("Maniac Miner") < 0) return;
        String s = net.minecraft.ChatFormatting.stripFormatting(raw).trim();
        if (s.equals("You used your Maniac Miner Pickaxe Ability!")) {
            maniacUntil = System.currentTimeMillis() + MANIAC_MAX_MS;
        } else if (MANIAC_END.matcher(s).matches()) {
            maniacUntil = 0;
        }
    }

    /** The server changed the block at {@code pos} (MiningBlockUpdateMixin): one of Maniac Miner's blocks broke. */
    public static void onBlockChanged(net.minecraft.core.BlockPos pos) {
        if (maniacUntil == 0 || manaCur <= 0 || !maniacActive()) return;
        net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
        if (client.level == null || client.player == null || !client.level.getBlockState(pos).isAir()
                || client.player.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(pos)) > MANIAC_RANGE_SQ) return;
        manaCur = Math.max(0, manaCur - MANIAC_MANA_PER_BLOCK);
    }

    /** A batch of changes in one section (Hypixel sends most Maniac Miner blocks this way). */
    public static void onSectionChanged(net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket packet) {
        if (maniacUntil != 0) {
            packet.runUpdates((pos, state) -> onBlockChanged(pos));
        }
    }

    public static void resetManaReading() {
        manaShort = false;
        SPENT.clear();
        manaOutAt = 0;
        manaSeen = -1;
        manaSeenMax = -1;
        pulseAt = 0;
        pulse = 0;
    }

    /** The mana the action bar last showed, HUD on or off (while NOT ENOUGH MANA only what surely came back since), -1 before any figure. */
    /** Under this much mana before 300 score a clear nearly always stands still for mana later (8 of 9 recorded). */
    private static final long LOW_MANA = 1_000L;

    /** The bar is low enough that a tick spent on a cheaper warp comes back as waiting saved. */
    public static boolean manaLow() {
        long now = manaNow();
        return now >= 0 && now < LOW_MANA;
    }

    public static long manaNow() { return manaSeen < 0 ? -1 : manaSeen + backSinceShort(); }

    /** True while the action bar reads NOT ENOUGH MANA and nothing can have come back since. */
    public static boolean manaShortNow() { return manaShort && backSinceShort() == 0; }

    /** NOT ENOUGH MANA lines since launch: one more behind a use says that use was refused. */
    public static int manaRefusals() { return manaRefusals; }

    /** The maximum mana the action bar last showed, -1 before any figure. */
    public static long manaMaxNow() { return manaSeenMax; }

    /** The maximum a second of waiting gives mana back by: the sword's, held meanwhile ({@link ManaHand}), once the bar has shown it. */
    public static long manaMaxWaiting() { return Math.max(manaSeenMax, swordMax); }

    /** Our uses the bar's last figure does not hold, as {when sent, mana}, oldest first; each counts for {@link #SPENT_MS} at most. */
    private static final java.util.ArrayDeque<long[]> SPENT = new java.util.ArrayDeque<>();
    private static final long SPENT_MS = 2000;

    private static long spent() {
        long since = System.currentTimeMillis() - SPENT_MS;
        while (!SPENT.isEmpty() && SPENT.peekFirst()[0] < since) SPENT.pollFirst();
        long sum = 0;
        for (long[] use : SPENT) sum += use[1];
        return sum;
    }

    /** When a use last went out past the bar's figure, or the bar said NOT ENOUGH MANA. */
    private static volatile long manaOutAt;
    /** Hypixel prints its mana icon right after the number. */
    private static final Pattern MANA_COST = Pattern.compile("^Mana Cost: ([\\d,]+)");

    /** An item use left this client: its lore's mana cost (the sneak ability's while sneaking) is spent until the bar says. */
    public static void onUseSent(net.minecraft.world.item.ItemStack held, boolean sneak) {
        long cost = abilityCost(held, sneak);
        if (cost <= 0 && sneak) cost = abilityCost(held, false); // no SNEAK ability: sneaking changes nothing
        if (cost <= 0) return;
        long now = System.currentTimeMillis();
        SPENT.addLast(new long[]{now, cost});
        if (manaSeen >= 0 && spent() > manaNow()) {
            manaOutAt = now;
        }
    }

    /** The "Mana Cost: N" under the item's SNEAK RIGHT CLICK ability (sneak) or its plain RIGHT CLICK one; 0 when the lore has none. */
    public static long abilityCost(net.minecraft.world.item.ItemStack held, boolean sneak) {
        net.minecraft.world.item.component.ItemLore lore = held == null || held.isEmpty() ? null
                : held.get(net.minecraft.core.component.DataComponents.LORE);
        if (lore == null) return 0;
        boolean asked = false;
        for (net.minecraft.network.chat.Component line : lore.lines()) {
            String t = net.minecraft.ChatFormatting.stripFormatting(line.getString()).trim();
            if (t.contains("Ability: ")) { // a mark can stand before it
                asked = t.contains("RIGHT CLICK") && t.contains("SNEAK") == sneak;
            } else if (asked) {
                Matcher m = MANA_COST.matcher(t);
                if (m.find()) return num(m.group(1));
            }
        }
        return 0;
    }

    /** True while an etherwarp with {@code held} would fail for lack of mana (bar says so, or last figure minus spent is under the lore's cost, 50 if none). */
    public static boolean manaTooLowForAotv(net.minecraft.world.item.ItemStack held) {
        return manaTooLowForAotv(held, true);
    }

    /** {@link #manaTooLowForAotv(net.minecraft.world.item.ItemStack)}, or for its plain teleport ({@code sneak} false). */
    public static boolean manaTooLowForAotv(net.minecraft.world.item.ItemStack held, boolean sneak) {
        if (manaShortNow()) return true;
        if (manaSeen < 0) return false;
        long cost = abilityCost(held, sneak);
        return manaNow() - spent() < (cost > 0 ? cost : AOTV_MANA);
    }

    /**
     * The fewest ticks until the bar can show {@code held}'s use paid for: 0 when it does, or gives no figure. The next pulse may
     * come any moment, unless the bar showed one less than a second ago; a late one is still the next one.
     */
    public static int ticksToPay(net.minecraft.world.item.ItemStack held) {
        long per = pulse > 0 ? pulse : manaSeenMax / 50;
        if (manaShort || manaSeen < 0 || per <= 0) return 0;
        long cost = abilityCost(held, false);
        long need = (cost > 0 ? cost : AOTV_MANA) - manaSeen;
        if (need <= 0) return 0;
        long next = Math.max(0, pulseAt + 1000 - System.currentTimeMillis());
        return (int) (((need - 1) / per * 1000 + next) / 50);
    }

    /** True when a warp with {@code held} that never landed may just not have been paid for: mana is short now, or ran out in
     *  the last 2 s. Such a loss says nothing about the warp or the server. */
    public static boolean warpUnpaid(net.minecraft.world.item.ItemStack held) {
        return manaTooLowForAotv(held) || System.currentTimeMillis() - manaOutAt <= SPENT_MS;
    }

    private static void read(String raw) {

        Matcher healthMatch = HEALTH_REGEX.matcher(raw);
        boolean healthHit = healthMatch.find();
        Matcher manaMatch = MANA_REGEX.matcher(raw);
        boolean manaHit = manaMatch.find();
        Matcher defenseMatch = DEFENSE_REGEX.matcher(raw);
        boolean defenseHit = defenseMatch.find();
        if (healthHit) {
            healthCur = num(healthMatch.group(1));
            healthMax = num(healthMatch.group(2));
        }
        if (manaHit) {
            long printed = num(manaMatch.group(1));
            // While Maniac Miner drains, Hypixel prints the same stale figure: the drained guess stands until a different number is printed.
            if (!maniacActive() || printed != manaPrinted || manaCur < 0) {
                manaCur = printed;
            }
            manaPrinted = printed;
            manaMax = num(manaMatch.group(2));
        }
        if (defenseHit) {
            defenceValue = num(defenseMatch.group(1));
        }
        if (healthHit || manaHit || defenseHit) {
            // Read the extras only off a confirmed stat line, and clear them when it no longer carries them.
            Matcher overflowMatch = OVERFLOW_REGEX.matcher(raw);
            overflowMana = overflowMatch.find() ? num(overflowMatch.group(1)) : -1;
            Matcher vitalityMatch = VITALITY_REGEX.matcher(raw);
            if (vitalityMatch.find()) {
                vitalityCur = num(vitalityMatch.group(1));
                vitalityMax = num(vitalityMatch.group(2));
            } else {
                vitalityCur = -1;
                vitalityMax = -1;
            }
        }
    }

    /** Parses "1,234" to 1234; -1 on anything unparsable. Never throws (packet path: a throw disconnects). */
    static long num(String digits) {
        try {
            return Long.parseLong(digits.replace(",", ""));
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** What {@code setOverlayMessage} should show instead of {@code message}: the same object when nothing changes, {@code null} to drop the line, or a new line with the stat segments removed. Only a line carrying health, mana or defense is touched. */
    public static Component actionBarReplacement(Component message) {
        PlayerStatsConfig cfg = PlayerStatsConfig.getInstance();
        boolean stats = cfg.isHideHypixelStatText();
        boolean fuel = com.killer560.hub.util.MiningHooks.hideDrillFuel.getAsBoolean();
        boolean xp = cfg.isHideSkillXpText();
        if (message == null || resending || !(stats || fuel || xp) || !com.killer560.hub.util.SkyblockGate.allows()
                || !com.killer560.hub.util.SkyblockGate.isOnSkyblock()) {
            return message;
        }
        String raw = message.getString();
        String left = raw;
        if (stats && (HEALTH_REGEX.matcher(raw).find() || MANA_REGEX.matcher(raw).find()
                || DEFENSE_REGEX.matcher(raw).find())) {
            for (Pattern p : STRIP) {
                left = p.matcher(left).replaceAll("");
            }
        }
        if (fuel) {
            left = com.killer560.hub.util.MiningHooks.stripDrillFuel.apply(left);
        }
        // Skill XP Text: only its own segment.
        if (xp) {
            left = SKILL_XP_STRIP.matcher(left).replaceAll("");
        }
        if (left.equals(raw)) {
            return message;
        }
        if (COLOUR_CODE.matcher(left).replaceAll("").isBlank()) return null;
        // Hypixel separates segments with runs of spaces; removing some leaves wide gaps, so close them up.
        return Component.literal(SPACE_RUN.matcher(left).replaceAll("     ").trim());
    }

    // Compiled once: String.replaceAll compiled both on every stripped action-bar line.
    private static final Pattern COLOUR_CODE = Pattern.compile("\u00A7.");
    private static final Pattern SPACE_RUN = Pattern.compile(" {2,}");

    /** True while the mixin is re-sending a stripped line, so it is not processed (or read) a second time. */
    public static boolean isResending() { return resending; }

    /** Runs {@code send} (a setOverlayMessage call with the stripped line) with the re-entry guard up. */
    public static void resend(Runnable send) {
        resending = true;
        try {
            send.run();
        } finally {
            resending = false;
        }
    }
}
