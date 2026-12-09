package com.killer560.hub.cheatutils;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.secrets.DungeonState;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.wither.WitherBoss;

/**
 * F7/M7 Wither boss detection (Maxor/Storm/Goldor/Necron). The highlighting is Dungeon Mob Highlight's
 * ({@link com.killer560.hub.mobesp.MobEspFeature}); this class only answers "is this the real boss Wither" and "are we
 * in the part of the boss fight where one exists":
 * <ul>
 * <li>A real boss is a {@link WitherBoss} that is NOT invisible and whose invulnerable ticks != 800 (the exact
 * filter - the invisible/800-tick withers are Hypixel's fake display withers).
 * <li>Only in F7/M7 boss, never in P5: P5 starts at the first "[BOSS] Wither King:" line.
 * </ul>
 * Still ticked and fed chat by {@link CheatUtils} (registered on both builds - it holds no cheat behavior).
 */
public final class WitherEspFeature {

    private static boolean witherKingPhase = false;
    /** Boss whose death line was heard: Hypixel can leave the entity alive (1 HP) after it, so no wither counts until the next boss speaks. */
    private static String deadBoss = null;
    private static Object lastLevel = null;

    private WitherEspFeature() {
    }

    /** The real-boss filter: a visible WitherBoss that isn't one of the 800-invulnerable-tick display withers. */
    public static boolean isRealWither(Entity entity) {
        return entity instanceof WitherBoss wither && !wither.isRemoved() && !wither.isInvisible()
                && wither.getInvulnerableTicks() != 800 && deadBoss == null
                // A dying wither (hp 0 or its death animation running) drops out at once.
                && !wither.isDeadOrDying() && wither.deathTime == 0;
    }

    /** F7/M7 boss room, P1-P4 (not the Wither King phase). */
    public static boolean isWitherBossActive(Minecraft client) {
        return client.level != null && client.player != null && DungeonState.isF7OrM7()
                && DungeonModel.isInBoss() && !witherKingPhase;
    }

    /** The boss a [BOSS] line is from, "" for none. */
    private static String speaker(String plain) {
        if (!plain.startsWith("[BOSS] ")) return "";
        int colon = plain.indexOf(':', 7);
        return colon < 0 ? "" : plain.substring(7, colon);
    }

    private static boolean isDeathLine(String plain) {
        return plain.equals("[BOSS] Maxor: I'M TOO YOUNG TO DIE AGAIN!")
                || plain.equals("[BOSS] Storm: I should have known that I stood no chance.")
                || plain.startsWith("[BOSS] Goldor: You have done it, you destroyed the factory")
                || plain.startsWith("[BOSS] Necron: All this, for nothing");
    }

    static void onChat(String plain) {
        if (isDeathLine(plain)) {
            deadBoss = speaker(plain);
        } else if (deadBoss != null && !speaker(plain).isEmpty() && !speaker(plain).equals(deadBoss)) {
            deadBoss = null;
        }
        if ((plain.startsWith("[BOSS] Wither King:") || plain.startsWith("[BOSS] The Wither King:")) && !witherKingPhase) {
            witherKingPhase = true;
            CheatUtils.LOGGER.info("[WitherEsp] Wither King phase started (P5): boss Wither detection off tick={}",
                    com.killer560.hub.util.SessionRecorderSink.tick());
        }
    }

    static void tick(Minecraft client) {
        if (client.level != lastLevel) {
            if (witherKingPhase) {
                CheatUtils.LOGGER.info("[WitherEsp] world change: Wither King phase cleared");
            }
            lastLevel = client.level;
            witherKingPhase = false;
            deadBoss = null;
        }
    }
}
