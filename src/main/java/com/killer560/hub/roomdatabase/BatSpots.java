package com.killer560.hub.roomdatabase;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Secret bats the downloaded room data lists away from where Hypixel spawns them (room coords, listed spot then real one,
 * read off bat spawns in real runs). Put right as the data loads, so every feature reads the same spot. Keyed by the
 * listed spot: a spot the data itself corrects no longer matches and is left alone.
 */
final class BatSpots {

    private static final Map<String, int[]> REAL = table(
            "Atlas 5,72,57 6,72,57", "Balcony 4,60,25 3,60,25", "Cathedral 37,74,15 42,78,13", "Cathedral 59,86,3 59,86,2",
            "Chambers 33,84,57 33,83,57", "Deathmite 83,98,26 84,96,25", "Dome 25,75,22 25,73,25", "Doors 46,65,15 48,64,16",
            "Flags 52,77,38 51,74,38", "Gravel 37,91,14 34,92,13", "Knight 6,76,23 6,75,21", "Lava Ravine 12,64,33 13,64,35",
            "Mage 57,83,7 56,84,8", "Market 12,62,47 8,63,47", "Mossy 72,87,11 77,87,9", "Pipes 122,57,19 122,57,18",
            "Pirate 15,63,45 17,62,46", "Pit 9,78,27 8,78,28", "Quartz Knight 29,61,17 27,60,16", "Rails 56,51,11 55,53,11",
            "Ritual 15,86,25 18,88,26", "Sarcophagus 21,70,26 19,71,25", "Slime 14,52,14 15,52,14", "Spikes 2,54,7 2,55,6",
            "Steps 14,75,7 15,76,6", "Supertall 2,72,2 2,73,3", "Temple 2,65,25 3,63,25", "Water 17,67,4 12,67,5",
            "Wizard 25,53,12 22,54,8");

    private BatSpots() {
    }

    private static Map<String, int[]> table(String... lines) {
        Map<String, int[]> out = new HashMap<>();
        for (String line : lines) {
            int real = line.lastIndexOf(' ');
            out.put(line.substring(0, real), Arrays.stream(line.substring(real + 1).split(",")).mapToInt(Integer::parseInt).toArray());
        }
        return out;
    }

    static void fix(RoomEntry room) {
        if (room.secretCoords == null || room.secretCoords.bat == null) return;
        for (RoomEntry.Pos p : room.secretCoords.bat) {
            int[] real = REAL.get(room.name + " " + p.x + "," + p.y + "," + p.z);
            if (real == null) continue;
            p.x = real[0];
            p.y = real[1];
            p.z = real[2];
        }
    }
}
