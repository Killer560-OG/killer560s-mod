package com.killer560.hub.autodebuff;

import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** The automation engines other modules share (lib-auto): each registers at its old place in the boot (ModBoot). */
public final class LibAutoModule implements ModModule {

    @Override
    public String id() {
        return "lib-auto";
    }

    @Override
    public void register(ModuleContext ctx) {
        AutoDebuffFeature.register();
    }

    @Override
    public void at(String point) {
        switch (point) {
            case "auras" -> {
                com.killer560.hub.cheatutils.CheatUtilsFeatures.register();
                com.killer560.hub.leveraura.LeverAuraFeature.register();
            }
            // Insta-clear recorder for Auto Secret: passive, cheat build only (register() is a no-op in legit), idempotent.
            case "instaclear" -> com.killer560.hub.autosecret.InstaClearTracker.register();
            // After the auto puzzles' START tick on purpose: a puzzle acting in a tick has it before Auto Clear's melee.
            case "late" -> com.killer560.hub.autoclear.ClearHooks.lateRegister.run();
            default -> { }
        }
    }
}
