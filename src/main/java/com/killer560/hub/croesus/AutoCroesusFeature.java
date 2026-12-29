package com.killer560.hub.croesus;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.auction.BazaarApi;
import com.killer560.hub.auction.BazaarProduct;
import com.killer560.hub.croesus.DungeonChestValuer.ChestType;
import com.killer560.hub.croesus.DungeonChestValuer.ChestValue;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ThemeAccent;

/**
 * Auto Croesus (CHEAT BUILD ONLY, hard-gated on {@code BuildVariant.CHEAT_FEATURES_ENABLED}). Walks every run whose
 * head says "No chests opened yet!", opens its run view and claims the profitable chests, optionally spending a
 * Dungeon Chest Key on a second chest and a Kismet Feather to reroll a poor Bedrock chest.
 *
 * <p>It starts only from the "Start Croesus" button drawn over the menu (a draggable HUD element) and stops on
 * Escape or the Emergency Cancel Key or when it finishes; every refusal says why in chat.
 *
 * <p>Menu layout: run heads are PLAYER_HEADs in slots 10-16/19-25/28-34/37-43, next page is slot 53, in a chest
 * screen the open button is slot 31, Kismet "Reroll Chest" slot 50 and "Go Back" slot 49. After a claim the menu may
 * close and Croesus is re-opened by clicking the NPC again. Clicks use {@code handleContainerInput(..., CLONE, ...)}
 * after a random delay between the configured min/max; any screen other than the expected one stops the run.
 */
public final class AutoCroesusFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-croesus");

    private static final int[] RUN_SLOTS = DungeonChestValuer.RUN_HEAD_SLOTS;
    private static final int NEXT_PAGE_SLOT = 53;
    private static final long TRANSITION_TIMEOUT_MS = 4000L;
    /** A reroll replaces the chest's contents server-side; give that a little longer than a menu hop. */
    private static final long REROLL_TIMEOUT_MS = 6000L;
    /** How long a fresh session waits for the Bazaar/AH feed before giving up (see {@link #start}). */
    private static final long PRICE_WAIT_MS = 10_000L;
    /** How long a run holding an unpriced drop waits for the first auction scan. */
    private static final long AH_WAIT_MS = 30_000L;
    private static final long ENTITY_BIND_WINDOW_MS = 3000L;
    /** Measured ENTITY reach, squared (how far the Croesus NPC may be for a re-open click). */
    private static final double NPC_RANGE_SQ = com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_ENTITY_REACH * com.killer560.hub.cheatutils.CheatUtilsConfig.MEASURED_MAX_ENTITY_REACH;
    private static final int MAX_CLICKS_PER_SESSION = 400;
    private static final Pattern PAGE_TITLE = Pattern.compile("^\\((\\d+)/(\\d+)\\) Croesus$");

    private static final String START_BUTTON_ELEMENT_ID = "croesus_start_button";
    /**
     * House default for any mod-drawn "Start X" overlay button: 110x20, placed by
     * {@link com.killer560.hub.hud.ContainerButtonSpot}; a position dragged by hand still wins over the default.
     */
    private static final int START_BUTTON_WIDTH = com.killer560.hub.hud.ContainerButtonSpot.WIDTH;
    private static final int START_BUTTON_HEIGHT = com.killer560.hub.hud.ContainerButtonSpot.HEIGHT;
    private static final int START_BUTTON_BG = 0xFF1A1A1A;
    private static final int START_BUTTON_BORDER = 0xFFCC6600;
    private static final int START_BUTTON_BORDER_RUNNING = 0xFFFF5555;

    private enum State {
        IDLE, MENU, WAIT_RUN_VIEW, RUN_VIEW, WAIT_CHEST, CHEST, WAIT_REROLL,
        WAIT_AFTER_CLAIM, WAIT_BACK_TO_MENU, WAIT_REOPEN
    }

    private static State state = State.IDLE;
    private static long stateSinceMs = 0L;
    private static long nextActionAtMs = 0L;
    /** Set by the Start button; the session begins on the next tick that finds the Croesus menu open. */
    private static boolean armed = false;
    private static long armedAtMs = 0L;

    private static Entity lastUsedEntity = null;
    private static long lastUsedEntityAtMs = 0L;
    private static Entity croesusEntity = null;
    private static boolean reopenSent = false;
    private static int reopenAttempts = 0;

    private static final Set<String> skippedRuns = new HashSet<>();
    /** "page:slot:chestSlot" of chests this session already decided against, so it can't loop on them. */
    private static final Set<String> refusedChests = new HashSet<>();
    private static String currentRunKey = null;
    private static ChestType targetType = null;
    private static int targetSlot = -1;
    private static boolean pendingReroll = false;
    private static boolean rerolledThisRun = false;
    /** Whether anything was claimed out of the run currently open: a run that gave a chest and then ran out of profitable ones is not "skipped". */
    private static boolean claimedThisRun = false;
    /** An unpriced drop seen on the open chest screen: the run view leaves this run alone. */
    private static String leftUnpriced = null;
    private static boolean kismetAvailable = true;
    private static String preRerollSignature = null;
    private static int lastPageClickedFrom = -1;
    private static int lastBackContainerId = Integer.MIN_VALUE;
    private static long lastPageClickAtMs = 0L;
    private static int clicks = 0;
    private static int claimed = 0;
    private static int keysUsed = 0;
    private static int rerolls = 0;
    private static long claimedProfit = 0L;
    private static int skipped = 0;
    /**
     * The run to walk back into for a second chest with a Dungeon Chest Key. Hypixel closes Croesus after a claim and
     * the reopened head no longer says "No chests opened yet!", so the menu scan alone never found it. Decided in the
     * run view BEFORE the first claim; cleared once acted on.
     */
    private static String revisitRunKey = null;
    private static int revisitPage = -1;
    private static int revisitSlot = -1;
    private static String revisitFloor = null;
    /** The floor read off the head of the run currently open (null when the head did not say). */
    private static String currentRunFloor = null;

    private AutoCroesusFeature() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoCroesusFeature.tick", AutoCroesusFeature::tick));
        // Escape and the Emergency Cancel Key stop it; Escape still closes the menu.
        com.killer560.hub.macrostop.MacroStop.register("Auto Croesus", com.killer560.hub.macrostop.MacroStop.Kind.CLICK,
                () -> state != State.IDLE || armed, AutoCroesusFeature::stopByPlayer);
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> {
            if (state != State.IDLE) {
                stop("world changed", false);
            }
            armed = false;
            croesusEntity = null;
            // Also drop the last right-clicked entity, so a stale Entity (and its old ClientLevel) is not kept alive.
            lastUsedEntity = null;
        });
        // Observational only: remember what the player right-clicked so the Croesus NPC can be clicked again after a
        // claim closes the menu. Client side only: the callback also fires on the integrated server thread.
        UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
            if (level.isClientSide()) {
                lastUsedEntity = entity;
                lastUsedEntityAtMs = System.currentTimeMillis();
            }
            return InteractionResult.PASS;
        });
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            registerStartButtonElement();
        }
    }

    public static boolean isRunning() {
        return state != State.IDLE;
    }

    /** Stops a running session from outside (tab button / toggle off). */
    public static void requestStop() {
        armed = false;
        if (state != State.IDLE) {
            stop("stopped by user", false);
        }
    }

    /** A run (or a pressed Start button) is in progress: {@link ChestProfitFeature}'s key hook keeps his other keys off the menu (a stray number key is a real hotbar-swap packet). */
    public static boolean isBusy() {
        return state != State.IDLE || armed;
    }

    /**
     * Escape or the Emergency Cancel Key ({@code macrostop/MacroStop}).
     *
     * @return whether something was actually stopped.
     */
    public static boolean stopByPlayer(String what) {
        if (state != State.IDLE) {
            stop("you pressed " + what, false);
            return true;
        }
        if (armed) {
            armed = false;
            ModChat.send("Auto Croesus", ModChat.text("Canceled - press "), ModChat.value("Start Croesus"),
                    ModChat.text(" again to run it."));
            return true;
        }
        return false;
    }

    /** Whether the Start button should be drawn/clickable now: cheat jar, feature on, nothing running, and the focused screen is the Croesus menu. */
    public static boolean shouldShowStartButton() {
        if (!CroesusConfig.getInstance().isAutoCroesusEnabled() || state != State.IDLE || armed) {
            return false;
        }
        Minecraft client = Minecraft.getInstance();
        return McCompat.screen(client) instanceof AbstractContainerScreen<?> screen && isCroesusMenu(screen);
    }

    /** The last container screen asked about and whether its title is the Croesus menu's (a title never changes; this is asked every frame in every container). */
    private static java.lang.ref.WeakReference<AbstractContainerScreen<?>> titleCheckedScreen = new java.lang.ref.WeakReference<>(null);
    private static boolean titleCheckedIsMenu = false;

    private static boolean isCroesusMenu(AbstractContainerScreen<?> screen) {
        if (titleCheckedScreen.get() != screen) {
            titleCheckedIsMenu = DungeonChestValuer.CROESUS_MENU_TITLE.matcher(ChestProfitFeature.titleOf(screen)).matches();
            titleCheckedScreen = new java.lang.ref.WeakReference<>(screen);
        }
        return titleCheckedIsMenu;
    }

    /** Drawn from {@link ChestProfitFeature}'s {@code ScreenEvents.afterExtract} hook, the container screen's OWN render pass: the HUD pass would put it under the menu's darkened background. */
    public static void renderStartButton(GuiGraphicsExtractor graphics) {
        if (!CroesusConfig.getInstance().isAutoCroesusEnabled()) {
            return;
        }
        boolean running = state != State.IDLE || armed;
        if (!running && !shouldShowStartButton()) {
            return;
        }
        if (running && !(McCompat.screen(Minecraft.getInstance()) instanceof AbstractContainerScreen<?>)) {
            return;
        }
        int[] pos = resolveStartButtonPosition().clone();
        float scale = resolveStartButtonScale();
        pos[1] = (int) com.killer560.hub.gui.UiHooks.keepAbove.y(McCompat.screen(Minecraft.getInstance()), pos[0], pos[1],
                START_BUTTON_WIDTH * scale, START_BUTTON_HEIGHT * scale); // clear of the search bar
        // This, not the element's render() (only the HUD editor's preview), is where the button appears, so the "on screen" stamp is taken here.
        HudSeen.markDrawn(START_BUTTON_ELEMENT_ID);
        com.killer560.hub.containercover.ContainerCover.coverRectOnCurrentScreen("croesus.start",
                pos[0], pos[1], pos[0] + START_BUTTON_WIDTH * scale, pos[1] + START_BUTTON_HEIGHT * scale);
        graphics.pose().pushMatrix();
        graphics.pose().translate(pos[0], pos[1]);
        graphics.pose().scale(scale, scale);
        if (!com.killer560.hub.hud.HudEditorScreen.drawingParent) {
            drawButtonBox(graphics, 0, 0, running ? "Running - Esc stops" : "Start Croesus", running);
        }
        graphics.pose().popMatrix();
    }

    /** Called from {@link ChestProfitFeature}'s mouse hook. @return whether the click was consumed. */
    public static boolean tryClickStartButton(double mouseX, double mouseY) {
        if (!shouldShowStartButton()) {
            return false;
        }
        int[] pos = resolveStartButtonPosition();
        float scale = resolveStartButtonScale();
        int w = Math.round(START_BUTTON_WIDTH * scale);
        int h = Math.round(START_BUTTON_HEIGHT * scale);
        if (mouseX < pos[0] || mouseX >= pos[0] + w || mouseY < pos[1] || mouseY >= pos[1] + h) {
            return false;
        }
        armed = true;
        armedAtMs = System.currentTimeMillis();
        return true;
    }

    private static void registerStartButtonElement() {
        HudElementRegistry.markContainerOnly(START_BUTTON_ELEMENT_ID);
        HudElementRegistry.register(new HudElement() {
            @Override
            public String id() {
                return START_BUTTON_ELEMENT_ID;
            }

            @Override
            public String displayName() {
                return "Start Croesus Button";
            }

            @Override
            public int defaultX() {
                return com.killer560.hub.hud.ContainerButtonSpot.spot(START_BUTTON_ELEMENT_ID, 0, 1)[0];
            }

            @Override
            public int defaultY() {
                return com.killer560.hub.hud.ContainerButtonSpot.spot(START_BUTTON_ELEMENT_ID, 0, 1)[1];
            }

            @Override
            public float defaultScale() {
                return com.killer560.hub.hud.ContainerButtonSpot.fitScale(1);
            }

            @Override
            public int width() {
                return START_BUTTON_WIDTH;
            }

            @Override
            public int height() {
                return START_BUTTON_HEIGHT;
            }

            @Override
            public boolean isEnabledInSettings() {
                return CroesusConfig.getInstance().getAutoCroesusEnabledRaw();
            }

            @Override
            public void render(GuiGraphicsExtractor graphics, int x, int y) {
                drawButtonBox(graphics, x, y, "Start Croesus", false);
            }
        });
    }

    public static void drawButtonBox(GuiGraphicsExtractor graphics, int x, int y, String label, boolean running) {
        com.killer560.hub.gui.OverlayPalette menu = com.killer560.hub.gui.OverlayThemes.of(com.killer560.hub.gui.OverlayThemes.START_BUTTONS);
        graphics.fill(x, y, x + START_BUTTON_WIDTH, y + START_BUTTON_HEIGHT, menu == null ? START_BUTTON_BG : menu.control());
        graphics.outline(x, y, START_BUTTON_WIDTH, START_BUTTON_HEIGHT,
                running ? START_BUTTON_BORDER_RUNNING : (menu == null ? ThemeAccent.accent(START_BUTTON_BORDER) : menu.accent()));
        graphics.centeredText(Minecraft.getInstance().font, label, x + START_BUTTON_WIDTH / 2, y + 6, menu == null ? 0xFFFFFFFF : menu.text());
    }

    private static int[] resolveStartButtonPosition() {
        HudElement element = HudElementRegistry.byId(START_BUTTON_ELEMENT_ID);
        return element == null ? new int[]{0, 0} : HudElementRegistry.resolvePosition(element);
    }

    private static float resolveStartButtonScale() {
        HudElement element = HudElementRegistry.byId(START_BUTTON_ELEMENT_ID);
        return element == null ? 1.0f : HudElementRegistry.resolveScale(element);
    }

    // ---- shared "Start X" button default ----
    /** Base width every "Start X" button defaults to (only a per-element scale multiplier overrides it, see {@link com.killer560.hub.hud.HudConfig#getScale}). */
    public static int sharedStartButtonWidth() {
        return START_BUTTON_WIDTH;
    }

    public static int sharedStartButtonHeight() {
        return START_BUTTON_HEIGHT;
    }

    /** This button's OWN resolved position (saved, else computed default); a sibling button (Start ETable) uses it as ITS default, unless it has its own saved position. */
    public static int[] sharedStartButtonPosition() {
        return resolveStartButtonPosition();
    }

    /**
     * The profit floor a second chest must clear before a Dungeon Chest Key is spent on it. SET_PROFIT keeps the fixed
     * {@link CroesusConfig#getAutoKeyMinProfitK()}; the other two modes use the key's live Bazaar price from
     * {@link BazaarApi} and fall back to the fixed number while it is not in the feed.
     */
    private static long keyModeThreshold(CroesusConfig cfg) {
        Long live = switch (cfg.getChestKeyMode()) {
            case KEY_INSTA_BUY -> keyBazaarPrice(true);
            case KEY_BUY_OFFER -> keyBazaarPrice(false);
            case SET_PROFIT -> null;
        };
        return live != null ? live : cfg.getAutoKeyMinProfitK() * 1000L;
    }

    /** @return the Dungeon Chest Key's live Bazaar insta-buy ({@code instaBuy=true}) or buy-offer price, or null if not in the feed yet. */
    private static Long keyBazaarPrice(boolean instaBuy) {
        // Asked per drawn slot per frame, so the feed scan is done once per feed (BazaarApi replaces its list on every refresh).
        List<BazaarProduct> feed = BazaarApi.getProducts();
        if (feed != keyFeed) {
            BazaarProduct found = feed.stream().filter(product -> product.productId().equals(DungeonChestValuer.DUNGEON_CHEST_KEY_ID))
                    .findFirst().orElse(null);
            keyInstaBuy = found == null ? null : Math.round(found.buyPrice());
            keyBuyOffer = found == null ? null : Math.round(found.sellPrice());
            keyFeed = feed;
        }
        return instaBuy ? keyInstaBuy : keyBuyOffer;
    }

    private static List<BazaarProduct> keyFeed = null;
    private static Long keyInstaBuy = null;
    private static Long keyBuyOffer = null;

    /** The body turn for re-opening Croesus when the reported look misses him (util/TurnFirst); camera never moves. */
    private static final com.killer560.hub.util.TurnFirst TURN = new com.killer560.hub.util.TurnFirst();

    private static void tick(Minecraft client) {
        TURN.tick(client.player); // first, always: a body turned for the re-open is given back the tick after
        try {
            tickUnsafe(client);
        } catch (Exception e) {
            LOGGER.error("[Croesus] Auto Croesus tick failed - stopping", e);
            if (state != State.IDLE) {
                stop("internal error (see log)", true);
            }
        }
    }

    private static void tickUnsafe(Minecraft client) {
        long now = System.currentTimeMillis();
        // Cheap idle exit first: while idle and unarmed, skip the per-tick title regex work.
        if (state == State.IDLE && !armed) {
            return;
        }
        AbstractContainerScreen<?> screen = McCompat.screen(client) instanceof AbstractContainerScreen<?> s ? s : null;
        String title = ChestProfitFeature.titleOf(screen);
        boolean inMenu = screen != null && DungeonChestValuer.CROESUS_MENU_TITLE.matcher(title).matches();
        boolean inRunView = screen != null && DungeonChestValuer.RUN_VIEW_TITLE.matcher(title).matches();
        ChestType chestTitle = screen != null ? ChestType.fromName(title) : null;

        if (state == State.IDLE) {
            if (!CroesusConfig.getInstance().isAutoCroesusEnabled()) {
                armed = false;
                return;
            }
            if (inMenu) {
                start(now);
            } else if (now - armedAtMs > TRANSITION_TIMEOUT_MS) {
                armed = false;
                ModChat.send("Auto Croesus", ModChat.bad("Didn't start"),
                        ModChat.dim(" - the Croesus menu closed before it could begin."));
            }
            return;
        }
        if (!CroesusConfig.getInstance().isAutoCroesusEnabled()) {
            stop("Auto Croesus was turned off", false);
            return;
        }
        if (clicks >= MAX_CLICKS_PER_SESSION) {
            stop("click safety limit reached", true);
            return;
        }
        long inState = now - stateSinceMs;

        switch (state) {
            case MENU -> {
                if (!inMenu) {
                    stop(McCompat.screen(client) == null ? "menu closed" : "unexpected screen \"" + title + "\"", McCompat.screen(client) != null);
                    return;
                }
                if (now < nextActionAtMs) {
                    return;
                }
                int page = pageOf(title);
                if (lastPageClickedFrom != -1) {
                    if (page == lastPageClickedFrom) {
                        if (now - lastPageClickAtMs > TRANSITION_TIMEOUT_MS) {
                            stop("next Croesus page never loaded", true);
                        }
                        return;
                    }
                    lastPageClickedFrom = -1;
                    nextActionAtMs = now + randomDelay();
                    return;
                }
                List<ItemStack> stacks = ChestProfitFeature.containerStacks(screen);
                if (stacks.stream().allMatch(ItemStack::isEmpty)) {
                    if (inState > TRANSITION_TIMEOUT_MS) {
                        stop("Croesus menu never loaded", true);
                    }
                    return;
                }
                if (revisitRunKey != null && revisit(client, screen, stacks, page, now)) {
                    return;
                }
                for (int slot : RUN_SLOTS) {
                    if (slot >= stacks.size()) {
                        break;
                    }
                    ItemStack head = stacks.get(slot);
                    if (head.isEmpty() || !head.is(Items.PLAYER_HEAD)) {
                        continue;
                    }
                    String key = page + ":" + slot;
                    if (skippedRuns.contains(key)
                            || !DungeonChestValuer.cleanLore(head).contains(DungeonChestValuer.RUN_UNOPENED_LORE)) {
                        continue;
                    }
                    String floor = ChestProfitFeature.floorFromCroesusHead(head);
                    if (!click(client, screen, slot)) {
                        // Gate denied: nothing remembered and no state change; this run head is found again next tick.
                        return;
                    }
                    ChestProfitFeature.rememberRunFloor(floor);
                    ChestProfitFeature.rememberRunHead(page, slot, head);
                    currentRunFloor = floor;
                    currentRunKey = key;
                    rerolledThisRun = false;
                    claimedThisRun = false;
                    leftUnpriced = null;
                    setState(State.WAIT_RUN_VIEW, now);
                    return;
                }
                if (hasNextPage(stacks)) {
                    // A gate denial leaves lastPageClickedFrom at -1, so the page watchdog is not armed for a click that never went out.
                    clickNextPage(client, screen, page, now);
                    return;
                }
                finish(client);
            }
            case WAIT_RUN_VIEW -> awaitPage(client, title, now, inState, inRunView, State.RUN_VIEW, inMenu, "run view never opened");
            case RUN_VIEW -> runView(client, screen, title, inRunView, now, inState);
            case WAIT_CHEST -> awaitPage(client, title, now, inState, chestTitle != null && chestTitle == targetType, State.CHEST,
                    inRunView, "chest never opened");
            case CHEST -> chest(client, screen, title, chestTitle, now, inState);
            case WAIT_REROLL -> {
                if (inMenu) {
                    setState(State.MENU, now);
                    return;
                }
                if (inRunView) {
                    setState(State.RUN_VIEW, now);
                    return;
                }
                if (McCompat.screen(client) == null) {
                    // Hypixel sometimes re-sends the chest window rather than editing it in place.
                    if (inState > REROLL_TIMEOUT_MS) {
                        stop("the chest never came back after the reroll", true);
                    }
                    return;
                }
                if (chestTitle != targetType) {
                    stop(describe(client, title), true);
                    return;
                }
                String signature = chestSignature(ChestProfitFeature.containerStacks(screen));
                if (!signature.equals(preRerollSignature)) {
                    setState(State.CHEST, now);
                    return;
                }
                if (inState > REROLL_TIMEOUT_MS) {
                    // Never claim a chest whose contents may still be the pre-reroll ones.
                    refuseCurrentChest();
                    goBack(client, screen, now);
                }
            }
            case WAIT_AFTER_CLAIM, WAIT_BACK_TO_MENU ->
                    afterTransition(client, screen, title, inMenu, inRunView, now, inState,
                            chestTitle != null && chestTitle == targetType);
            case WAIT_REOPEN -> reopen(client, title, inMenu, now, inState);
            default -> {
            }
        }
    }

    private static void runView(Minecraft client, AbstractContainerScreen<?> screen, String title, boolean inRunView,
                                long now, long inState) {
        if (!inRunView) {
            stop(describe(client, title), McCompat.screen(client) != null);
            return;
        }
        if (now < nextActionAtMs) {
            return;
        }
        if (!DungeonChestValuer.pricesReady()) {
            // Cold start: the Bazaar feed may not have landed yet; start() kicks a refresh and this waits for it.
            if (inState > PRICE_WAIT_MS) {
                stop("prices still aren't loaded - try again in a moment", true);
            }
            return;
        }
        List<ChestValue> chests = ChestProfitFeature.valueRunView(screen);
        if (chests.isEmpty()) {
            if (inState > TRANSITION_TIMEOUT_MS) {
                stop("no chests found in run view", true);
            }
            return;
        }
        CroesusConfig cfg = CroesusConfig.getInstance();
        long minProfit = cfg.getAutoMinProfitK() * 1000L;

        // A drop with no price is unknown, not worth 0: nothing in such a run is rerolled or chosen.
        String unpriced = leftUnpriced != null ? leftUnpriced : chests.stream()
                .filter(c -> !c.opened() && c.slot() >= 0 && !refusedChests.contains(chestKey(c.slot()))
                        && (!c.requiresKey() || cfg.isAutoUseChestKeys()))
                .map(ChestValue::unpricedItem).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        if (unpriced != null) {
            if (com.killer560.hub.rngmeter.HypixelMarketPrices.SHARED.isFirstScanRunning() && inState < AH_WAIT_MS) {
                return;
            }
            if (!goBack(client, screen, now)) {
                return;
            }
            leftUnpriced = null;
            if (currentRunKey != null) {
                skippedRuns.add(currentRunKey);
            }
            if (onRevisitRun()) {
                clearRevisit();
            }
            if (!claimedThisRun) {
                skipped++;
            }
            ModChat.send("Auto Croesus", ModChat.text("Left a "),
                    ModChat.value(String.valueOf(ChestProfitFeature.currentRunViewFloor())),
                    ModChat.text(" run alone: no price for "), ModChat.value(unpriced), ModChat.dim(". Check it yourself."));
            return;
        }

        // Kismet first: before any chest of the run is claimed, a Bedrock chest worth less than Reroll Below is rerolled
        // (once per run, with a Kismet Feather, on a selected floor) and the run is judged again from the rerolled chest.
        if (cfg.isAutoUseKismets() && kismetAvailable && !rerolledThisRun && !claimedThisRun
                && (cfg.isRerollFloor(currentRunFloor) || (currentRunFloor == null && cfg.isRerollEveryFloor()))) {
            ChestValue bedrock = chests.stream().filter(c -> !c.opened() && c.slot() >= 0 && c.type() == ChestType.BEDROCK
                    && !refusedChests.contains(chestKey(c.slot()))).findFirst().orElse(null);
            long rerollBelow = cfg.getAutoRerollBelowK() * 1000L;
            // Reroll By Expected Value: his claim log decides (RerollAdvice); with too few claims of this floor the fixed
            // Reroll Below still applies.
            Boolean byValue = bedrock != null && cfg.isAutoRerollByValue() ? RerollAdvice.autoVerdict(currentRunFloor, bedrock) : null;
            if (bedrock != null && !bedrock.requiresKey() && (byValue != null ? byValue : bedrock.profit() < rerollBelow)) {
                if (!click(client, screen, bedrock.slot())) {
                    return;
                }
                LOGGER.info("[Croesus] Rerolling the Bedrock chest of run {} ({}) first: {} is under {}", currentRunKey,
                        currentRunFloor, bedrock.profit(), rerollBelow);
                targetType = bedrock.type();
                targetSlot = bedrock.slot();
                pendingReroll = true;
                setState(State.WAIT_CHEST, now);
                return;
            }
        }

        // The lore lists "Dungeon Chest Key" only once a chest in this run was claimed, so a requiresKey chest IS the
        // "second chest" case; its higher threshold applies and the key's price is already inside c.profit().
        ChestValue target = chests.stream().filter(c -> !c.opened() && c.slot() >= 0 && !refusedChests.contains(chestKey(c.slot()))
                && (c.requiresKey() ? cfg.isAutoUseChestKeys() && c.profit() >= keyFloor(cfg) : c.profit() >= minProfit))
                .findFirst().orElse(null);
        if (target != null) {
            if (!click(client, screen, target.slot())) {
                // Gate denied: targetType stays and the state does not advance. Retried next tick.
                return;
            }
            targetType = target.type();
            targetSlot = target.slot();
            pendingReroll = false;
            if (target.requiresKey()) {
                keysUsed++;
            } else {
                planKeyRevisit(chests, target, cfg);
            }
            setState(State.WAIT_CHEST, now);
            return;
        }

        // Skip bookkeeping and its chat line happen only once the "go back" click has gone out.
        ChestValue best = chests.stream().filter(c -> !c.opened()).findFirst().orElse(null);
        if (!goBack(client, screen, now)) {
            return;
        }
        if (currentRunKey != null) {
            skippedRuns.add(currentRunKey);
            if (claimedThisRun && currentRunKey.equals(revisitRunKey)) {
                clearRevisit(); // already looked at the keyed chests in this very view
            }
        }
        if (claimedThisRun) {
            // Already took a chest out of this run - it is finished, not skipped.
            return;
        }
        skipped++;
        ModChat.log("Auto Croesus", ModChat.text("Skipped "), ModChat.value(String.valueOf(ChestProfitFeature.currentRunViewFloor())),
                ModChat.dim(" (best " + (best == null ? "n/a" : DungeonChestValuer.formatCoins(best.profit())) + ")"));
    }

    private static void chest(Minecraft client, AbstractContainerScreen<?> screen, String title, ChestType chestTitle,
                              long now, long inState) {
        if (chestTitle == null || chestTitle != targetType) {
            stop(describe(client, title), McCompat.screen(client) != null);
            return;
        }
        if (now < nextActionAtMs) {
            return;
        }
        List<ItemStack> stacks = ChestProfitFeature.containerStacks(screen);

        if (pendingReroll) {
            ItemStack button = stacks.size() > DungeonChestValuer.REROLL_BUTTON_SLOT
                    ? stacks.get(DungeonChestValuer.REROLL_BUTTON_SLOT) : ItemStack.EMPTY;
            if (!DungeonChestValuer.isRerollButton(button)) {
                if (inState > TRANSITION_TIMEOUT_MS) {
                    pendingReroll = false;
                }
                return;
            }
            pendingReroll = false;
            String unknown = DungeonChestValuer.fromChestScreen(chestTitle, stacks).unpricedItem();
            if (unknown != null) {
                leftUnpriced = unknown;
                goBack(client, screen, now);
                return;
            }
            if (DungeonChestValuer.rerollNeedsKismet(button)) {
                // another mod does the same: one "you have none" answer turns rerolling off for the whole session
                // instead of re-asking on every run.
                kismetAvailable = false;
                ModChat.send("Auto Croesus", ModChat.bad("No Kismet Feather"),
                        ModChat.dim(" - rerolling is off for the rest of this session."));
                return;
            }
            if (DungeonChestValuer.rerollAlreadyUsed(button)) {
                rerolledThisRun = true;
                return;
            }
            preRerollSignature = chestSignature(stacks);
            if (!click(client, screen, DungeonChestValuer.REROLL_BUTTON_SLOT)) {
                pendingReroll = true; // gate denied - nothing was sent, so ask again next tick
                return;
            }
            rerolls++;
            rerolledThisRun = true;
            setState(State.WAIT_REROLL, now);
            return;
        }

        if (stacks.size() <= DungeonChestValuer.CLAIM_BUTTON_SLOT
                || !DungeonChestValuer.isClaimableButton(stacks.get(DungeonChestValuer.CLAIM_BUTTON_SLOT))) {
            if (inState > TRANSITION_TIMEOUT_MS) {
                stop("chest isn't claimable", true);
            }
            return;
        }
        ChestValue value = DungeonChestValuer.fromChestScreen(chestTitle, stacks);
        CroesusConfig cfg = CroesusConfig.getInstance();
        if (value.unpricedCount() > 0) {
            // A rerolled chest can land an unpriced drop: back out, and the run view leaves the run.
            leftUnpriced = value.unpricedItem();
            goBack(client, screen, now);
            return;
        }
        // The same key floor the run view chose this chest by (keyModeThreshold).
        long minProfit = value.requiresKey() ? keyFloor(cfg) : cfg.getAutoMinProfitK() * 1000L;
        if (value.profit() < minProfit) {
            // Re-check with the real reward stacks before paying: a reroll that made things worse lands here, so walk back and refuse this chest instead of ending the run.
            refuseCurrentChest();
            if (!value.requiresKey() && onRevisitRun()) {
                clearRevisit(); // the first chest was not taken, so there is no second one to come back for
            }
            goBack(client, screen, now);
            return;
        }
        // onClaimClick must run immediately before the packet leaves, so it is the beforeSend hook: a gate denial must not leave a pending claim for a click never sent.
        if (!click(client, screen, DungeonChestValuer.CLAIM_BUTTON_SLOT,
                () -> ChestProfitFeature.onClaimClick(screen, "auto"))) {
            return;
        }
        claimed++;
        claimedThisRun = true;
        claimedProfit += value.profit();
        refuseCurrentChest();
        if (value.requiresKey() && onRevisitRun()) {
            clearRevisit(); // the keyed chest came straight from the run view Hypixel left open: nothing to come back for
        }
        if (currentRunKey != null && !currentRunKey.equals(revisitRunKey)) {
            // Done with this run: its keyed chest was just claimed, or nothing else in it is worth a key.
            skippedRuns.add(currentRunKey);
        }
        setState(State.WAIT_AFTER_CLAIM, now);
    }

    /** Remembers that this chest slot in this run is done with, so the run view cannot pick it again and spin. */
    private static void refuseCurrentChest() {
        if (targetSlot >= 0) {
            refusedChests.add(chestKey(targetSlot));
        }
    }

    private static boolean onRevisitRun() {
        return currentRunKey != null && currentRunKey.equals(revisitRunKey);
    }

    private static String chestKey(int chestSlot) {
        return (currentRunKey == null ? "?" : currentRunKey) + ":" + chestSlot;
    }

    /** The reward stacks as a string, so a reroll is detected by the contents changing rather than a fixed wait (which could claim the pre-reroll chest). */
    private static String chestSignature(List<ItemStack> stacks) {
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(41, stacks.size());
        for (int i = 0; i < limit; i++) {
            if (i == DungeonChestValuer.CLAIM_BUTTON_SLOT) {
                continue;
            }
            ItemStack stack = stacks.get(i);
            if (!stack.isEmpty()) {
                sb.append(i).append('=').append(DungeonChestValuer.strip(stack.getHoverName().getString()))
                        .append('x').append(stack.getCount()).append(';');
            }
        }
        return sb.toString();
    }

    /** Shared handling after a claim or "go back" click: menu -> continue, closed -> re-open NPC, run view -> go back to the menu; anything else stops. */
    private static void afterTransition(Minecraft client, AbstractContainerScreen<?> screen, String title, boolean inMenu,
                                        boolean inRunView, long now, long inState, boolean onTargetChest) {
        if (inMenu) {
            setState(State.MENU, now);
            return;
        }
        if (inRunView && CroesusConfig.getInstance().isAutoUseChestKeys()) {
            // With chest keys on, a claim that leaves you in the run view is the chance to spend one on the next chest.
            setState(State.RUN_VIEW, now);
            return;
        }
        if (McCompat.screen(client) == null) {
            reopenSent = false;
            reopenAttempts = 0;
            setState(State.WAIT_REOPEN, now);
            return;
        }
        if (screen == null || !(inRunView || onTargetChest)) {
            stop(describe(client, title), true);
            return;
        }
        if (now < nextActionAtMs) {
            return;
        }
        int containerId = screen.getMenu().containerId;
        boolean chestDone = false;
        if (onTargetChest) {
            List<ItemStack> stacks = ChestProfitFeature.containerStacks(screen);
            chestDone = stacks.size() > DungeonChestValuer.CLAIM_BUTTON_SLOT
                    && !DungeonChestValuer.isClaimableButton(stacks.get(DungeonChestValuer.CLAIM_BUTTON_SLOT));
        }
        // Menu stayed open after the claim: walk back one screen at a time, at most one back click per container instance.
        if ((inRunView || chestDone) && containerId != lastBackContainerId) {
            // A false return means the gate denied this tick; this branch is reached again next tick.
            goBack(client, screen, now);
            return;
        }
        if (inState > TRANSITION_TIMEOUT_MS) {
            stop("stuck on \"" + title + "\"", true);
        }
    }

    /** Right-clicks the NPC to re-open Croesus; if the menu has not come back, one left click as the second and last attempt before stopping. */
    private static void reopen(Minecraft client, String title, boolean inMenu, long now, long inState) {
        if (inMenu) {
            setState(State.MENU, now);
            return;
        }
        if (McCompat.screen(client) != null) {
            stop(describe(client, title), true);
            return;
        }
        if (reopenSent) {
            if (inState <= TRANSITION_TIMEOUT_MS) {
                return;
            }
            if (reopenAttempts >= 2) {
                stop("Croesus didn't re-open after a right- and a left-click", false);
                return;
            }
            reopenSent = false;
        }
        if (now < nextActionAtMs) {
            return;
        }
        Entity entity = resolveCroesusEntity(client);
        if (entity == null) {
            stop("can't re-open Croesus - stand next to him and press Start Croesus again", false);
            return;
        }
        // The one WORLD interaction in this GUI flow, so it takes the tick through CROESUS_NPC (CROESUS is a SCREEN actor). A denial retries next tick.
        // The left click also waits out his own right click's tick, as every attack does (GrimAC PacketOrderJ).
        if (reopenAttempts > 0 && ActionGate.hisUseGoesThisTick(client) || !ActionGate.tryAct(ActionGate.Actor.CROESUS_NPC)) {
            return;
        }
        // A point ON his box where the eye's line meets it, and the BODY turned to him first when the reported look misses (GrimAC Hitboxes). Turned this tick, clicked next, given back after.
        net.minecraft.world.phys.Vec3 eye = client.player.getEyePosition();
        net.minecraft.world.phys.AABB box = entity.getBoundingBox();
        net.minecraft.world.phys.Vec3 aim = box.clip(eye, box.getCenter()).orElse(box.getCenter());
        if (!TURN.readyBox(client.player, box, aim, eye.distanceTo(aim) + 1.0)) {
            return;
        }
        if (reopenAttempts == 0) {
            client.gameMode.interact(client.player, entity, new EntityHitResult(entity, aim), InteractionHand.MAIN_HAND);
        } else {
            client.gameMode.attack(client.player, entity);
            McCompat.swingAttack(client.player); // an attack with no swing behind it draws PacketOrderB
        }
        reopenAttempts++;
        reopenSent = true;
        stateSinceMs = now;
    }

    /** The entity to click to re-open Croesus: the one the player opened him with while valid, else whatever stands under the "Croesus" nameplate nearby (the session starts from a button, not a right-click). */
    private static Entity resolveCroesusEntity(Minecraft client) {
        if (client.player == null || client.level == null || client.gameMode == null) {
            return null;
        }
        if (inRange(client, croesusEntity)) {
            return croesusEntity;
        }
        if (inRange(client, lastUsedEntity)) {
            croesusEntity = lastUsedEntity;
            return croesusEntity;
        }
        // The NPC is the entity whose CUSTOM NAME is exactly "Croesus" (the floating nameplate stand); the clickable body is the nearest other entity at its spot.
        Entity plate = null;
        double bestPlate = Double.MAX_VALUE;
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity.getCustomName() == null
                    || !DungeonChestValuer.strip(entity.getCustomName().getString()).trim().equals("Croesus")) {
                continue;
            }
            // Eye to the stand's BOX (the limit the server applies), not feet to feet.
            double distance = com.killer560.hub.util.BlockHits.boxDistanceSq(
                    client.player.getEyePosition(), entity.getBoundingBox());
            if (distance <= NPC_RANGE_SQ && distance < bestPlate) {
                bestPlate = distance;
                plate = entity;
            }
        }
        if (plate == null) {
            return null;
        }
        Entity body = null;
        double bestBody = Double.MAX_VALUE;
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity == plate || entity == client.player || entity.getCustomName() != null) {
                continue;
            }
            double dx = entity.getX() - plate.getX();
            double dz = entity.getZ() - plate.getZ();
            double dy = Math.abs(entity.getY() - plate.getY());
            double flat = dx * dx + dz * dz;
            if (flat <= 2.25 && dy <= 3.0 && flat < bestBody) {
                bestBody = flat;
                body = entity;
            }
        }
        croesusEntity = body != null ? body : plate;
        return croesusEntity;
    }

    private static boolean inRange(Minecraft client, Entity entity) {
        // Eye to box, matching the picker above: this gates the interact/attack packets.
        return entity != null && entity.isAlive() && client.player != null
                && entity.level() == client.level
                && com.killer560.hub.util.BlockHits.boxDistanceSq(
                        client.player.getEyePosition(), entity.getBoundingBox()) <= NPC_RANGE_SQ;
    }

    /** @return whether the "go back" happened; false means the {@link ActionGate} denied it and nothing moved, so it can be retried next tick. */
    private static boolean goBack(Minecraft client, AbstractContainerScreen<?> screen, long now) {
        List<ItemStack> stacks = ChestProfitFeature.containerStacks(screen);
        for (int i = 0; i < stacks.size(); i++) {
            ItemStack stack = stacks.get(i);
            if (stack.is(Items.ARROW) && DungeonChestValuer.strip(stack.getHoverName().getString()).contains("Back")) {
                if (!click(client, screen, i)) {
                    return false;
                }
                lastBackContainerId = screen.getMenu().containerId;
                setState(State.WAIT_BACK_TO_MENU, now);
                return true;
            }
        }
        // No "Go Back" arrow: close and re-open the NPC. Not gated: closing a container is not an interaction.
        lastBackContainerId = screen.getMenu().containerId;
        if (client.player != null) {
            client.player.closeContainer();
        }
        setState(State.WAIT_BACK_TO_MENU, now);
        return true;
    }


    /** The key floor under the current settings, for the Croesus menu's "worth a key" highlight (ChestProfitFeature). */
    public static long keyWorthFloor() {
        return keyFloor(CroesusConfig.getInstance());
    }

    /** What a chest bought with a key must clear: the plain floor, and the key mode's own threshold. */
    private static long keyFloor(CroesusConfig cfg) {
        return Math.max(cfg.getAutoMinProfitK() * 1000L, keyModeThreshold(cfg));
    }

    /** Called as the FIRST chest of a run is clicked: if keys are on and another unopened chest is worth a key (profit with the key's price taken off clears {@link #keyFloor}), remember to come back for it. */
    private static void planKeyRevisit(List<ChestValue> chests, ChestValue first, CroesusConfig cfg) {
        if (!cfg.isAutoUseChestKeys() || currentRunKey == null || DungeonChestValuer.dungeonChestKeyPrice() == null) {
            return;
        }
        ChestValue second = null;
        long best = Long.MIN_VALUE;
        for (ChestValue c : chests) {
            if (c == first || c.opened() || c.slot() < 0) {
                continue;
            }
            long withKey = DungeonChestValuer.profitWithKey(c);
            if (withKey > best) {
                best = withKey;
                second = c;
            }
        }
        if (second == null || best < keyFloor(cfg)) {
            LOGGER.info("[Croesus] No second chest worth a key in run {} (best {} with the key, floor {})", currentRunKey,
                    second == null ? "none" : best, keyFloor(cfg));
            return;
        }
        String[] parts = currentRunKey.split(":");
        revisitRunKey = currentRunKey;
        revisitPage = Integer.parseInt(parts[0]);
        revisitSlot = Integer.parseInt(parts[1]);
        revisitFloor = currentRunFloor;
        LOGGER.info("[Croesus] Will come back to run {} ({}) for the {} chest with a key: {} after the key", revisitRunKey,
                revisitFloor, second.type(), best);
        ModChat.log("Auto Croesus", ModChat.text("Coming back with a Dungeon Chest Key for the "),
                ModChat.value(second.type().display),
                ModChat.dim(" (" + DungeonChestValuer.formatCoins(best) + " after the key)"));
    }

    /**
     * In the Croesus menu with a run to go back into: click its head on its page (once, while it is the same floor and no
     * longer reads "No chests opened yet!"), else turn the page.
     *
     * @return whether this tick was spent here (a click went out, or the gate said wait)
     */
    private static boolean revisit(Minecraft client, AbstractContainerScreen<?> screen, List<ItemStack> stacks, int page,
                                   long now) {
        if (page < revisitPage) {
            if (!hasNextPage(stacks)) {
                clearRevisit();
                return false;
            }
            clickNextPage(client, screen, page, now);
            return true;
        }
        if (page != revisitPage || revisitSlot >= stacks.size()) {
            clearRevisit();
            return false;
        }
        ItemStack head = stacks.get(revisitSlot);
        String floor = ChestProfitFeature.floorFromCroesusHead(head);
        if (head.isEmpty() || !head.is(Items.PLAYER_HEAD)
                || DungeonChestValuer.cleanLore(head).contains(DungeonChestValuer.RUN_UNOPENED_LORE)
                || !java.util.Objects.equals(floor, revisitFloor)) {
            LOGGER.info("[Croesus] Run {} is not where it was (floor {} vs {}) - not going back", revisitRunKey, floor,
                    revisitFloor);
            ModChat.send("Auto Croesus", ModChat.bad("Couldn't find that run again"), ModChat.dim(" - no key spent."));
            skippedRuns.add(revisitRunKey);
            clearRevisit();
            return false;
        }
        if (!click(client, screen, revisitSlot)) {
            return true;
        }
        ChestProfitFeature.rememberRunFloor(floor);
        ChestProfitFeature.rememberRunHead(revisitPage, revisitSlot, head);
        currentRunKey = revisitRunKey;
        claimedThisRun = true;
        rerolledThisRun = true; // a run already opened is never rerolled
        LOGGER.info("[Croesus] Back into run {} for the second chest", currentRunKey);
        // One attempt: the run view picks the keyed chest by the usual rules, and the run is finished either way.
        clearRevisit();
        skippedRuns.add(currentRunKey);
        setState(State.WAIT_RUN_VIEW, now);
        return true;
    }

    private static boolean hasNextPage(List<ItemStack> stacks) {
        return stacks.size() > NEXT_PAGE_SLOT && stacks.get(NEXT_PAGE_SLOT).is(Items.ARROW);
    }

    private static void clickNextPage(Minecraft client, AbstractContainerScreen<?> screen, int page, long now) {
        if (click(client, screen, NEXT_PAGE_SLOT)) {
            lastPageClickedFrom = page;
            lastPageClickAtMs = now;
            nextActionAtMs = now + randomDelay();
        }
    }

    private static void clearRevisit() {
        revisitRunKey = null;
        revisitPage = -1;
        revisitSlot = -1;
        revisitFloor = null;
    }

    public static String pendingKeyRevisitForTest() {
        return revisitRunKey;
    }

    private static void start(long now) {
        CroesusConfig cfg = CroesusConfig.getInstance();
        armed = false;
        skippedRuns.clear();
        refusedChests.clear();
        clearRevisit();
        currentRunKey = null;
        targetType = null;
        targetSlot = -1;
        pendingReroll = false;
        rerolledThisRun = false;
        claimedThisRun = false;
        leftUnpriced = null;
        kismetAvailable = true;
        preRerollSignature = null;
        lastPageClickedFrom = -1;
        lastBackContainerId = Integer.MIN_VALUE;
        reopenAttempts = 0;
        clicks = 0;
        claimed = 0;
        keysUsed = 0;
        rerolls = 0;
        claimedProfit = 0;
        skipped = 0;
        if (lastUsedEntity != null && now - lastUsedEntityAtMs < ENTITY_BIND_WINDOW_MS) {
            croesusEntity = lastUsedEntity;
        }
        // See the RUN_VIEW price wait: a cold launch can reach the first run view before the Bazaar feed lands.
        if (!DungeonChestValuer.pricesReady()) {
            com.killer560.hub.rngmeter.HypixelMarketPrices.SHARED.refreshIfStale();
        }
        LOGGER.info("[Croesus] Auto Croesus started (min profit {}k, delay {}-{}ms, keys={}, kismets={}, npc bound={})",
                cfg.getAutoMinProfitK(), cfg.getAutoMinDelayMs(), cfg.getAutoMaxDelayMs(),
                cfg.isAutoUseChestKeys(), cfg.isAutoUseKismets(), croesusEntity != null);
        ModChat.send("Auto Croesus", ModChat.text("Started - min profit "),
                ModChat.value(DungeonChestValuer.formatCoins(cfg.getAutoMinProfitK() * 1000L)),
                ModChat.dim(". Press any key to stop."));
        setState(State.MENU, now);
    }

    private static void finish(Minecraft client) {
        ModChat.send("Auto Croesus", ModChat.good("Done. "), ModChat.text("Claimed "), ModChat.value(String.valueOf(claimed)),
                ModChat.text(", skipped "), ModChat.value(String.valueOf(skipped)),
                ModChat.dim(" (keys " + keysUsed + ", rerolls " + rerolls + ")"),
                ModChat.text(", est. profit "),
                claimedProfit >= 0 ? ModChat.good("+" + DungeonChestValuer.formatCoins(claimedProfit))
                        : ModChat.bad(DungeonChestValuer.formatCoins(claimedProfit)));
        state = State.IDLE;
        armed = false;
        if (client.player != null && McCompat.screen(client) != null) {
            client.player.closeContainer();
        }
    }

    /** Moves to {@code next} once its page is up; gives up when the page it left is gone or the transition times out. */
    private static void awaitPage(Minecraft client, String title, long now, long inState, boolean arrived, State next,
                                  boolean onPreviousPage, String neverText) {
        if (arrived) {
            setState(next, now);
        } else if (!(onPreviousPage && inState < TRANSITION_TIMEOUT_MS)) {
            stop(onPreviousPage ? neverText : describe(client, title), true);
        }
    }

    private static void stop(String reason, boolean unexpected) {
        LOGGER.info("[Croesus] Auto Croesus stopped in state {}: {} (claimed={}, skipped={})", state, reason, claimed, skipped);
        ModChat.send("Auto Croesus", unexpected ? ModChat.bad("Stopped: ") : ModChat.text("Stopped: "), ModChat.text(reason),
                ModChat.dim(" (claimed " + claimed + ", skipped " + skipped + ")"));
        state = State.IDLE;
        armed = false;
    }

    private static void setState(State newState, long now) {
        if (state != newState && newState == State.MENU) {
            lastPageClickedFrom = -1;
        }
        state = newState;
        stateSinceMs = now;
        nextActionAtMs = now + randomDelay();
    }

    private static String describe(Minecraft client, String title) {
        return McCompat.screen(client) == null ? "menu closed" : "unexpected screen \"" + title + "\"";
    }

    private static int pageOf(String title) {
        Matcher m = PAGE_TITLE.matcher(title);
        return m.matches() ? Integer.parseInt(m.group(1)) : 1;
    }

    private static int randomDelay() {
        CroesusConfig cfg = CroesusConfig.getInstance();
        int lo = cfg.getAutoMinDelayMs();
        int hi = Math.max(lo, cfg.getAutoMaxDelayMs());
        return lo + ThreadLocalRandom.current().nextInt(hi - lo + 1);
    }

    private static boolean click(Minecraft client, AbstractContainerScreen<?> screen, int slot) {
        return click(client, screen, slot, null);
    }

    /** The one place this feature talks to the server, so the one place the {@link ActionGate} is consulted. A caller must treat {@code false} as "nothing happened this tick": no state change, no counter.
     *
     *  @param beforeSend bookkeeping that must be in place before the packet leaves (see {@link ChestProfitFeature#onClaimClick}); run only once the gate accepted.
     *  @return whether the click was actually sent. */
    private static boolean click(Minecraft client, AbstractContainerScreen<?> screen, int slot, Runnable beforeSend) {
        if (client.player == null || client.gameMode == null) {
            return false;
        }
        if (!ActionGate.tryAct(ActionGate.Actor.CROESUS, screen)) {
            return false;
        }
        if (beforeSend != null) {
            beforeSend.run();
        }
        clicks++;
        client.gameMode.handleContainerInput(screen.getMenu().containerId, slot, 0, ContainerInput.CLONE, client.player);
        return true;
    }
}
