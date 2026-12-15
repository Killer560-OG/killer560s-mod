package com.killer560.hub.secretwaypoints;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ModChat;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.List;

/**
 * {@code /route}: the player's own Secret Routes, plain waypoints only (no etherwarp, mine or click steps).
 * {@code /route add <name>} puts a waypoint at your feet in the room you stand in; the points are joined in the order added.
 */
public final class SecretRoutesCommand {

    public static final String FEATURE = "Secret Routes";

    private SecretRoutesCommand() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                com.killer560.hub.util.CommandTreeRefresh.gated(ClientCommands.literal("route")
                        .executes(c -> run(() -> help()))
                        .then(ClientCommands.literal("add")
                                .executes(c -> run(() -> add("")))
                                .then(ClientCommands.argument("name", StringArgumentType.greedyString())
                                        .executes(c -> run(() -> add(StringArgumentType.getString(c, "name"))))))
                        .then(ClientCommands.literal("undo").executes(c -> run(() -> remove(-1))))
                        .then(ClientCommands.literal("remove")
                                .executes(c -> run(() -> remove(-1)))
                                .then(ClientCommands.argument("n", IntegerArgumentType.integer(1))
                                        .executes(c -> run(() -> remove(IntegerArgumentType.getInteger(c, "n") - 1)))))
                        .then(ClientCommands.literal("list").executes(c -> run(() -> list())))
                        .then(ClientCommands.literal("clear").executes(c -> run(() -> clear()))), () -> SecretWaypointsConfig.getInstance().isCommunityRoutes())));
    }

    private static int run(Runnable r) {
        if (!SecretWaypointsConfig.getInstance().isCommunityRoutes()) {
            ModChat.send(FEATURE, ModChat.text("Secret Routes is off. Turn it on in the menu first."));
            return 0;
        }
        r.run();
        return 1;
    }

    private static void help() {
        ModChat.send(FEATURE, ModChat.dim("/route add <name>"), ModChat.text(" puts a waypoint where you stand, "),
                ModChat.dim("/route undo"), ModChat.text(", "), ModChat.dim("/route remove <n>"), ModChat.text(", "),
                ModChat.dim("/route list"), ModChat.text(", "), ModChat.dim("/route clear"), ModChat.text(" for this room."));
    }

    private static String room() {
        RoomEntry e = DungeonState.isInDungeon() ? DungeonModel.currentRoomEntry() : null;
        if (e == null || e.name == null) {
            ModChat.send(FEATURE, ModChat.bad("Stand in a dungeon room the map has identified first."));
            return null;
        }
        return e.name;
    }

    private static void changed() {
        SecretWaypointsFeature.invalidateCache();
    }

    private static void add(String name) {
        String room = room();
        int[] cr = room == null ? null : DungeonModel.currentRoomClayAndRotation();
        Minecraft mc = Minecraft.getInstance();
        if (room == null || mc.player == null) return;
        if (cr == null) {
            ModChat.send(FEATURE, ModChat.bad("This room's position is not known yet, try again in a moment."));
            return;
        }
        BlockPos at = mc.player.blockPosition();
        RoomEntry.Pos rel = RoomDatabase.toRelativeCoord(at, cr[0], cr[1], cr[2]);
        int shift = DungeonState.simYOffset();
        if (!OwnRoutes.add(room, new OwnRoutes.Point(rel.x, rel.y - shift, rel.z, name))) {
            ModChat.send(FEATURE, ModChat.bad("This route is full (" + OwnRoutes.MAX_POINTS + " waypoints)."));
            return;
        }
        changed();
        List<OwnRoutes.Point> l = OwnRoutes.forRoom(room);
        ModChat.send(FEATURE, ModChat.text("Waypoint " + l.size() + " added in "), ModChat.value(room), ModChat.text("."));
    }

    private static void remove(int index) {
        String room = room();
        if (room == null) return;
        OwnRoutes.Point p = OwnRoutes.remove(room, index);
        if (p == null) {
            ModChat.send(FEATURE, ModChat.bad("No such waypoint in " + room + ". See /route list."));
            return;
        }
        changed();
        ModChat.send(FEATURE, ModChat.text("Removed " + (p.name().isEmpty() ? "a waypoint" : p.name()) + " from "), ModChat.value(room), ModChat.text("."));
    }

    private static void list() {
        String room = room();
        if (room == null) return;
        List<OwnRoutes.Point> l = OwnRoutes.forRoom(room);
        if (l == null) {
            ModChat.send(FEATURE, ModChat.text("No own route in " + room + ". "), ModChat.dim("/route add <name>"), ModChat.text(" starts one."));
            return;
        }
        ModChat.send(FEATURE, ModChat.value(room), ModChat.text(": " + l.size() + " waypoints"));
        for (int i = 0; i < l.size(); i++) {
            OwnRoutes.Point p = l.get(i);
            ModChat.send(FEATURE, ModChat.dim((i + 1) + ". "), ModChat.text(p.name().isEmpty() ? "(no name)" : p.name()));
        }
    }

    private static void clear() {
        String room = room();
        if (room == null) return;
        int n = OwnRoutes.clear(room);
        changed();
        ModChat.send(FEATURE, ModChat.text(n == 0 ? "No own route in " + room + "." : "Cleared " + n + " waypoints in "
                + room + "."));
    }
}
