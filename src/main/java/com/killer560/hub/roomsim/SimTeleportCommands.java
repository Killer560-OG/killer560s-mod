package com.killer560.hub.roomsim;

import com.killer560.hub.bosssim.BossSpots;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ModChat;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Getting around inside the dungeon sim: {@code /goto <room>} (also {@code /tpto}) and {@code /c <blocks>}.
 *
 * <p>Every command is gated with {@code requires(...)}, not merely guarded in the body: a client command claims its
 * NAME globally, so an ungated {@code /c} would swallow whatever Hypixel does with that name. Outside the sim the
 * command does not exist, does not tab-complete, and the server's own still runs.
 *
 * <p>These may write positions, and nothing outside {@code roomsim} may copy them: the "never write position" rule is
 * about a server that is not ours, while in the sim the "server" is the client's own integrated server. The gate on
 * {@link SimState#canAct} (singleplayer server AND no connected server) is the single safety boundary of this package;
 * outside it this pattern is a ban.
 */
public final class SimTeleportCommands {

    /** The furthest a single clip may move him: the grid is about 350 blocks across, and a bound stops a typo ({@code /c 100000}) loading far chunks. */
    private static final double MAX_CLIP = 512.0;

    private SimTeleportCommands() {
    }

    /** Call once from {@code Killer560ModClient#onInitializeClient}, alongside the other sim registrations. */
    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> {
            // Registered twice, as /goto and /tpto: the same node built twice, not a redirect, which does not tab-complete its argument reliably.
            for (String name : new String[]{"goto", "tpto", "warp"}) {
                dispatcher.register(ClientCommands.literal(name)
                        .requires(src -> SimState.canAct(Minecraft.getInstance()))
                        .then(ClientCommands.argument("room", StringArgumentType.greedyString())
                                // Greedy, because room names have spaces ("Higher Blaze").
                                .suggests((ctx, builder) -> suggestRooms(builder))
                                .executes(ctx -> goTo(Minecraft.getInstance(),
                                        StringArgumentType.getString(ctx, "room"))))
                        .executes(ctx -> {
                            ModChat.send("Sim", ModChat.dim("/" + name + " <room> - rooms on this floor: "
                                    + String.join(", ", roomNames())));
                            return 1;
                        }));
            }
            dispatcher.register(ClientCommands.literal("c")
                    .requires(src -> SimState.canAct(Minecraft.getInstance()))
                    .then(ClientCommands.argument("blocks",
                                    DoubleArgumentType.doubleArg(-MAX_CLIP, MAX_CLIP))
                            .executes(ctx -> clip(Minecraft.getInstance(),
                                    DoubleArgumentType.getDouble(ctx, "blocks"))))
                    .executes(ctx -> {
                        ModChat.send("Sim", ModChat.dim("/c <blocks> - clip along your look vector, "
                                + "negative goes backward"));
                        return 1;
                    }));
        });
    }


    /**
     * The distinct rooms on the floor he is standing in, in paste order: from {@link SimRoomIndex}, not the whole
     * library, so a completion can always be executed. A {@link LinkedHashSet} keeps paste order and drops a second
     * placement of the same template.
     */
    private static List<String> roomNames() {
        if (inBoss()) return BossSpots.names();
        Set<String> out = new LinkedHashSet<>();
        for (SimRoomIndex.Placed p : SimRoomIndex.placed()) {
            if (p.name() != null && !p.name().isBlank()) {
                out.add(p.name());
            }
        }
        return new ArrayList<>(out);
    }

    /**
     * Completion for the room argument: PREFIX matches first, then any substring (a greedy argument hands the matcher
     * everything typed, so "bla" must find "Higher Blaze"). {@code builder.getRemaining()} is the rest of the line, so
     * a half-typed second word still matches and the suggestion replaces the whole argument.
     */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions>
            suggestRooms(com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
        List<String> names = roomNames();
        List<String> ordered = new ArrayList<>();
        for (String n : names) {
            if (n.toLowerCase(Locale.ROOT).startsWith(typed)) {
                ordered.add(n);
            }
        }
        for (String n : names) {
            if (!ordered.contains(n) && n.toLowerCase(Locale.ROOT).contains(typed)) {
                ordered.add(n);
            }
        }
        // suggest() directly rather than SharedSuggestionProvider.suggest(...), which re-filters on prefix and drops the substring matches.
        for (String n : ordered) {
            builder.suggest(n);
        }
        return builder.buildFuture();
    }


    /**
     * Puts him in the named room on the current floor. The landing spot comes from {@link SimBuilder#snapPlayerTo} (a
     * solid block with two blocks of air on it, as an etherwarp needs), the same as a single-room build; a second copy of
     * that scan would be a second place for its past bugs to return.
     */
    private static int goTo(Minecraft client, String wanted) {
        if (!SimState.canAct(client)) {
            ModChat.send("Sim", ModChat.text("Only works inside the sim."));
            return 1;
        }
        var server = client.getSingleplayerServer();
        if (server == null) return 1;
        if (inBoss()) return goToSpot(client, server, wanted);
        List<SimRoomIndex.Placed> placed = SimRoomIndex.placed();
        if (placed.isEmpty()) {
            ModChat.send("Sim", ModChat.dim("No floor is loaded yet - nothing to go to."));
            return 1;
        }
        SimRoomIndex.Placed target = resolve(placed, wanted);
        if (target == null) {
            ModChat.send("Sim", ModChat.text("No room called "), ModChat.value(wanted),
                    ModChat.dim(" on this floor. Rooms: " + String.join(", ", roomNames())));
            return 1;
        }
        var player = client.player;
        if (player == null) return 1;
        var uuid = player.getUUID();
        RoomLibrary.Room room = RoomLibrary.get(target.name());
        String name = target.name();
        // gridX/gridZ is the room's top-left cell, which every build path snaps to, so a multi-tile room lands in the same
        // corner as when built alone. The ROOM is handed over too, so /goto lands where that room wants him (the same table
        // a single-room build uses).
        //
        // ON THE SERVER THREAD: snapPlayerTo scans the ServerLevel's columns, and reading it from the render thread raced
        // the server's writes and could deadlock on a synchronous chunk load. Fire and forget: the render thread never waits.
        server.execute(() -> {
            SimBuilder.snapPlayerTo(uuid, server.overworld(), target.gridX(), target.gridZ(), room);
            ModChat.send("Sim", ModChat.text("Teleported to "), ModChat.value(name));
        });
        return 1;
    }

    /** The F7 boss fight is on in the sim: {@code /tpto} then takes the boss spots instead of rooms. */
    private static boolean inBoss() {
        return DungeonState.isSimBoss();
    }

    /** A boss spot, landed the way every other sim landing is ({@code BossFight.teleportAll} -> SimArrival.place). */
    private static int goToSpot(Minecraft client, net.minecraft.server.MinecraftServer server, String wanted) {
        String spot = BossSpots.resolve(wanted);
        if (spot == null) {
            ModChat.send("Sim", ModChat.text("No boss spot called "), ModChat.value(wanted),
                    ModChat.dim(". Spots: " + String.join(", ", BossSpots.names())));
            return 1;
        }
        var uuid = client.player == null ? null : client.player.getUUID();
        if (uuid == null) return 1;
        server.execute(() -> {
            var sp = server.getPlayerList().getPlayer(uuid);
            if (sp == null) return;
            var landing = BossSpots.landing(server.overworld(), spot);
            SimArrival.place(sp, server.overworld(), landing.at().x, landing.at().y, landing.at().z, landing.yaw(), 0f);
            ModChat.send("Sim", ModChat.text("Teleported to "), ModChat.value(spot));
        });
        return 1;
    }

    /** Which placed room he meant: exact name (case-insensitive), then a unique prefix, then a unique substring; ambiguity is REFUSED rather than guessed. */
    static SimRoomIndex.Placed resolve(List<SimRoomIndex.Placed> placed, String wanted) {
        String want = wanted == null ? "" : wanted.trim().toLowerCase(Locale.ROOT);
        if (want.isEmpty()) return null;
        for (SimRoomIndex.Placed p : placed) {
            if (p.name() != null && p.name().toLowerCase(Locale.ROOT).equals(want)) return p;
        }
        SimRoomIndex.Placed prefix = unique(placed, want, true);
        return prefix != null ? prefix : unique(placed, want, false);
    }

    /** The one placed room whose name prefixes/contains {@code want}, or null when none or several do. */
    private static SimRoomIndex.Placed unique(List<SimRoomIndex.Placed> placed, String want, boolean asPrefix) {
        SimRoomIndex.Placed hit = null;
        for (SimRoomIndex.Placed p : placed) {
            if (p.name() == null) continue;
            String lower = p.name().toLowerCase(Locale.ROOT);
            boolean matches = asPrefix ? lower.startsWith(want) : lower.contains(want);
            if (!matches) continue;
            // Two PLACEMENTS of the same template are not an ambiguity (refusing would make a duplicated room unreachable).
            if (hit != null && !hit.name().equalsIgnoreCase(p.name())) return null;
            if (hit == null) {
                hit = p;
            }
        }
        return hit;
    }


    /**
     * Moves him {@code blocks} along the direction he is looking (negative goes backward). No collision walk: it goes
     * through whatever is in the way. The y is clamped into the world.
     */
    private static int clip(Minecraft client, double blocks) {
        if (!SimState.canAct(client) || client.player == null) {
            ModChat.send("Sim", ModChat.text("Only works inside the sim."));
            return 1;
        }
        var server = client.getSingleplayerServer();
        if (server == null) return 1;
        Vec3 look = client.player.getLookAngle();
        Vec3 from = client.player.position();
        double x = from.x + look.x * blocks;
        double z = from.z + look.z * blocks;
        double rawY = from.y + look.y * blocks;
        float yaw = client.player.getYRot();
        float pitch = client.player.getXRot();
        var uuid = client.player.getUUID();
        // Server thread, and the SERVER's copy of the player: moving only the client entity is a desync the next tick undoes. An empty relative set keeps yaw and pitch.
        server.execute(() -> {
            ServerPlayer sp = server.getPlayerList().getPlayer(uuid);
            if (sp == null) return;
            // Cast rather than serverLevel(), which ServerPlayer lacks in 26.1.2; its level is always a ServerLevel.
            ServerLevel level = (ServerLevel) sp.level();
            // The level's height read here, on its own thread, like everything else about the server's world.
            double y = Math.max(level.getMinY() + 1, Math.min(level.getMaxY() - 2, rawY));
            sp.teleportTo(level, x, y, z, Set.<Relative>of(), yaw, pitch, false);
            if (y != rawY) {
                ModChat.send("Sim", ModChat.text("Clipped "), ModChat.value(format(blocks)),
                        ModChat.dim(" block(s) - height clamped to the world"));
            }
        });
        return 1;
    }

    /** "4" rather than "4.0" for a whole number, which is what he will nearly always type. */
    private static String format(double blocks) {
        return blocks == Math.rint(blocks)
                ? String.valueOf((long) blocks)
                : String.valueOf(blocks);
    }
}
