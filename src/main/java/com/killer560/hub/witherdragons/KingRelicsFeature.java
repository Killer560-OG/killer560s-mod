package com.killer560.hub.witherdragons;

import com.killer560.hub.util.PerTickServerClock;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.HudEditorScreen;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.splittimers.P5Splits;
import com.killer560.hub.splittimers.SplitTimersConfig;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.WorldRenderUtils;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractCauldronBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;

/**
 * M7 Phase 5 relic helpers:
 * <ul>
 * <li>Relic spawn timer: Necron going down (his boss bar empties or goes; M7 has no death line) starts a
 * {@code Relic Spawn Ticks} server-tick countdown shown on the "King Relic Timer" HUD.
 * <li>The held relic (by Skyblock id, or the "Corrupted &lt;Colour&gt; Relic" name) highlights its own cauldron, with an
 * optional tracer.
 * <li>Your placement: a cauldron/anvil click while holding a relic only counts once the relic leaves your inventory
 * within 1s, so a click on the wrong cauldron (which Hypixel rejects) records no time.
 * <li>Party placements: an armor stand wearing a relic head on a relic's cauldron x/z (&lt; 1.5 blocks) means that
 * relic is placed; who picked it comes from "X picked the Corrupted Y Relic!". Summary once all five are placed.
 * <li>Relic spawn: the first relic head equipped on an armor stand off the cauldrons before the Wither King's line (his
 * line comes once all five are placed; the heads shown with each dragon are not relic spawns).
 * </ul>
 * Everything also feeds {@link P5Splits} for the Split Timers "Relic" lines. Info/render only (legit).
 */
public final class KingRelicsFeature {

    private static final Pattern PICKUP = Pattern.compile("^(\\w{3,16}) picked the Corrupted (\\w{3,6}) Relic!$");

    private static long p5StartTick = 0L;
    private static long necronDownTick = 0L;
    private static long necronDownMs = 0L;
    /** Lowest Necron boss bar fill seen this run (2 = none seen). */
    private static float necronBarLow = 2f;
    /** The first "picked the Corrupted Relic" line (Hypixel hands them out in Necron's phase, before the Wither King's first line). */
    private static long relicStartTick = 0L;
    private static int relicTicksToSpawn = 0;
    private static boolean announcedSpawn = false;
    private static KingRelic currentRelic = null;
    private static boolean yourRelicPlaced = false;
    private static KingRelic pendingRelic = null;
    private static long pendingTick = 0L;
    private static long pendingMs = 0L;
    private static final Map<KingRelic, String> PICKERS = new EnumMap<>(KingRelic.class);
    private static final Map<KingRelic, Double> PLACED = new EnumMap<>(KingRelic.class);
    private static boolean summarySent = false;
    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-witherdragons");
    private static Object lastLevel = null;

    private KingRelicsFeature() {
    }

    static void register() {
        PerTickServerClock.register();
        PerTickServerClock.subscribe(KingRelicsFeature::onServerTick);
        ChatObserver.subscribe(KingRelicsFeature::onChat);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("KingRelicsFeature", client -> onClientTick()));
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectFeatures(
                com.killer560.hub.util.FeatureBits.register("King Relics render", () -> WitherDragonsConfig.getInstance().isRelicsEnabledRaw() && WitherDragonsConfig.getInstance().isRelicHighlightRaw()), KingRelicsFeature::onWorldRender));
        // FAIL from a client callback sends nothing: Block Wrong Relic drops the click before onBlockClick records it.
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (hit != null) {
                if (shouldBlockRelicClick(player, level, hit.getBlockPos())) return InteractionResult.FAIL;
                onBlockClick(player, level, hit.getBlockPos());
            }
            return InteractionResult.PASS;
        });
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
            if (shouldBlockRelicClick(player, level, pos)) return InteractionResult.FAIL;
            onBlockClick(player, level, pos);
            return InteractionResult.PASS;
        });
    }

    private static final boolean SPLIT_TIMERS = com.killer560.hub.modules.Modules.installed("splittimers");

    /** Relic tracking runs for this feature or the Split Timers relic lines. */
    static boolean active() {
        return WitherDragonsConfig.getInstance().isRelicsEnabled() || (SPLIT_TIMERS
                && SplitTimersConfig.getInstance().isEnabled() && SplitTimersConfig.getInstance().isP5RelicLines());
    }

    private static boolean messagesOn() { return WitherDragonsConfig.getInstance().isRelicsEnabled(); }

    private static void reset() {
        relicStartTick = 0L;
        necronDownTick = 0L;
        necronDownMs = 0L;
        necronBarLow = 2f;
        announcedSpawn = false;
        PICKERS.clear();
        PLACED.clear();
        summarySent = false;
        restartSpawn();
    }

    /** Everything the Wither King's start line owns; pickups and placements made before it stay. */
    private static void restartSpawn() {
        p5StartTick = 0L;
        currentRelic = null;
        yourRelicPlaced = false;
        pendingRelic = null;
        warnedRelic = null;
    }


    private static void onChat(Component message) {
        if (!active()) return;
        String plain = com.killer560.hub.util.ChatObserver.strip(message);
        if (plain == null) return;
        Minecraft client = Minecraft.getInstance();
        boolean inBoss = inM7Boss(client);
        // The relic countdown is not started here: the King speaks only once all five relics are placed.
        if (inBoss && com.killer560.hub.fastleap.Floor7Tracker.P5_START.matcher(plain).matches() && (p5StartTick == 0L || plain.startsWith("[BOSS] Necron"))) {
            restartSpawn();
            p5StartTick = PerTickServerClock.now();
            if (relicStartTick == 0L) startRelics(); // no pickup line was seen: time placements from here
            if (SPLIT_TIMERS) P5Splits.p5Started(System.currentTimeMillis());
            return;
        }
        Matcher m = PICKUP.matcher(plain);
        if (inBoss && m.matches()) {
            KingRelic relic = KingRelic.fromColour(m.group(2));
            if (relic != null) {
                if (relicStartTick == 0L) startRelics();
                PICKERS.put(relic, m.group(1));
            }
        }
    }

    /** In boss + M7 rather than the y<=45 P5 check: players are above y 45 until Necron's floor goes. F7 has no Phase 5. */
    private static boolean inM7Boss(Minecraft client) {
        return (DungeonState.isBossPhaseActive() && (DungeonState.isSimOverrideActive() || !"F7".equals(DungeonState.getFloor())))
                || P5State.isP3Sim(client);
    }

    /** Necron is down once his boss bar reads empty, or is gone after reading under 10%. */
    private static void watchNecronBar(Minecraft client) {
        var overlay = com.killer560.hub.compat.McCompat.bossOverlay(client);
        if (overlay == null) return;
        float fill = -1f;
        for (var event : ((com.killer560.hub.hud.mixin.BossHealthOverlayAccessor) overlay).killer560smod$getEvents().values()) {
            if (com.killer560.hub.modules.Modules.installed("bosshealth")
                    && "Necron".equals(com.killer560.hub.bosshealth.BossHealthText.barBoss(ChatObserver.strip(event.getName()), 7))) {
                fill = event.getProgress();
                break;
            }
        }
        if (fill >= 0f) necronBarLow = Math.min(necronBarLow, fill);
        if (fill == 0f || (fill < 0f && necronBarLow < 0.1f)) {
            necronDownTick = PerTickServerClock.now();
            necronDownMs = System.currentTimeMillis();
            relicTicksToSpawn = WitherDragonsConfig.getInstance().getRelicSpawnTicks();
            com.killer560.hub.util.TickAudit.predict("King Relics spawn", relicTicksToSpawn);
            LOGGER.info("[KingRelics] Necron down (bar {}), relic countdown {} ticks", fill < 0f ? "gone" : "empty", relicTicksToSpawn);
        }
    }

    private static void startRelics() {
        relicStartTick = PerTickServerClock.now();
        if (SPLIT_TIMERS) P5Splits.relicsStarted(System.currentTimeMillis());
    }

    private static void onServerTick() {
        if (!active()) return;
        if (relicTicksToSpawn > 0 && --relicTicksToSpawn == 0) {
            com.killer560.hub.util.TickAudit.predict("King Relics spawn", 0);
        }
        if (!P5State.inP5()) return;
        // heldRelic() reads every inventory slot's custom data (a tag copy each) - 20 times a second. A relic cannot be
        // held before Necron's line starts P5, and once all five are placed none matters unless a click is pending.
        if (relicStartTick == 0L || (pendingRelic == null && PLACED.size() == KingRelic.values().length)) {
            currentRelic = null;
            return;
        }
        currentRelic = heldRelic();
        if (pendingRelic != null) {
            if (currentRelic != pendingRelic) {
                placeYours(pendingRelic);
            } else if (PerTickServerClock.now() - pendingTick > 20) {
                pendingRelic = null; // still holding it - the click didn't place it
            }
        }
    }

    private static void onClientTick() {
        Minecraft client = Minecraft.getInstance();
        if (client.level != lastLevel) {
            lastLevel = client.level;
            reset();
        }
        if (client.level != null && necronDownTick == 0L && relicStartTick == 0L && p5StartTick == 0L && active() && inM7Boss(client)) {
            watchNecronBar(client);
        }
        // Pickups start at Necron's phase and the stands are up before the Wither King's line, and he may stand above y 45
        // (P5State.inP5) meanwhile, so the census needs only the boss, the first pickup and a two minute window.
        if (client.level == null || relicStartTick == 0L || !active() || PLACED.size() == KingRelic.values().length
                || PerTickServerClock.now() - relicStartTick > 2400 || !DungeonState.isBossPhaseActive()) {
            return;
        }
        for (Entity e : client.level.entitiesForRendering()) {
            if (!(e instanceof ArmorStand stand)) continue;
            ItemStack head = stand.getItemBySlot(EquipmentSlot.HEAD);
            if (head.isEmpty() || !head.getHoverName().getString().contains("Relic")) continue;
            KingRelic r = onCauldron(stand);
            if (r != null && !PLACED.containsKey(r)) {
                PLACED.put(r, (PerTickServerClock.now() - relicStartTick) / 20.0);
                if (SPLIT_TIMERS) P5Splits.relicPlaced(r.key(), r.colored(), System.currentTimeMillis(), PICKERS.get(r));
            }
        }
        if (!summarySent && PLACED.size() == KingRelic.values().length) {
            summarySent = true;
            if (messagesOn() && WitherDragonsConfig.getInstance().isRelicSummary()) {
                List<Map.Entry<KingRelic, Double>> sorted = new ArrayList<>(PLACED.entrySet());
                sorted.sort(Map.Entry.comparingByValue());
                for (Map.Entry<KingRelic, Double> entry : sorted) {
                    String who = PICKERS.get(entry.getKey());
                    send(entry.getKey().colored() + " §aRelic placed in §e" + String.format(Locale.US, "%.2f", entry.getValue())
                            + "s§a." + (who != null ? " §7(" + who + ")" : ""));
                }
            }
        }
    }

    /** A relic head on an armor stand off the cauldrons, before the King's line = relics have spawned. */
    static void onEquipment(ClientboundSetEquipmentPacket packet) {
        Minecraft client = Minecraft.getInstance();
        if (!active() || p5StartTick != 0L || announcedSpawn || client.level == null || !inM7Boss(client)) return;
        Entity stand = client.level.getEntity(packet.getEntity());
        if (stand != null && onCauldron(stand) != null) return;
        for (var pair : packet.getSlots()) {
            ItemStack stack = pair.getSecond();
            if (stack == null || !stack.is(Items.PLAYER_HEAD)) continue;
            KingRelic relic = KingRelic.fromStack(stack);
            if (relic == null) continue;
            announcedSpawn = true;
            relicTicksToSpawn = 0;
            com.killer560.hub.util.TickAudit.truth("King Relics spawn", relic.key() + " relic on an armor stand");
            if (SPLIT_TIMERS) P5Splits.relicSpawned(System.currentTimeMillis(), necronDownMs);
            if (messagesOn()) {
                send(relic.colored() + " relic §7spawned" + (necronDownTick == 0L ? "" : " in §6"
                        + String.format(Locale.US, "%.2f", (PerTickServerClock.now() - necronDownTick) / 20.0) + "s"));
            }
            return;
        }
    }

    /** The relic whose cauldron spot (x/z within 1.5) the entity stands on, or null. */
    private static KingRelic onCauldron(Entity e) {
        for (KingRelic r : KingRelic.values()) {
            double dx = e.getX() - r.placedX;
            double dz = e.getZ() - r.placedZ;
            if (dx * dx + dz * dz < 2.25) return r;
        }
        return null;
    }

    private static void onBlockClick(Player player, Level level, BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        if (!level.isClientSide() || player != client.player || pos == null || !active() || relicStartTick == 0L
                || yourRelicPlaced || pendingRelic != null || !P5State.inP5()) {
            return;
        }
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof AbstractCauldronBlock) && !state.is(BlockTags.ANVIL)) return;
        KingRelic held = heldRelic();
        if (held == null) return;
        pendingRelic = held;
        pendingTick = PerTickServerClock.now();
        pendingMs = System.currentTimeMillis();
    }


    /** The relic the last "blocked" chat line was about: one line per relic carried, not one per click. */
    private static KingRelic warnedRelic = null;
    private static int blockedRelicClicks = 0;

    /**
     * Block Wrong Relic: true for his click (left or right) on one of the five relic
     * cauldrons that is not the one of the relic he carries, in P5. Only the cauldrons themselves (their x/z, within a
     * block of their height), so every other block, and his own cauldron, is untouched. Sneaking lets it through.
     */
    static boolean shouldBlockRelicClick(Player player, Level level, BlockPos pos) {
        WitherDragonsConfig cfg = WitherDragonsConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (!cfg.isRelicsEnabled() || !cfg.isBlockWrongRelic() || pos == null || level == null || !level.isClientSide()
                || player != client.player || player.isShiftKeyDown()) {
            return false;
        }
        KingRelic clicked = null;
        for (KingRelic r : KingRelic.values()) {
            BlockPos c = r.cauldronPos;
            if (c.getX() == pos.getX() && c.getZ() == pos.getZ() && Math.abs(c.getY() - pos.getY()) <= 1) {
                clicked = r;
                break;
            }
        }
        if (clicked == null || !P5State.inP5()) return false;
        KingRelic held = heldRelic();
        if (held == null || held == clicked) return false;
        blockedRelicClicks++;
        LOGGER.info("[KingRelics] Block Wrong Relic: click on the {} cauldron at {} while carrying the {} relic - not sent"
                + " ({} blocked so far)", clicked.colourName, pos.toShortString(), held.colourName, blockedRelicClicks);
        if (warnedRelic != held) {
            warnedRelic = held;
            ModChat.send("King Relics", ModChat.text("Blocked: that is the "), Component.literal(clicked.colored()),
                    ModChat.text(" cauldron, your relic is "), Component.literal(held.colored()),
                    ModChat.dim(". Sneak to place it anyway."));
        }
        return true;
    }

    /** For the testkit: how many cauldron clicks Block Wrong Relic has dropped. */
    public static int blockedRelicClicks() { return blockedRelicClicks; }

    private static void placeYours(KingRelic relic) {
        yourRelicPlaced = true;
        pendingRelic = null;
        double seconds = (pendingTick - relicStartTick) / 20.0;
        Minecraft client = Minecraft.getInstance();
        String self = client.player == null ? null : client.player.getGameProfile().name();
        if (SPLIT_TIMERS) P5Splits.relicPlaced(relic.key(), relic.colored(), pendingMs, self);
        if (messagesOn() && WitherDragonsConfig.getInstance().isRelicPlaceTime()) {
            send(relic.colored() + " relic §7placed in §6" + String.format(Locale.US, "%.2f", seconds) + "s§7!");
        }
    }

    /** The first relic found in the inventory, or null. */
    private static KingRelic heldRelic() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return null;
        var inv = client.player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            KingRelic r = KingRelic.fromStack(inv.getItem(i));
            if (r != null) return r;
        }
        return null;
    }

    private static void send(String text) { ModChat.send("King Relics", Component.literal(text)); }


    private static void onWorldRender(LevelRenderContext context) {
        WitherDragonsConfig cfg = WitherDragonsConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        KingRelic relic = currentRelic;
        if (!cfg.isRelicsEnabled() || !cfg.isRelicHighlight() || relic == null || client.player == null || !P5State.inP5()) {
            return;
        }
        float[] c = WorldRenderUtils.argbToFloats(relic.argb);
        BlockPos p = relic.cauldronPos;
        AABB block = new AABB(p);
        WorldRenderUtils.renderFilledBox(context, block, c[0], c[1], c[2], 0.35f);
        WorldRenderUtils.renderOutlineBox(context, block.inflate(0.002), c[0], c[1], c[2], 1f, 3f);
        // A tall beam over the cauldron so it's findable from across the room.
        AABB beam = new AABB(p.getX() + 0.35, p.getY() + 1, p.getZ() + 0.35, p.getX() + 0.65, p.getY() + 40, p.getZ() + 0.65);
        WorldRenderUtils.renderFilledBox(context, beam, c[0], c[1], c[2], 0.25f);
        if (cfg.isRelicTracer()) {
            // tracerOrigin, not the eye position: the tracer starts at the crosshair, not the head.
            WorldRenderUtils.renderLineStrip(context, List.of(WorldRenderUtils.tracerOrigin(context),
                    new Vec3(p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5)), c[0], c[1], c[2], 1f, 2f);
        }
    }


    /** "Relics: 1.85s" while the relic spawn countdown runs. */
    public static final class RelicTimerHudElement extends BasicHud {
        public RelicTimerHudElement() {
            super("king_relic_timer", "King Relic Timer", 10, 240);
        }

        @Override
        public int width() {
            String text = text();
            return com.killer560.hub.hud.HudText.width(text != null ? text : "§3Relics: 1.90s");
        }

        @Override
        public int height() { return com.killer560.hub.hud.HudText.ROW; }

        /** What render() draws right now, or null. */
        private static String text() {
            Minecraft client = Minecraft.getInstance();
            WitherDragonsConfig cfg = WitherDragonsConfig.getInstance();
            if (!cfg.isRelicsEnabled() || !cfg.isRelicSpawnTimer()) return null;
            if (McCompat.screen(client) instanceof HudEditorScreen) return "§3Relics: 1.90s";
            if (!HudVisibility.hidesHud() && relicTicksToSpawn > 0) {
                // Changes once a server tick: cached, not formatted every frame.
                int ticks = relicTicksToSpawn;
                if (ticks != cachedTicks || cachedText == null) {
                    String t = "§3Relics: " + String.format(Locale.US, "%.2f", ticks / 20f) + "s";
                    if (!client.isSameThread()) return t;
                    cachedText = t;
                    cachedTicks = ticks;
                }
                return cachedText;
            }
            return null;
        }

        private static String cachedText;
        private static int cachedTicks;

        @Override
        public boolean isEnabledInSettings() {
            // Settings only.
            WitherDragonsConfig cfg = WitherDragonsConfig.getInstance();
            return cfg.isRelicsEnabled() && cfg.isRelicSpawnTimer();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            Minecraft client = Minecraft.getInstance();
            String text = text();
            if (text == null) return;
            HudSeen.markDrawn(id());
            graphics.text(client.font, text, x, y, 0xFFFFFFFF, com.killer560.hub.hud.HudTextStyle.shadow(id(), true));
        }
    }
}
