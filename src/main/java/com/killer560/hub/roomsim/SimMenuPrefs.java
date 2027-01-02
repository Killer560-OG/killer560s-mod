package com.killer560.hub.roomsim;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.terminals.TerminalType;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModPaths;

import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.EnumSet;

/** What the Dungeon Sim menu remembers between opens (list sorts and sim options). The last page is session-only ({@link SimMenuNav}). */
public final class SimMenuPrefs {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");
    private static final Path FILE = ModPaths.config("killer560smod-sim-menu.json");

    /** The Load a Room list's sort keys. */
    public enum RoomSort {
        NAME("Name"), TYPE("Type"), SIZE("Size"), SECRETS("Secrets"), CRYPTS("Crypts"), ROUTES("Routes");

        public final String label;

        RoomSort(String label) {
            this.label = label;
        }
    }

    /** The saved runs' sort keys. */
    public enum RunSort {
        NEWEST("Newest"), OLDEST("Oldest"), SCORE("Best Score"), FASTEST("Fastest"), FLOOR("Floor");

        public final String label;

        RunSort(String label) {
            this.label = label;
        }
    }

    public RoomSort roomSort = RoomSort.NAME;
    public boolean roomDescending = false;
    public RunSort runSort = RunSort.NEWEST;
    /** "All" or a floor key ("F7", "M7"...). */
    public String runFloor = "All";
    /** The Map Designer's Mobs choice: a floor with mobs, Fels, wither doors and keys ({@link SimMobFloor}). Off. */
    public boolean mobs = false;
    /** With Spawn Starred Mobs, a starred mob on a recorded spot spawns as the type and look recorded there ({@link SimMobLooks}). */
    public boolean realMobs = false;
    /** The Watcher and his waves in the floor's Blood room ({@link SimBloodCamp}). */
    public boolean bloodCamp = false;
    /** Standing teammates in a sim, 0-4 ({@link SimTeammates}). */
    public int teammates = 0;
    /** The player's dungeon class in a sim ({@link SimClasses}). */
    public com.killer560.hub.dungeonclass.DungeonClass simClass = com.killer560.hub.dungeonclass.DungeonClass.MAGE;
    /** 1-50, scales the class numbers. */
    public int classLevel = SimClasses.MAX_LEVEL;
    /** In the sim's P3 only his class's terminals, levers and device are his; teammates do the rest. */
    public boolean myClassTerms = false;
    /** Under it: S2's high lever is the Healer's and its terminal 1 the Tank's (off: the other way round). */
    public boolean ee3Heal = false;
    /** Under it: the S3 (i3) and S4 (i4) devices were done by a teammate, whatever class would do them. */
    public boolean i3Done = false;
    public boolean i4Done = false;
    /** Terminal types a sim never deals; never all of them ({@link #setTerminal}). */
    public final EnumSet<TerminalType> termsOff = EnumSet.noneOf(TerminalType.class);
    /** False = a boss leap goes to the class's spot, true = to where the other player stands (single-player always uses spots). */
    public boolean playerLeaps = false;
    /** The one-time "/help" chat hint has been shown. */
    public boolean helpHintShown = false;

    /** The last read or saved prefs, for readers on a tick or at GO (no file read there); {@link #reload} drops it. */
    private static volatile SimMenuPrefs cached;

    private SimMenuPrefs() {
    }

    public static SimMenuPrefs load() {
        SimMenuPrefs p = new SimMenuPrefs();
        JsonObject o = ConfigJson.read(FILE);
        try {
            if (o != null) {
                p.roomSort = ConfigJson.getEnum(o, "roomSort", RoomSort.class, p.roomSort);
                p.roomDescending = ConfigJson.getBool(o, "roomDescending", p.roomDescending);
                p.runSort = ConfigJson.getEnum(o, "runSort", RunSort.class, p.runSort);
                p.runFloor = ConfigJson.getString(o, "runFloor", p.runFloor);
                p.mobs = ConfigJson.getBool(o, "mobs", p.mobs);
                p.realMobs = ConfigJson.getBool(o, "realMobs", p.realMobs);
                p.bloodCamp = ConfigJson.getBool(o, "bloodCamp", p.bloodCamp);
                p.teammates = Math.max(0, Math.min(SimTeammates.MAX, ConfigJson.getInt(o, "teammates", p.teammates)));
                p.simClass = ConfigJson.getEnum(o, "simClass", com.killer560.hub.dungeonclass.DungeonClass.class, p.simClass);
                p.classLevel = Math.max(1, Math.min(SimClasses.MAX_LEVEL, ConfigJson.getInt(o, "classLevel", p.classLevel)));
                p.myClassTerms = ConfigJson.getBool(o, "myClassTerms", p.myClassTerms);
                p.ee3Heal = ConfigJson.getBool(o, "ee3Heal", p.ee3Heal);
                p.i3Done = ConfigJson.getBool(o, "i3Done", p.i3Done);
                p.i4Done = ConfigJson.getBool(o, "i4Done", p.i4Done);
                p.playerLeaps = ConfigJson.getBool(o, "playerLeaps", p.playerLeaps);
                p.helpHintShown = ConfigJson.getBool(o, "helpHintShown", p.helpHintShown);
                if (o.get("termsOff") instanceof JsonArray off) {
                    for (JsonElement e : off) {
                        for (TerminalType type : TerminalType.values()) {
                            if (type.name().equals(e.getAsString())) {
                                p.setTerminal(type, false);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Could not read {}, using the defaults: {}", FILE.getFileName(), e.toString());
        }
        cached = p;
        return p;
    }

    /** The prefs as last read or saved (read once if never). */
    public static SimMenuPrefs cached() {
        SimMenuPrefs p = cached;
        return p != null ? p : load();
    }

    /** A profile was applied: the next {@link #cached} reads the file again. */
    public static void reload() {
        cached = null;
    }

    /** Whether {@code type} is the only one a sim still deals. */
    public boolean lastTerminal(TerminalType type) {
        return !termsOff.contains(type) && termsOff.size() == TerminalType.values().length - 1;
    }

    /** Turns a terminal type on or off; the last one left on stays on. */
    public void setTerminal(TerminalType type, boolean on) {
        if (on) {
            termsOff.remove(type);
        } else if (!lastTerminal(type)) {
            termsOff.add(type);
        }
    }

    public void save() {
        JsonObject o = new JsonObject();
        o.addProperty("roomSort", roomSort.name());
        o.addProperty("roomDescending", roomDescending);
        o.addProperty("runSort", runSort.name());
        o.addProperty("runFloor", runFloor);
        o.addProperty("mobs", mobs);
        o.addProperty("realMobs", realMobs);
        o.addProperty("bloodCamp", bloodCamp);
        o.addProperty("teammates", teammates);
        o.addProperty("simClass", simClass.name());
        o.addProperty("classLevel", classLevel);
        o.addProperty("myClassTerms", myClassTerms);
        o.addProperty("ee3Heal", ee3Heal);
        o.addProperty("i3Done", i3Done);
        o.addProperty("i4Done", i4Done);
        o.addProperty("playerLeaps", playerLeaps);
        o.addProperty("helpHintShown", helpHintShown);
        JsonArray off = new JsonArray();
        termsOff.forEach(type -> off.add(type.name()));
        o.add("termsOff", off);
        cached = this;
        ConfigJson.write(FILE, o);
    }
}
