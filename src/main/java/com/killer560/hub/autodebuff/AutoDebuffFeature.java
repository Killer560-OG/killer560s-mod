package com.killer560.hub.autodebuff;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autopuzzles.AutoPuzzleUtil;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.islands.Islands;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.witherdragons.P5State;
import com.killer560.hub.witherdragons.WitherDragon;
import com.killer560.hub.witherdragons.WitherDragonsFeature;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;

import java.util.function.Predicate;

/**
 * M7 dragon debuff: prefire Last Breath, jump, Ice Spray on the spawn tick, then swap and hit it (mage the same with a
 * melee weapon). The timing is the feature: {@code timeToSpawn} counts ticks, there is no slack between jump and spray,
 * so the lead is ping-aware. Every interaction goes through {@link ActionGate} on START_CLIENT_TICK.
 * Not implemented: walking to the split or following the dragon; it only acts when the dragon is reachable.
 */
public final class AutoDebuffFeature {

    // SOUL_WHIP upgrades to FLAMING_FLAY with Wither Essence and both carry the Flay ability, so either tier is accepted.
    private static final String LAST_BREATH = "LAST_BREATH";
    private static final String ICE_SPRAY_WAND = "ICE_SPRAY_WAND";
    private static final String[] FLAY_ITEMS = {"FLAMING_FLAY", "SOUL_WHIP"};

    /** Ids are compared through {@link ItemIdentity#family}, never {@code equals}, so starred, fragged and recombed variants match. */
    private static final String DARK_CLAYMORE = "DARK_CLAYMORE";
    private static final String MIDAS_SWORD = "MIDAS_SWORD";
    private static final String HYPERION = "HYPERION";
    private static final String ULTIMATE_CHIMERA = "ultimate_chimera";
    private static final String ULTIMATE_WISE = "ultimate_wise";

    /** Flay's real cooldown is 0.5s and costs no mana, so ten ticks is as fast as it legitimately goes. */
    private static final int FLAY_COOLDOWN_TICKS = 10;

    /** Vanilla's own swing rate, held to for the same reason. */
    private static final int MELEE_COOLDOWN_TICKS = 12;

    private static WitherDragon current;
    /** Which of its spawns: the same dragon can count down again with nothing having told of its death. */
    private static int currentSpawn;
    private static boolean sprayedThisSpawn;
    private static boolean jumpedThisSpawn;
    private static int jumpHeldUntilTick;
    private static int lastActionTick;
    private static int tickCounter;

    private AutoDebuffFeature() {
    }

    public static void register() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        com.killer560.hub.util.PingTracker.register();
        com.killer560.hub.util.PingTracker.addDemand(() -> {
            AutoDebuffConfig cfg = AutoDebuffConfig.getInstance();
            return cfg.isEnabled() && cfg.isPingCompensation();
        });
        ClientTickEvents.START_CLIENT_TICK.register(
                FeatureGuard.start("AutoDebuffFeature.tick", AutoDebuffFeature::tick));
    }

    private static void tick(Minecraft client) {
        tickCounter++;
        AutoDebuffConfig cfg = AutoDebuffConfig.getInstance();
        if (client == null || client.player == null || client.level == null) {
            return;
        }
        releaseJumpIfDue(client);
        if (!cfg.isEnabled()) {
            return;
        }
        // M7 only: F7 has no p5.
        if (!DungeonState.isInDungeon() || !isMasterFloorSeven() || !P5State.inP5()) {
            reset();
            return;
        }
        if (!classAllowed(P5State.selfClass(), cfg)) {
            return;
        }
        LocalPlayer player = client.player;
        // Vanilla neither swaps nor jumps with a container up, shown or hidden (the use is the gate's to refuse).
        if (ActionGate.containerScreenOpen(client) || player.containerMenu != player.inventoryMenu) {
            return;
        }
        WitherDragon dragon = com.killer560.hub.modules.Modules.installed("witherdragons")
                ? WitherDragonsFeature.priorityDragon() : null;
        if (dragon == null) {
            reset();
            return;
        }
        int spawn = dragon.timesSpawned() + (dragon.state() == WitherDragon.State.SPAWNING ? 1 : 0);
        if (dragon != current || spawn != currentSpawn) {
            current = dragon;
            currentSpawn = spawn;
            // One already out when it becomes the target gets no spray.
            sprayedThisSpawn = dragon.state() == WitherDragon.State.ALIVE;
            jumpedThisSpawn = false;
        }
        switch (dragon.state()) {
            case SPAWNING -> preSpawn(client, player, dragon, cfg);
            case ALIVE -> engage(client, player, dragon, cfg);
            case DEAD -> reset();
        }
    }

    /** Prefire, stop, jump, and spray on the spawn tick. */
    private static void preSpawn(Minecraft client, LocalPlayer player, WitherDragon dragon, AutoDebuffConfig cfg) {
        int ticks = dragon.timeToSpawn() - leadOffset(client, cfg);
        Vec3 aim = dragon.box.getCenter();

        if (ticks > cfg.getStopLastBreathTicks()) {
            if (holdItem(player, id -> sameItem(id, LAST_BREATH))) {
                aimAndUse(client, player, aim);
            }
            return;
        }
        // Stopped firing: the wand comes to hand now, so the spray can go out on the spawn tick itself.
        if (!holdItem(player, id -> sameItem(id, ICE_SPRAY_WAND))) {
            return;
        }
        if (!jumpedThisSpawn && ticks <= cfg.getJumpLeadTicks() && player.onGround()) {
            pressJump(client);
            jumpedThisSpawn = true;
            return;
        }
        if (!sprayedThisSpawn && ticks <= 0 && aimAndUse(client, player, aim)) {
            sprayedThisSpawn = true;
        }
    }

    /** After it spawns: swap to the damage weapon and keep hitting while it is still in the killbox. */
    private static void engage(Minecraft client, LocalPlayer player, WitherDragon dragon, AutoDebuffConfig cfg) {
        // The spray the spawn tick could not carry (his own click, a menu, a refusing gate) goes on the first tick that can.
        if (!sprayedThisSpawn && holdItem(player, id -> sameItem(id, ICE_SPRAY_WAND))) {
            sprayedThisSpawn = aimAndUse(client, player, dragon.box.getCenter());
            return;
        }
        if (!inKillbox(player, dragon)) {
            return;
        }
        boolean mage = P5State.selfClass() == DungeonClass.MAGE;
        if (mage && !cfg.isMeleeAfter() && sprayedThisSpawn) {
            return;
        }
        if (tickCounter - lastActionTick < (mage ? MELEE_COOLDOWN_TICKS : FLAY_COOLDOWN_TICKS)) {
            return;
        }
        boolean held = mage ? holdMageWeapon(player) : holdItem(player, AutoDebuffFeature::isFlayItem);
        if (held && aimAndUse(client, player, dragon.box.getCenter())) {
            lastActionTick = tickCounter;
        }
    }

    /** Whether the dragon is still somewhere this class can hit it. Mage has effectively infinite range, so for mage this
     *  only asks whether it is a live target; the melee classes have to be on it. */
    private static boolean inKillbox(LocalPlayer player, WitherDragon dragon) {
        if (P5State.selfClass() == DungeonClass.MAGE) {
            return dragon.health() > 0f;
        }
        return dragon.box.distanceToSqr(player.getEyePosition()) <= 9.0;
    }

    private static boolean classAllowed(DungeonClass cls, AutoDebuffConfig cfg) {
        if (cls == null) {
            return false;
        }
        return switch (cls) {
            case MAGE -> cfg.isOnMage();
            case HEALER -> cfg.isOnHealer();
            case TANK -> cfg.isOnTank();
            // Never, and deliberately not a setting.
            case ARCHER, BERSERKER -> false;
        };
    }

    /** Ping turned into ticks, so 300 ms stays 300 ms on a real connection. The whole measured round trip ({@link
     *  com.killer560.hub.util.PingTracker#automationMs}), not half: the spawn countdown is one way behind the server and
     *  the spray takes one way to arrive. */
    static int leadOffset(Minecraft client, AutoDebuffConfig cfg) {
        int offset = cfg.getManualOffsetTicks();
        if (cfg.isPingCompensation() && client.getConnection() != null && client.player != null) {
            offset += Math.round(com.killer560.hub.util.PingTracker.automationMs() / 50.0f);
        }
        return offset;
    }

    private static boolean isFlayItem(String id) {
        for (String flay : FLAY_ITEMS) {
            if (sameItem(id, flay)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a held item's id is the wanted item, allowing for stars, fragging and variant blades. */
    private static boolean sameItem(String heldId, String wanted) {
        if (heldId == null) {
            return false;
        }
        String a = ItemIdentity.family(heldId);
        String c = ItemIdentity.family(wanted);
        return a != null && a.equals(c);
    }

    /** Mage's order: Dark Claymore, Midas' Sword, Hyperion with Chimera, Hyperion with Ultimate Wise. */
    private static boolean holdMageWeapon(LocalPlayer player) {
        if (holdItem(player, id -> sameItem(id, DARK_CLAYMORE)) || holdItem(player, id -> sameItem(id, MIDAS_SWORD))) {
            return true;
        }
        for (String ult : new String[]{ULTIMATE_CHIMERA, ULTIMATE_WISE}) {
            for (int slot = 0; slot < 9; slot++) {
                ItemStack stack = player.getInventory().getItem(slot);
                if (sameItem(skyblockId(stack), HYPERION) && hasEnchant(stack, ult)) {
                    return select(player, slot);
                }
            }
        }
        return false;
    }

    /** Puts a matching hotbar item in hand, or reports there is none. Never opens the inventory. */
    private static boolean holdItem(LocalPlayer player, Predicate<String> match) {
        for (int slot = 0; slot < 9; slot++) {
            String id = skyblockId(player.getInventory().getItem(slot));
            if (id != null && match.test(id)) {
                return select(player, slot);
            }
        }
        return false;
    }

    /** False while the swap waits a tick: behind a use or click in this server tick (GrimAC PacketOrderE), or so his own
     *  click or hotbar key still goes with what he holds. */
    private static boolean select(LocalPlayer player, int slot) {
        if (player.getInventory().getSelectedSlot() == slot) {
            return true;
        }
        Minecraft client = Minecraft.getInstance();
        if (HotbarSelect.swapWouldFlag() || ActionGate.hisUseGoesThisTick(client) || ActionGate.hisAttackOrSwapQueued(client)) {
            return false;
        }
        // START_CLIENT_TICK: sent now, ahead of the use aimAndUse sends after it in the same START.
        HotbarSelect.select(client, player, slot);
        return true;
    }

    /**
     * Jumps by holding the real jump key for a tick: never {@code jumpFromGround} or a velocity write, since Hypixel sets
     * you back when no key combination explains a position delta.
     */
    private static void pressJump(Minecraft client) {
        if (client.options != null) {
            client.options.keyJump.setDown(true);
            jumpHeldUntilTick = tickCounter + 1;
        }
    }

    private static void releaseJumpIfDue(Minecraft client) {
        if (jumpHeldUntilTick != 0 && tickCounter >= jumpHeldUntilTick && client.options != null) {
            client.options.keyJump.setDown(McCompat.screen(client) == null && Islands.physical(client, client.options.keyJump));
            jumpHeldUntilTick = 0;
        }
    }

    /** Aims at a point and uses the held item, with the rotation carried on the use packet - the camera is not
     *  moved, and the yaw is deliberately NOT wrapped to 0-360, because Hypixel treats an uncapped running
     *  rotation as the normal signal and a wrapped one as a flag. Pitch is always held inside -90..+90. */
    private static boolean aimAndUse(Minecraft client, LocalPlayer player, Vec3 target) {
        // His hotbar key can reach the wire this tick (a held dig sends it), and a swap behind our use is PacketOrderE.
        if (ActionGate.hisAttackOrSwapQueued(client)) {
            return false;
        }
        Vec3 eye = player.getEyePosition();
        Vec3 d = target.subtract(eye);
        double flat = Math.sqrt(d.x * d.x + d.z * d.z);
        float yaw = (float) (Math.toDegrees(Math.atan2(d.z, d.x)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, flat));
        pitch = Math.max(-90f, Math.min(90f, pitch));
        return AutoPuzzleUtil.useItemRotated(client, player, yaw, pitch);
    }

    private static boolean hasEnchant(ItemStack stack, String enchantId) {
        CustomData data = stack == null ? null : stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return false;
        }
        CompoundTag ench = com.killer560.hub.util.ItemNbt.view(data).getCompoundOrEmpty("enchantments");
        return ench.contains(enchantId);
    }

    /** Hypixel's ExtraAttributes arrive as the item's custom_data; its "id" is the Skyblock item id. */
    private static String skyblockId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? null : com.killer560.hub.util.ItemNbt.view(data).getStringOr("id", null);
    }

    private static boolean isMasterFloorSeven() {
        String floor = DungeonState.getFloor();
        return floor != null && floor.equalsIgnoreCase("M7");
    }

    private static void reset() {
        current = null;
        sprayedThisSpawn = false;
        jumpedThisSpawn = false;
    }
}
