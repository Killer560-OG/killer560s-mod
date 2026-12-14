package com.killer560.hub;

import com.killer560.hub.itembrowser.SkyblockItemStackFactory;

/** Sets the item library's hooks from the features that answer them (docs/MODULES.md, "Item library"). */
final class FeatureItemHooks {

    private FeatureItemHooks() {
    }

    static void install() {
        if (com.killer560.hub.modules.Modules.installed("lib-social")) SkyblockItemStackFactory.packsOff(com.killer560.hub.interop.DetectedMods::isPackDisablerActive);
    }
}
