package com.killer560.hub.secrets;

import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.AbstractSkullBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** Which secrets a clicker acts for (Secret Triggerbot, Left Click Opens Secrets); levers are chosen for rooms and boss apart. */
public final class SecretTypes {

    public boolean chests = true;
    public boolean essence = true;
    public boolean redstoneKey = true;
    public boolean leversInRooms = true;
    public boolean leversInBoss;

    public SecretTypes(boolean leversInBoss) {
        this.leversInBoss = leversInBoss;
    }

    public void load(JsonObject obj) {
        chests = ConfigJson.getBool(obj, "chests", chests);
        essence = ConfigJson.getBool(obj, "essence", essence);
        redstoneKey = ConfigJson.getBool(obj, "redstoneKey", redstoneKey);
        leversInRooms = ConfigJson.getBool(obj, "leversInRooms", leversInRooms);
        leversInBoss = ConfigJson.getBool(obj, "leversInBoss", leversInBoss);
    }

    public void save(JsonObject obj) {
        obj.addProperty("chests", chests);
        obj.addProperty("essence", essence);
        obj.addProperty("redstoneKey", redstoneKey);
        obj.addProperty("leversInRooms", leversInRooms);
        obj.addProperty("leversInBoss", leversInBoss);
    }

    /** Whether the block at {@code pos} is a secret of a type that is switched on. */
    public boolean allows(BlockGetter level, BlockPos pos, boolean inBoss) {
        Block block = level.getBlockState(pos).getBlock();
        if (block == Blocks.CHEST || block == Blocks.TRAPPED_CHEST) {
            return chests;
        }
        if (block == Blocks.LEVER) {
            return inBoss ? leversInBoss : leversInRooms;
        }
        return block instanceof AbstractSkullBlock && (essence && SecretsFeature.isWitherEssence(level, pos)
                || redstoneKey && SecretsFeature.isRedstoneKey(level, pos));
    }
}
