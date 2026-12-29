package com.killer560.hub.maskinvincibility;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.cheatutils.CheatUtils;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;

/**
 * The mod's one death-item swap: {@code /stats} + a menu click for Spirit and Bonzo, a rod throw (or the {@code /pets}
 * menu) for Phoenix. Callers go through {@link #request}, which refuses while another swap runs. The rod route sends no
 * command (Hypixel's Autopet rule summons Phoenix) and falls back to {@code /pets} with no rod. Never retries: a failure
 * marks the target missing until the world changes; {@link #MIN_COMMAND_GAP_MS} floors the gap between commands.
 */
public final class MaskSwapper {

    private static final Logger LOGGER = ModLog.get("killer560smod-maskswap");
    private static final String CHAT = "Mask";

    /** Hard floor between two commands this class sends, on top of everything else. Anti-mute, not anti-cheat. */
    public static final long MIN_COMMAND_GAP_MS = 4_000L;
    /** Give up on a swap this long after it started. One shot - see the class doc, there is no retry. */
    private static final long TIMEOUT_MS = 6_000L;

    /** Menu title: {@code "Pets"} or {@code "(N/M) Pets"}. */
    private static final Pattern PETS_TITLE = Pattern.compile("^(?:\\((\\d+)/(\\d+)\\)\\s*)?Pets$");
    /** Stop paging through /pets after this many "Next Page" clicks. */
    private static final int MAX_PET_PAGES = 6;

    /**
     * How long Phoenix counts as just handled: neither route sees it despawn again. Bridges Auto i4's two swap
     * points (3.5s apart) without a local flag.
     */
    private static final long PHOENIX_HANDLED_GUARD_MS = 5_000L;

    /** ActionGate actors for the command, the menu click and the rod cast. */
    private static final ActionGate.Actor CMD_ACTOR = ActionGate.Actor.MASK_SWAP_CMD;
    private static final ActionGate.Actor MENU_ACTOR = ActionGate.Actor.MASK_SWAP_MENU;
    private static final ActionGate.Actor WORLD_ACTOR = ActionGate.Actor.MASK_SWAP_ROD;

    /** What a swap can put on you. Ids are matched with {@code contains} so {@code STARRED_} variants count. */
    public enum Target {
        SPIRIT("Spirit Mask", "SPIRIT_MASK"),
        PHOENIX("Phoenix Pet", null),
        BONZO("Bonzo's Mask", "BONZO_MASK");

        private final String label;
        private final String skyblockId;

        Target(String label, String skyblockId) {
            this.label = label;
            this.skyblockId = skyblockId;
        }

        public String label() { return label; }

        /** Null for Phoenix - it is a pet, not a helmet. */
        public String skyblockId() { return skyblockId; }
    }

    private enum Stage {
        IDLE, SEND_STATS, AWAIT_MENU, CLICK_MASK, CLOSE_MENU, ROD_SELECT, ROD_CAST, ROD_RESTORE,
        SEND_PETS, AWAIT_PETS, CLICK_PET
    }

    private static final Set<Target> unavailable = EnumSet.noneOf(Target.class);

    private static Stage stage = Stage.IDLE;
    private static Target target = null;
    private static String requester = "";
    private static long startedMs = 0L;
    /** START_CLIENT_TICKs seen; a step waits until {@link #nextActionTick}. */
    private static long tickNo = 0L;
    private static long nextActionTick = 0L;
    /** When a screen started holding up this swap's next command/hotbar/rod step (0 = not held up). */
    private static long blockedSinceMs = 0L;
    /** A screen held open this long under a pending step cancels the swap (nothing marked missing). */
    private static final long SCREEN_WAIT_MS = 5_000L;
    private static long lastCommandMs = Long.MIN_VALUE / 4;
    private static long menuFirstSeenMs = 0L;
    private static int previousSlot = -1;
    /** The hotbar slot the rod route selected; the cast and the restore act only while he is still on it. */
    private static int rodSlot = -1;
    private static Object lastLevel = null;
    private static int petPagesTried = 0;
    /** Set the moment a rod is thrown or {@code /pets} confirms Phoenix is out - see {@link #msSincePhoenixHandled()}. */
    private static long lastPhoenixRodThrowMs = 0L;
    private static long lastPhoenixConfirmedSummonMs = 0L;
    /** True while Phoenix is the summoned pet, read from Hypixel's lines; kept across world changes. {@link #pickTarget} skips it then. */
    private static boolean phoenixSummoned = false;
    /** Server lines only, anchored at the line start so a player's message cannot match. */
    /** Pet name with an optional level before or after it, then an optional skin star. */
    private static final String LVL = "(?:\\[Lvl \\d{1,3}]|\\(Lvl \\d{1,3}\\)|Lvl \\d{1,3})";
    private static final String PET = "(?:" + LVL + " )?([A-Za-z' ]{1,32}?)(?: " + LVL + ")?(?: \u2726)?(?: " + LVL + ")?";
    private static final Pattern SUMMONED = Pattern.compile("^You summoned your " + PET + "!$");
    private static final Pattern AUTOPET = Pattern.compile("^Autopet equipped your " + PET + "! VIEW RULE$");
    private static final Pattern DESPAWNED = Pattern.compile("^You despawned your " + PET + "!$");
    private MaskSwapper() {
    }

    /** Registered from {@link MaskInvincibilityFeature#register()} - this class has no entry point of its own. */
    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("MaskSwapper", client -> tick(client)));
        ChatObserver.subscribe(MaskSwapper::onChat);
    }

    private static void onChat(net.minecraft.network.chat.Component message) {
        String raw = ChatObserver.strip(message);
        if (raw == null || raw.length() > 96) return;
        Matcher m = SUMMONED.matcher(raw);
        if (!m.matches()) {
            m = AUTOPET.matcher(raw);
        }
        if (m.matches()) {
            phoenixSummoned = "Phoenix".equals(m.group(1).trim());
            if (phoenixSummoned) {
                lastPhoenixConfirmedSummonMs = System.currentTimeMillis();
            }
            return;
        }
        m = DESPAWNED.matcher(raw);
        if (m.matches() && "Phoenix".equals(m.group(1).trim())) {
            phoenixSummoned = false;
        }
    }

    /** True while Hypixel last said Phoenix is the summoned pet (see {@link #phoenixSummoned}). */
    public static boolean isPhoenixSummoned() { return phoenixSummoned; }


    public static boolean isBusy() { return stage != Stage.IDLE; }

    /**
     * First target in {@code order} worth swapping to: not on cooldown (the caller owns that), not on you, not
     * known missing and, for Phoenix, not just handled. Null means nothing to swap to; do not retry.
     */
    public static Target pickTarget(List<Target> order, Predicate<Target> onCooldown) {
        Minecraft client = Minecraft.getInstance();
        String worn = client.player == null ? ""
                : orEmpty(CheatUtils.skyblockId(client.player.getItemBySlot(EquipmentSlot.HEAD)));
        for (Target t : order) {
            if (onCooldown.test(t) || unavailable.contains(t)) continue;
            if (t.skyblockId != null && worn.contains(t.skyblockId)) continue;
            if (t == Target.PHOENIX && (phoenixSummoned || msSincePhoenixHandled() < PHOENIX_HANDLED_GUARD_MS)) continue;
            return t;
        }
        return null;
    }

    /** Milliseconds since a Phoenix route last acted (huge if never): a short anti-duplicate guard, not a "Phoenix is out" fact. */
    public static long msSincePhoenixHandled() {
        long last = Math.max(lastPhoenixRodThrowMs, lastPhoenixConfirmedSummonMs);
        return last <= 0 ? Long.MAX_VALUE / 2 : System.currentTimeMillis() - last;
    }

    /** Starts a swap. False (no side effects) while another runs, the target is known missing or the command floor has not elapsed; never loop on it. */
    public static boolean request(Target wanted, String who) {
        if (wanted == null || stage != Stage.IDLE) return false;
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) return false;
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client)) {
            // A Hypixel menu, chat or the inventory is up: refuse. One of the mod's own screens is closed by the swap's menu instead.
            LOGGER.info("[MaskSwap] {} asked for {} - refused, a screen is open.", who, wanted.label());
            return false;
        }
        if (unavailable.contains(wanted)) return false;
        // Only a mask swap or a direct /pets request clears the command floor here; a rod route that falls back to /pets checks it in rodSelect().
        boolean phoenixViaPets = wanted == Target.PHOENIX
                && MaskInvincibilityConfig.getInstance().getPhoenixRoute() == MaskInvincibilityConfig.PhoenixRoute.PETS;
        // The sim answers /stats (SimWardrobe) but has no /pets menu, and a co-op guest has no menu server at all.
        boolean inSim = com.killer560.hub.dungeon.SimHooks.canAct(client);
        boolean guest = com.killer560.hub.dungeon.SimHooks.isGuest(client);
        if (guest && (wanted != Target.PHOENIX || phoenixViaPets) || inSim && phoenixViaPets) return false;
        long now = System.currentTimeMillis();
        if ((wanted != Target.PHOENIX || phoenixViaPets) && now - lastCommandMs < MIN_COMMAND_GAP_MS) return false;
        target = wanted;
        requester = who;
        startedMs = now;
        nextActionTick = tickNo + stepDelayTicks();
        menuFirstSeenMs = 0L;
        petPagesTried = 0;
        previousSlot = client.player.getInventory().getSelectedSlot();
        stage = wanted != Target.PHOENIX ? Stage.SEND_STATS : phoenixViaPets ? Stage.SEND_PETS : Stage.ROD_SELECT;
        return true;
    }


    private static void tick(Minecraft client) {
        tickNo++;
        if (client.level != lastLevel) {
            lastLevel = client.level;
            unavailable.clear();
            lastPhoenixRodThrowMs = 0L;
            lastPhoenixConfirmedSummonMs = 0L;
            abort("world change");
            return;
        }
        if (stage == Stage.IDLE) return;
        LocalPlayer player = client.player;
        if (player == null || client.gameMode == null) {
            abort("no player");
            return;
        }
        long now = System.currentTimeMillis();
        // Nothing fires under a screen except the menu this swap opened: steps wait (not counted toward the timeout), and a screen held past SCREEN_WAIT_MS cancels the swap without marking anything missing.
        if (com.killer560.hub.util.ModScreens.blocksAutomation(client) && sendsOutsideAMenu(stage)) {
            if (blockedSinceMs == 0L) {
                blockedSinceMs = now;
            } else if (now - blockedSinceMs > SCREEN_WAIT_MS) {
                ModChat.send(CHAT, ModChat.bad("Swap to " + target.label() + " canceled - a screen stayed open."));
                abort("screen open");
            }
            return;
        }
        if (blockedSinceMs != 0L) {
            startedMs += now - blockedSinceMs;
            blockedSinceMs = 0L;
        }
        if (now - startedMs > TIMEOUT_MS) {
            LOGGER.info("[MaskSwap] {} swap for {} TIMED OUT in stage {} after {}ms - marked missing, no retry.",
                    requester, target.label(), stage, now - startedMs);
            unavailable.add(target);
            closeOurMenu(client);
            ModChat.send(CHAT, ModChat.bad("Couldn't swap to " + target.label() + " (timed out)."));
            abort("timeout");
            return;
        }
        if (stage == Stage.ROD_CAST) com.killer560.hub.util.HotbarSelect.claimHand(); // the rod stays in hand until thrown
        // Each step waits out the inter-step delay; ActionGate's one-action-per-tick pacing applies on top.
        if (tickNo < nextActionTick) return;
        switch (stage) {
            case SEND_STATS -> sendStats(player, now);
            case AWAIT_MENU -> awaitMenu(client, now);
            case CLICK_MASK -> clickMask(client, player, now);
            case CLOSE_MENU -> {
                closeOurMenu(client);
                ModChat.send(CHAT, ModChat.text("Swapped to "), ModChat.value(target.label()));
                abort("done");
            }
            case ROD_SELECT -> rodSelect(player, now);
            case ROD_CAST -> rodCast(client, player, now);
            case ROD_RESTORE -> rodRestore(player);
            case SEND_PETS -> sendPets(player, now);
            case AWAIT_PETS -> awaitPets(client, now);
            case CLICK_PET -> clickPet(client, player, now);
            default -> abort("unreachable");
        }
    }

    private static void sendStats(LocalPlayer player, long now) {
        if (!ActionGate.tryAct(CMD_ACTOR)) return;
        lastCommandMs = now;
        startedMs = now; // the timeout is about the menu, so it starts when the command actually goes out
        player.connection.sendCommand("stats");
        stage = Stage.AWAIT_MENU;
        nextActionTick = tickNo + stepDelayTicks();
    }

    private static void awaitMenu(Minecraft client, long now) {
        awaitLoaded(client, now, t -> t.toLowerCase(Locale.ROOT).contains("equipment"), Stage.CLICK_MASK);
    }

    private static void clickMask(Minecraft client, LocalPlayer player, long now) {
        if (!(McCompat.screen(client) instanceof AbstractContainerScreen<?> screen)
                || !screen.getTitle().getString().toLowerCase(Locale.ROOT).contains("equipment")) {
            return; // the menu went away under us; the timeout will end this
        }
        List<Slot> slots = screen.getMenu().slots;
        int containerSlots = Math.max(0, slots.size() - 36);
        // Only the player-inventory half of the menu: the container half is Hypixel's own equipment display,
        // and clicking the copy shown there does nothing.
        for (int i = containerSlots; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            if (!orEmpty(CheatUtils.skyblockId(slot.getItem())).contains(target.skyblockId())) continue;
            if (!ActionGate.tryAct(MENU_ACTOR, screen)) return;
            client.gameMode.handleContainerInput(screen.getMenu().containerId, slot.index, 0, ContainerInput.PICKUP, player);
            stage = Stage.CLOSE_MENU;
            nextActionTick = tickNo + stepDelayTicks();
            return;
        }
        unavailable.add(target);
        closeOurMenu(client);
        ModChat.send(CHAT, ModChat.bad("No " + target.label() + " in your inventory."));
        abort("not found");
    }

    private static void rodSelect(LocalPlayer player, long now) {
        int slot = findRodSlot(player);
        if (slot < 0) {
            // No rod found: fall back to /pets rather than do nothing. A second command, so it owes the floor.
            if (now - lastCommandMs < MIN_COMMAND_GAP_MS) {
                ModChat.send(CHAT, ModChat.bad("No rod for Phoenix, and /pets can't send yet (command floor)."));
                abort("no rod, floored");
                return;
            }
            ModChat.send(CHAT, ModChat.text("No rod found for Phoenix - falling back to "), ModChat.value("/pets"));
            stage = Stage.SEND_PETS;
            nextActionTick = tickNo + stepDelayTicks();
            return;
        }
        if (player.getInventory().getSelectedSlot() != slot) {
            if (!ActionGate.tryAct(WORLD_ACTOR)) return;
            com.killer560.hub.util.HotbarSelect.select(Minecraft.getInstance(), player, slot);
        }
        rodSlot = slot;
        com.killer560.hub.util.HotbarSelect.claimHand();
        stage = Stage.ROD_CAST;
        nextActionTick = tickNo + stepDelayTicks();
    }

    private static void rodCast(Minecraft client, LocalPlayer player, long now) {
        // He scrolled or pressed a hotbar key since the rod was selected: never use whatever he holds now.
        if (!onRod(player)) {
            ModChat.log(CHAT, ModChat.dim("Phoenix rod not thrown - you changed slot."));
            abort("rod no longer held");
            return;
        }
        if (!ActionGate.tryAct(WORLD_ACTOR)) return;
        com.killer560.hub.util.RightClick.beforePlainUse(client, player, "[MaskSwapper] Rod");
        client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
        lastPhoenixRodThrowMs = now;
        ModChat.send(CHAT, ModChat.text("Threw the rod for "), ModChat.value("Phoenix"));
        if (!MaskInvincibilityConfig.getInstance().isRodReturnToPreviousSlot() || previousSlot < 0) {
            abort("rod thrown");
            return;
        }
        stage = Stage.ROD_RESTORE;
        nextActionTick = tickNo + stepDelayTicks();
    }

    private static void rodRestore(LocalPlayer player) {
        if (previousSlot >= 0 && previousSlot < 9 && previousSlot != rodSlot && onRod(player)) {
            if (!ActionGate.tryAct(WORLD_ACTOR)) return;
            com.killer560.hub.util.HotbarSelect.select(Minecraft.getInstance(), player, previousSlot);
        }
        abort("rod done");
    }

    // /pets route (Phoenix): menu title pattern, "Phoenix" hover-name match, "Click to despawn!" lore check, paging.

    private static void sendPets(LocalPlayer player, long now) {
        if (!ActionGate.tryAct(CMD_ACTOR)) return;
        lastCommandMs = now;
        startedMs = now; // the timeout is about the menu, so it starts when the command actually goes out
        petPagesTried = 0;
        menuFirstSeenMs = 0L;
        player.connection.sendCommand("pets");
        stage = Stage.AWAIT_PETS;
        nextActionTick = tickNo + stepDelayTicks();
    }

    private static void awaitPets(Minecraft client, long now) {
        awaitLoaded(client, now, t -> PETS_TITLE.matcher(t).matches(), Stage.CLICK_PET);
    }

    /** Waits for the open container titled by {@code titleOk} to show items, lets it settle one step, then moves to {@code next}. */
    private static void awaitLoaded(Minecraft client, long now, java.util.function.Predicate<String> titleOk, Stage next) {
        if (!(McCompat.screen(client) instanceof AbstractContainerScreen<?> screen)) return;
        if (!titleOk.test(screen.getTitle().getString())) return;
        List<Slot> slots = screen.getMenu().slots;
        int containerSlots = Math.max(0, slots.size() - 36);
        boolean loaded = false;
        for (int i = 0; i < containerSlots; i++) {
            if (!slots.get(i).getItem().isEmpty()) {
                loaded = true;
                break;
            }
        }
        if (!loaded) return;
        if (menuFirstSeenMs == 0L) {
            // The menu appearing is itself an "action" - let it settle a full step before clicking in it.
            menuFirstSeenMs = now;
            nextActionTick = tickNo + stepDelayTicks();
            return;
        }
        stage = next;
    }

    private static void clickPet(Minecraft client, LocalPlayer player, long now) {
        if (!(McCompat.screen(client) instanceof AbstractContainerScreen<?> screen)
                || !PETS_TITLE.matcher(screen.getTitle().getString()).matches()) {
            return; // the menu went away under us; the timeout will end this
        }
        String title = screen.getTitle().getString();
        List<Slot> slots = screen.getMenu().slots;
        int containerSlots = Math.max(0, slots.size() - 36);
        Matcher page = PETS_TITLE.matcher(title);
        int current = page.matches() && page.group(1) != null ? Integer.parseInt(page.group(1)) : 1;
        int total = page.matches() && page.group(2) != null ? Integer.parseInt(page.group(2)) : 1;
        for (int i = 0; i < containerSlots; i++) {
            ItemStack stack = slots.get(i).getItem();
            if (stack.isEmpty() || !stack.getHoverName().getString().contains("Phoenix")) continue;
            ItemLore lore = stack.get(DataComponents.LORE);
            String joined = lore == null ? "" : String.join(" | ", lore.lines().stream().map(ChatObserver::strip).toList());
            if (joined.contains("Click to despawn")) {
                lastPhoenixConfirmedSummonMs = now;
                phoenixSummoned = true;
                closeOurMenu(client);
                abort("already summoned");
                return;
            }
            if (!ActionGate.tryAct(MENU_ACTOR, screen)) return;
            client.gameMode.handleContainerInput(screen.getMenu().containerId, slots.get(i).index, 0, ContainerInput.PICKUP, player);
            lastPhoenixConfirmedSummonMs = now;
            closeOurMenu(client);
            ModChat.send(CHAT, ModChat.text("Summoned "), ModChat.value("Phoenix"));
            abort("done");
            return;
        }
        if (current < total && petPagesTried < MAX_PET_PAGES) {
            for (int i = 0; i < containerSlots; i++) {
                if (slots.get(i).getItem().getHoverName().getString().contains("Next Page")) {
                    if (!ActionGate.tryAct(MENU_ACTOR, screen)) return;
                    petPagesTried++;
                    menuFirstSeenMs = 0L;
                    startedMs = now; // fresh timeout for the next page
                    client.gameMode.handleContainerInput(screen.getMenu().containerId, i, 0, ContainerInput.PICKUP, player);
                    nextActionTick = tickNo + stepDelayTicks();
                    return;
                }
            }
        }
        unavailable.add(Target.PHOENIX);
        closeOurMenu(client);
        ModChat.send(CHAT, ModChat.bad("No Phoenix pet found in /pets."));
        abort("not found");
    }


    /** The rod is found by item type: every Skyblock rod skin, reforge and rarity is still {@code Items.FISHING_ROD}. */
    private static int findRodSlot(LocalPlayer player) {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty() && stack.is(net.minecraft.world.item.Items.FISHING_ROD)) return i;
        }
        return -1;
    }

    private static boolean onRod(LocalPlayer player) {
        return player.getInventory().getSelectedSlot() == rodSlot && player.getMainHandItem().is(net.minecraft.world.item.Items.FISHING_ROD);
    }

    private static void closeOurMenu(Minecraft client) {
        if (!(McCompat.screen(client) instanceof AbstractContainerScreen<?> screen)) return;
        String title = screen.getTitle().getString();
        if (title.toLowerCase(Locale.ROOT).contains("equipment") || PETS_TITLE.matcher(title).matches()) {
            McCompat.screen(client).onClose();
        }
    }

    private static int stepDelayTicks() { return MaskInvincibilityConfig.getInstance().getSwapStepDelayTicks(); }

    /** The stages whose action is not a click in this swap's own menu. */
    private static boolean sendsOutsideAMenu(Stage s) {
        return s == Stage.SEND_STATS || s == Stage.SEND_PETS || s == Stage.ROD_SELECT || s == Stage.ROD_CAST
                || s == Stage.ROD_RESTORE;
    }

    private static String orEmpty(String s) { return s == null ? "" : s; }

    private static void abort(String why) {
        stage = Stage.IDLE;
        target = null;
        requester = "";
        menuFirstSeenMs = 0L;
        previousSlot = -1;
        rodSlot = -1;
        blockedSinceMs = 0L;
    }
}
