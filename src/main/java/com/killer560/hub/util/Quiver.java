package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.regex.Pattern;

/**
 * Whether he is out of arrows, for the autos that shoot and the planner that sends him to them: Hypixel's own lines, or
 * shot after shot with no arrow (a quiver empty from the start says nothing).
 */
public final class Quiver {

    private static final Logger LOGGER = ModLog.get("killer560smod-autopuzzles");
    private static final Pattern EMPTY = Pattern.compile(
            "QUIVER! You have run out of .+|Your quiver is now completely empty!|Cleared your quiver!");
    private static final Pattern FILLED = Pattern.compile(
            "QUIVER! You only have [\\d,]+ .+ left!|You(?:'ve)? (?:filled your quiver|added .+ to your quiver).*");
    /** Shots in a row with no arrow that mean there is none. */
    private static final int SILENT_SHOTS = 12;
    /** The last arrow's own packet may follow the line that says there are no more. */
    private static final long LAST_ARROW_TICKS = 40;

    private static boolean empty;
    private static long since;
    private static int silent;
    private static String told;

    private Quiver() {
    }

    public static boolean empty() {
        return empty;
    }

    /** True while there are no arrows; {@code who} says so in chat once per spell. */
    public static boolean stops(String who) {
        if (empty && told == null) {
            told = who;
            ModChat.send(who, ModChat.text("no arrows left."));
        }
        return empty;
    }

    public static void onChat(String line) {
        if (EMPTY.matcher(line).matches()) {
            set("chat: " + line);
        } else if (FILLED.matcher(line).matches()) {
            clear("chat: " + line);
        }
    }

    /** One automated shot's verdict ({@link AttackCooldown}). */
    static void shot(boolean arrow) {
        silent = arrow ? 0 : silent + 1;
        if (silent >= SILENT_SHOTS) {
            set(silent + " shots in a row made no arrow");
        }
    }

    /** An arrow leaving his own eye along his look: he has some again. */
    static void arrowSeen(AbstractArrow arrow) {
        Minecraft client = Minecraft.getInstance();
        if (!empty || client.player == null || ActionGate.currentTick() - since < LAST_ARROW_TICKS
                || !arrow.position().closerThan(client.player.getEyePosition(), 3)) {
            return;
        }
        Vec3 way = arrow.getDeltaMovement();
        if (way.lengthSqr() > 1.0E-6 && way.normalize().dot(client.player.getLookAngle()) > 0.97) {
            clear("an arrow of his was seen");
        }
    }

    public static void clear(String why) {
        silent = 0;
        told = null;
        if (empty) {
            empty = false;
            LOGGER.info("[Quiver] arrows again ({})", why);
        }
    }

    private static void set(String why) {
        if (!empty) {
            empty = true;
            since = ActionGate.currentTick();
            LOGGER.info("[Quiver] no arrows left ({})", why);
        }
    }
}
