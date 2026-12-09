package com.killer560.hub.gui.tab;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * The Mining category's cards, in three titled runs of cards: Commissions and Mithril, Powder Mining and General. A group's cheat-only
 * cards follow its legit ones under a red "Cheat" header; a cheat card of no group (Swap To Drill On Pigeon) sits in the category's
 * one cheat block. The Mining module registers each as a card of "Mining".
 */
public final class MiningQolTab {

    private MiningQolTab() {
    }

    public static List<Supplier<BaseTab>> cards() {
        List<Supplier<BaseTab>> t = new ArrayList<>(List.<Supplier<BaseTab>>of(CommissionsMithrilGroup::new, DwarvenGlaciteGroup::new,
                PowderMiningGroup::new, CrystalHollowsGroup::new, MiningGeneralGroup::new));
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            t.add(MiningPigeonDrillTab::new);
            t.add(PowderChestTriggerbotTab::new);
            // Draws through walls. (The Structure Scanner is in the Crystal Hollows group.)
            t.add(GhostEspTab::new);
            // A stub with no switch (the macro itself is on staging-mining-3).
            t.add(AutoNucleusRunTab::new);
        }
        return t;
    }

    /** Commission HUD / Route, Mithril As Stone, Titanium Highlight, Raffle Ticket Highlight (the Dwarven Mines). */
    static final class CommissionsMithrilGroup extends FolderTab {
        CommissionsMithrilGroup() {
            super("Commissions and Mithril", List.of(new MiningCommissionHudTab(), new MiningCommissionRouteTab(),
                    new MiningMithrilStoneTab(), new MiningTitaniumTab(), new MiningRaffleTab(),
                    new MiningCommissionColorsTab()));
        }
    }

    /** The Crystal Hollows powder grinding tabs (com.killer560.hub.powdermining) and the Powder Ghast. */
    static final class PowderMiningGroup extends FolderTab {
        PowderMiningGroup() {
            super("Powder Mining", PowderMiningTabs.with(List.of(new MiningPowderGhastTab())));
        }
    }

    /** Fetchur, Puzzler, the Glacite Tunnels' Cold and the Fossil Excavator. */
    static final class DwarvenGlaciteGroup extends FolderTab {
        DwarvenGlaciteGroup() {
            super("Dwarven Mines and Glacite", List.of(new FetchurSolverTab(), new PuzzlerSolverTab(), new MineshaftTab(),
                    new ColdOverlayTab(), new FossilSolverTab()));
        }
    }

    /** The Crystal Hollows: its map, crystals, solvers, worms, lobby and Nucleus runs. */
    static final class CrystalHollowsGroup extends FolderTab {
        CrystalHollowsGroup() {
            super("Crystal Hollows", tabs());
        }

        private static List<BaseTab> tabs() {
            return new ArrayList<>(List.of(new CrystalHollowsMapTab(), new CrystalTrackerTab(),
                    new WishingCompassTab(), new MetalDetectorTab(), new WormAlertTab(), new LobbyTrackerTab(),
                    new NucleusRunProfitTab()));
        }
    }

    /** Everything that is not tied to one kind of mining. */
    static final class MiningGeneralGroup extends FolderTab {
        MiningGeneralGroup() {
            super("General", List.of(new MiningAbilityReadyTab(), new MiningDrillFuelTab(), new MiningFiestaFlaskTab(), new MiningDarkStoneTab(), new MiningPickobulusTab(), new MiningCarpetTab(),
                    new MiningResumeBreakTab(), new MiningWrongArmorTab(), new MiningEventsTab(), new MiningProfitTab(),
                    new SkyMallDisplayTab(), new MiningGoldenGoblinTab(), new MiningDeployablesTab()));
        }
    }
}
