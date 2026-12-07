package com.killer560.hub.leapmenu;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.dungeonclass.PartyStore;

import java.util.List;
import java.util.Map;

/** The party data kept in the Leap Order's file. */
public final class LeapPartyStore implements PartyStore {
    @Override public DungeonClass pickOf(String ign) { return LeapMenuConfig.getInstance().pickOf(ign); }
    @Override public boolean hasPick(String ign) { return LeapMenuConfig.getInstance().hasPick(ign); }
    @Override public boolean setPick(String ign, DungeonClass cls) { return LeapMenuConfig.getInstance().setPick(ign, cls); }
    @Override public boolean clearPick(String ign) { return LeapMenuConfig.getInstance().clearPick(ign); }
    @Override public void clearAllPicks() { LeapMenuConfig.getInstance().clearAllPicks(); }
    @Override public Map<String, DungeonClass> allPicks() { return LeapMenuConfig.getInstance().allPicks(); }
    @Override public DungeonClass lastSelectedClass() { return LeapMenuConfig.getInstance().getLastSelectedClass(); }
    @Override public List<String> lastLeapOrder() { return LeapMenuConfig.getInstance().getLastLeapOrder(); }
    @Override public void resetForLeftParty() { LeapMenuConfig.getInstance().resetForLeftParty(); }

    @Override
    public void setLastSelectedClass(DungeonClass cls) {
        LeapMenuConfig cfg = LeapMenuConfig.getInstance();
        if (cfg.setLastSelectedClass(cls)) {
            cfg.save();
        }
    }

    @Override
    public void setLastLeapOrder(List<String> namesInSlotOrder) {
        LeapMenuConfig cfg = LeapMenuConfig.getInstance();
        if (cfg.setLastLeapOrder(namesInSlotOrder)) {
            cfg.save();
        }
    }
}
