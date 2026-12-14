package com.killer560.hub.invwalk;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SkyblockGate;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Inventory Walk (cheat build only). Vanilla lets go of every key when a screen opens and sends keyboard events to the
 * screen only, so he stops dead. With this on, each tick at START_CLIENT_TICK, while his OWN inventory screen is open (the
 * survival one; creative's is another screen), the movement mappings (forward, back, left, right, optionally jump and
 * sprint) are set to what the keyboard really has held. Whole key presses only: nothing fractional, no position or
 * velocity written. Sneak is never set. No menu the server opens is walked in, and no menu is opened or closed for him.
 *
 * <p>Never with a text box focused (the recipe book search). Every activation, key change, click and deactivation is
 * logged (killer560smod-invwalk).
 */
public final class InventoryWalkFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-invwalk");

    /** Test hook: the key-mapping names (e.g. "key.forward") to treat as physically held. Null in play. */
    public static volatile Set<String> heldForTest;

    private static boolean active;
    private static String activeScreen = "";
    private static int activeTicks;
    private static Vec3 activeStart;
    private static Vec3 lastPos;
    private static String lastKeys = "";
    private static int pauseLeft;
    /**
     * Clicks and menu closes made while moving, in order, held until a still tick has reached the server (Stop To Click):
     * GrimAC MultiActionsC flags a click, and MultiActionsD a close, while the server's last input has a movement key, a
     * sprint or a sneak, and drops the click.
     */
    private static final ArrayDeque<Packet<?>> heldClicks = new ArrayDeque<>();
    private static boolean sendingHeld;
    private static int heldClickTicks;
    /** His menu packets waiting out a short walk's keyless tick ({@link #holdForWalk}). */
    private static final ArrayDeque<Packet<?>> walkHeld = new ArrayDeque<>();
    private static int walkHeldTicks;
    /** Look Key Mode Toggle: the screen looking was switched on in (null = off); the key's state last frame. */
    private static Screen lookToggledIn;
    private static boolean lookKeyWasDown;
    private static long clicksHeld;
    private static long closesHeld;
    private static long gaveUp;
    /**
     * Own inventory (container 0), the vanilla shape: Hypixel limbos "Bad client inventory move." when he moves while the
     * server has his inventory open, worst with an item on the server's cursor. So a pick-up waits HERE, unsent, while he
     * walks carrying it; the click that empties the cursor completes the run, which goes to {@link #heldClicks}: one keyless
     * tick, the clicks, a close of container 0, his keys back.
     */
    private static final ArrayDeque<Packet<?>> carrying = new ArrayDeque<>();
    private static long inventoryCloses;
    /**
     * Ticks to wait for him to come to a full stop. Past this the held packets are DROPPED, never sent while he moves (a
     * click sent while sliding limbos him). A dropped click only desyncs the menu until the next resync; a limbo is a flag.
     */
    private static final int GIVE_UP_TICKS = 40;
    /** Below this (blocks per tick) he counts as standing still. */
    private static final double STILL_SPEED = 0.003;
    /** Keyless ticks after which a sprint slide is over and any motion left is not his (a push, a bounce). */
    private static final int SLIDE_TICKS = 12;
    /** Ticks his keys stay up after held clicks go out, so the click is never in the same tick as movement. */
    private static final int AFTER_CLICK_STILL_TICKS = 3;
    /**
     * The last input and sprint state that really LEFT the connection ({@link #noteLeft}, from Blink's send hook, which
     * sees what Blink and Charge keep back). {@code getLastSentInput} is what the client handed to the connection; with a
     * Blink hold running the server has not seen it yet.
     */
    private static volatile Input serverInput;
    private static volatile Boolean serverSprinting;

    /** Totals, for the testkit and the log. */
    private static long activations;
    private static long walkingTicks;
    private static long clicksWhileWalking;
    private static long clicksTotal;

    private InventoryWalkFeature() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("InventoryWalkFeature.tick", InventoryWalkFeature::tick));
    }

    static void tick(Minecraft client) {
        InventoryWalkConfig cfg = InventoryWalkConfig.getInstance();
        LocalPlayer player = client.player;
        Screen screen = McCompat.screen(client);
        if (player != null) {
            sendWalkHeld(client);
        }
        if (player != null && !carrying.isEmpty() && player.containerMenu.getCarried().isEmpty()) {
            // The server reset his cursor while the pick-up was still unsent: it never had these clicks, so they are
            // dropped, never replayed onto another state.
            LOGGER.info("[InvWalk] {} carried click(s) dropped: the server reset the cursor before the put-down", carrying.size());
            carrying.clear();
        }
        if (player == null || client.getConnection() == null) {
            serverInput = null;
            serverSprinting = null;
            if (!heldClicks.isEmpty()) {
                LOGGER.info("[InvWalk] {} held packet(s) dropped: no connection", heldClicks.size());
                heldClicks.clear();
            }
            carrying.clear();
            walkHeld.clear();
        } else if (!heldClicks.isEmpty()) {
            // Before the screen check: a close is held after its screen has gone, and still needs its still tick.
            heldClickTicks++;
            boolean inv = inventoryBatch(player);
            boolean serverMenu = player.containerMenu != player.inventoryMenu;
            if (inv && keylessTickLeft(player)) {
                // The keyless tick has left: the clicks and a close of container 0 go now, between ticks, and his keys come
                // back this tick, as vanilla does when a screen closes.
                // Not after a click on his SkyBlock Menu star: the server opens that menu, and the close would shut it.
                if (!(heldClicks.peekLast() instanceof ServerboundContainerClosePacket) && !clicksMenuStar(player)) {
                    heldClicks.addLast(new ServerboundContainerClosePacket(0));
                    inventoryCloses++;
                }
                flushClicks(client, "one keyless tick left (own inventory, then its close)");
                pauseLeft = 0;
            } else if (!inv && (serverMenu ? keylessTickLeft(player) : readyToSend(player))) {
                // A server menu (an Auto Route's sneak held the click) needs only the keyless tick (MultiActionsC).
                flushClicks(client, serverMenu ? "the keyless tick left" : "he is standing still");
                if (active) {
                    // Not when the screen has gone: a pause left over would stop him the next time he opens it.
                    pauseLeft = Math.max(pauseLeft, AFTER_CLICK_STILL_TICKS);
                }
            } else if (heldClickTicks > GIVE_UP_TICKS) {
                gaveUp++;
                int before = heldClicks.size();
                // Clicks are dropped; a menu close still goes (the server must not think the menu is open).
                heldClicks.removeIf(p -> !(p instanceof ServerboundContainerClosePacket));
                LOGGER.info("[InvWalk] {} held click(s) DROPPED: he never stopped in {} ticks (a click sent while moving"
                        + " flags on Hypixel)", before - heldClicks.size(), GIVE_UP_TICKS);
                flushClicks(client, "close after dropped clicks");
            }
        }
        boolean eligible = com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && cfg.isEnabled() && player != null
                && client.getWindow() != null && eligible(screen, player) && SkyblockGate.allows();
        if (!eligible) {
            if (active) {
                deactivate(client, screen == null ? "screen closed" : !cfg.isEnabled() ? "switched off"
                        : "screen " + screen.getClass().getSimpleName() + " not eligible");
            }
            return;
        }
        if (!active) {
            active = true;
            activeScreen = screen.getClass().getName();
            activeTicks = 0;
            activeStart = player.position();
            lastPos = activeStart;
            lastKeys = "";
            activations++;
            LOGGER.info("[InvWalk] on in {} (title \"{}\") at {}", activeScreen, screen.getTitle().getString(), fmt(activeStart));
        }
        activeTicks++;
        List<String> held = new ArrayList<>();
        boolean paused = pauseLeft > 0 || !heldClicks.isEmpty();
        if (pauseLeft > 0) {
            pauseLeft--;
        }
        apply(client, client.options.keyUp, !paused, held);
        apply(client, client.options.keyDown, !paused, held);
        apply(client, client.options.keyLeft, !paused, held);
        apply(client, client.options.keyRight, !paused, held);
        apply(client, client.options.keyJump, !paused && cfg.isJump(), held);
        apply(client, client.options.keySprint, !paused && cfg.isSprint(), held);

        String keys = String.join(",", held) + (paused ? " (paused)" : "");
        if (!keys.equals(lastKeys)) {
            LOGGER.info("[InvWalk] keys [{}] at {} in {}", keys, fmt(player.position()), screen.getClass().getSimpleName());
            lastKeys = keys;
        }
        boolean moving = !held.isEmpty() && !paused;
        if (moving) {
            walkingTicks++;
        }
        if (activeTicks % 20 == 0) {
            Vec3 now = player.position();
            double moved = lastPos == null ? 0 : Math.hypot(now.x - lastPos.x, now.z - lastPos.z);
            LOGGER.info(String.format(Locale.ROOT, "[InvWalk] %d tick(s) in %s: at %s, %.2f blocks this second, onGround=%s "
                            + "sprinting=%s keys [%s]", activeTicks, screen.getClass().getSimpleName(), fmt(now), moved,
                    player.onGround(), player.isSprinting(), keys));
            lastPos = now;
        }
    }

    /** Sets {@code mapping} to the keyboard's state (or up, when {@code allowed} is false). */
    private static void apply(Minecraft client, KeyMapping mapping, boolean allowed, List<String> held) {
        set(mapping, allowed && physicallyDown(client, mapping), held);
    }

    private static void set(KeyMapping mapping, boolean down, List<String> held) {
        if (mapping.isDown() != down) {
            mapping.setDown(down);
        }
        if (down) {
            held.add(shortName(mapping.getName()));
        }
    }

    private static boolean physicallyDown(Minecraft client, KeyMapping mapping) {
        Set<String> forced = heldForTest;
        if (forced != null) {
            return forced.contains(mapping.getName());
        }
        InputConstants.Key key = InputConstants.getKey(mapping.saveString());
        if (key == null || key == InputConstants.UNKNOWN) {
            return false;
        }
        if (key.getType() == InputConstants.Type.MOUSE) {
            return com.killer560.hub.compat.McInput.isNativeButtonDown(client.getWindow(), key.getValue());
        }
        return com.killer560.hub.compat.McInput.isNativeKeyDown(client.getWindow(), key.getValue());
    }

    /** His own inventory with this on: route runners keep going under it ({@code ModScreens.blocksRoute}). */
    public static boolean keepsRoutes(Screen screen) {
        LocalPlayer player = Minecraft.getInstance().player;
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && InventoryWalkConfig.getInstance().isEnabled()
                && player != null && screen instanceof InventoryScreen && player.containerMenu == player.inventoryMenu
                && SkyblockGate.allows();
    }

    /** His own inventory screen over his own inventory menu, with no text box focused. */
    static boolean eligible(Screen screen, LocalPlayer player) {
        return screen instanceof InventoryScreen && player.containerMenu == player.inventoryMenu
                && !(screen.getFocused() instanceof EditBox);
    }

    private static void deactivate(Minecraft client, String why) {
        // The screen went with an item still on the cursor and no close seen: the waiting clicks take the held path.
        if (heldClicks.isEmpty()) {
            heldClickTicks = 0;
        }
        heldClicks.addAll(carrying);
        carrying.clear();
        if (!InventoryWalkConfig.getInstance().isEnabled() || !InventoryWalkConfig.getInstance().isStopToClick()) {
            flushClicks(client, "Inventory Walk off: " + why);
        }
        // Otherwise a click or close still held keeps waiting for its still tick (the tick handles it with no screen).
        active = false;
        pauseLeft = 0;
        LocalPlayer player = client.player;
        Vec3 end = player == null ? null : player.position();
        double moved = end == null || activeStart == null ? 0 : Math.hypot(end.x - activeStart.x, end.z - activeStart.z);
        LOGGER.info(String.format(Locale.ROOT, "[InvWalk] off (%s) after %d tick(s) in %s: moved %.2f blocks, ended at %s",
                why, activeTicks, activeScreen, moved, end == null ? "-" : fmt(end)));
        if (McCompat.screen(client) != null && client.options != null) {
            // Still in a screen (switched off, or a text box took focus): let the keys go, as vanilla would have.
            client.options.keyUp.setDown(false);
            client.options.keyDown.setDown(false);
            client.options.keyLeft.setDown(false);
            client.options.keyRight.setDown(false);
            client.options.keyJump.setDown(false);
            client.options.keySprint.setDown(false);
        }
    }

    /**
     * {@code mixin/InventoryWalkSendMixin}: every packet this client sends. Returns true when a click is held back (Stop To
     * Click): GrimAC MultiActionsC flags a container click while the server's last input has a movement key, a sprint or
     * a sneak.
     */
    public static boolean onPacketSent(Packet<?> packet) {
        if (sendingHeld) {
            return false;
        }
        if (!heldClicks.isEmpty() && (packet instanceof ServerboundUseItemOnPacket || packet instanceof ServerboundUseItemPacket
                || packet instanceof ServerboundInteractPacket)) {
            // A use can open a new menu: a close still held must not reach the server after it (it would close that one).
            // While he still moves the held clicks cannot go (MultiActionsC), so the use waits behind them.
            Minecraft mc = Minecraft.getInstance();
            if (mc.isSameThread() && mc.player != null && !readyToSend(mc.player)) {
                heldClicks.addLast(packet);
                return true;
            }
            if (mc.isSameThread()) {
                flushClicks(mc, "a use is going out");
            }
            return false;
        }
        boolean isClick = packet instanceof ServerboundContainerClickPacket;
        boolean isClose = packet instanceof ServerboundContainerClosePacket;
        boolean isButton = packet instanceof ServerboundContainerButtonClickPacket;
        if (!heldClicks.isEmpty() && (packet instanceof ServerboundUseItemOnPacket || packet instanceof ServerboundUseItemPacket
                || packet instanceof ServerboundInteractPacket)) {
            // A use can open a new menu: a close still held must not reach the server after it (it would close that one).
            // While he still moves the held clicks cannot go (MultiActionsC), so the use waits behind them.
            Minecraft mc = Minecraft.getInstance();
            if (mc.isSameThread() && mc.player != null && !readyToSend(mc.player)) {
                heldClicks.addLast(packet);
                return true;
            }
            if (mc.isSameThread()) {
                flushClicks(mc, "a use is going out");
            }
            return false;
        }
        if (!isClick && !isClose && !isButton) {
            return false;
        }
        if (isClick) {
            clicksTotal++;
        }
        Minecraft mc0 = Minecraft.getInstance();
        boolean holds = holdsMenuPackets(mc0);
        ServerboundContainerClickPacket asClick = isClick ? (ServerboundContainerClickPacket) packet : null;
        boolean ownInventoryClick = holds && isClick && ownInventory(mc0.player, asClick);
        boolean carryable = ownInventoryClick
                && (carrying.isEmpty() || ((ServerboundContainerClickPacket) carrying.peekFirst()).containerId() == asClick.containerId());
        if (carryable && (!carrying.isEmpty() || !mc0.player.containerMenu.getCarried().isEmpty())) {
            // A pick-up (or a click while one is carried): it waits, and he keeps walking, until the put-down.
            carrying.addLast(packet);
            if (mc0.player.containerMenu.getCarried().isEmpty()) {
                if (heldClicks.isEmpty()) {
                    heldClickTicks = 0;
                }
                heldClicks.addAll(carrying);
                clicksHeld += carrying.size();
                LOGGER.info("[InvWalk] {} own-inventory click(s) complete (cursor empty): one keyless tick, then the clicks"
                        + " and a close of container 0", carrying.size());
                carrying.clear();
            } else {
                LOGGER.info("[InvWalk] {} waits for the put-down ({} waiting), he keeps walking", describe(packet),
                        carrying.size());
            }
            return true;
        }
        if (!carrying.isEmpty()) {
            // Anything else while an item is carried (a close, a button, a put-down into the craft grid):
            // the waiting clicks go first, in order, then this packet.
            if (heldClicks.isEmpty()) {
                heldClickTicks = 0;
            }
            clicksHeld += carrying.size();
            heldClicks.addAll(carrying);
            carrying.clear();
            if (!holds) {
                flushClicks(mc0, "the carried clicks go first");
                return false;
            }
        }
        // An own-inventory click is held even when he stands still: it goes with a close of container 0, or the server has
        // his inventory open when he walks off later.
        if (holds && (!heldClicks.isEmpty() || !readyToSend(mc0.player) || ownInventoryClick)) {
            heldClicks.addLast(packet);
            if (isClose) {
                closesHeld++;
            } else {
                clicksHeld++;
            }
            if (heldClicks.size() == 1) {
                heldClickTicks = 0;
            }
            LOGGER.info(String.format(Locale.ROOT, "[InvWalk] %s held (%d held): his last input %s (the server's %s), "
                            + "sprinting=%s - stopping for a still tick first", describe(packet), heldClicks.size(),
                    inputText(mc0.player.getLastSentInput()), inputText(serverInput), mc0.player.isSprinting()));
            return true;
        }
        if (holdForWalk(mc0, packet)) {
            return true;
        }
        standUpForMenu(mc0);
        if (!isClick || !active) {
            return false;
        }
        ServerboundContainerClickPacket click = (ServerboundContainerClickPacket) packet;
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        boolean moving = !lastKeys.isEmpty() && !lastKeys.endsWith("(paused)");
        if (moving) {
            clicksWhileWalking++;
        }
        int pause = InventoryWalkConfig.getInstance().getPauseAfterClickTicks();
        if (pause > 0) {
            pauseLeft = pause;
        }
        LOGGER.info(String.format(Locale.ROOT, "[InvWalk] click container %d slot %d button %d %s while keys [%s] at %s "
                        + "sprinting=%s%s", click.containerId(), click.slotNum(), click.buttonNum(), click.containerInput(),
                lastKeys, player == null ? "-" : fmt(player.position()), player != null && player.isSprinting(),
                pause > 0 ? ", pausing " + pause + " tick(s)" : ""));
        return false;
    }

    /**
     * His container click, close or button going out while the server still hears Auto Clear's etherwarp sneak is GrimAC
     * MultiActionsC / D. The server hears him stand up just before it, and the path yields its sneak (and a short walk its
     * keys) through the next tick's input, so that input sends nothing (BadPacketsZ). His packet goes at once.
     */
    private static void standUpForMenu(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || p == null || !mc.isSameThread()
                || !p.getLastSentInput().shift() || !com.killer560.hub.pathfinding.MoveHooks.sneakIsOurs.getAsBoolean()) {
            return;
        }
        Input in = p.getLastSentInput();
        Input up = new Input(in.forward(), in.backward(), in.left(), in.right(), in.jump(), false, in.sprint());
        sendRaw(new ServerboundPlayerInputPacket(up));
        ((com.killer560.hub.util.mixin.BlinkReminderAccessor) p).killer560$setLastSentInput(up);
        com.killer560.hub.pathfinding.MoveHooks.menuStoodUp.run();
        com.killer560.hub.pathfinding.ShortWalk.yieldInput(com.killer560.hub.pathfinding.ShortWalk.YIELD_REPEAT);
    }

    /**
     * His menu packet while a short walk (Auto Clear, Auto M5, Green Room) has its keys or sprint at the server is GrimAC
     * MultiActionsC. A stop-sprint cannot follow the tick's movement packet (GrimAC Post), so the packet waits one tick:
     * the walk yields that tick's keys and sprint, and the packet goes at the next tick's start.
     */
    private static boolean holdForWalk(Minecraft mc, Packet<?> packet) {
        LocalPlayer p = mc.player;
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || p == null || !mc.isSameThread()) {
            return false;
        }
        if (walkHeld.isEmpty()) {
            Input in = p.getLastSentInput();
            if (!Activities.isDriving("shortwalk") || !(in.forward() || in.backward() || in.left()
                    || in.right() || in.jump() || ((com.killer560.hub.util.mixin.BlinkReminderAccessor) p).killer560$wasSprinting())) {
                return false;
            }
            walkHeldTicks = 0;
            com.killer560.hub.pathfinding.ShortWalk.yieldInput(com.killer560.hub.pathfinding.ShortWalk.YIELD_KEYLESS);
        }
        walkHeld.addLast(packet);
        return true;
    }

    /** START of every tick: the packets {@link #holdForWalk} held go once the walk's keyless tick has been sent. */
    private static void sendWalkHeld(Minecraft mc) {
        if (walkHeld.isEmpty() || ++walkHeldTicks < 2) {
            return;
        }
        LOGGER.info("[InvWalk] {} menu packet(s) sent after the walk's keyless tick", walkHeld.size());
        standUpForMenu(mc);
        while (!walkHeld.isEmpty()) {
            sendRaw(walkHeld.pollFirst());
        }
    }

    /**
     * Stop To Click applies: the cheat build, on, Stop To Click on, the render thread, and either walking in a screen now,
     * packets already held, or a screen it walks in is up (a click the very frame it opened, before this tick saw it).
     */
    private static boolean holdsMenuPackets(Minecraft mc) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || mc.player == null || !mc.isSameThread()) {
            return false;
        }
        if (!heldClicks.isEmpty() || (Activities.isRunning("autoroutes")
                && mc.player.getLastSentInput().shift())) {
            // Auto Routes' etherwarp sneak is at the server: his click or close in a menu now is GrimAC MultiActionsC /
            // MultiActionsD, Inventory Walk on or off. The route lets the sneak go while one is held
            // (RouteExecutor.closeHeld), and the still tick sends it.
            return true;
        }
        InventoryWalkConfig cfg = InventoryWalkConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isStopToClick()) {
            return false;
        }
        if (active) {
            return true;
        }
        Screen screen = McCompat.screen(mc);
        return eligible(screen, mc.player) && SkyblockGate.allows();
    }

    /**
     * The held packets may go: his last input handed to the connection holds no movement, jump or sneak and he is not
     * sprinting, and the server has that input too - or a Blink hold has it queued, and they join the hold behind it.
     */
    private static boolean readyToSend(LocalPlayer player) {
        if (!keylessTickLeft(player)) {
            return false;
        }
        // He must really be standing still, not just have no keys down: a click sent while still sliding from a sprint
        // limbos him. The position the server saw last tick must equal this one and his velocity must be gone. Flying (a
        // ghost) he drifts for seconds on air drag, so the keyless tick is enough there. Motion that is not his own input
        // (a lava bounce, a fall) is no reason to wait: airborne, vanilla clicks too, and after SLIDE_TICKS with the keys up
        // his sprint slide is over, so a push or knockback cannot hold a click forever.
        if (player.getAbilities().flying || !player.onGround() || heldClickTicks >= SLIDE_TICKS) {
            return true;
        }
        Vec3 v = player.getDeltaMovement();
        if (Math.hypot(v.x, v.z) > STILL_SPEED || Math.hypot(player.getX() - player.xo, player.getZ() - player.zo) > STILL_SPEED
                || Math.abs(player.getY() - player.yo) > STILL_SPEED) {
            return false;
        }
        return true;
    }

    /**
     * A click in his own inventory with his inventory screen up (container 0) that takes the vanilla shape: the 2x2 crafting
     * grid is empty (a close would hand its items back) and it is not the SkyBlock Menu star, which the server answers by
     * opening a menu (a close behind it would shut that menu).
     */
    private static boolean ownInventory(LocalPlayer player, ServerboundContainerClickPacket click) {
        if (player == null || click.containerId() != 0 || player.containerMenu != player.inventoryMenu || !craftGridEmpty(player)) {
            return false;
        }
        var slots = player.inventoryMenu.slots;
        int slot = click.slotNum();
        return !isMenuStar(player.inventoryMenu.getCarried())
                && !(slot >= 0 && slot < slots.size() && isMenuStar(slots.get(slot).getItem()));
    }

    private static boolean isMenuStar(net.minecraft.world.item.ItemStack stack) {
        return !stack.isEmpty() && "SKYBLOCK_MENU".equals(com.killer560.hub.autoroutes.ItemIdentity.skyblockId(stack));
    }

    private static boolean clicksMenuStar(LocalPlayer player) {
        if (isMenuStar(player.inventoryMenu.getCarried())) {
            return true;
        }
        var slots = player.inventoryMenu.slots;
        for (Packet<?> p : heldClicks) {
            if (p instanceof ServerboundContainerClickPacket c && c.slotNum() >= 0 && c.slotNum() < slots.size()
                    && isMenuStar(slots.get(c.slotNum()).getItem())) {
                return true;
            }
        }
        return false;
    }

    /** Every held packet is a container-0 click (or its close) and his inventory is still the open menu. */
    private static boolean inventoryBatch(LocalPlayer player) {
        if (player.containerMenu != player.inventoryMenu || !craftGridEmpty(player)) {
            return false;
        }
        for (Packet<?> p : heldClicks) {
            if (!(p instanceof ServerboundContainerClickPacket c && c.containerId() == 0)
                    && !(p instanceof ServerboundContainerClosePacket cl && cl.getContainerId() == 0)) {
                return false;
            }
        }
        return true;
    }

    private static boolean craftGridEmpty(LocalPlayer player) {
        var slots = player.inventoryMenu.slots;
        for (int i = 1; i <= 4 && i < slots.size(); i++) {
            if (!slots.get(i).getItem().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * The tick packets that left last had no movement key, jump or sneak and no sprint (what a vanilla client sends the
     * tick its inventory opens: setScreen calls KeyMapping.releaseAll before the player's tick) and the server has them, or
     * a Blink hold has them queued. His momentum is not waited out: vanilla keeps it too.
     */
    private static boolean keylessTickLeft(LocalPlayer player) {
        return !moving(player.getLastSentInput()) && !player.isSprinting()
                && (serverStill() || com.killer560.hub.blink.BlinkFeature.isHolding());
    }

    private static boolean serverStill() {
        return !moving(serverInput) && !Boolean.TRUE.equals(serverSprinting);
    }

    /** The last input and sprint state that LEFT the connection hold no movement (Blink Charge's teleport hold asks). */
    public static boolean serverHasStillInput() {
        return serverStill();
    }

    private static boolean moving(Input in) {
        return in != null && (in.forward() || in.backward() || in.left() || in.right() || in.jump() || in.shift());
    }

    /** {@code mixin/InventoryWalkInputMixin}: this tick's input is all keys up while a click or close is held. */
    public static boolean wantsStillTick() {
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && !heldClicks.isEmpty();
    }

    /** Every packet that really left the connection (Blink's send hook): the server's view of his input and sprint. */
    public static void noteLeft(Packet<?> packet) {
        if (packet instanceof ServerboundPlayerInputPacket in) {
            serverInput = in.input();
        } else if (packet instanceof ServerboundPlayerCommandPacket cmd) {
            if (cmd.getAction() == ServerboundPlayerCommandPacket.Action.START_SPRINTING) {
                serverSprinting = true;
            } else if (cmd.getAction() == ServerboundPlayerCommandPacket.Action.STOP_SPRINTING) {
                serverSprinting = false;
            }
        }
    }

    private static String describe(Packet<?> p) {
        if (p instanceof ServerboundContainerClickPacket c) {
            return String.format(Locale.ROOT, "click container %d slot %d button %d %s", c.containerId(), c.slotNum(),
                    c.buttonNum(), c.containerInput());
        }
        if (p instanceof ServerboundContainerClosePacket c) {
            return "close of container " + c.getContainerId();
        }
        if (p instanceof ServerboundContainerButtonClickPacket b) {
            return "button " + b.buttonId() + " in container " + b.containerId();
        }
        return p.getClass().getSimpleName();
    }

    private static String inputText(Input in) {
        if (in == null) {
            return "none";
        }
        List<String> keys = new ArrayList<>();
        if (in.forward()) keys.add("forward");
        if (in.backward()) keys.add("back");
        if (in.left()) keys.add("left");
        if (in.right()) keys.add("right");
        if (in.jump()) keys.add("jump");
        if (in.shift()) keys.add("sneak");
        if (in.sprint()) keys.add("sprint");
        return "[" + String.join(",", keys) + "]";
    }

    /** Sends every held click, in order (render thread). */
    private static void flushClicks(Minecraft client, String why) {
        if (heldClicks.isEmpty()) {
            return;
        }
        int n = heldClicks.size();
        LocalPlayer player = client.player;
        boolean joinHold = !serverStill() && com.killer560.hub.blink.BlinkFeature.isHolding();
        LOGGER.info("[InvWalk] {} held packet(s) sent after {} tick(s) ({}): his last input {} (the server's {}), "
                        + "sprinting={}{}", n, heldClickTicks, why, player == null ? "-" : inputText(player.getLastSentInput()),
                inputText(serverInput), player != null && player.isSprinting(), joinHold ? " - into the Blink hold, behind "
                        + "his still tick" : "");
        sendingHeld = true;
        com.killer560.hub.blink.BlinkFeature.clicksJoinHold = joinHold;
        try {
            while (!heldClicks.isEmpty()) {
                Packet<?> p = heldClicks.pollFirst();
                if (client.getConnection() != null) {
                    client.getConnection().send(p);
                }
            }
        } finally {
            sendingHeld = false;
            com.killer560.hub.blink.BlinkFeature.clicksJoinHold = false;
        }
        heldClickTicks = 0;
    }

    public static long clicksHeld() {
        return clicksHeld;
    }

    public static long closesHeld() {
        return closesHeld;
    }

    public static long inventoryCloses() {
        return inventoryCloses;
    }

    public static int carryingNow() {
        return carrying.size();
    }

    public static long gaveUp() {
        return gaveUp;
    }

    public static int heldNow() {
        return heldClicks.size();
    }

    private static String shortName(String mappingName) {
        return mappingName.startsWith("key.") ? mappingName.substring(4) : mappingName;
    }

    private static String fmt(Vec3 v) {
        return String.format(Locale.ROOT, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z);
    }

    private static long looks;

    /**
     * Look Key: in a screen Inventory Walk is on in this tick, no text box focused, the window active, and the key held
     * (Hold) or pressed once in this screen (Toggle: the next press, or the screen going, ends it). Asked once a frame by
     * InventoryWalkLookMixin; the key is polled only while Inventory Walk is on in a screen.
     */
    public static boolean lookKeyHeld(Minecraft mc) {
        InventoryWalkConfig cfg = InventoryWalkConfig.getInstance();
        int code = cfg.getLookKeyCode();
        Screen screen = McCompat.screen(mc);
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || !active || code == com.killer560.hub.util.KeyUtil.NONE
                || mc.player == null || !mc.isWindowActive() || screen == null || screen.getFocused() instanceof EditBox) {
            lookToggledIn = null;
            lookKeyWasDown = false;
            return false;
        }
        boolean down = com.killer560.hub.util.KeyUtil.isBindDown(mc.getWindow(), code);
        if (cfg.getLookMode() == InventoryWalkConfig.LookMode.HOLD) {
            return down;
        }
        if (down && !lookKeyWasDown) {
            lookToggledIn = lookToggledIn == screen ? null : screen;
        }
        lookKeyWasDown = down;
        return lookToggledIn == screen;
    }

    /** Arrow Keys Turn: the part of a mouse count not yet turned (yaw, pitch), and the frames that turned (testkit). */
    private static double arrowCarryX;
    private static double arrowCarryY;
    private static long arrowTurns;

    /**
     * Arrow Keys Turn: once a frame (InventoryWalkLookMixin, HEAD of {@code handleAccumulatedMovement}), while Inventory
     * Walk is on in this screen with no text box focused, the arrow keys turn him at the set speed. The turn is whole mouse
     * counts at his sensitivity through {@code player.turn} exactly as vanilla's mouse look does, so the server sees an
     * ordinary mouse turn; the rest of a count waits for the next frame.
     */
    public static void arrowTurn(Minecraft mc, double seconds) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || !active) {
            return;
        }
        InventoryWalkConfig cfg = InventoryWalkConfig.getInstance();
        Screen screen = McCompat.screen(mc);
        if (!cfg.isArrowTurn() || mc.player == null || !mc.isWindowActive() || screen == null
                || screen.getFocused() instanceof EditBox) {
            return;
        }
        var w = mc.getWindow();
        int dx = (com.killer560.hub.util.KeyUtil.isKeyDown(w, com.killer560.hub.util.Keys.RIGHT) ? 1 : 0)
                - (com.killer560.hub.util.KeyUtil.isKeyDown(w, com.killer560.hub.util.Keys.LEFT) ? 1 : 0);
        int dy = (com.killer560.hub.util.KeyUtil.isKeyDown(w, com.killer560.hub.util.Keys.DOWN) ? 1 : 0)
                - (com.killer560.hub.util.KeyUtil.isKeyDown(w, com.killer560.hub.util.Keys.UP) ? 1 : 0);
        if (dx == 0 && dy == 0) {
            arrowCarryX = 0;
            arrowCarryY = 0;
            return;
        }
        double f = mc.options.sensitivity().get() * 0.6 + 0.2;
        double perCount = f * f * f * 8.0; // vanilla turnPlayer's factor; Entity.turn then takes 0.15 of it in degrees
        double counts = cfg.getArrowTurnSpeed() * Math.min(Math.max(seconds, 0), 0.1) / (perCount * 0.15);
        arrowCarryX += dx * counts;
        arrowCarryY += dy * counts;
        int cx = (int) arrowCarryX;
        int cy = (int) arrowCarryY;
        arrowCarryX -= cx;
        arrowCarryY -= cy;
        if (cx != 0 || cy != 0) {
            mc.player.turn(cx * perCount, cy * perCount);
            arrowTurns++;
        }
    }

    /** The Look Key started or stopped turning him: one line each, so his log shows the key reached the game. */
    public static void noteLooking(boolean on) {
        LOGGER.info("[InvWalk] Look Key: {}", on ? "mouse turns the view" : "mouse moves the cursor again");
    }

    /** Frames Arrow Keys Turn turned him (testkit). */
    public static long arrowTurns() {
        return arrowTurns;
    }

    private static void sendRaw(Packet<?> p) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) {
            return;
        }
        sendingHeld = true;
        try {
            mc.getConnection().send(p);
        } finally {
            sendingHeld = false;
        }
    }

    public static void noteLook() {
        looks++;
    }

    /** Cursor moves the Look Key turned into a turn (testkit). */
    public static long looks() {
        return looks;
    }

    /** Look Key Mode Toggle has looking on in the open screen (testkit). */
    public static boolean lookToggled() {
        return lookToggledIn != null;
    }

    public static boolean isActive() {
        return active;
    }

    public static long activations() {
        return activations;
    }

    public static long walkingTicks() {
        return walkingTicks;
    }

    public static long clicksWhileWalking() {
        return clicksWhileWalking;
    }

    public static long clicksTotal() {
        return clicksTotal;
    }
}
