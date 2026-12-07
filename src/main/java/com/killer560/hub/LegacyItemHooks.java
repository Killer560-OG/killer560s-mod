package com.killer560.hub;

import com.killer560.hub.itembrowser.SkyblockItemStackFactory;

/** Sets the item library's hooks from the features that answer them (docs/MODULES.md, "Item library"). */
final class LegacyItemHooks {

    private LegacyItemHooks() {
    }

    static void install() {
        SkyblockItemStackFactory.packsOff(() -> com.killer560.hub.interop.DetectedMods.isPackDisablerActive()
                || com.killer560.hub.packdisabler.PackDisabler.isActive());
    }
}
