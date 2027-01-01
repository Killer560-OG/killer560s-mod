package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import org.slf4j.Logger;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How often an automated click may land with full damage: the held weapon's attack cooldown.
 * <p>
 * killer560, 2026-10-15: "limit it to only be able to attack as fast as their attack speed allows them to." On Hypixel
 * a melee hit leaves the mob invulnerable for {@code round(10 / (1 + AS/100))} ticks (AS = the Attack Speed stat, 0-100;
 * a shortbow's shot cooldown is the same with {@code ceil}) - hypixelskyblock.minecraft.wiki/w/Attack_Speed, read
 * 2026-10-15, the same formulas {@code roomsim/SimAttackSpeed} uses. A hit inside that window does nothing, so a click
 * faster than it is wasted and not something a player gains by. Off Hypixel the vanilla cooldown applies: a click
 * before {@code getCurrentItemAttackStrengthDelay()} ticks does reduced damage.
 * <p>
 * Where Attack Speed comes from (atkspeed-1103; killer560, 2026-11-03: "The weapon shouldn't be on cooldown that long I
 * don't think. Have it read attack speed. Most of the time they will be at max attack speed. Don't ignore it but fire it
 * as soon as possible"): the tab list's stats line ("Attack Speed: ⚔45", the Stats widget and the dungeon's Skills and
 * Stats widget; on newer Hypixel the icon is a private-use glyph), the same source the SkyblockStat reads. The
 * last value seen there is remembered for the session, so a tab list without the widget (a dungeon's early tab, a
 * reconnect) keeps it. With no reading at all he is taken to be at the cap ({@link #MAX_ATTACK_SPEED}, 5 ticks): most
 * players are, and on Hypixel the window is the HIT MOB's immunity (the wiki: Attack Speed works "by reducing the damage
 * immunity frames of the entity hit"), so a click 5 ticks after a hit can only be wasted on that same mob when he is
 * slower - the click 5 ticks later still lands no later than a 10-tick wait would have. Guessing slow instead cost every
 * mob that appeared inside the 10 ticks its first-tick hit (nmflake-1103). The old fallback, summing the held item's and
 * armor's "Attack Speed: +N%" lore lines, could only read low (it misses pets - Golden Dragon +50, Griffin +25 - and
 * anything not worn), so it is gone.
 */
public final class AttackCooldown {

    /** Hypixel's normal Attack Speed cap (Thermodynamic armor's 150 is not assumed). */
    public static final int MAX_ATTACK_SPEED = 100;
    private static final Logger LOGGER = ModLog.get("killer560smod-attackcooldown");
    /** " Attack Speed: ⚔45", "Attack Speed: 100", a private-use icon glyph, "45.5"; at most two icon characters. */
    private static final Pattern TAB = Pattern.compile(
            "^\\s*Attack Speed: [^\\d\\s]{0,2}\\s?(\\d{1,3})(?:\\.\\d{1,2})?%?(?:\\s.{0,24})?$");
    /** The last tab reading, or -1; cleared with the server (a new login can have another profile). */
    private static int remembered = -1;
    private static Object rememberedFor;
    private static String lastSource = "none";
    private static int lastLogged = Integer.MIN_VALUE;

    private AttackCooldown() {
    }

    /** Ticks that must pass between two clicks for each to do full damage with what he holds now. At least 1. */
    public static int intervalTicks(Minecraft client) {
        if (client.player == null) return 10;
        if (onHypixel(client)) return hypixelTicks(attackSpeed(client), isShortbow(client.player.getMainHandItem()));
        return Math.max(1, (int) Math.ceil(client.player.getCurrentItemAttackStrengthDelay() - 1e-4));
    }

    /** Hypixel: {@code round(10 / (1 + AS/100))} for a melee hit, {@code ceil} for a shortbow's shot. */
    public static int hypixelTicks(int attackSpeed, boolean shortbow) {
        double t = 10.0 / (1.0 + Math.max(0, Math.min(MAX_ATTACK_SPEED, attackSpeed)) / 100.0);
        return Math.max(1, (int) (shortbow ? Math.ceil(t - 1e-9) : Math.round(t)));
    }

    /** Ticks from a melee hit to the next one on the SAME mob that counts: its immunity at his Attack Speed, on Hypixel a tick more, as for {@link #shotTicks}. */
    public static int sameMobTicks(Minecraft client) {
        return hypixelTicks(attackSpeed(client), false) + (onHypixel(client) ? 1 : 0);
    }

    public static boolean onHypixel(Minecraft client) {
        var server = client.getCurrentServer();
        return server != null && server.ip != null && server.ip.toLowerCase(Locale.ROOT).contains("hypixel.net");
    }

    /** alpha.hypixel.net, whose server and game data differ from main's in places. */
    public static boolean isAlpha(String address) {
        return address != null && address.toLowerCase(Locale.ROOT).contains("alpha.hypixel.net");
    }

    /** Longest shot cooldown there is: the Spirit Shortbow's base 15 ticks at 0 Attack Speed (plus the back-off). */
    private static final int SHOT_SKIP_TICKS = 15 + 4;
    private static final int MAX_BACKOFF = 4;
    /** Extra ticks learned from shots that made no arrow: a wrong read never jams (shotFired / shotReady). */
    private static int backoff;
    
    /**
     * Ticks between two shortbow shots for the held bow at his CURRENT Attack Speed ({@code ceil(base / (1 + AS/100))},
     * base 10, the Spirit Shortbow 15: hypixelskyblock.minecraft.wiki/w/Attack_Speed), plus what shots without an arrow
     * taught. Off Hypixel the same formula applies (a test server has no tab stat: the cap).
     */
    public static int shotTicks(Minecraft client) {
        return shotTicks(client, client.player == null ? ItemStack.EMPTY : client.player.getMainHandItem());
    }

    /** The same for a shortbow that may not be in hand. */
    public static int shotTicks(Minecraft client, ItemStack bow) {
        boolean spirit = bow.getHoverName().getString().contains("Spirit");
        // Nothing on top on Hypixel: the server takes a shot sent exactly this long after the one before (154 of 155 recorded).
        return shotTicks(attackSpeed(client), spirit) + backoff;
    }

    /** The shot cooldown alone: {@code ceil(base / (1 + AS/100))}, base 10 (Spirit Shortbow 15), AS 0-100. */
    public static int shotTicks(int attackSpeed, boolean spirit) {
        return Math.max(1, (int) Math.ceil((spirit ? 15.0 : 10.0) / (1.0 + clamp(attackSpeed) / 100.0) - 1e-9));
    }

    /**
     * True when {@code sinceMs} since his last shot is at least {@link #shotTicks}. Also learns: a shot that showed no
     * arrow within 2-6 ticks adds a tick to the interval (up to 4), one that did takes one off. Never fires faster.
     */
    public static boolean shotReady(Minecraft client, long sinceMs) {
        return sinceMs >= SHOT_SKIP_TICKS * 50L || sinceMs >= shotTicks(client) * 50L;
    }

    /** A shot whose arrow has not shown yet ({@code expired}: judged as no arrow, kept in case the arrow is only late). */
    private static final class Shot {
        final long tick, mark;
        final Vec3 eye, look;
        boolean expired;

        Shot(long tick, long mark, Vec3 eye, Vec3 look) {
            this.tick = tick;
            this.mark = mark;
            this.eye = eye;
            this.look = look;
        }
    }

    private static final java.util.ArrayDeque<Shot> PENDING = new java.util.ArrayDeque<>();
    /** The ways this tick's arrows flew: the Terminator's three are one shot's. */
    private static final java.util.List<Vec3> CREDITED = new java.util.ArrayList<>(2);
    private static long creditedTick;
    /** Ticks an arrow may take on a server with no lag and no ping (the sim's is 3), before ping and server stalls are added. */
    private static final int ARROW_BASE_TICKS = 5;
    /** An arrow flies where the shot looked: within about 14 degrees (the Terminator's side arrows are 5 off). */
    private static final double SAME_WAY = 0.97;

    /** Call when a shot went out this tick. */
    public static void shotFired(Minecraft client) {
        if (client.player == null) return;
        fire(ActionGate.currentTick(), ServerLag.mark(), client.player.getEyePosition(), client.player.getLookAngle());
    }

    public static void fire(long tick, long mark, Vec3 eye, Vec3 look) {
        if (PENDING.size() >= 8) PENDING.pollFirst();
        PENDING.addLast(new Shot(tick, mark, eye, look));
    }

    /** True while a shot waits for its arrow: the ping tracker keeps measuring then. */
    public static boolean shotsPending() {
        return !PENDING.isEmpty();
    }

    public static int backoffTicks() {
        return backoff;
    }

    /** Per tick: the deadlines of the shots still without an arrow. */
    public static void learnFromShot(Minecraft client) {
        if (!PENDING.isEmpty() && client.player != null) {
            step(ActionGate.currentTick(), PingTracker.automationMsLagFree(), ServerLag::ticksSince, ServerLag.stalled());
        }
    }

    /**
     * An arrow came into the world: matched by direction to a shot from near there, one verdict per volley. Heard as it is
     * added, since the arrow that kills a close blaze is removed again in the same tick and a look at the world misses it.
     */
    public static void arrowAdded(AbstractArrow arrow) {
        Quiver.arrowSeen(arrow);
        Shot s = PENDING.peekFirst();
        if (s == null || !arrow.position().closerThan(s.eye, 20)) return;
        Vec3 dir = arrow.getDeltaMovement();
        if (dir.lengthSqr() < 1.0E-6) dir = arrow.position().subtract(s.eye); // a spawn that names no speed
        dir = dir.normalize();
        if (creditedTick != ActionGate.currentTick()) {
            creditedTick = ActionGate.currentTick();
            CREDITED.clear();
        }
        for (Vec3 d : CREDITED) if (d.dot(dir) >= SAME_WAY) return;
        CREDITED.add(dir);
        credit(dir);
    }

    /**
     * An arrow flying along {@code dir} appeared: it belongs to the oldest shot that has not run out of time and was aimed
     * that way, else (a late one) to the oldest shot already judged that was aimed that way, which takes its verdict back.
     * An arrow no shot was aimed along is nobody's.
     */
    public static void credit(Vec3 dir) {
        for (int pass = 0; pass < 2; pass++) {
            for (java.util.Iterator<Shot> it = PENDING.iterator(); it.hasNext(); ) {
                Shot s = it.next();
                if (s.expired == (pass == 1) && (s.look == null || s.look.dot(dir) >= SAME_WAY)) {
                    it.remove();
                    if (pass == 1) {
                        backoff = Math.max(0, backoff - 1); // a late arrow takes back its own shot's verdict, nothing more
                    } else {
                        judge(true);
                    }
                    return;
                }
            }
        }
    }

    /**
     * One tick of deadlines. The server's arrow comes a round trip plus the server's ticks after the shot, so a shot is
     * judged "no arrow" only after {@code ARROW_BASE_TICKS + ping + the server's stalls since the shot}, never while the
     * server is stalled right now, and never when a stall hit that shot (its arrow may be in the burst after the stall).
     */
    public static void step(long now, int pingMs, java.util.function.LongToIntFunction lagSince, boolean stalled) {
        for (java.util.Iterator<Shot> it = PENDING.iterator(); it.hasNext(); ) {
            Shot s = it.next();
            long age = now - s.tick;
            long deadline = ARROW_BASE_TICKS + (Math.max(0, pingMs) + 49) / 50 + lagSince.applyAsInt(s.mark);
            if (!s.expired && age > deadline) {
                if (stalled) continue;
                if (lagSince.applyAsInt(s.mark) > 0) {
                    it.remove();
                    continue;
                }
                judge(false);
                s.expired = true;
            } else if (s.expired && age > deadline + 20) {
                it.remove();
            }
        }
    }

    /** Arrows in a row since the last refused shot. */
    private static int streak;
    /** Arrows in a row that bring one learned tick back: one arrow each undid the last miss's tick and the next shot missed again. */
    private static final int RECOVER_STREAK = 4;

    private static void judge(boolean arrow) {
        Quiver.shot(arrow);
        streak = arrow ? streak + 1 : 0;
        if (!arrow) {
            backoff = Math.min(MAX_BACKOFF, backoff + 1);
        } else if (streak >= RECOVER_STREAK) {
            backoff = Math.max(0, backoff - 1);
            streak = 0;
        }
        if (!arrow) LOGGER.info("[AttackCooldown] shot made no arrow: shot interval now +{} tick(s)", backoff);
    }

    /** His Attack Speed stat, 0-100: the tab list now, else the last tab reading, else the cap (see the class doc). */
    public static int attackSpeed(Minecraft client) {
        Object conn = client.getConnection();
        if (conn != rememberedFor) {
            rememberedFor = conn;
            remembered = -1;
        }
        int live = -1;
        if (client.getConnection() != null) {
            for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
                int v = parseTabLine(TabText.plain(info));
                if (v >= 0) {
                    live = v;
                    break;
                }
            }
        }
        int as;
        String source;
        if (live >= 0) {
            remembered = live;
            as = live;
            source = "tab list";
        } else if (remembered >= 0) {
            as = remembered;
            source = "last tab reading";
        } else {
            as = MAX_ATTACK_SPEED;
            source = "not shown, taken as the cap";
        }
        lastSource = source;
        if (as != lastLogged) {
            lastLogged = as;
            LOGGER.info("[AttackCooldown] Attack Speed {} ({}): {} ticks between hits", as, source, hypixelTicks(as, false));
        }
        return as;
    }

    /** One tab line's Attack Speed, 0-100, or -1 when the line is not the stat. */
    public static int parseTabLine(String line) {
        if (line == null) return -1;
        Matcher m = TAB.matcher(ChatObserver.stripCodes(line));
        if (!m.matches()) return -1;
        try {
            return clamp(Integer.parseInt(m.group(1)));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Where the last {@link #attackSpeed} came from (testkit, logging). */
    public static String attackSpeedSource() { return lastSource; }

    /** A Hypixel shortbow says so in its lore ("Shortbow: Instantly shoots!"). */
    public static boolean isShortbow(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) return false;
        for (Component line : lore.lines()) {
            if (ChatObserver.stripCodes(line.getString()).trim().startsWith("Shortbow: ")) return true;
        }
        return false;
    }

    private static int clamp(int as) { return Math.max(0, Math.min(MAX_ATTACK_SPEED, as)); }
}
