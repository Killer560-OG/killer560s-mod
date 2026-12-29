package com.killer560.hub.roomsim;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The sim's dungeon keys, shaped like Hypixel's: a dropped key is a named, invisible armor stand ("Wither Key" /
 * "Blood Key", what the client's {@code DoorKeysFeature} looks for) wearing the key's head ({@link #keyHead}), picked up
 * by being within {@link #pickupRange}; the key then belongs to the whole team. Chat lines follow Hypixel's
 * ("&lt;name&gt; has obtained Wither Key!", {@link SimDoors} for doors).
 */
public final class SimKeys {

    /** Blocks from the player's feet to the stand: {@link com.killer560.hub.doorkeys.DungeonKeys#pickupRange}; the Magnetic Talisman does not apply to keys. */
    public static double pickupRange() { return com.killer560.hub.dungeon.SimHost.keyPickupRange.getAsDouble(); }

    /** Dropped keys not yet picked up: the stand's UUID -> blood key? */
    private static final Map<UUID, Boolean> DROPPED = new ConcurrentHashMap<>();
    /** Stands picked up in the last server tick: Hypixel takes one away a tick after its pickup line. Server thread. */
    private static final List<Entity> PICKED = new ArrayList<>();
    private static volatile int witherKeys;
    private static volatile boolean bloodKey;
    private static volatile String lastPickup;

    private SimKeys() {
    }

    static void register() {
        ServerTickEvents.END_SERVER_TICK.register(SimKeys::tick);
        SimKeyRoom.register();
        // A right click on a key's stand would take its head off (vanilla armor-stand swap). Refused on the server
        // only, so the client sends exactly what it would send on Hypixel.
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
                !level.isClientSide() && entity != null && (DROPPED.containsKey(entity.getUUID()) || PICKED.contains(entity))
                        ? InteractionResult.FAIL : InteractionResult.PASS);
    }

    /** Drops a key at {@code pos} (server side). Client thread or any. */
    public static void drop(Minecraft client, Vec3 pos, boolean blood) {
        var server = client.getSingleplayerServer();
        if (!SimState.canAct(client) || server == null || pos == null) return;
        server.execute(() -> {
            ServerLevel level = server.overworld();
            ArmorStand stand = new ArmorStand(level, pos.x, pos.y, pos.z);
            stand.setInvisible(true);
            stand.setNoGravity(true);
            stand.setNoBasePlate(true);
            com.killer560.hub.compat.McEntities.setInvulnerable(stand, true);
            stand.setCustomName(Component.literal(blood ? "Blood Key" : "Wither Key"));
            stand.setCustomNameVisible(true);
            // A full-size stand: the head floats at head height and the stand's position (what DungeonKeys reads) is under it.
            stand.setItemSlot(EquipmentSlot.HEAD, keyHead(blood));
            if (level.addFreshEntity(stand)) {
                DROPPED.put(stand.getUUID(), blood);
            }
        });
    }

    /** Hypixel's key skins: the Wither Key shares Wither Essence's texture, the Blood Key the Overflux Power Orb's; re-encoded with only the skin URL. */
    private static final String WITHER_KEY_TEXTURE = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvYzRkYjRhZGZhOWJmNDhmZjVkNDE3MDdhZTM0ZWE3OGJkMjM3MTY1OWZjZDhjZDg5MzQ3NDlhZjRjY2U5YiJ9fX0=";
    private static final String BLOOD_KEY_TEXTURE = "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvMjBkZTVlODk3NDk0MDM3NTkzNGQzMmY3MWM5MWFkMmQ1NzI4ZDM4ZTUxNjQ3ZGNjOGYzOTIwNmMwOTlhNTRjMiJ9fX0=";

    /** The player head a dropped key wears, carrying its skin through the {@code minecraft:profile} component. */
    static ItemStack keyHead(boolean blood) {
        ItemStack head = new ItemStack(Items.PLAYER_HEAD);
        head.set(DataComponents.PROFILE,
                com.killer560.hub.profileviewer.item.LegacyItems.skullProfile(blood ? BLOOD_KEY_TEXTURE : WITHER_KEY_TEXTURE));
        return head;
    }

    /** Who picked up the last key and how far from it, for tests: "name|distance", or null. */
    public static String lastPickup() { return lastPickup; }

    /** Spends one team wither key; false when there is none. */
    static boolean useWitherKey() {
        if (witherKeys <= 0) return false;
        witherKeys--;
        return true;
    }

    /** Whether the team holds the Blood Key. */
    static boolean hasBloodKey() { return bloodKey; }

    static void useBloodKey() { bloodKey = false; }

    public static void clear() {
        SimKeyRoom.disarm();
        DROPPED.clear();
        witherKeys = 0;
        bloodKey = false;
        lastPickup = null;
    }

    private static void tick(MinecraftServer server) {
        PICKED.forEach(Entity::discard);
        PICKED.clear();
        if (!SimState.isActive() || DROPPED.isEmpty()) return;
        try {
            ServerLevel level = server.overworld();
            double range = pickupRange();
            for (Map.Entry<UUID, Boolean> e : DROPPED.entrySet()) {
                Entity stand = level.getEntity(e.getKey());
                if (stand == null) {
                    continue;   // not in an entity-ticking section: never read as gone
                }
                for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
                    double d = sp.position().distanceTo(stand.position());
                    if (d > range) continue;
                    boolean blood = e.getValue();
                    DROPPED.remove(e.getKey());
                    PICKED.add(stand);
                    if (blood) {
                        bloodKey = true;
                    } else {
                        witherKeys++;
                    }
                    String name = sp.getGameProfile().name();
                    lastPickup = name + "|" + String.format(java.util.Locale.US, "%.2f", d);
                    Component line = Component.literal(name + " has obtained " + (blood ? "Blood Key" : "Wither Key") + "!");
                    for (ServerPlayer to : server.getPlayerList().getPlayers()) {
                        to.sendSystemMessage(line);
                    }
                    break;
                }
            }
        } catch (RuntimeException ex) {
            // a key must never stall the server tick
        }
    }
}
