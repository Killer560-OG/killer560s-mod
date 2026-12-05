package com.killer560.hub.maskinvincibility;

import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Mask Keybinds (legit): while the {@code /stats} menu is open, one press of the bound key is one click on a mask in its
 * inventory half, through {@link ActionGate} (a refused press waits up to {@link #PENDING_TICKS}). Never sends a command
 * or clicks twice. Each press reads the menu afresh: the first of Spirit/Bonzo (or Bonzo/Spirit) present and off
 * {@link MaskInvincibilityFeature#onCooldown}; cooldown is the only refusal. The worn helmet is not read (stale while
 * /stats is open).
 */
public final class MaskKeybind {

    private static final Logger LOGGER = ModLog.get("killer560smod-maskkeybind");
    private static final String CHAT = "Mask Keybinds";
    /** How many ticks a press may wait for the gate before it is dropped. */
    static final int PENDING_TICKS = 10;

    private static int clicks = 0;
    private static String lastDecision = "";
    /** A press waiting for a gate tick: the screen it was pressed in, and ticks left. */
    private static AbstractContainerScreen<?> pendingScreen = null;
    private static int pendingTicks = 0;

    private MaskKeybind() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof AbstractContainerScreen<?>) {
                ScreenKeyboardEvents.allowKeyPress(screen).register(
                        (s, event) -> !onKey(s, com.killer560.hub.compat.McInput.key(event)));
                // A mouse-button Mask Keybind: only a click whose button IS the bind is taken.
                ScreenMouseEvents.allowMouseClick(screen).register((s, event) ->
                        !onKey(s, KeyUtil.codeForMouseButton(com.killer560.hub.compat.McInput.button(event))));
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("MaskKeybind.tick", MaskKeybind::tick));
    }

    /** True for Hypixel's /stats menu, "Your Equipment and Stats". */
    static boolean isStatsMenu(AbstractContainerScreen<?> screen) {
        String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
        return title.contains("equipment");
    }

    /** @return true when the key was this feature's and the press must not reach the menu. */
    static boolean onKey(Object screen, int key) {
        MaskInvincibilityConfig cfg = MaskInvincibilityConfig.getInstance();
        if (key == KeyUtil.NONE || key != cfg.getMaskKey() || !cfg.isMaskKeyEnabled()
                || !(screen instanceof AbstractContainerScreen<?> menu) || !isStatsMenu(menu)) {
            return false;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.gameMode == null) return false;
        if (cfg.isMaskKeyDungeonsOnly() && !DungeonState.isInDungeon()) {
            decide("blocked: Dungeons Only");
            return true;
        }
        if (cfg.isMaskKeyBossOnly() && !LiveMapFeature.isInBoss()) {
            decide("blocked: Boss Only");
            return true;
        }
        pendingScreen = menu;
        pendingTicks = PENDING_TICKS;
        attempt(client);
        return true;
    }

    private static void tick(Minecraft client) {
        if (pendingScreen == null) return;
        if (McCompat.screen(client) != pendingScreen) {
            clearPending("menu closed before the click");
            return;
        }
        if (--pendingTicks < 0) {
            clearPending("no free tick");
            return;
        }
        attempt(client);
    }

    /** Reads the open menu now and clicks the mask to put on, if the gate gives this tick. */
    private static void attempt(Minecraft client) {
        AbstractContainerScreen<?> menu = pendingScreen;
        LocalPlayer player = client.player;
        if (menu == null || player == null || client.gameMode == null || McCompat.screen(client) != menu) {
            clearPending("menu gone");
            return;
        }
        MaskInvincibilityConfig cfg = MaskInvincibilityConfig.getInstance();
        List<MaskSwapper.Target> order = cfg.isMaskKeyBonzoFirst()
                ? List.of(MaskSwapper.Target.BONZO, MaskSwapper.Target.SPIRIT)
                : List.of(MaskSwapper.Target.SPIRIT, MaskSwapper.Target.BONZO);
        List<Slot> slots = menu.getMenu().slots;
        int containerSlots = Math.max(0, slots.size() - 36);
        List<MaskSwapper.Target> onCooldown = new ArrayList<>();
        for (MaskSwapper.Target t : order) {
            Slot slot = find(slots, containerSlots, t);
            if (slot == null) {
                continue; // worn (it is not in the inventory half) or not owned
            }
            if (MaskInvincibilityFeature.onCooldown(t)) {
                onCooldown.add(t);
                continue;
            }
            if (!ActionGate.tryAct(ActionGate.Actor.MASK_SWAP_MENU, menu)) {
                return; // pending: the next tick reads the menu again
            }
            client.gameMode.handleContainerInput(menu.getMenu().containerId, slot.index, 0, ContainerInput.PICKUP, player);
            clicks++;
            pendingScreen = null;
            decide("equip " + t.label());
            ModChat.log(CHAT, ModChat.text("Equipped "), ModChat.value(t.label()));
            return;
        }
        pendingScreen = null;
        if (!onCooldown.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (MaskSwapper.Target t : onCooldown) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(t.label()).append(" on cooldown: ").append(MaskInvincibilityFeature.cooldownSecondsLeft(t))
                        .append('s');
            }
            decide("cooldown: " + sb);
            ModChat.send(CHAT, ModChat.bad(sb.toString()));
            return;
        }
        decide("nothing to equip");
        ModChat.send(CHAT, ModChat.bad("No mask to swap to"), ModChat.dim(" (none in your inventory)"));
    }

    private static Slot find(List<Slot> slots, int from, MaskSwapper.Target t) {
        for (int i = from; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            if (idOf(slot.getItem()).contains(t.skyblockId())) return slot;
        }
        return null;
    }

    private static void clearPending(String why) {
        pendingScreen = null;
        decide("dropped: " + why);
    }

    private static String idOf(net.minecraft.world.item.ItemStack stack) {
        String id = ItemIdentity.skyblockId(stack);
        return id == null ? "" : id.toUpperCase(Locale.ROOT);
    }

    private static void decide(String what) {
        lastDecision = what;
        LOGGER.info("[MaskKeybind] {}", what);
    }

    /** For the testkit: clicks sent, and the last decision ("equip Spirit Mask", "blocked: Boss Only", ...). */
    public static int clicks() { return clicks; }

    public static String lastDecision() { return lastDecision; }
}
