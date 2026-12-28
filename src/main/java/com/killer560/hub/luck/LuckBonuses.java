package com.killer560.hub.luck;

import com.killer560.hub.gui.profit.ProfitScope;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.profileviewer.data.SbProfile;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The dungeon chest quality bonuses, read and never typed (wiki Dungeon Reward Chest, Quality Formula): the Treasure
 * Talisman/Ring/Artifact from the Accessory Bag menu or the profile API's bag, and the Boss Luck perk from the profile
 * API ({@code player_data.perks.catacombs_boss_luck}). The Catacombs Box attribute has no readable source and counts as none.
 */
public final class LuckBonuses {

    private static final Logger LOGGER = ModLog.get("killer560smod-luck");
    private static final Pattern BAG_TITLE = Pattern.compile("^(?:\\(\\d+/\\d+\\) )?Accessory Bag(?: \\(\\d+/\\d+\\))?$");
    private static final double[] TREASURE = {1, 1.01, 1.02, 1.03};
    private static final int[] BOSS_LUCK = {0, 1, 3, 5, 10};
    private static final long REFRESH_MS = 30 * 60_000L;
    private static long askedAt;

    private LuckBonuses() {
    }

    static void register() {
        ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> {
            if (screen instanceof AbstractContainerScreen<?> cs && LuckConfig.getInstance().isEnabled()
                    && BAG_TITLE.matcher(screen.getTitle().getString()).matches()) {
                int[] ticks = {0};
                ScreenEvents.afterTick(screen).register(s -> {
                    if (ticks[0]++ % 10 == 2) {
                        int best = 0;
                        for (Slot slot : cs.getMenu().slots) {
                            best = Math.max(best, treasureTier(slot.getItem()));
                        }
                        seen(ProfitScope.currentSkyblockProfile(), best, 0);
                    }
                });
            }
        });
    }

    private static int treasureTier(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 0;
        }
        return switch (String.valueOf(ItemNbt.skyblockId(stack))) {
            case "TREASURE_TALISMAN" -> 1;
            case "TREASURE_RING" -> 2;
            case "TREASURE_ARTIFACT" -> 3;
            default -> 0;
        };
    }

    private static void seen(String profile, int treasure, int bossLuck) {
        boolean rose = LuckStore.raiseBonus(profile, LuckStore.TREASURE, treasure);
        if (LuckStore.raiseBonus(profile, LuckStore.BOSS_LUCK, bossLuck) || rose) {
            LuckConfig cfg = LuckConfig.getInstance();
            LOGGER.info("[Luck] Chest bonuses on {}: Treasure tier {}, Boss Luck {}", profile,
                    cfg.treasure(profile), cfg.bossLuck(profile));
        }
    }

    /** The half hour is each account's own: the next screen asks for this one. */
    static void accountChanged() {
        askedAt = 0;
    }

    /** Asks the profile API (off thread, at most every half hour) for the Boss Luck perk and the bag. */
    static void refresh() {
        long now = System.currentTimeMillis();
        UUID self = Minecraft.getInstance().getUser().getProfileId();
        if (self == null || now - askedAt < REFRESH_MS || !LuckConfig.getInstance().isEnabled()) {
            return;
        }
        askedAt = now;
        ProfileViewerApi.fetchProfiles(self, false, true).whenComplete((r, err) -> {
            if (err != null || r == null) {
                LOGGER.info("[Luck] Chest bonuses not read from the profile API: {}",
                        err == null ? "no answer" : ProfileViewerApi.messageFor(err));
            } else {
                read(r.profiles());
            }
        });
    }

    static void read(List<SbProfile> profiles) {
        for (SbProfile p : profiles) {
            var perks = p.memberObj("player_data.perks");
            int bossLuck = perks != null && perks.has("catacombs_boss_luck") ? perks.get("catacombs_boss_luck").getAsInt() : 0;
            p.inventories().thenAccept(inv -> {
                int best = inv.accessories().stream().flatMap(List::stream).mapToInt(LuckBonuses::treasureTier).max().orElse(0);
                Minecraft.getInstance().execute(() -> {
                    if (p.member.equals(Minecraft.getInstance().getUser().getProfileId())) { // else he switched accounts since
                        seen(p.cuteName, best, bossLuck);
                    }
                });
            });
        }
    }

    /**
     * How far the chest's quality with these bonuses sits from "No Bonuses" (0) to "S+ Max Bonuses" (1); the odds are
     * taken as linear in quality between the two. Hypixel applies the accessory and perk twice.
     */
    static double share(double[] quality, boolean sPlus, int treasure, int bossLuck) {
        if (quality == null || quality[1] <= quality[0]) {
            return 0;
        }
        double q = Math.floor(quality[0] * (sPlus ? DropTable.S_PLUS_FACTOR : 1));
        for (int i = 0; i < 2; i++) {
            q = Math.round(q * TREASURE[treasure] + BOSS_LUCK[bossLuck]);
        }
        return Math.max(0, Math.min(1, (q - quality[0]) / (quality[1] - quality[0])));
    }

    /** What the screen says was counted. */
    static String describe(String profile) {
        LuckConfig cfg = LuckConfig.getInstance();
        String t = new String[]{"no Treasure accessory seen (open your Accessory Bag)", "Treasure Talisman", "Treasure Ring",
                "Treasure Artifact"}[cfg.treasure(profile)];
        return t + ", Boss Luck " + (cfg.bossLuck(profile) > 0 ? cfg.bossLuck(profile) : "none read") + ", Box shard not readable";
    }
}
