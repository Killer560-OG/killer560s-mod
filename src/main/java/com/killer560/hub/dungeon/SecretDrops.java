package com.killer560.hub.dungeon;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The item drops that count as a dungeon secret, and the ones that do not because they came out of a chest he opened. */
public final class SecretDrops {

    public static final List<String> NAMES = List.of(
            "Health Potion VIII Splash Potion", "Healing Potion 8 Splash Potion",
            "Healing Potion VIII Splash Potion", "Healing VIII Splash Potion",
            "Healing 8 Splash Potion", "Decoy", "Inflatable Jerry", "Spirit Leap",
            "Trap", "Training Weights", "Defuse Kit", "Dungeon Chest Key",
            "Treasure Talisman", "Revive Stone", "Architect's First Draft",
            "Secret Dye", "Candycomb");

    /** Loot shows and lies within this of its chest's middle; no room has an item secret of its own within 4 blocks of a chest. */
    private static final double LOOT_RANGE = 2.0;

    private static final Set<BlockPos> CLICKED_CHESTS = new HashSet<>();
    /** Loot by entity id, with its chest. */
    private static final Map<Integer, BlockPos> LOOT = new HashMap<>();
    private static Object level;
    private static int generation;

    private SecretDrops() {
    }

    public static void register() {
        ClientEntityEvents.ENTITY_LOAD.register((entity, world) -> onEntity(entity));
    }

    /** A block click of his as it leaves the client. */
    public static void onBlockClick(BlockPos pos) {
        checkRun();
        if (Minecraft.getInstance().level.getBlockState(pos).is(Blocks.CHEST)) {
            CLICKED_CHESTS.add(pos.immutable());
        }
    }

    /** An item that shows beside a chest after his click on it is that chest's loot, however late: he may have left first. */
    static void onEntity(Entity entity) {
        if (CLICKED_CHESTS.isEmpty() || !(entity instanceof ItemEntity)) {
            return;
        }
        checkRun();
        for (BlockPos chest : CLICKED_CHESTS) {
            if (chest.closerToCenterThan(entity.position(), LOOT_RANGE)) {
                LOOT.put(entity.getId(), chest);
                return;
            }
        }
    }

    /** The chest this item came out of: its click counted, so the item is no secret of its own. Null for any other item. */
    public static BlockPos chestOf(int entityId) {
        checkRun();
        return LOOT.get(entityId);
    }

    /** Whether an item has come out of this chest. */
    public static boolean gaveLoot(BlockPos chest) {
        checkRun();
        return LOOT.containsValue(chest);
    }

    private static void checkRun() {
        Object now = Minecraft.getInstance().level;
        int gen = DungeonModel.resetGeneration();
        if (now != level || gen != generation) {
            level = now;
            generation = gen;
            CLICKED_CHESTS.clear();
            LOOT.clear();
        }
    }

    /**
     * Why a picked-up item is no item secret, or null when it is one: an item that is none of the dungeon's secret drops, or one that came out of
     * a chest he opened. An item already gone from his world cannot be told from a Journal or a head, so it is no secret.
     */
    public static String notASecretItem(Entity item) {
        if (item == null) {
            return "its entity is already gone, so it cannot be told from a Journal or a head";
        }
        if (!(item instanceof ItemEntity ie)) {
            return "it is no item (an experience orb or an arrow)";
        }
        String name = net.minecraft.ChatFormatting.stripFormatting(ie.getItem().getHoverName().getString());
        if (!isDungeonItemDrop(name)) {
            return "'" + name + "' is not a dungeon secret item";
        }
        BlockPos chest = chestOf(item.getId());
        return chest == null ? null : "'" + name + "' came out of the chest at " + chest.toShortString();
    }

    /** Hypixel's secret bats carry Skyblock health (100/200/400/800); a vanilla bat - and a Spirit Sceptre's - has 6. */
    public static boolean isSecretBat(net.minecraft.world.entity.ambient.Bat bat) {
        float max = bat.getMaxHealth();
        return max == 100f || max == 200f || max == 400f || max == 800f;
    }

    /** Whether an item with this (formatting-stripped) name is one of the dungeon secret item drops. */
    public static boolean isDungeonItemDrop(String name) {
        return name != null && NAMES.contains(name);
    }
}
