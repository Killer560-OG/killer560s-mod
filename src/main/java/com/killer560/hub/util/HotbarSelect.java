package com.killer560.hub.util;

import com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromEntityPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.resources.Identifier;

/**
 * The one way automation changes the held hotbar slot (grim-post-autopilot-1016).
 *
 * <p>Inside {@code Minecraft.tick} (from the first START_CLIENT_TICK handler until END_CLIENT_TICK) the held-item change
 * goes out at once, through vanilla's own {@code MultiPlayerGameMode.ensureHasSentCarriedItem}, so the game mode's
 * {@code carriedIndex} agrees and its {@code tick()} does not send the slot a second time (GrimAC BadPacketsA,
 * LESSONS-AUTOMATION). Anywhere else - an END_CLIENT_TICK handler, a task or packet handler drained between ticks, a
 * render frame - those all run after the tick's {@code client_tick_end}, and a held-item change there is GrimAC "Post"
 * as soon as a transaction answer follows it before the next tick (testkit 62-argrim-1016-autosecret-key: Auto Secret
 * started by its key, END, swapping to the AOTV for a precomputed trip). So outside a tick only the slot is set, exactly
 * as vanilla's scroll wheel does it, and vanilla's {@code MultiPlayerGameMode.tick} sends it at the start of the next
 * tick, before that tick's movement packet (javap 26.1.2: {@code gameMode.tick} at offset 142 of {@code Minecraft.tick},
 * ahead of {@code tickEntities}; a use sent first in that tick sends it itself, from {@code useItem}).
 */
public final class HotbarSelect {

    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-hotbar");
    private static final Identifier HEAD = Identifier.fromNamespaceAndPath("killer560smod", "hotbar_select_head");
    private static final Identifier TAIL = Identifier.fromNamespaceAndPath("killer560smod", "hotbar_select_tail");
    /** Render thread only. */
    private static boolean inTick;
    /** The slot last selected here, and the client tick of it. */
    private static int lastSlot = -1;
    private static long lastTick;
    /** The held slot as last seen or set here; any other one in hand is a pick of his ({@link SlotLoan}). */
    private static int seen = -1;
    private static int picks;
    private static int hisSlot = -1;

    private HotbarSelect() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.addPhaseOrdering(HEAD, Event.DEFAULT_PHASE);
        ClientTickEvents.START_CLIENT_TICK.register(HEAD, client -> tick(client, true));
        ClientTickEvents.START_CLIENT_TICK.addPhaseOrdering(Event.DEFAULT_PHASE, TAIL);
        ClientTickEvents.START_CLIENT_TICK.register(TAIL, HotbarSelect::startDone);
        ClientTickEvents.END_CLIENT_TICK.addPhaseOrdering(HEAD, Event.DEFAULT_PHASE);
        ClientTickEvents.END_CLIENT_TICK.register(HEAD, client -> tick(client, false));
    }

    private static void tick(Minecraft client, boolean start) {
        inTick = start;
        if (start) ticks++;
        if (client.player != null) {
            hisPicks(client.player);
            if (start) probe(client, client.player);
        }
    }

    // ------------------------------------------------------------------ a client that takes one slot change a tick

    /**
     * Some clients cancel every slot packet after the first of a tick and put the old slot back in hand, and their tick ends
     * with the START_CLIENT_TICK handlers, so a change late in one tick also blocks ours at the start of the next. A use
     * behind such a change goes out with the wrong item. Once seen, a second change waits ({@link #swapWouldFlag}) and the
     * server alone is told nothing ({@link #tellServerOnly}).
     */
    private static boolean oneATick;
    /** The level {@link #probe} last looked in, by identity hash. */
    private static int probedIn;
    /** A slot packet went since the last START_CLIENT_TICK ended. */
    private static boolean slotSent;
    private static int refusedAt = -2;
    /** The slot to put back in hand once this START_CLIENT_TICK is over, -1 for none. */
    private static int owedSlot = -1;

    public static boolean oneATick() { return oneATick; }

    /** No further slot change goes through in this tick. */
    public static boolean handSpent() { return oneATick && slotSent; }

    /** A slot asked for in this tick is not the one in hand: what needs its item waits for the next tick. */
    public static boolean refused() { return refusedAt == ticks; }

    /** Once a world: the slot only the server was told a tick ago is taken back before any feature acts, so none finds out the hard way. */
    private static void probe(Minecraft client, LocalPlayer player) {
        int world = System.identityHashCode(client.level);
        if (oneATick || probedIn == world || !slotSent || !serverOnly(player) || swapWouldFlag()
                || !(client.gameMode instanceof MultiPlayerGameModeInvoker mode)) {
            return;
        }
        probedIn = world;
        int shown = shownSlot;
        shownSlot = -1;
        mode.killer560smod$invokeEnsureHasSentCarriedItem();
        if (undone(mode, player, shown)) {
            owedSlot = shown;
        }
    }

    /** Whether the change to {@code slot} just sent was put back. */
    private static boolean undone(MultiPlayerGameModeInvoker mode, LocalPlayer player, int slot) {
        int held = player.getInventory().getSelectedSlot();
        if (held == slot) {
            return false;
        }
        if (!oneATick) {
            oneATick = true;
            LOGGER.info("[Hand] the change to slot {} was put back to {}: this client takes one slot change a tick - a second "
                    + "one waits a tick from now on, and no sword is held for mana between warps", slot + 1, held + 1);
        }
        refusedAt = ticks;
        shownSlot = -1;
        seen = held;
        mode.killer560smod$invokeEnsureHasSentCarriedItem(); // the game mode believes the other slot went
        return true;
    }

    private static void startDone(Minecraft client) {
        slotSent = false;
        if (owedSlot >= 0 && client.player != null && client.player.getInventory().getSelectedSlot() == seen) {
            client.player.getInventory().setSelectedSlot(owedSlot); // vanilla's own tick sends it
            seen = owedSlot;
        }
        owedSlot = -1;
    }

    private static int ticks;
    private static int claimedAt = -2;

    /** An automation's item has to stay in hand until its click is out: call every tick until then. A running route waits. */
    public static void claimHand() { claimedAt = ticks; }

    public static boolean handClaimed() { return ticks - claimedAt <= 1; }

    /** How often he changed the held slot himself (hotbar key, scroll, or the server for him). */
    static int hisPicks(LocalPlayer player) {
        int held = player.getInventory().getSelectedSlot();
        if (held != seen) {
            seen = hisSlot = held;
            picks++;
        }
        return picks;
    }

    /** The slot he last picked himself. */
    static int hisSlot() { return hisSlot; }

    // ------------------------------------------------------------------ GrimAC PacketOrderE (gridexp-1102)

    /**
     * What has left this client since the server's last TICK packet that a held-item change must not follow. GrimAC
     * 2.3.74's experimental PacketOrderE flags a {@code set_carried_item} that arrives after a use, a block click, an
     * entity interact or attack, a release, or a player command (sprint, glide, bed, mount jump) inside one of the
     * server's ticks ({@code PacketOrderProcessor}, reset by every tick packet). A vanilla client can never send that
     * order: its hotbar keys are read before the use and attack keys in {@code handleKeybinds}, and the carried item goes
     * out from {@code ensureHasSentCarriedItem} ahead of the action. The server's tick packet is a movement packet (not a
     * teleport's echo, which vanilla sends on the Connection past the send tap), or {@code client_tick_end} when no
     * movement packet went before it in that tick ({@code GrimProcessor.isTickPacket}). 62-argrim-mimic: the Hyperion's
     * use straight down and the slot handed back in the same tick; 62-argrim-1017-breakerwarp: his lever click, then the
     * breaker node's swap, in one server tick.
     */
    private static String orderConflict;
    private static boolean movedBeforeTickEnd;
    /** A dig or punch went since the last client_tick_end. */
    private static boolean dugInWireTick;

    public static boolean dugInWireTick() { return dugInWireTick; }

    private static int usesInWireTick;

    /** Right-click uses sent since the last client_tick_end (the wire tick); Multi Warp's per-tick cap counts them. */
    public static int usesInWireTick() {
        return usesInWireTick;
    }

    /** From the send tap ({@code RightClickSendMixin}), every packet through the listener, client thread. */
    public static void onPacketSent(net.minecraft.network.protocol.Packet<?> p) {
        if (p instanceof ServerboundSetCarriedItemPacket) {
            slotSent = true;
        }
        if (shownSlot >= 0 && !telling && needsHand(p)) {
            shownSlot = -1;
            took(p);
            LocalPlayer player = Minecraft.getInstance().player;
            if (player != null && Minecraft.getInstance().gameMode instanceof MultiPlayerGameModeInvoker mode) {
                int hand = player.getInventory().getSelectedSlot(); // may have changed since the server was told
                mode.killer560smod$invokeEnsureHasSentCarriedItem();
                if (!(p instanceof ServerboundSetCarriedItemPacket)) undone(mode, player, hand);
            }
        } else if (!telling && needsHand(p) && !(p instanceof ServerboundSetCarriedItemPacket)
                && !(p instanceof ServerboundPunchPacket)) {
            took(p);   // the latest action, also behind vanilla's own slot packet
        }
        if (p instanceof ServerboundPlayerActionPacket || p instanceof ServerboundPunchPacket) {
            dugInWireTick = true;
        }
        if (p instanceof net.minecraft.network.protocol.game.ServerboundMovePlayerPacket) {
            orderConflict = null;
            movedBeforeTickEnd = true;
        } else if (p instanceof net.minecraft.network.protocol.game.ServerboundClientTickEndPacket) {
            if (!movedBeforeTickEnd) {
                orderConflict = null;
            }
            movedBeforeTickEnd = false;
            usesInWireTick = 0;
            dugInWireTick = false;
        } else if (p instanceof net.minecraft.network.protocol.game.ServerboundUseItemPacket) {
            usesInWireTick++;
            orderConflict = "use_item";
        } else if (p instanceof net.minecraft.network.protocol.game.ServerboundUseItemOnPacket) {
            orderConflict = "use_item_on";
        } else if (p instanceof net.minecraft.network.protocol.game.ServerboundInteractPacket) {
            orderConflict = "interact";
        } else if (p instanceof net.minecraft.network.protocol.game.ServerboundAttackPacket) {
            orderConflict = "attack";
        } else if (p instanceof net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket) {
            orderConflict = "player_command";
        } else if (p instanceof net.minecraft.network.protocol.game.ServerboundPlayerActionPacket a
                && (a.getAction() == net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM
                || a.getAction() == net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.STAB)) {
            orderConflict = "player_action " + a.getAction();
        }
    }

    /** True when a held-item change sent now would follow a use / click / attack / command inside one server tick
     *  (GrimAC PacketOrderE): wait for the next tick before swapping. */
    public static boolean swapWouldFlag() { return orderConflict != null || handSpent(); }

    /** What a swap now would follow (for the hold's log line), or null. */
    public static String orderConflict() { return orderConflict == null && handSpent() ? "slot change" : orderConflict; }

    // ------------------------------------------------------------------ a slot only the server is told

    /** The slot in hand here while the server was told another ({@link #tellServerOnly}), -1 while both agree. */
    private static int shownSlot = -1;
    private static boolean telling;

    /** The slot packet leaving now is {@link #tellServerOnly}'s: it acts on nothing. */
    public static boolean telling() { return telling; }

    /**
     * Tells the server that {@code slot} is in hand; his view and every reader of the hand here keep the one shown now. The
     * server hears that one again right ahead of the next packet the hand matters to: vanilla's own
     * {@code ensureHasSentCarriedItem} sends it for a use, click or attack, {@link #onPacketSent} for the rest. Only from
     * {@code MultiPlayerGameMode.tick}, whose own slot send would undo it every tick.
     */
    public static void tellServerOnly(MultiPlayerGameModeInvoker mode, LocalPlayer player, int slot) {
        int shown = player.getInventory().getSelectedSlot();
        telling = true;
        player.getInventory().setSelectedSlot(slot);
        try {
            mode.killer560smod$invokeEnsureHasSentCarriedItem();
        } finally {
            player.getInventory().setSelectedSlot(shown);
            telling = false;
        }
        shownSlot = shown;
    }

    private static net.minecraft.network.protocol.Packet<?> tookBy;
    private static net.minecraft.world.item.ItemStack tookWith;
    private static int tookAt;

    private static void took(net.minecraft.network.protocol.Packet<?> p) {
        LocalPlayer player = Minecraft.getInstance().player;
        tookBy = p;
        tookWith = player == null ? null : player.getMainHandItem();
        tookAt = ticks;
    }

    /** E.g. "use_item HYPERION 1t before": the last action or slot taken back, and the client ticks since (3+ for more). */
    public static String taken() {
        if (tookBy == null) return "nothing";
        int ago = ticks - tookAt;
        return tookBy.type().id().getPath() + (tookWith == null ? "" : " " + ItemNbt.skyblockId(tookWith))
                + (ago >= 3 ? " 3+t before" : " " + ago + "t before");
    }

    /** Whether the server still holds the slot only it was told and nobody changed the one in hand here since. */
    public static boolean serverOnly(LocalPlayer player) {
        return shownSlot >= 0 && shownSlot == player.getInventory().getSelectedSlot();
    }

    /** What the server reads the hand for, takes no slot behind in this tick (a player command), or a slot itself. */
    private static boolean needsHand(net.minecraft.network.protocol.Packet<?> p) {
        return p instanceof ServerboundUseItemPacket || p instanceof ServerboundUseItemOnPacket
                || p instanceof ServerboundInteractPacket || p instanceof ServerboundAttackPacket
                || p instanceof ServerboundPlayerActionPacket || p instanceof ServerboundPunchPacket
                || p instanceof ServerboundPlayerCommandPacket || p instanceof ServerboundPickItemFromBlockPacket
                || p instanceof ServerboundPickItemFromEntityPacket || p instanceof ServerboundSetCarriedItemPacket;
    }

    /** Whether a held-item change sent now goes ahead of this tick's {@code client_tick_end}. */
    public static boolean inTick() { return inTick && Minecraft.getInstance().isSameThread(); }

    /** Whether a feature put {@code slot} in hand in this tick or the last one: any other change is the player's own. */
    public static boolean selectedLately(int slot) { return slot == lastSlot && ActionGate.currentTick() - lastTick <= 1; }

    /**
     * Selects {@code slot} (0-8). @return true when the server was told now; false when the slot was already held, or
     * when vanilla tells it at the start of the next tick (called outside a tick), or when the change was {@link #refused}.
     */
    public static boolean select(Minecraft client, LocalPlayer player, int slot) {
        if (player.getInventory().getSelectedSlot() == slot) return false;
        hisPicks(player);
        if (handSpent() && inTick()) {
            refusedAt = ticks;
            return false;
        }
        player.getInventory().setSelectedSlot(slot);
        lastSlot = slot;
        lastTick = ActionGate.currentTick();
        seen = slot;
        if (!inTick()) return false;
        if (client.gameMode instanceof MultiPlayerGameModeInvoker invoker) {
            invoker.killer560smod$invokeEnsureHasSentCarriedItem();
            return !undone(invoker, player, slot);
        } else {
            // The invoker config did not load: vanilla's next ensureHasSentCarriedItem will send it again.
            player.connection.send(new ServerboundSetCarriedItemPacket(slot));
        }
        return true;
    }
}
