package com.killer560.hub.dungeonclass;

import java.util.List;
import java.util.Map;

/**
 * The saved party data {@link ClassOverrides} and the party tracker read: manual class picks, the class he last selected
 * and the leap menu's last order. The Leap Order keeps it in its own file; without it nothing is saved.
 */
public interface PartyStore {
    DungeonClass pickOf(String ign);

    boolean hasPick(String ign);

    /** Sets (or with null clears) a pick and saves. @return true when stored. */
    boolean setPick(String ign, DungeonClass cls);

    boolean clearPick(String ign);

    void clearAllPicks();

    Map<String, DungeonClass> allPicks();

    DungeonClass lastSelectedClass();

    /** Saves when it changed. */
    void setLastSelectedClass(DungeonClass cls);

    List<String> lastLeapOrder();

    /** Saves when it changed. */
    void setLastLeapOrder(List<String> namesInSlotOrder);

    /** He left the party: his own pick and the leap layout reset. */
    void resetForLeftParty();

    PartyStore NONE = new PartyStore() {
        @Override public DungeonClass pickOf(String ign) { return null; }
        @Override public boolean hasPick(String ign) { return false; }
        @Override public boolean setPick(String ign, DungeonClass cls) { return false; }
        @Override public boolean clearPick(String ign) { return false; }
        @Override public void clearAllPicks() { }
        @Override public Map<String, DungeonClass> allPicks() { return Map.of(); }
        @Override public DungeonClass lastSelectedClass() { return null; }
        @Override public void setLastSelectedClass(DungeonClass cls) { }
        @Override public List<String> lastLeapOrder() { return List.of(); }
        @Override public void setLastLeapOrder(List<String> namesInSlotOrder) { }
        @Override public void resetForLeftParty() { }
    };
}
