package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.concurrent.ThreadLocalRandom;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.modules.Activities;

/**
 * One global gate that every automated interaction in the mod passes through.
 * <p>
 * killer560 (2026-09-20): "Make sure that stuff like breaker aura, and flicking levers aren't gonna go off in the
 * same packet if that's an issue and something that could ban me", "make sure every type of aura has some sort of
 * coordination so it won't try to for instance brake blocks while I am inside of a terminal or anything like that"
 * and "if I have two levers in my range at once ... have it only pick one and then the other on the next tick".
 * <p>
 * Each feature used to carry its own {@code lastClickMs}, which stops that feature double-clicking but does nothing
 * about two different features deciding to act on the same client tick. Two interaction packets in one tick is not
 * something a hand can produce, and it is exactly the pattern server-side anti-cheat looks for. This class enforces,
 * globally:
 * <ul>
 *   <li><b>One automated interaction per client tick</b> - the first accepted claim owns the tick.</li>
 *   <li><b>A minimum spacing</b> between consecutive automated interactions ({@link #setMinSpacingTicks}).</li>
 *   <li><b>Context</b>: a {@link Kind#WORLD} actor never fires while a CONTAINER screen is open (see the
 *       WORLD case below for why only containers); a {@link Kind#SCREEN} actor
 *       only fires while the exact screen it believes it is driving is the focused one.</li>
 *   <li><b>Mutual exclusion</b> between the two classes: for {@link #CROSS_CLASS_TICKS} ticks after a GUI
 *       automation clicks, world auras stand down, and vice versa.</li>
 *   <li><b>Transition safety</b>: nothing fires in the ticks around a screen opening/closing, a world/dimension
 *       swap, or a teleport/leap (a position jump), which is where this goes wrong in practice.</li>
 * <h2>Every actor ticks at the START of the tick</h2>
 * Not a style choice, and not about this gate: a vanilla client decides what to interact with <i>before</i> it
 * reports where it is, so its dig/use packet leaves earlier in {@code Minecraft#tick} than the player's own
 * movement packet. Fabric's {@code END_CLIENT_TICK} runs after that movement packet, so automation hung there
 * sends interactions in a sequence no vanilla client produces - which is cheap for a server to notice and has
 * nothing to do with how fast or how many.
 * <p>
 * Measured 2026-09-27 against a live GrimAC on a dedicated server, with a by-hand control in the same arena:
 * Breaker Aura on {@code END_CLIENT_TICK} drew <b>808</b> "Post - player digging" violations in one run, one
 * per break, at its default rate of one block a tick; the identical run on {@code START_CLIENT_TICK} drew
 * <b>zero</b>. Secret Triggerbot, a different feature sending a different packet, drew 17 from 17 clicks and
 * the by-hand control was clean both times. So the interaction-sending features were moved - but NOT all of
 * them, and this line used to claim otherwise. Audited properly 2026-09-29 across all 111
 * {@code END_CLIENT_TICK} registrations: {@code Ap3Feature} and {@code AutoRoutesFeature} still tick on END
 * and still send block, item and hotbar packets from there. Fast Leap's END poll was removed in the same
 * pass (it duplicated one that already ran on START). About seventeen further END features send only chat
 * or a server command, which is where the "about twenty" in CLAUDE.md came from.
 * <p>
 * This gate observes on {@code START_CLIENT_TICK} as well, and {@link #onClientTick} ROLLS the per-tick want
 * list. An actor whose handler ran before it would ask for the tick and then have the request wiped, and the
 * priority yielding below would silently stop working. That is why the gate is registered first thing in
 * {@code ModBoot#onInitializeClient}, ahead of every feature, rather than in the package that owns
 * its settings.
 * <p>
 * A render frame happens after the tick's movement packet too, so a click sent from one is the same GrimAC Post
 * as one sent from {@code END_CLIENT_TICK}. Goldor Triggerbot, Arrow Align's Trigger Bot and Aura, Simon Says'
 * Trigger Bot and Rotate Mode click, and Auto i4's shots all did until 2026-10-11 (testkit 786-788, 831-835);
 * they now send at the start of the tick, delays in whole ticks ({@link #delayTicks}) and click rates kept on
 * average by scheduling each click from the last one's due time rather than from when it went out. Turning the
 * camera every frame is fine - only the packet has to wait for the tick.
 *
 *   <li><b>Deterministic priority</b>: {@link Actor} is declared highest-priority first. A lower-priority actor
 *       that saw a higher-priority actor asking on the previous tick waits (for at most
 *       {@link #MAX_YIELD_TICKS} ticks, so nothing starves) instead of stealing the slot.</li>
 * </ul>
 * This only ever <i>delays</i> an action; it never invents one, and it never changes a feature's own click delay.
 * <p>
 * Not a Fabric-API class on purpose: {@link #onClientTick(Minecraft)} is registered by
 * {@code DungeonExtrasFeature.register()} on {@code START_CLIENT_TICK}, which always runs before every
 * {@code END_CLIENT_TICK} feature regardless of registration order. Until that first observation lands
 * {@link #armed} is false and only the wall-clock spacing applies, so a missing registration can never wedge every
 * feature off.
 */
public final class ActionGate {

    private static final Logger LOGGER = ModLog.get("killer560smod-actiongate");

    /** Ticks the other class of actor must stay quiet for after an interaction. */
    public static final int CROSS_CLASS_TICKS = 4;
    /** Ticks nothing may act for after a screen opens or closes. */
    public static final int SCREEN_SETTLE_TICKS = 3;

    /** A purely client-side screen whose opening and closing the server never sees and that never stands in for a
     *  server menu: it starts no screen settle (Queue Leap's menu, whose pick must click the real one at once). */
    public interface NoSettleScreen {
    }
    /** Ticks nothing may act for after the level object is replaced (world/dimension swap, respawn). */
    public static final int WORLD_SETTLE_TICKS = 20;
    /** Ticks nothing may act for after the player is moved a long way in one tick (leap, teleport, setback). */
    public static final int TELEPORT_SETTLE_TICKS = 6;
    /** Squared blocks of single-tick movement that counts as a teleport rather than running. */
    private static final double TELEPORT_DIST_SQ = 16.0;
    /** How long a low-priority actor may be made to wait for a higher-priority one before it goes anyway. */
    public static final int MAX_YIELD_TICKS = 2;

    private static final long LOG_EVERY_MS = 5_000L;

    /** What an automated action interacts with, which decides the screen rules it has to obey. */
    public enum Kind {
        /** Blocks/entities in the world. Must never fire while any screen is open. */
        WORLD,
        /** Slots inside a container the feature is driving. Must only fire while that exact screen is focused. */
        SCREEN,
        /** A chat command. No screen rules, but still takes a slot so it can't ride along with a click. */
        COMMAND,
        /**
         * A hotbar slot change (the held-item packet). Never while a container is open, visible or headless (a vanilla
         * client cannot change its held slot with a menu up), but no cross-class wait and no teleport settle: it aims
         * at nothing in the world and clicks nothing in a menu. Takes the tick's slot like everything else.
         */
        HOTBAR
    }

    /**
     * Every automated actor in the mod, <b>declared highest priority first</b>. When two want the same tick the
     * earlier one here wins; see {@link #shouldYield}.
     * <p>
     * Order rationale: things that lose the run if they are late come first (route execution, ultimates, terminals,
     * the boss levers), then puzzle/phase work, then the convenience auras, then the "no one dies if this is a tick
     * late" shop/farm automation.
     * <p>
     * <b>A constant declared here is not a promise that anything calls it.</b> That is exactly how the
     * Experimentation Table shipped unprotected - {@code EXPERIMENTS} existed from day one and no code in that
     * package ever called {@link #tryAct}, so every click there went out ungated while the enum made it look
     * covered. The 2026-09-21 audit wired up {@code DOOR_OPENER}, {@code AUTO_ULT} and {@code CHOCOLATE_FACTORY},
     * which had the same problem. Still NOT wired, deliberately, and marked below: {@link #I4} and
     * {@link #PUZZLE_SCREEN}. If you add a constant, wire it in the same change.
     */
    public enum Actor {
        /**
         * AP3 / Auto Routes / auto-clear executors.
         *
         * <p>This said "reserved, not wired up yet". It IS wired: {@code Ap3Executor} claims the tick as
         * ROUTE at eight send sites. Note that winning this gate does not make a send Post-safe - the gate
         * returns immediately and the caller sends synchronously in its own handler, so it arbitrates WHO
         * acts and never changes WHEN the packet leaves relative to the movement packet.
         */
        ROUTE(Kind.WORLD),
        /** Class ultimate fired off a chat trigger. Losing the tick loses the ult, so it sits near the top. */
        AUTO_ULT(Kind.WORLD),
        /** Fast/Auto Leap's (and AP3's / I4's) Spirit Leap, swap and use in one tick then the click (killer560, 2026-10-13: "swap to your
         *  leap, open it, then leap to the person, then swap back"): the swap to the leap and back, the item use that
         *  opens the menu, and the click on the target's head. One flow, so the use does not hold the click for
         *  {@link #CROSS_CLASS_TICKS}. Wired in {@code fastleap.LeapManager}, its only caller. */
        LEAP_HOTBAR(Kind.HOTBAR, "leap"),
        LEAP_USE(Kind.WORLD, "leap"),
        LEAP_MENU(Kind.SCREEN, "leap"),
        /** Auto Terminals solving an open terminal GUI. */
        TERMINAL_SOLVER(Kind.SCREEN),
        /** Terminal Aura / Terminal Triggerbot right-clicking the terminal block in the world. */
        TERMINAL_AURA(Kind.WORLD),
        /** Lights Device's Triggerbot (the S2 Lights lever under the crosshair) and Aura (the Lights levers in range):
         *  their own actors since 2026-10-15 (killer560: "it should not be impacted by other auras"), so no other aura's
         *  claim is theirs and priority puts them ahead of Secret Aura. Wired in {@code lightsdevice.LightsDeviceFeature}. */
        LIGHTS_TRIGGER(Kind.WORLD),
        LIGHTS_AURA(Kind.WORLD),
        /** In Boss (the old Lever Aura): S2's section levers. */
        LEVER_AURA(Kind.WORLD),
        /** Simon Says (Device) button clicking. */
        SIMON_SAYS(Kind.WORLD),
        /** Auto Puzzles / the boulder + water solvers clicking in the world. */
        PUZZLE_WORLD(Kind.WORLD),
        /** Auto Quiz's button press, and right after a landing the puzzle clicks that re-read their target every tick
         *  ({@code AutoPuzzleUtil.freshClick}): waives the teleport settle like Secret Aura. It re-picks its button from this
         *  tick's eye, so nothing is stale after a landing; the quiet tick after a server position stays (a use beside the accept is
         *  RotationPlace). The settle held the press 6 ticks after every warp into the room. */
        QUIZ_PRESS(Kind.WORLD),
        /** Auto Puzzles clicking inside a puzzle GUI. NOT WIRED (2026-09-21 audit): no puzzle auto in this mod
         *  clicks inside a GUI yet - every one of them is a world interact through {@code PUZZLE_WORLD}. Kept
         *  because the slot is reserved, not because anything is covered by it. */
        PUZZLE_SCREEN(Kind.SCREEN),
        /** Auto Clear's melee on a Shadow Assassin whose leap refuses its casts, and on a mob hitting him while an
         *  auto puzzle waits (autoclear/DefendMelee): below the puzzles, so a puzzle's click always has the tick. */
        DEFEND(Kind.WORLD),
        /** Goldor / Storm arrow-align triggerbot. */
        ARROW_ALIGN(Kind.WORLD),
        /** Blood camp triggerbot. */
        BLOOD_CAMP(Kind.WORLD),
        /** i4 sensor automation. <b>NOT WIRED</b> (2026-09-21 audit, left for killer560 to call): {@code
         *  AutoI4Feature} fires the bow through {@code gameMode.useItem} on its own CPS clock with no gate
         *  check at all, so an i4 shot can still share a tick with a world aura. Wiring it is not free - the
         *  gate's one-tick floor plus jitter caps any actor at roughly 14-20 clicks/second, and i4's configured
         *  CPS can be set above that, so the gate would quietly slow the device down. Needs a live decision
         *  before it is turned on. */
        I4(Kind.WORLD),
        /** Mask Invincibility's death-item swap: the /stats command, the click in its menu, and the rod cast.
         *  Three actors because they are three different kinds of action and the gate's rules differ per kind. */
        /** Goldor trigger bot's click. */
        GOLDOR_TRIGGER(Kind.WORLD),
        /** Terminator Auto Clicker's left click (cheat build, featH-1109). */
        TERMINATOR_CLICK(Kind.WORLD),
        /** Storm Bow (cheat build, stormm5-1111): the Last Breath release at its charge tick, then the Terminator swap. */
        STORM_BOW(Kind.WORLD, "stormbow"),
        STORM_BOW_HOTBAR(Kind.HOTBAR, "stormbow"),
        /** Auto Stun Goldor (cheat build): the Last Breath draw and release from the i4 plate, and its swaps. */
        AUTO_I4_STUN(Kind.WORLD, "autoi4stun"),
        AUTO_I4_STUN_HOTBAR(Kind.HOTBAR, "autoi4stun"),
        /** Auto M5 (cheat build, stormm5-1111): the Ragnarock cast with its swaps, and the hits on the real Livid. */
        M5_HOTBAR(Kind.HOTBAR, "m5"),
        M5_WORLD(Kind.WORLD, "m5"),
        /** Auto Debuff (cheat build, M7 P5): the Last Breath draws, Ice Spray and the hits on his dragon, and their swaps. */
        AUTO_DEBUFF_HOTBAR(Kind.HOTBAR, "autodebuff"),
        AUTO_DEBUFF(Kind.WORLD, "autodebuff"),
        /** Relic Triggerbot (M7 P5): picking up the aimed relic and placing it on the aimed cauldron. Wired in
         *  {@code witherdragons.RelicHelpersFeature}, its only caller. */
        RELIC(Kind.WORLD),
        MASK_SWAP_CMD(Kind.COMMAND),
        MASK_SWAP_MENU(Kind.SCREEN),
        MASK_SWAP_ROD(Kind.WORLD),
        /** Auto Door Opener. */
        DOOR_OPENER(Kind.WORLD),
        /** Auto Secret's LEFT click on a wither or blood door (WitherDoorOpener). Waives the teleport settle like Breaker
         *  Aura: it re-reads the door's surface from his eye on the tick it clicks, and the landing is the server's. With
         *  Auto Secret's trips ending on the confirmed landing (acwaits2-1121) the settle held every door click 6 ticks. */
        DOOR_TAP(Kind.WORLD, null, true),
        SECRET_AURA(Kind.WORLD),
        /** Secret Triggerbot. */
        SECRET_TRIGGER(Kind.WORLD),
        /** Breaker Aura. Waives the teleport settle: it picks its blocks afresh every tick from where he stands, and a
         *  landing is already confirmed to the server before the next tick starts (killer560, 2026-10-22: it "must
         *  break the very next tick after the teleport"; the settle held it six). The screen settle too (a leap's menu
         *  closing held it three). */
        BREAKER_AURA(Kind.WORLD, null, true),
        /** Auto Fairy Souls (cheat build): the click on a soul and an escape's Ender Pearl throw, one a tick. Wired in
         *  {@code pathfinding.AutoSoulRunner#tickCollect} and {@code pathfinding.EnderPearlHopper#tick}. Islands only,
         *  never in a run, so it sits below the dungeon auras. */
        FAIRY_SOUL(Kind.WORLD),
        /** Auto Croesus clicking inside the Croesus menus. */
        CROESUS(Kind.SCREEN),
        /** Auto Croesus right-clicking the Croesus NPC to re-open the menu - the one world step in that flow. */
        CROESUS_NPC(Kind.WORLD),
        /** Auto Quiz / Weirdos / experiment solvers clicking in their GUI. */
        EXPERIMENTS(Kind.SCREEN),
        CHOCOLATE_FACTORY(Kind.SCREEN),
        /** Auto GFS (a {@code /gfs} command, not a click). */
        AUTO_GFS(Kind.COMMAND),
        /** Pet Wheel clicking a slot in the real /pets menu after a wheel selection. */
        PET_WHEEL_MENU(Kind.SCREEN),
        /** Pet Wheel sending the /pets command itself. The summon's /pets is the player's own pick and goes through
         *  {@link #noteCommand} (never held); the Edit Pets right-click still asks {@link #tryAct}. */
        PET_WHEEL_CMD(Kind.COMMAND),
        /** Loadout Keybinds' "Open, Swap, Close" mode clicking the loadout in the menu its /loadouts opened, and
         *  closing that menu ({@code loadoutkeybinds.LoadoutSwapper}). */
        LOADOUT_SWAP_MENU(Kind.SCREEN),
        /** The /loadouts that "Open, Swap, Close" sends on his key press: his own input, so it goes through
         *  {@link #noteCommand} ({@code loadoutkeybinds.LoadoutSwapper#request}). */
        LOADOUT_SWAP_CMD(Kind.COMMAND),
        /** Auto Inventory Sorter clicking slots in the player's own inventory screen to apply a saved layout
         *  (killer560: "I should be able to save item locations in my inventory and have them sorted there"). A
         *  convenience, not a race-losing action - sits with the shop/farm automation at the bottom. */
        INVENTORY_SORTER(Kind.SCREEN),
        /** Slot Binds' hold-and-release drag: the player holds the bind key over one slot, releases it over a hotbar
         *  pairing, and the swap is sent one tick later from {@code slotbinds.SlotBindsFeature} (2026-10-18). Player
         *  input, not automation, but it goes through the gate so it never shares a tick with another click. */
        SLOT_BIND(Kind.SCREEN),
        /** Auto Sell clicking sellable items in whatever NPC screen is open (killer560: "add an auto sell feature
         *  you can refrence another mod for it" - the source has no auto-sell module to port; see
         *  {@code autosell.AutoSellFeature}'s class doc). Same "no one dies if this is a tick late" bucket. */
        AUTO_SELL(Kind.SCREEN),
        /** Dungeons Autopilot's Sell When Nearly Full sending {@code /trades} ({@code autosecret.SellWhenFull#ask}, its only
         *  caller): it asks for a still body itself, so no teleport settle. */
        AUTO_SELL_CMD(Kind.COMMAND, null, true),
        /** Quick Drop (cheat build, 2026-11-30) throwing list items out of the player's own inventory screen after he idles.
         *  {@code autosell.QuickDropFeature} is its only caller. */
        QUICK_DROP(Kind.SCREEN),
        /** Auto Anvil putting matching enchanted books into Hypixel's anvil and combining them (killer560,
         *  2026-10-07). Shop-side convenience, same bucket as Auto Sell; wired in {@code AutoAnvilFeature#click},
         *  its only click site. */
        AUTO_ANVIL(Kind.SCREEN),
        /** Auto Tune (cheat build, 2026-11-23) clicking the Color, Speed, Pitch and Pause buttons of the Moonglade Beacon's
         *  Tune Frequency / Upgrade Signal Strength menus. {@code foraging.BeaconAutoTuner#click} is its only caller. */
        BEACON_TUNE(Kind.SCREEN),
        /** Auto Melody's Harp middle-clicking the note slots of a "Harp - song" menu ({@code islands.AutoHarpFeature}) and
         *  clicking the next song in Melody's list ({@code islands.HarpRepeat}). */
        ISLAND_HARP(Kind.SCREEN),
        /** The press of his use key on the harp under his crosshair that starts the next song. Wired in
         *  {@code islands.HarpRepeat}, its only caller. */
        HARP_OPEN(Kind.WORLD),
        /** His own key (or bound mouse button) playing a note in Melody's Harp ({@code islands.HarpHelperFeature}): his
         *  input, sent at once and never held; it only takes the tick if free ({@link #noteHisClick}). */
        HARP_KEY(Kind.SCREEN),
        /** The Bazaar-to-NPC Flipper's {@code /bz <item>} and {@code /trades} sends (killer560, 2026-09-29:
         *  "a bazaar flipper"). A command, so {@link Kind#COMMAND}. Same "no one dies if this is a tick late"
         *  bucket as Auto Sell - it is shop automation in the Hub, never in a run. Wired in the same change
         *  that declared it, per the warning above this enum: {@code BazaarFlipFeature#sendCommand} is one
         *  caller; the other is {@code BazaarFlipFeature#fillSign}, the Done press on Hypixel's Custom Amount sign
         *  (a sign update packet, no container, 2026-10-16). */
        BAZAAR_FLIP_CMD(Kind.COMMAND),
        /** The Bazaar-to-NPC Flipper clicking inside Hypixel's Bazaar product menu or the {@code /trades} NPC
         *  menu. {@code BazaarFlipFeature#click} is its only caller. */
        BAZAAR_FLIP_MENU(Kind.SCREEN),
        /** The AH Flipper macro's {@code /viewauction <id>} (cheat build, 2026-11-01). Same shop bucket as the Bazaar
         *  Flipper. {@code ahflip.AhFlipMacro#tick} is its only caller. */
        AH_FLIP_CMD(Kind.COMMAND),
        /** The AH Flipper macro clicking Buy Item Right Now and Confirm in Hypixel's BIN Auction View / Confirm Purchase.
         *  {@code ahflip.AhFlipMacro#click} is its only caller. */
        AH_FLIP_MENU(Kind.SCREEN),
        /** Auto Relist's {@code /ah} and its Done on Hypixel's price sign (cheat build, 2026-11-02). Same shop bucket.
         *  {@code ahflip.AhRelistMacro#reopen} and {@code #fillSign} are its callers. */
        AH_RELIST_CMD(Kind.COMMAND),
        /** Auto Relist clicking in /ah's menus (View Bids, Manage Auctions, Collect Auction, Create BIN Auction, Confirm).
         *  {@code ahflip.AhRelistMacro#click} is its only caller. */
        AH_RELIST_MENU(Kind.SCREEN),
        /** Auto Reclaim (cheat build, 2026-11-17): the {@code /accessories}, {@code /enderchest}, {@code /backpack} and {@code /reclaim} sends. {@code autoreclaim.ReclaimMenu} is its only caller. */
        AUTO_RECLAIM_CMD(Kind.COMMAND),
        /** Auto Reclaim clicking in a storage page and in the Reclaim Menu. Same caller. */
        AUTO_RECLAIM_MENU(Kind.SCREEN),
        /** Swap To Drill On Pigeon (killer560, 2026-11-03): the held-slot change to the best drill right after a Royal
         *  Pigeon use, before the Commissions menu opens. {@code miningqol.PigeonDrillSwap} is its only caller. */
        PIGEON_DRILL(Kind.HOTBAR),
        /** Auto Superboom (cheat build, 2026-11-08): the swap to the Superboom as his click on a cracked wall goes out, and the
         *  swap back a tick later. {@code autosuperboom.AutoSuperboomFeature} is its only caller. */
        SUPERBOOM_SWAP(Kind.HOTBAR),
        /** Powder Chest Triggerbot's right click on a Crystal Hollows treasure chest (cheat build, 2026-11-04).
         *  {@code powdermining.PowderChestTriggerbot#tick} is its only caller. */
        POWDER_CHEST_TRIGGER(Kind.WORLD),
        /** Powder Chest Triggerbot's swap to the highest Gemstone Powder drill, a tick before its click. Same caller. */
        POWDER_CHEST_SWAP(Kind.HOTBAR),
        /** Auto Kick sending "p kick &lt;name&gt;" once a floor's target time is missed (killer560: "create
         *  auto kick... The kick based off of timed comp of a floor and whatnot" own
         *  auto-kick). A command, not a click, so {@link Kind#COMMAND} - no screen rules, same as
         *  {@code AUTO_GFS}/{@code PET_WHEEL_CMD}. Declared last (lowest priority): unlike a route step or a
         *  boss lever, losing this tick to something else costs nothing - {@code AutoKickFeature} already
         *  rate-limits its own kicks well below one per tick on top of whatever this gate adds. */
        AUTO_KICK(Kind.COMMAND),
        /** Map Cycler's /joininstance re-roll (roomcycle-1118): one command at least 30 s apart, nothing lost if a tick late. */
        MAP_CYCLER(Kind.COMMAND),
        /** Map Cycler's one click on the Undersized party screen's "play anyway" item. */
        MAP_CYCLER_CLICK(Kind.SCREEN),
        /** A warp, /skyblock or chat line he confirmed on his phone. {@code phonelink.PhoneActions} is its only caller. */
        PHONE_CMD(Kind.COMMAND);

        private final Kind kind;
        /** Actors that are steps of one sequence (one item use opening the menu its next step clicks) share a flow,
         *  and the cross-class wait does not apply between them. Null: its own. */
        private final String flow;
        /**
         * True for an actor that is never held by {@link #TELEPORT_SETTLE_TICKS}. The settle exists because a target
         * chosen BEFORE a jump is stale after it; an actor that re-reads the world and his position on the tick it acts
         * has nothing stale to send. Nor is the position in doubt: the client answers the server's position packet (the
         * accept and a movement packet) while handling it, before the next tick's START, so the server already holds the
         * landing the action is aimed from.
         */
        private final boolean freshEachTick;

        Actor(Kind kind) {
            this(kind, null);
        }

        Actor(Kind kind, String flow) {
            this(kind, flow, false);
        }

        Actor(Kind kind, String flow, boolean freshEachTick) {
            this.kind = kind;
            this.flow = flow;
            this.freshEachTick = freshEachTick;
        }

        public Kind kind() { return kind; }
    }

    private static final Actor[] ACTORS = Actor.values();
    private static final int COUNT = ACTORS.length;

    // Settings (owned + persisted by DungeonExtrasConfig, pushed in on load/save).
    /**
     * No wall-clock spacing at all: ONE action per tick is the whole rule, and a tick is 50 ms, so twenty a second
     * is the ceiling by arithmetic rather than by a timer.
     * <p>
     * killer560 (2026-09-23): "make it so there is a max of 20. I dont care about ms delay just that it isnt
     * multiple things on the exact same tick." It used to add 50-70 ms on top of the per-tick claim, which capped
     * every automation in the mod at about fourteen a second and made Breaker Aura feel slower than the clients he
     * compares it to. The per-tick claim below is untouched and is what actually matters: two features can still
     * never act on the same tick.
     */
    private static final int minSpacingTicks = 0;

    private static boolean armed = false;
    private static long tick = 0L;
    private static long claimedTick = Long.MIN_VALUE;
    private static Actor claimant = null;
    private static long lastActionNanos = Long.MIN_VALUE / 4;
    /** The spacing this particular gap has to clear, re-rolled after every accepted action (see {@link #rollSpacing}). */
    private static long spacingNanos = 0L;
    private static long lastWorldTick = Long.MIN_VALUE / 4;
    private static long lastScreenTick = Long.MIN_VALUE / 4;
    /** The tick any automation last took the gate (a world, screen, hotbar or command action): see {@link #automationActedWithin}. */
    private static long lastClaimTick = Long.MIN_VALUE / 4;
    private static Actor lastWorldActor = null;
    private static Actor lastScreenActor = null;
    /** What a WORLD claim replaced this tick, so {@link #unclaim} can put it back. */
    private static long undoClaimedTick, undoLastClaimTick, undoActionNanos, undoSpacingNanos, undoWorldTick;
    private static Actor undoClaimant, undoWorldActor;
    private static long settleUntilTick = Long.MIN_VALUE;
    private static long teleportSettleUntilTick = Long.MIN_VALUE;
    private static int prevPackets;
    /** The one quiet tick after any server position packet, kept apart from the jump settle (see tryActInternal). */
    private static long positionQuietUntilTick = Long.MIN_VALUE;
    /** The screen-transition settle, kept apart from {@link #settleUntilTick} so a fresh-each-tick world actor can waive it. */
    private static long screenSettleUntilTick = Long.MIN_VALUE;
    /** The last tick the puzzle autos are not held by the teleport settle after a map trip ({@link #mapTripEnded}). */
    private static long mapLandingUntilTick = Long.MIN_VALUE;
    private static Actor selfTeleportActor = null;
    private static long selfTeleportUntilTick = Long.MIN_VALUE;

    private static final boolean[] WANTED_THIS_TICK = new boolean[COUNT];
    private static final boolean[] WANTED_LAST_TICK = new boolean[COUNT];
    private static final int[] YIELD_STREAK = new int[COUNT];
    private static final long[] LAST_LOG_MS = new long[COUNT];
    private static final String[] LAST_LOG_REASON = new String[COUNT];

    private static WeakReference<Screen> prevScreen = new WeakReference<>(null);
    /** The open container as of this tick's start and the tick it changed in. */
    private static WeakReference<AbstractContainerMenu> prevMenu = new WeakReference<>(null);
    private static long menuTick = Long.MIN_VALUE;
    private static WeakReference<ClientLevel> prevLevel = new WeakReference<>(null);
    private static Vec3 prevPos = null;

    private ActionGate() {
    }


    /**
     * True while a CONTAINER screen is open - the only kind of screen a world action must stand down for.
     * <p>
     * Hypixel opened that container, so it knows the menu is up, and a world interaction sent while it is up
     * is something no legitimate client produces. A purely client-side screen (this mod's menu, the HUD
     * editor, chat, the pause menu) is invisible to the server, so acting with one open is indistinguishable
     * from ordinary play. Features call this instead of testing {@code McCompat.screen(client) != null}, which blocked
     * far more than safety required (killer560, 2026-09-20).
     */
    public static boolean containerScreenOpen(Minecraft client) {
        return client != null && McCompat.screen(client) instanceof AbstractContainerScreen<?>;
    }

    // killer560, 2026-09-21, asked where the Action Gate settings should live: "Everything should by default
    // be one tick and be unchangable. Thus it wont need a tab." So there is no setting, no tab and no way to
    // switch this off - it exists to stop the mod emitting two interactions in a tick, and a switch to turn
    // that back on is a switch to make himself detectable.
    //
    // What it no longer does is add milliseconds. killer560, 2026-09-23: "make it so there is a max of 20. I
    // dont care about ms delay just that it isnt multiple things on the exact same tick." One action per tick
    // IS twenty a second, so the ceiling he asked for falls out of the rule itself and needs no timer. The
    // jitter that used to sit on top bought a little irregularity and cost about six actions a second, which
    // is what made Breaker Aura feel slower than the clients he compares it against.
    public static boolean isEnabled() { return true; }

    /** True when automation took the gate within the last {@code ticks} ticks (a menu opening now is probably its own). */
    public static boolean automationActedWithin(int ticks) { return tick - lastClaimTick <= ticks; }

    /** The client tick count, advanced at the start of every client tick ({@link #onClientTick}). */
    public static long currentTick() { return tick; }

    /** Whether an automated action was accepted within the last {@code ms} milliseconds. */
    public static boolean actedWithin(long ms) { return System.nanoTime() - lastActionNanos < ms * 1_000_000L; }

    /** The actor that holds this tick (1 + its ordinal), 0 for none: bug report event log. */
    public static int claimantIdNow() { return claimant != null && claimedTick == tick ? claimant.ordinal() + 1 : 0; }

    /** His own press of {@code key} waiting for this tick's handleKeybinds, after every START_CLIENT_TICK actor. */
    public static boolean hisClickQueued(net.minecraft.client.KeyMapping key) {
        return key instanceof com.killer560.hub.util.mixin.ZpewKeyMappingAccessor k && k.killer560smod$getClickCount() > 0;
    }

    /** Sets {@code key}'s queued presses to {@code n}; returns how many it had. */
    public static int setClicks(net.minecraft.client.KeyMapping key, int n) {
        if (!(key instanceof com.killer560.hub.util.mixin.ZpewKeyMappingAccessor k)) return 0;
        int was = k.killer560smod$getClickCount();
        k.killer560smod$setClickCount(n);
        return was;
    }

    /** His right-click presses moved off a tick a feature clicked in ({@link #holdHisUse}); queued again next tick. */
    private static int heldUse;
    private static long heldUseTick = -1L;

    /** A feature clicks now: his own right click waits one tick (GrimAC MultiPlace beside a block, MultiActionsF for block and entity). */
    public static void holdHisUse(Minecraft client) {
        if (client.hitResult != null && client.hitResult.getType() != net.minecraft.world.phys.HitResult.Type.MISS) {
            holdHisCast(client);
        }
    }

    /** {@link #holdHisUse} for a cast on the air too: it gives a turned body back before the turn's click. */
    public static void holdHisCast(Minecraft client) {
        if (hisUseGoesThisTick(client)) {
            heldUse += setClicks(client.options.keyUse, 0);
            heldUseTick = tick;
        }
    }

    private static long yieldedUseTick = -100L;

    /**
     * For an act of ours that needs a look the server heard a tick earlier: true = send nothing, his right click goes this
     * tick. Given up once, the next time his waits a tick instead: clicks at a block, which themselves wait a tick after
     * our turn, else fall on every ready act.
     */
    public static boolean actWaitsForHisUse(Minecraft client) {
        if (!hisUseGoesThisTick(client)) return false;
        if (tick - yieldedUseTick > 5) {
            yieldedUseTick = tick;
            return true;
        }
        yieldedUseTick = -100L;
        holdHisCast(client);
        return false;
    }

    /** The tick {@link #waitHisUse} last moved his click off, and whether that click is still to be queued again. */
    private static long waitedUseTick = -2L;
    private static boolean useWaiting;

    /**
     * His right click, already taken off the queue at the head of {@code startUseItem}, goes next tick instead. False
     * when the last tick's already did: it never waits twice.
     */
    static boolean waitHisUse(Minecraft client) {
        if (tick - waitedUseTick <= 1) return false;
        heldUse += 1 + setClicks(client.options.keyUse, 0);
        waitedUseTick = heldUseTick = tick;
        useWaiting = true;
        return true;
    }

    /** His own use must not go now ({@code LeftClickEtherwarpMinecraftMixin}). */
    public static boolean holdsHisUse() { return heldUseTick == tick; }

    /** A click of his waited for a turn of ours a moment ago ({@link #waitHisUse}): he is clicking at a block. */
    public static boolean hisUseWaitedLately() { return tick - waitedUseTick <= 10; }

    /** The tick a use of ours last let his attack go first, and his attack clicks moved off the tick after ({@link #useWaitsForHisAttack}). */
    private static long attackFirstTick = -2L;
    private static long heldAttackTick = -2L;
    private static int heldAttack;

    /**
     * A use of ours is due and his attack is queued: one tick cannot carry both (an attack after a use is GrimAC
     * PacketOrderI, a use after an attack PacketOrderJ). His goes first and the use the tick after; queued again then (he
     * attacks every tick), his click waits one tick instead, as under AP3's held-back act. It also waits behind his drop or
     * offhand key and a bow let go. True = send nothing this tick.
     */
    public static boolean useWaitsForHisAttack(Minecraft client) {
        if (hisKeyGoesThisTick(client)) {
            return true;
        }
        if (!hisClickQueued(client.options.keyAttack)) {
            return false;
        }
        if (tick - attackFirstTick != 1) {
            attackFirstTick = tick;
            return true;
        }
        heldAttack += setClicks(client.options.keyAttack, 0);
        heldAttackTick = tick;
        return false;
    }

    /** His attack held last tick goes in this one: a body still turned for our use is given back before it. */
    public static boolean heldAttackGoesNow() { return heldAttackTick == tick - 1; }

    /** Ticks in a row his drop or offhand key may hold our acts back: a key held down comes again every tick. */
    private static final int KEY_YIELD_MAX = 3;
    private static long keyYieldTick = Long.MIN_VALUE / 4;
    private static int keyYields;

    /** His drop key (a class ability in a dungeon) or offhand key goes out in this tick's handleKeybinds, after us:
     *  vanilla sends neither behind a use, block click or attack in one tick (GrimAC PacketOrderG). */
    public static boolean hisDropQueued(Minecraft client) {
        if (!hisClickQueued(client.options.keyDrop) && !hisClickQueued(client.options.keySwapOffhand)) {
            return false;
        }
        if (keyYieldTick != tick) {
            keyYields = keyYieldTick == tick - 1 ? keyYields + 1 : 1;
            keyYieldTick = tick;
        }
        return keyYields <= KEY_YIELD_MAX;
    }

    /** {@link #hisDropQueued}, or a drawn bow let go: this tick's handleKeybinds releases it behind us (GrimAC PacketOrderI). */
    private static boolean hisKeyGoesThisTick(Minecraft client) {
        return hisDropQueued(client) || client.player != null && client.player.isUsingItem()
                && !client.options.keyUse.isDown() && McCompat.screen(client) == null;
    }

    /** His attack, or a key of his that no use, block click or attack of ours may go ahead of in one tick either. */
    public static boolean hisActGoesThisTick(Minecraft client) {
        return hisClickQueued(client.options.keyAttack) || hisKeyGoesThisTick(client);
    }

    /** His attack, drop key or a hotbar key goes out in this tick's handleKeybinds, after us: vanilla sends none after a
     *  use or a release in one tick, so an act of ours that is one waits a tick (Storm Bow, Auto M5). */
    public static boolean hisAttackOrSwapQueued(Minecraft client) {
        return hisClickQueued(client.options.keyAttack) || hisDropQueued(client) || hisSwapQueued(client);
    }

    /** One of his hotbar keys goes out in this tick's handleKeybinds, after us; it may be the one of the slot he already holds. */
    public static boolean hisSwapQueued(Minecraft client) {
        for (net.minecraft.client.KeyMapping k : client.options.keyHotbarSlots) {
            if (hisClickQueued(k)) {
                return true;
            }
        }
        return false;
    }

    /** His key for a screen lets every key go later this tick, and so an item in use in the tick of its use (GrimAC PacketOrderI). */
    public static boolean hisScreenQueued(Minecraft client) {
        net.minecraft.client.Options o = client.options;
        return hisClickQueued(o.keyInventory) || hisClickQueued(o.keyChat) || hisClickQueued(o.keyCommand)
                || hisClickQueued(o.keyAdvancements) || hisClickQueued(o.keySocialInteractions);
    }

    /**
     * Whether his right click goes out in this tick's handleKeybinds, after us: a queued press, or the held key once
     * vanilla's rightClickDelay (counted down after START_CLIENT_TICK) reaches 0. An attack of ours before it is GrimAC
     * PacketOrderJ (use after attack in one tick, grimgapB-1105).
     */
    public static boolean hisUseGoesThisTick(Minecraft client) {
        return hisClickQueued(client.options.keyUse) || (client.options.keyUse.isDown() && client.player != null && !client.player.isUsingItem()
                && client instanceof com.killer560.hub.util.mixin.ZpewMinecraftAccessor m
                && m.killer560smod$getRightClickDelay() <= 1);
    }

    /**
     * A millisecond delay setting as whole client ticks, for a trigger bot timed on the tick: rounded UP to the next
     * 50 ms, so 0 ms is no wait, 1-50 ms one tick, 51-100 ms two, 300 ms six. Never shorter than the setting asks.
     */
    public static int delayTicks(long ms) { return ms <= 0L ? 0 : (int) Math.min(Integer.MAX_VALUE, (ms + 49L) / 50L); }

    /**
     * The spacing floor, plus its own 0-1 tick of jitter.
     * <p>
     * killer560's rule: "don't make it a metronome". A flat floor is harmless while a feature's own randomized
     * delay is the thing actually pacing it, but the moment something saturates the gate - a Melody lookahead
     * burst draining, two auras alternating - a fixed floor would emit interactions at exactly N x 50 ms
     * forever, which is a cleaner signature than the bursts this class was written to remove. Re-rolled after
     * every accepted action so no two consecutive gaps are the same. This never shortens anything: a feature's
     * own delay still applies on top, and the gate only ever delays.
     */
    private static long rollSpacing() {
        if (minSpacingTicks <= 0) return 0L;
        // Jitter is 0-20ms, not 0-50ms. A full tick of jitter on top of a one-tick floor averages 75ms,
        // which silently caps every automation at ~13 clicks/second - and killer560 had just asked Arrow
        // Align for 15-17 cps (59-67ms), a rate the gate would then have made unreachable while looking
        // like the feature's own settings were being honored. 0-20ms still breaks up the metronome (no two
        // gaps alike) while leaving his configured rates achievable. The gate only ever delays.
        return (minSpacingTicks * 50L + ThreadLocalRandom.current().nextLong(0L, 21L)) * 1_000_000L;
    }


    /** Registered on {@code START_CLIENT_TICK} so it runs before every feature's {@code END_CLIENT_TICK} logic. */
    public static void onClientTick(Minecraft client) {
        armed = true;
        tick++;
        if (heldUse > 0) {
            setClicks(client.options.keyUse, setClicks(client.options.keyUse, 0) + heldUse);
            heldUse = 0;
        }
        if (heldAttack > 0) {
            setClicks(client.options.keyAttack, setClicks(client.options.keyAttack, 0) + heldAttack);
            heldAttack = 0;
        }
        if (useWaiting) {
            // His attack pressed since goes after that right click, as he pressed them (a dig first would eat it).
            useWaiting = false;
            heldAttack = setClicks(client.options.keyAttack, 0);
        }
        System.arraycopy(WANTED_THIS_TICK, 0, WANTED_LAST_TICK, 0, COUNT);
        Arrays.fill(WANTED_THIS_TICK, false);

        Screen screen = McCompat.screen(client);
        if (screen != prevScreen.get()) {
            // The tick a terminal opens and the tick it closes are the two moments a world aura must not fire in:
            // the client still has the old screen state, the server already has the new one.
            Screen prev = prevScreen.get();
            prevScreen = new WeakReference<>(screen);
            long until = tick + SCREEN_SETTLE_TICKS;
            // Opening or closing one of the mod's own screens changes nothing the server sees: no settle for it.
            boolean clientOnly = (screen == null || ModScreens.isModScreen(screen)) && (prev == null || ModScreens.isModScreen(prev));
            if (until > screenSettleUntilTick && !clientOnly && !(screen instanceof NoSettleScreen) && !(prev instanceof NoSettleScreen)) {
                screenSettleUntilTick = until;
            }
        }
        ClientLevel level = client.level;
        if (level != prevLevel.get()) {
            prevLevel = new WeakReference<>(level);
            prevPos = null;
            settle(WORLD_SETTLE_TICKS);
        }
        LocalPlayer player = client.player;
        if (player == null || level == null) {
            prevPos = null;
            settle(1);
            return;
        }
        if (player.containerMenu != prevMenu.get()) {
            prevMenu = new WeakReference<>(player.containerMenu);
            menuTick = tick;
        }
        Vec3 pos = player.position();
        if (prevPos != null && pos.distanceToSqr(prevPos) > TELEPORT_DIST_SQ) {
            // Leap / etherwarp / boss teleport: the world around us is being replaced, so any block we picked a
            // tick ago is stale. Acting here sends an interaction at a position the server no longer agrees with.
            // Kept separate from settleUntilTick so an actor that moved us ON PURPOSE can waive it - see
            // expectSelfTeleport; a warp chain like Ice Fill would otherwise keep tripping its own settle.
            long until = tick + TELEPORT_SETTLE_TICKS;
            if (until > teleportSettleUntilTick) {
                teleportSettleUntilTick = until;
            }
        }
        // Any server position packet, however short its move (a teleport accept to his own spot): the click of the same tick
        // would go out beside the accept, and Grim reads that as RotationPlace (flaghunt-1110 B). One tick of quiet.
        int packets = ServerCorrections.packetCount();
        if (packets != prevPackets) {
            prevPackets = packets;
            positionQuietUntilTick = tick + 1;
        }
        prevPos = pos;
    }

    private static void settle(int ticks) {
        long until = tick + ticks;
        if (until > settleUntilTick) {
            settleUntilTick = until;
        }
    }

    /**
     * Declares that {@code actor} has just moved the player itself (an Ice Fill / Reposition warp), so the
     * position jump the next tick observes is its own doing and not a leap it has to stand down for.
     * <p>
     * Without this the warp solvers deadlock against their own teleport window: Ice Fill's default is a warp
     * every 2 ticks, {@link #TELEPORT_SETTLE_TICKS} is 6, so every hop would wait three times as long as the
     * setting says. The waiver is narrow on purpose - one actor, a handful of ticks - so a real leap in the
     * middle of a puzzle still settles every other actor, and still settles this one once the window lapses.
     */
    public static void expectSelfTeleport(Actor actor) { expectSelfTeleport(actor, 3); }

    /**
     * {@link #expectSelfTeleport(Actor)} for {@code ticks} ticks from now. Auto Water calls it again on the LANDING with
     * the whole {@link #TELEPORT_SETTLE_TICKS}: on Hypixel a warp lands a round trip after its use, often past the 3-tick
     * window taken at the use, and the settle the landing starts then held his next lever up to 6 ticks past its time.
     */
    public static void expectSelfTeleport(Actor actor, int ticks) {
        selfTeleportActor = actor;
        selfTeleportUntilTick = tick + Math.max(0, ticks);
    }

    /** True while the teleport settle holds {@code actor}: he landed from a jump it did not cause itself. */
    public static boolean teleportSettles(Actor actor) {
        return tick < teleportSettleUntilTick && !(actor == selfTeleportActor && tick <= selfTeleportUntilTick);
    }

    /**
     * An Interactive Map trip is over, so the jump it ended with is one the puzzle autos expected, whoever asked for the
     * trip. Only the teleport settle is waived: the quiet tick after a server position packet still holds, so no click
     * goes out beside a teleport accept.
     */
    public static void mapTripEnded() { mapLandingUntilTick = tick + TELEPORT_SETTLE_TICKS; }

    /** For {@link Kind#WORLD}, {@link Kind#COMMAND} and {@link Kind#HOTBAR} actors. */
    public static boolean tryAct(Actor actor) { return tryAct(actor, null); }

    /**
     * Ask for this tick's single automated interaction.
     *
     * @param ownScreen for a {@link Kind#SCREEN} actor, the screen it believes it is driving. The gate refuses
     *                  unless that is literally the focused screen and a container screen, so a GUI clicker can
     *                  never fire because some unrelated menu happens to be open. Ignored otherwise.
     * @return true exactly once per client tick, mod-wide. Callers must not act when this is false; they should
     * simply try again next tick.
     */
    public static boolean tryAct(Actor actor, Screen ownScreen) { return tryActInternal(actor, ownScreen, null); }

    /**
     * {@link #tryAct(Actor, Screen)} for a {@link Kind#SCREEN} actor driving a container whose screen it
     * deliberately never showed (Pet Wheel's "Hide pets menu while summoning": the open-screen packet's
     * {@code setScreen} is canceled, so {@code player.containerMenu} is the menu but nothing is on screen).
     * Same rules as a visible screen, with the "focused screen" test replaced by: that exact menu is the
     * player's open container, and no visible container screen is up instead. Every other rule (one per tick,
     * cross-class spacing, settles, priority) is identical.
     */
    public static boolean tryActHeadless(Actor actor, AbstractContainerMenu ownMenu) {
        return ownMenu == null ? deny(actor, "no headless menu") : tryActInternal(actor, null, ownMenu);
    }

    /**
     * Records a chat command the PLAYER just caused, which is sent at once and is never held back.
     * <p>
     * killer560 (2026-10-07), on the Pet Wheel: releasing the bind over a pet "should do /pets to open the menu"
     * in that same tick, "with 0 delay ... since the game doesn't need to know I am in my mod menu". A command
     * he triggers with his own key or click is his input, not an automated interaction, so none of the gate's
     * holds apply to it: not the screen-transition settle (opening and closing the wheel itself started one,
     * which held /pets for up to three ticks), not the teleport settle, not priority yielding, and not a tick
     * some automation already claimed. What it still does is take the current tick if it is free and reset the
     * spacing clock, so an AUTOMATED action that asks later in the same tick waits for the next one rather than
     * riding along with the command.
     * <p>
     * Only {@link Kind#COMMAND} actors may use this, and only for a command the player triggered in the same
     * frame; anything the mod decides to do on its own goes through {@link #tryAct}.
     */
    public static void noteCommand(Actor actor) {
        if (actor.kind != Kind.COMMAND) throw new IllegalArgumentException(actor + " is not a command actor");
        claimIfFree(actor);
    }

    /** {@link #noteCommand} for a container click he just caused with his own key ({@link Actor#HARP_KEY}): sent at once,
     *  and an automated click that asks later in the same tick waits for the next one. */
    public static void noteHisClick(Actor actor) {
        if (actor != Actor.HARP_KEY) throw new IllegalArgumentException(actor + " is not a key-click actor");
        claimIfFree(actor);
    }

    private static void claimIfFree(Actor actor) {
        lastClaimTick = tick;
        if (armed && claimedTick != tick) {
            claimedTick = tick;
            claimant = actor;
        }
        lastActionNanos = System.nanoTime();
        spacingNanos = rollSpacing();
    }

    /** Actors that only ever act on a bind he pressed that tick: the emergency hold leaves them alone. */
    private static boolean playerBind(Actor actor) {
        return actor == Actor.SLOT_BIND || actor == Actor.HARP_KEY || actor == Actor.PET_WHEEL_MENU || actor == Actor.PET_WHEEL_CMD
                || actor == Actor.LOADOUT_SWAP_MENU || actor == Actor.LOADOUT_SWAP_CMD || actor == Actor.PHONE_CMD;
    }

    /** A running route's actions carry on under his own inventory (Inventory Walk on), except while his click waits to go. */
    private static boolean routeUnderInventory(Screen screen) {
        return ModScreens.walkInventory.test(screen) && com.killer560.hub.pathfinding.MoveHooks.invWalkHeld.getAsInt() == 0
                && (Activities.isRunning("ap3") || Activities.isRunning("autoroutes") || Activities.isRunning("autoclear")
                || Activities.isRunning("autosecret") || Activities.isRunning("mapwarps") || Activities.isRunning("shortwalk"));
    }

    private static boolean tryActInternal(Actor actor, Screen ownScreen, AbstractContainerMenu headlessMenu) {
        // Streamer mode, Disable cheats option (killer560, 2026-10-19): no automated action goes out at all.
        if (AutoHooks.cheatsDisabled.getAsBoolean()) return false;
        // The Emergency Cancel Key's hold (macrostop/MacroStop, killer560 2026-11-01): nothing automatic acts until he
        // releases it. His own binds (Slot Binds, Pet Wheel, Loadout Keybinds) are his input, not automation.
        if (com.killer560.hub.macrostop.MacroStop.emergencyHeld() && !playerBind(actor)) {
            return deny(actor, "Emergency Cancel Key hold");
        }
        WANTED_THIS_TICK[actor.ordinal()] = true;
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null || client.level == null) return false;
        Screen screen = McCompat.screen(client);
        switch (actor.kind) {
            case WORLD -> {
                // A paused Blink shot withholds this tick (BlinkCharge.pauseHolds): an action would make it a real tick
                // with his physics skipped. The rest of the shot runs Breaker Aura's digs before each of its ticks.
                if (AutoHooks.blink.shotPaused()) return deny(actor, "a Blink shot is paused at a wall");
                // Only a CONTAINER screen blocks a world action, not every screen (killer560, 2026-09-20:
                // "delete the in menus setting but let stuff still work in things like our mod menu").
                // The distinction is what the SERVER can see. Hypixel opened the container, so it knows that
                // menu is up, and a world interaction while it is up is something no real client can send -
                // a hard tell. The player's own inventory counts too: closing it sends a container-close for
                // id 0, so that state is server-visible as well. A purely client-side screen - this mod's
                // menu, the HUD editor, chat, the pause menu, Termism - is invisible to the server, so acting
                // with one open looks exactly like ordinary play on the wire and blocking it bought nothing.
                if (screen instanceof AbstractContainerScreen<?> && !routeUnderInventory(screen)) return deny(actor, "a container screen is open");
                // A headless container (Fast Leap's hidden leap menu, Pet Wheel's hidden /pets) is open on the
                // server just the same, with no screen to show it - so it blocks world actions too.
                if (client.player.containerMenu != client.player.inventoryMenu) {
                    return deny(actor, "a headless container is open");
                }
                if (armed && tick - lastScreenTick < CROSS_CLASS_TICKS && !sameFlow(actor, lastScreenActor)) {
                    return deny(actor, "a GUI automation just clicked");
                }
                // His own left click queued for this tick's handleKeybinds goes after us in the same server tick: an
                // attack after our interact / use / dig is GrimAC PacketOrderI, and a second entity MultiInteractA
                // (grimsame-1105, 1105-same-termaura-attack). His click goes first; we act next tick.
                if (hisClickQueued(client.options.keyAttack)) {
                    return deny(actor, "his own attack click goes this tick");
                }
                if (hisKeyGoesThisTick(client)) {
                    return deny(actor, "his own key goes this tick");
                }
            }
            case SCREEN -> {
                if (headlessMenu != null) {
                    if (screen instanceof AbstractContainerScreen<?>) {
                        return deny(actor, "a visible container screen is focused instead of its headless menu");
                    }
                    if (client.player.containerMenu != headlessMenu) {
                        return deny(actor, "its headless menu is not the open container");
                    }
                    if (armed && tick - lastWorldTick < CROSS_CLASS_TICKS && !sameFlow(actor, lastWorldActor)) {
                        return deny(actor, "a world aura just clicked");
                    }
                    break;
                }
                if (ownScreen == null || screen != ownScreen) return deny(actor, "its own screen is not the focused one");
                if (!(screen instanceof AbstractContainerScreen<?>)) return deny(actor, "focused screen is not a container");
                // A terminal click while the server still holds his movement input or sprint is GrimAC MultiActionsC; the walk
                // AP3 carries on under a Term Aura terminal (ap3-openclick-input-1203), so the click waits until it has stopped.
                if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && actor == Actor.TERMINAL_SOLVER
                        && (Activities.isDriving("ap3") || !AutoHooks.serverStill.getAsBoolean())) {
                    return deny(actor, "the server still has his movement input");
                }
                if (armed && tick - lastWorldTick < CROSS_CLASS_TICKS && !sameFlow(actor, lastWorldActor)) {
                    return deny(actor, "a world aura just clicked");
                }
            }
            case HOTBAR -> {
                if (screen instanceof AbstractContainerScreen<?> && !routeUnderInventory(screen)) return deny(actor, "a container screen is open");
                if (client.player.containerMenu != client.player.inventoryMenu) {
                    return deny(actor, "a headless container is open");
                }
            }
            case COMMAND -> {
                // No screen rules - a command is legal with a menu open - but it still takes the tick's slot.
            }
        }
        if (armed && tick < settleUntilTick) return deny(actor, "settling after a world transition");
        // A fresh-each-tick WORLD actor waives the screen settle: the WORLD rule above already refuses while any container
        // is open, client-side or headless, and once none is, the server has it closed too - it closed it (a Spirit Leap's
        // menu closes as he is teleported), or the client's close packet went out before anything this tick sends. The
        // settle held Breaker Aura 3 ticks after every leap landing (testkit 1022-ap3-breaker-leap-menu, 2026-10-22).
        if (armed && tick < screenSettleUntilTick && !(actor.freshEachTick && actor.kind == Kind.WORLD)) {
            return deny(actor, "settling after a screen transition");
        }
        // Secret Aura waives the teleport settle only (tickledger-1127): it re-picks its secret, face and turn from this tick's
        // eye, so nothing is stale; the quiet tick after a server position below still holds its block click (RotationPlace).
        // The settle held every route await's chest, lever and essence 3-4 ticks after the landing (379 ticks in 9 runs).
        // Auto Debuff the same: a leap to a dragon that is spawning leaves it a few ticks for the Ice Spray.
        if (armed && tick < teleportSettleUntilTick && actor.kind != Kind.HOTBAR && !actor.freshEachTick
                && actor != Actor.SECRET_AURA && actor != Actor.QUIZ_PRESS && actor != Actor.AUTO_DEBUFF
                && !(actor == Actor.PUZZLE_WORLD && tick <= mapLandingUntilTick)
                && !(actor == selfTeleportActor && tick <= selfTeleportUntilTick)) {
            return deny(actor, "settling after a teleport");
        }
        // Lever Aura waives the position-packet quiet (leverflake-1121): it picks its lever from this tick's eye, and the
        // accept's own move already carried the body look its click is judged on; with a teleport every tick the quiet
        // left it no tick at all (1117-leverfreeze-tp-dense, 1117-leverplace-pitch-tp failed from 35c61b6b9 on).
        if (armed && tick < positionQuietUntilTick && actor.kind != Kind.HOTBAR && !actor.freshEachTick
                && actor != Actor.LEVER_AURA && !(actor == selfTeleportActor && tick <= selfTeleportUntilTick)) {
            return deny(actor, "a server position packet this tick");
        }
        // A hotbar swap and the use of the item swapped to are one hand action (hotbar key, then use: vanilla's own order, never
        // PacketOrderE's use-then-swap), so the same flow's use may ride the swap's tick (crystalleap-fast-1124).
        boolean swapThenUse = claimant != null && claimant.kind == Kind.HOTBAR && actor.kind == Kind.WORLD && sameFlow(actor, claimant);
        if (armed && claimedTick == tick && !swapThenUse) return deny(actor, "this tick is already taken by " + claimant);
        long now = System.nanoTime();
        if (now - lastActionNanos < spacingNanos) return deny(actor, "min spacing");
        if (armed && shouldYield(actor)) return deny(actor, "yielding one tick to a higher-priority action");
        // GrimAC MultiActionsC drops a menu click sent while the server holds his movement, except in the tick the menu opened.
        // No screen shows, so AP3 walks on under it: one tick of blank input, asked for only once the click is otherwise ready.
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && headlessMenu != null && headlessMenu != client.player.inventoryMenu
                && tick != menuTick && !AutoHooks.serverStill.getAsBoolean()) {
            MoveHold.hold(1);
            return deny(actor, "the server still has his movement input");
        }
        undoClaimedTick = claimedTick;
        undoClaimant = claimant;
        undoLastClaimTick = lastClaimTick;
        undoActionNanos = lastActionNanos;
        undoSpacingNanos = spacingNanos;
        undoWorldTick = lastWorldTick;
        undoWorldActor = lastWorldActor;
        claimedTick = tick;
        claimant = actor;
        lastClaimTick = tick;
        lastActionNanos = now;
        spacingNanos = rollSpacing();
        YIELD_STREAK[actor.ordinal()] = 0;
        EventRing.rec(EventRing.K_ACT, actor.ordinal() + 1, 0, 0, 0, 0);
        if (actor.kind == Kind.WORLD) {
            lastWorldTick = tick;
            lastWorldActor = actor;
        } else if (actor.kind == Kind.SCREEN) {
            lastScreenTick = tick;
            lastScreenActor = actor;
        }
        return true;
    }

    /**
     * Gives back a WORLD claim taken this tick when nothing went out after all and no look was moved for it (a click held
     * while GrimAC's place buffer is up): the tick goes to the next actor, and no lower actor yields to it next tick.
     * Lights Aura held its no-look click for 6 ticks after an S2 start mid-route and Breaker Aura's wall picks waited
     * that long, so AP3 ran him into the wall (ap3-s2s3-1201).
     */
    public static void unclaim(Actor actor) {
        WANTED_THIS_TICK[actor.ordinal()] = false;
        if (actor.kind != Kind.WORLD || claimant != actor || claimedTick != tick) return;
        claimedTick = undoClaimedTick;
        claimant = undoClaimant;
        lastClaimTick = undoLastClaimTick;
        lastActionNanos = undoActionNanos;
        spacingNanos = undoSpacingNanos;
        lastWorldTick = undoWorldTick;
        lastWorldActor = undoWorldActor;
    }

    private static boolean sameFlow(Actor a, Actor b) { return b != null && a.flow != null && a.flow.equals(b.flow); }

    /**
     * Deterministic tie-break. If anything strictly higher priority asked on the previous tick, this actor waits so
     * the higher-priority one gets the slot regardless of which feature's tick handler happens to run first.
     * Capped at {@link #MAX_YIELD_TICKS} consecutive ticks so a chatty high-priority actor can't starve anyone.
     */
    private static boolean shouldYield(Actor actor) {
        int self = actor.ordinal();
        if (YIELD_STREAK[self] >= MAX_YIELD_TICKS) return false;
        for (int i = 0; i < self; i++) {
            // A flow's menu click never yields to its own earlier step: the leap's click waited a tick behind its own use
            // (crystalleap-lane-fix-1124). A world or hotbar step still yields, so no swap rides a use of the tick before.
            if (WANTED_LAST_TICK[i] && !(actor.kind == Kind.SCREEN && sameFlow(actor, ACTORS[i]))) {
                YIELD_STREAK[self]++;
                return true;
            }
        }
        YIELD_STREAK[self] = 0;
        return false;
    }

    /** The last reason {@code actor} was held back (null if never). */
    public static String lastDenial(Actor actor) { return LAST_LOG_REASON[actor.ordinal()]; }

    private static boolean deny(Actor actor, String reason) {
        int i = actor.ordinal();
        long now = System.currentTimeMillis();
        if (!reason.equals(LAST_LOG_REASON[i]) || now - LAST_LOG_MS[i] > LOG_EVERY_MS) {
            LAST_LOG_REASON[i] = reason;
            LAST_LOG_MS[i] = now;
            LOGGER.debug("[ActionGate] {} held back: {}.", actor, reason);
            EventRing.rec(EventRing.K_DENY, actor.ordinal() + 1, EventRing.str(reason), 0, 0, 0);
        }
        return false;
    }

    /** Wipes the per-tick bookkeeping (world change, feature disabled, /ap3 stop...). Settings are untouched. */
    public static void reset() {
        claimedTick = Long.MIN_VALUE;
        claimant = null;
        lastActionNanos = Long.MIN_VALUE / 4;
        spacingNanos = rollSpacing();
        lastWorldTick = Long.MIN_VALUE / 4;
        lastScreenTick = Long.MIN_VALUE / 4;
        lastClaimTick = Long.MIN_VALUE / 4;
        lastWorldActor = null;
        lastScreenActor = null;
        teleportSettleUntilTick = Long.MIN_VALUE;
        positionQuietUntilTick = Long.MIN_VALUE;
        selfTeleportActor = null;
        selfTeleportUntilTick = Long.MIN_VALUE;
        Arrays.fill(WANTED_THIS_TICK, false);
        Arrays.fill(WANTED_LAST_TICK, false);
        Arrays.fill(YIELD_STREAK, 0);
    }
}
