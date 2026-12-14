package com.killer560.hub.accadvisor;

import com.killer560.hub.chocolatefactory.ChocolateFactoryMenu;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.hud.ContainerOverlayElement;
import com.killer560.hub.hud.HudConfig;
import com.killer560.hub.hud.HudText;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.util.ModChat;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.itemrarity.ItemRarity;
import com.killer560.hub.itemrarity.ItemRarityFeature;
import com.killer560.hub.pathfinding.ProfileTracker;
import com.killer560.hub.pricetooltip.ItemKeys;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import com.killer560.hub.compat.McItems;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Accessory Advisor: beside the Accessory Bag a panel lists the next buys for the chosen
 * {@link AccessoryAdvisorConfig.Mode}, ranked by {@link AccessoryRanker}.
 * <p>
 * Data: the accessory list and base rarities come from Hypixel's public items resource (already fetched and cached by
 * {@link PriceData}); upgrade families and the never-suggested list from the NEU repo's {@code constants/misc.json}
 * ({@code talisman_upgrades}, {@code ignored_talisman}), fetched once a session on the profile viewer's pool; prices from
 * {@link PriceData#unitPrice} (Bazaar, then lowest BIN). Owned accessories are read from every bag page the player opens,
 * kept per profile (at most {@link #MAX_PROFILES}); the panel asks for the other pages until all were seen.
 * <p>
 * Per frame the panel only compares a few numbers and draws text built when something changed (bag contents, a setting,
 * prices, families, recipes). Its buttons are the only place for the mode, Only Maxed, Recombs and the goal (killer560,
 * 2026-12-02). An owned accessory's power and recombobulation are read off its item, the empty slots off the bag, and the
 * price of one more slot off Jacobus' "Accessory Bag Upgrades" menu when the player opens it.
 */
public final class AccessoryAdvisor {

    private static final Logger LOGGER = ModLog.get("killer560smod-accadvisor");
    private static final Pattern TITLE = Pattern.compile("^(?:\\((\\d{1,2})/(\\d{1,2})\\) Accessory Bag|Accessory Bag \\((\\d{1,2})/(\\d{1,2})\\))$");
    private static final Pattern BUYING = Pattern.compile("Buying: \\+(\\d{1,3}) Slots?");
    private static final Pattern COST = Pattern.compile("Cost: ([\\d,]{1,11}) Coins");
    private static final Pattern SLOTS = Pattern.compile("Current Accessory Bag Slots: (\\d{1,4})/(\\d{1,4})");
    private static final Pattern POWER = Pattern.compile("^Accessory Power: \\+(\\d{1,3})\\b");
    private static final Pattern TOKEN = Pattern.compile("\\{([a-z_]+)(?::([^}|]*)(\\|s)?)?}");
    private static final Pattern TIER_WORD = Pattern.compile(" (?:Talisman|Ring|Artifact|Relic|Heirloom)$");
    private static final int MAX_PROFILES = 6;
    private static final int PAD = 4;
    private static final int LINE = 10;

    /** One profile's bag: page number -> (id -> what its item shows), and the page count from the title. */
    private static final class Bag {
        final Map<Integer, Map<String, AccessoryRanker.Owned>> pages = new HashMap<>();
        /** Page number -> names of the accessories the page shows as not owned (gray dye placeholders, no SkyBlock id). */
        final Map<Integer, Set<String>> gaps = new HashMap<>();
        int pageCount = 1;
        /** Slots used and bought, from "Current Accessory Bag Slots: 130/130" (0/0 until a page showed it). */
        int used, slots;
        int version;

        /** Empty slots, or -1 while unknown. */
        int free() {
            return slots == 0 ? -1 : Math.max(0, slots - used);
        }

        Map<String, AccessoryRanker.Owned> owned() {
            Map<String, AccessoryRanker.Owned> all = new HashMap<>();
            for (Map<String, AccessoryRanker.Owned> p : pages.values()) {
                p.forEach((id, o) -> all.merge(id, o, (a, b) -> a.mp(id) >= b.mp(id) ? a : b));
            }
            return all;
        }
    }

    private static final Map<String, Bag> BAGS = new LinkedHashMap<>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bag> eldest) {
            return size() > MAX_PROFILES;
        }
    };

    // The upgrade families plus accessories they do not list yet, put with the members of the same name ("Bingo Heirloom").
    private static Map<String, String> families = Map.of();
    private static int familiesBuiltFrom = -1;
    private static Map<String, AccessoryRanker.Acc> familiesCatalog;

    // The built panel, rebuilt only when one of its inputs moved.
    private static String builtKey = "";
    private static List<String> lines = List.of();
    private static int panelWidth;
    private static AccessoryRanker.Result lastResult;
    // Hit boxes in the panel's own units (x, y from its top-left), built with the list: the buttons, one box per name.
    private static final int MODE = 0, MAXED = 1, RECOMBS = 2, GOAL = 3;
    private static final int[] btnX = {100, PAD, 70, 130};
    private static final int[] btnW = {70, 60, 50, 50};
    private static final String[] btnLabel = {AccessoryAdvisorConfig.Mode.BEST_OVERALL.label, "Only Maxed", "Recombs", "Goal: Off"};
    private static final boolean[] btnOn = new boolean[4];
    private static List<List<Component>> rowTips = List.of();
    private static List<Component> notSoldTip = List.of();
    private static int notSoldLine = -1;
    private static int[] rowY = new int[0];
    private static int[] rowX0 = new int[0];
    private static int[] rowX1 = new int[0];
    private static List<String> rowPlain = List.of();
    private static final List<String> SAMPLE = List.of("Next Accessory", "", "§7Open the Accessory Bag to see the list");
    private static final List<List<Component>> TIP_BUTTONS = List.of(
            List.of(Component.literal("Click: next mode. Right click: previous.")),
            tip("Only the highest tier of each upgrade family,", "never a lower one you would replace later."),
            tip("Also count Recombobulators: on an accessory you own", "and on top of a buy, at the Bazaar price."),
            tip("Lists the cheapest set of buys for a budget, or for", "that much more Magical Power, as one plan.",
                    "Click: next. Right click: previous."));
    private static final Component COPY = Component.literal("§eClick to copy");
    private static final List<Component> TIP_DRAG = List.of(Component.literal("Drag to move"));
    private static final int OUT = -1, BODY = -2, HEADER = -3, NOT_SOLD = -4, BUTTON = -10;
    private static final String ELEMENT_ID = "accessory_advisor_panel";
    private static ContainerOverlayElement element;
    private static boolean dragging;
    private static boolean pressTaken;
    private static int grabDX, grabDY;
    private static int hover = OUT;
    private static long lastTouchMs;
    private static int readStateId = Integer.MIN_VALUE;
    private static AbstractContainerMenu readMenu;

    private AccessoryAdvisor() {
    }

    public static void register() {
        // Movable like every container panel: its place is a HUD element (Edit HUD), and the header drags it in the bag too.
        element = ContainerOverlayElement.register(ELEMENT_ID, "Accessory Advisor", 190, 60, 10, 30,
                () -> AccessoryAdvisorConfig.getInstance().isEnabled(), CONTENT)
                .previewSize(() -> new int[]{shownWidth(), panelHeight()}).clampOnScreen();
        ScreenEvents.AFTER_INIT.register(AccessoryAdvisor::onScreenInit);
    }

    private static List<Component> tip(String... text) {
        List<Component> out = new ArrayList<>(text.length);
        for (String t : text) {
            out.add(Component.literal(t));
        }
        return List.copyOf(out);
    }

    /** Puts the panel back beside the bag (forgets a dragged or Edit HUD spot). */
    public static void resetPosition() {
        HudConfig.getInstance().clearPosition(ELEMENT_ID);
        HudConfig.getInstance().save();
    }

    /** The width drawn now: the built list's, else wide enough for the sample. */
    private static int shownWidth() {
        return panelWidth > 0 && !lines.isEmpty() ? panelWidth : Math.max(190, HudText.width(SAMPLE) + PAD * 2);
    }

    private static int panelHeight() {
        return (lines.isEmpty() ? SAMPLE : lines).size() * LINE + PAD * 2;
    }

    /** What a click at the screen point (mx, my) lands on: a row index, BUTTON - n, NOT_SOLD, HEADER, BODY or OUT. */
    private static int hit(double mx, double my) {
        if (element == null) {
            return OUT;
        }
        float s = element.drawnScale();
        double lx = (mx - element.drawnX()) / s;
        double ly = (my - element.drawnY()) / s;
        if (lx < 0 || ly < 0 || lx >= shownWidth() || ly >= panelHeight()) {
            return OUT;
        }
        if (ly < PAD + LINE * 2 + 1) {
            boolean first = ly < PAD + LINE;
            for (int b = first ? MODE : MAXED; b <= (first ? MODE : GOAL); b++) {
                if (lx >= btnX[b] && lx < btnX[b] + btnW[b]) {
                    return BUTTON - b;
                }
            }
            return first ? HEADER : BODY;
        }
        if (notSoldLine >= 0 && ly >= PAD + notSoldLine * LINE && ly < PAD + (notSoldLine + 1) * LINE) {
            return NOT_SOLD;
        }
        for (int i = 0; i < rowY.length; i++) {
            if (ly >= rowY[i] && ly < rowY[i] + LINE && lx >= rowX0[i] && lx < rowX1[i]) {
                return i;
            }
        }
        return BODY;
    }

    private static void copyName(int row) {
        Minecraft client = Minecraft.getInstance();
        String name = rowPlain.get(row);
        client.keyboardHandler.setClipboard(name);
        if (client.player != null) {
            client.player.sendSystemMessage(ModChat.line("Accessory Advisor", ModChat.text("Copied " + name + " to the clipboard!")));
        }
    }

    private static final ContainerOverlayElement.Drawer CONTENT = AccessoryAdvisor::drawPanel;

    private static void drawPanel(GuiGraphicsExtractor g, int x, int y) {
        Font font = Minecraft.getInstance().font;
        List<String> ls = lines.isEmpty() ? SAMPLE : lines;
        int w = shownWidth();
        int h = ls.size() * LINE + PAD * 2;
        g.fill(x, y, x + w, y + h, 0xC0101010);
        int border = ThemeAccent.accent(0xFFCC6600);
        g.outline(x, y, w, h, border);
        int titleColor = ThemeAccent.onDark(ThemeAccent.light(0xFFFFAA00));
        for (int i = 0; i < ls.size(); i++) {
            g.text(font, ls.get(i), x + PAD, y + PAD + i * LINE, i == 0 ? titleColor : 0xFFFFFFFF, true);
        }
        for (int b = MODE; b <= GOAL; b++) {
            int by = y + (b == MODE ? 0 : LINE + 1);
            g.fill(x + btnX[b], by + 2, x + btnX[b] + btnW[b], by + PAD + LINE - 1, hover == BUTTON - b ? 0xFF3C3C3C : 0xFF222222);
            g.outline(x + btnX[b], by + 2, btnW[b], PAD + LINE - 3, b == MODE || btnOn[b] ? border : 0xFF555555);
            g.text(font, btnLabel[b], x + btnX[b] + 4, by + PAD, b == MODE || btnOn[b] ? 0xFFFFFFFF : 0xFFAAAAAA, false);
        }
        if (hover >= 0 && hover < rowY.length) {
            g.fill(x + rowX0[hover], y + rowY[hover] + LINE - 2, x + rowX1[hover], y + rowY[hover] + LINE - 1, titleColor);
        }
    }

    /** Page and page count of an Accessory Bag title "(1/6) Accessory Bag" (patch 0.27.3; the old "Accessory Bag (1/2)" too), or null for any other menu: the
     *  Rift's own bag is titled plain "Accessory Bag" and must not overwrite a page of the main bag. */
    public static int[] page(String title) {
        Matcher m = TITLE.matcher(title);
        if (!m.matches()) {
            return null;
        }
        boolean old = m.group(1) == null;
        return new int[]{Integer.parseInt(m.group(old ? 3 : 1)), Math.max(1, Integer.parseInt(m.group(old ? 4 : 2)))};
    }

    private static void onScreenInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof AbstractContainerScreen<?> container)) {
            return;
        }
        String title = screen.getTitle().getString();
        if ("Accessory Bag Upgrades".equals(title) && AccessoryAdvisorConfig.getInstance().isEnabled()) {
            ScreenEvents.remove(screen).register(s -> readSlotPrice(container.getMenu()));
        }
        if (page(title) == null) {
            return;
        }
        ScreenEvents.afterExtract(screen).register((s, g, mouseX, mouseY, partialTick) -> {
            try {
                render(client, container, g, mouseX, mouseY);
            } catch (RuntimeException e) {
                LOGGER.error("[AccessoryAdvisor] render failed", e);
            }
        });
        dragging = false;
        pressTaken = false;
        // A press on the panel never reaches the slots under it: the button steps the mode, a name copies, the header drags.
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
            int h = AccessoryAdvisorConfig.getInstance().isEnabled() ? hit(event.x(), event.y()) : OUT;
            if (h == OUT) {
                return true;
            }
            pressTaken = true;
            boolean right = McInput.button(event) == 1;
            if (h <= BUTTON) {
                press(BUTTON - h, right ? -1 : 1);
            } else if (h >= 0 && !right) {
                copyName(h);
            } else if (h == HEADER && !right) {
                dragging = true;
                grabDX = (int) event.x() - element.drawnX();
                grabDY = (int) event.y() - element.drawnY();
            }
            return false;
        });
        ScreenMouseEvents.allowMouseRelease(screen).register((s, event) -> {
            boolean mine = pressTaken;
            pressTaken = false;
            if (dragging) {
                dragging = false;
                HudConfig.getInstance().save();
            }
            return !mine;
        });
    }

    private static void press(int button, int dir) {
        AccessoryAdvisorConfig cfg = AccessoryAdvisorConfig.getInstance();
        switch (button) {
            case MODE -> cfg.setMode(SettingsButtonWidget.step(cfg.getMode(), dir));
            case MAXED -> cfg.setOnlyMaxed(!cfg.isOnlyMaxed());
            case RECOMBS -> cfg.setRecombs(!cfg.isRecombs());
            default -> cfg.setGoal(SettingsButtonWidget.step(cfg.getGoal(), dir));
        }
        cfg.save();
    }

    /** Jacobus' menu, read as it closes: "Buying: +2 Slots" and "Cost: 9,500,000 Coins" give what one more slot costs. */
    private static void readSlotPrice(AbstractContainerMenu menu) {
        for (int i = 0; i < Math.max(0, menu.slots.size() - 36); i++) {
            String lore = String.join("\n", DungeonChestValuer.cleanLore(menu.slots.get(i).getItem()));
            Matcher n = BUYING.matcher(lore);
            Matcher cost = COST.matcher(lore);
            if (n.find() && cost.find()) {
                AccessoryAdvisorConfig cfg = AccessoryAdvisorConfig.getInstance();
                int each = number(cost.group(1)) / Math.max(1, number(n.group(1)));
                if (each > 0 && each != cfg.getSlotCoins(ProfileTracker.key())) {
                    cfg.setSlotCoins(ProfileTracker.key(), each);
                    cfg.save();
                }
                return;
            }
        }
    }

    private static int number(String s) {
        return Integer.parseInt(s.replace(",", ""));
    }

    private static void render(Minecraft client, AbstractContainerScreen<?> screen, GuiGraphicsExtractor g, int mouseX,
                               int mouseY) {
        AccessoryAdvisorConfig cfg = AccessoryAdvisorConfig.getInstance();
        if (!cfg.isEnabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastTouchMs > 10_000L) {
            lastTouchMs = now;
            PriceData.touchFromOtherFeature();
            AccessoryCatalog.loadFamilies();
            com.killer560.hub.profileviewer.api.ProfileViewerApi.EXECUTOR.execute(AccessoryRecipes::load);
        }
        int[] page = page(screen.getTitle().getString());
        AbstractContainerMenu menu = screen.getMenu();
        Bag bag = bag();
        if (page != null && (menu != readMenu || menu.getStateId() != readStateId)) {
            readMenu = menu;
            readStateId = menu.getStateId();
            readPage(menu, page, bag);
        }
        String key = cfg.version() + "/" + bag.version + "/" + System.identityHashCode(bag) + "/" + PriceData.generation()
                + "/" + AccessoryCatalog.familiesVersion() + "/" + AccessoryRecipes.all().size() + "/" + System.identityHashCode(PriceData.items());
        if (!key.equals(builtKey)) {
            builtKey = key;
            build(client.font, cfg, bag);
        }
        AbstractContainerScreenAccessor acc = (AbstractContainerScreenAccessor) screen;
        int left = acc.killer560smod$getLeftPos();
        int top = acc.killer560smod$getTopPos();
        int x = left + 176 + 4;
        if (x + panelWidth > screen.width) {
            x = Math.max(0, left - panelWidth - 4);
        }
        if (dragging) {
            int nx = Math.max(0, Math.min(mouseX - grabDX, screen.width - Math.round(panelWidth * element.drawnScale())));
            int ny = Math.max(0, Math.min(mouseY - grabDY, screen.height - Math.round(panelHeight() * element.drawnScale())));
            int[] saved = HudElementRegistry.toSaved(nx, ny);
            HudConfig.getInstance().setPosition(ELEMENT_ID, saved[0], saved[1]);
        }
        hover = dragging ? HEADER : hit(mouseX, mouseY);
        g.nextStratum();
        element.draw(g, x, top, panelWidth, panelHeight(), CONTENT);
        if (!dragging && hover != OUT && hover != BODY) {
            g.setTooltipForNextFrame(client.font, hover >= 0 ? rowTips.get(hover) : hover <= BUTTON ? TIP_BUTTONS.get(BUTTON - hover)
                    : hover == NOT_SOLD ? notSoldTip : TIP_DRAG, java.util.Optional.empty(), mouseX, mouseY);
        }
    }

    private static Bag bag() {
        return BAGS.computeIfAbsent(ProfileTracker.key(), k -> new Bag());
    }

    /** Reads one bag page: a slot holding an accessory id is owned; since 0.27.3 a gray dye with no id is the placeholder
     *  of one not owned (the sort, search and page buttons are other items). */
    private static void readPage(AbstractContainerMenu menu, int[] page, Bag bag) {
        Map<String, AccessoryRanker.Owned> found = new HashMap<>();
        Set<String> gaps = new HashSet<>();
        int used = bag.used;
        int slots = bag.slots;
        int top = Math.max(0, menu.slots.size() - 36);
        for (int i = 0; i < top; i++) {
            ItemStack stack = menu.slots.get(i).getItem();
            if (stack.isEmpty()) {
                continue;
            }
            CompoundTag tag = ItemNbt.view(stack);
            String id = ItemKeys.id(tag);
            if (id == null && stack.is(Items.REDSTONE_TORCH)) {
                Matcher m = SLOTS.matcher(String.join("\n", DungeonChestValuer.cleanLore(stack)));
                if (m.find()) {
                    used = number(m.group(1));
                    slots = number(m.group(2));
                }
            }
            if (id == null && stack.is(McItems.GRAY_DYE)) {
                gaps.add(ChatFormatting.stripFormatting(stack.getHoverName().getString()));
            }
            if (id == null || !id.equals(id.toUpperCase(java.util.Locale.ROOT))) {
                continue;
            }
            ItemRarity r = ItemRarityFeature.getRarity(stack);
            found.put(id, new AccessoryRanker.Owned(r != null ? r.name() : tierOf(id), power(stack),
                    tag.getIntOr("rarity_upgrades", 0) > 0));
        }
        // Hypixel fills the bag a moment after the menu opens: an empty read never wipes a page that held items.
        if (found.isEmpty() && gaps.isEmpty() && bag.pages.containsKey(page[0])) {
            return;
        }
        if (!found.equals(bag.pages.get(page[0])) || !gaps.equals(bag.gaps.get(page[0])) || bag.pageCount != page[1]
                || used != bag.used || slots != bag.slots) {
            bag.used = used;
            bag.slots = slots;
            bag.pages.put(page[0], found);
            bag.gaps.put(page[0], gaps);
            bag.gaps.keySet().removeIf(p -> p > page[1]);
            bag.pageCount = page[1];
            bag.pages.keySet().removeIf(p -> p > page[1]);
            bag.version++;
        }
    }

    /** The power the item itself says it gives ("Accessory Power: +15"), -1 when it has no such line. */
    private static int power(ItemStack stack) {
        for (String line : DungeonChestValuer.cleanLore(stack)) {
            Matcher m = POWER.matcher(line.trim());
            if (m.find()) {
                return number(m.group(1));
            }
        }
        return -1;
    }

    private static String tierOf(String id) {
        PriceData.ItemInfo info = PriceData.item(id);
        return info == null || info.accessory() == null ? "COMMON" : info.accessory().tier();
    }

    /** The families with every accessory the upgrade table does not know joined to the one it shares its name with. */
    private static Map<String, String> families() {
        Map<String, AccessoryRanker.Acc> cat = AccessoryCatalog.catalogView();
        if (cat != familiesCatalog || familiesBuiltFrom != AccessoryCatalog.familiesVersion()) {
            Map<String, String> familyOf = AccessoryCatalog.families();
            Map<String, String> out = new HashMap<>(familyOf);
            Map<String, String> byStem = new HashMap<>();
            for (AccessoryRanker.Acc a : cat.values()) {
                if (a.name() != null && familyOf.containsKey(a.id())) {
                    byStem.put(TIER_WORD.matcher(a.name()).replaceFirst(""), familyOf.get(a.id()));
                }
            }
            for (AccessoryRanker.Acc a : cat.values()) {
                String stem = a.name() == null || familyOf.containsKey(a.id()) ? null
                        : TIER_WORD.matcher(a.name()).replaceFirst("");
                if (stem != null && !stem.equals(a.name())) {
                    out.put(a.id(), byStem.computeIfAbsent(stem, k -> a.id()));
                }
            }
            families = out;
            familiesCatalog = cat;
            familiesBuiltFrom = AccessoryCatalog.familiesVersion();
        }
        return families;
    }

    private static AccessoryRanker.Facts facts(String id) {
        PriceData.ItemInfo info = PriceData.item(id);
        PriceData.Accessory a = info == null ? null : info.accessory();
        return a == null ? AccessoryRanker.Facts.NONE
                : new AccessoryRanker.Facts(a.soulbound(), a.noRecomb(), a.obtainment(), a.needs());
    }

    private static AccessoryRanker.Input input(Bag bag) {
        Map<String, AccessoryRanker.Acc> cat = AccessoryCatalog.catalogView();
        Set<String> skip = new HashSet<>(AccessoryCatalog.ignored());
        for (String id : cat.keySet()) {
            PriceData.ItemInfo info = PriceData.item(id);
            // Rift accessories Hypixel gives no way to get never reach the main bag.
            if (info != null && info.accessory() != null && info.accessory().rift() && info.accessory().obtainment() == null) {
                skip.add(id);
            }
        }
        return new AccessoryRanker.Input(cat, families(), skip, bag.owned(), PriceData::unitPrice, AccessoryRecipes.all(),
                AccessoryAdvisor::facts, AccessoryAdvisorConfig.getInstance().getSlotCoins(ProfileTracker.key()), bag.free());
    }

    /** Hypixel's "Purchased from {npc:anita} in %%gold%%..." as plain text. */
    static String plain(String obtainment) {
        Matcher m = TOKEN.matcher(obtainment.replaceAll("%%[a-z_]+%%", ""));
        return m.replaceAll(t -> {
            if (t.group(2) == null) {
                return "";
            }
            PriceData.ItemInfo info = PriceData.item(t.group(2));
            String name = info != null && info.accessory() != null && info.accessory().name() != null ? info.accessory().name()
                    : java.util.Arrays.stream(t.group(2).replaceAll("%%[a-z_]+%%", "").toLowerCase(java.util.Locale.ROOT).split("_"))
                    .filter(w -> !w.isEmpty()).map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1))
                    .collect(java.util.stream.Collectors.joining(" "));
            return Matcher.quoteReplacement(t.group(3) == null ? name : name + "s");
        }).trim();
    }

    private static String coins(double v) {
        return ChocolateFactoryMenu.compact(Math.round(v));
    }

    /** What the hover of a row says: each part of its price and what has to be unlocked first. */
    private static List<Component> rowTip(AccessoryRanker.Row r) {
        List<Component> out = new ArrayList<>();
        double base = r.price() - r.recomb() - r.slot();
        if (base > 0) {
            out.add(Component.literal("§7" + switch (r.source()) {
                case "Craft" -> r.upgrade() ? "Craft it, what you still need costs" : "Craft it, materials cost";
                case "Forge" -> "Forge it, materials cost";
                case "Shop" -> "Buy it from its shop for";
                case "Charge" -> "Charge it with Thunder in a Bottle for";
                default -> "Buy it for";
            } + " §6" + coins(base)));
        }
        if (r.recomb() > 0) {
            out.add(Component.literal("§7Recombobulator 3000 §6" + coins(r.recomb())));
        }
        if (r.slot() > 0) {
            out.add(Component.literal("§7Bag slot from Jacobus §6" + coins(r.slot())));
        }
        if (!r.needs().isEmpty()) {
            out.add(Component.literal("§cNeeds " + r.needs()));
        }
        out.add(COPY);
        return List.copyOf(out);
    }

    private static void build(Font font, AccessoryAdvisorConfig cfg, Bag bag) {
        List<String> out = new ArrayList<>();
        out.add("Next Accessory");
        out.add("");
        btnLabel[MODE] = cfg.getMode().label;
        btnLabel[GOAL] = cfg.getGoal().label;
        btnOn[MAXED] = cfg.isOnlyMaxed();
        btnOn[RECOMBS] = cfg.isRecombs();
        btnOn[GOAL] = cfg.getGoal() != AccessoryAdvisorConfig.Goal.OFF;
        List<String> plain = new ArrayList<>();
        List<List<Component>> tips = new ArrayList<>();
        notSoldLine = -1;
        Map<String, AccessoryRanker.Acc> cat = AccessoryCatalog.catalogView();
        Map<String, AccessoryRanker.Owned> owned = bag.owned();
        int ownedMp = 0;
        Map<String, Integer> fam = new HashMap<>();
        for (Map.Entry<String, AccessoryRanker.Owned> e : owned.entrySet()) {
            fam.merge(families().getOrDefault(e.getKey(), e.getKey()), e.getValue().mp(e.getKey()), Math::max);
        }
        for (int v : fam.values()) {
            ownedMp += v;
        }
        if (cat.isEmpty()) {
            out.add("§7Loading the accessory list...");
            lastResult = null;
            rowY = rowX0 = rowX1 = new int[0];
        } else {
            int missing = missingFamilies(bag, cat, owned.keySet());
            out.add("§7" + owned.size() + " owned, " + ownedMp + " MP" + (missing > 0 ? ", " + missing + " missing" : "") + (AccessoryCatalog.familiesLoaded() ? "" : " §8(families loading)"));
            if (bag.pages.size() < bag.pageCount) {
                out.add("§eOpen all bag pages (" + bag.pages.size() + "/" + bag.pageCount + " seen)");
            }
            if (bag.free() == 0) {
                int slot = cfg.getSlotCoins(ProfileTracker.key());
                out.add(slot > 0 ? "§7Bag full, +" + coins(slot) + " a slot for a new one"
                        : "§eBag full: open Jacobus' menu once for the slot price");
            }
            AccessoryRanker.Result res = AccessoryRanker.rank(input(bag), cfg.getMode(), cfg.isOnlyMaxed(), cfg.isRecombs(),
                    cfg.getGoal(), cfg.getRows());
            lastResult = res;
            if (res.planBuys() > 0) {
                out.add("§fPlan: " + res.planBuys() + (res.planBuys() == 1 ? " buy" : " buys") + " §d+" + res.planMp() + " MP §6"
                        + coins(res.planCoins()) + (res.planMp() < cfg.getGoal().mp ? " §c(all there is)" : ""));
            }
            if (res.rows().isEmpty()) {
                out.add(PriceData.pricesFetchedAt() == 0 ? "§7Loading prices..." : "§7Nothing to buy in this mode.");
            }
            int n = 1;
            rowX0 = new int[res.rows().size()];
            rowX1 = new int[rowX0.length];
            rowY = new int[rowX0.length];
            for (AccessoryRanker.Row r : res.rows()) {
                rowY[n - 1] = PAD + out.size() * LINE;
                rowX0[n - 1] = PAD + font.width("§7" + n + ". ");
                rowX1[n - 1] = rowX0[n - 1] + font.width(r.name());
                plain.add(ChatFormatting.stripFormatting(r.name()));
                out.add("§7" + (n++) + ". " + (r.upgrade() ? "§b" : "§a") + r.name() + " §d+" + r.mpGain() + " MP §6"
                        + coins(r.price()) + " §7(" + coins(r.coinsPerMp()) + "/MP)"
                        + (r.source().isEmpty() ? "" : " §3" + r.source())
                        + (r.recomb() > 0 && r.price() > r.recomb() ? " §e+ Recomb" : ""));
                tips.add(rowTip(r));
            }
            if (res.planBuys() > res.rows().size()) {
                out.add("§7" + (res.planBuys() - res.rows().size()) + " more in the plan");
            }
            if (res.unpriced() > 0) {
                notSoldLine = out.size();
                out.add("§8" + res.unpriced() + " not for sale (hover for how to earn)");
                List<Component> tip = new ArrayList<>();
                for (AccessoryRanker.NotSold u : res.notSold().subList(0, Math.min(12, res.unpriced()))) {
                    tip.add(Component.literal("§f" + u.name() + " §d+" + u.mpGain() + " MP"));
                    tip.add(Component.literal("§7  " + (u.how() == null ? "No known way to get it right now" : plain(u.how()))));
                }
                if (res.unpriced() > 12) {
                    tip.add(Component.literal("§8" + (res.unpriced() - 12) + " more"));
                }
                notSoldTip = List.copyOf(tip);
            }
        }
        out.add("§8Drag the title to move, click a name to copy");
        int x = PAD;
        for (int b = MODE; b <= GOAL; b++) {
            btnW[b] = font.width(btnLabel[b]) + 8;
            if (b != MODE) {
                btnX[b] = x;
                x += btnW[b] + 3;
            }
        }
        int w = Math.max(x - PAD, font.width(out.get(0)) + 8 + btnW[MODE]);
        for (String s : out) {
            w = Math.max(w, font.width(s));
        }
        lines = List.copyOf(out);
        rowPlain = List.copyOf(plain);
        rowTips = List.copyOf(tips);
        panelWidth = w + PAD * 2;
        btnX[MODE] = panelWidth - PAD - btnW[MODE];
    }

    /** Accessories the bag shows as not owned, once per upgrade family (the lowest tier: the bag lists one placeholder for it,
     *  never one per tier; a family with a member owned is not missing). */
    private static int missingFamilies(Bag bag, Map<String, AccessoryRanker.Acc> cat, Set<String> owned) {
        Map<String, String> idByName = new HashMap<>();
        for (AccessoryRanker.Acc a : cat.values()) {
            if (a.name() != null) {
                idByName.putIfAbsent(ChatFormatting.stripFormatting(a.name()), a.id());
            }
        }
        Map<String, String> familyOf = AccessoryCatalog.families();
        Set<String> have = new HashSet<>();
        for (String id : owned) {
            have.add(families().getOrDefault(id, id));
        }
        Set<String> out = new HashSet<>();
        for (Set<String> names : bag.gaps.values()) {
            for (String n : names) {
                String id = idByName.get(n);
                String fam = id == null ? n : families().getOrDefault(id, id);
                if (!have.contains(fam)) {
                    out.add(fam);
                }
            }
        }
        return out.size();
    }

    // ------------------------------------------------------------------ testkit

    public static void setFamilies(Map<String, List<String>> upgrades, Set<String> skip) {
        AccessoryCatalog.setFamilies(upgrades, skip);
    }

    /** The rows the open panel shows (null before the first build). */
    public static AccessoryRanker.Result lastResultForTest() {
        return lastResult;
    }

    public static List<String> linesForTest() {
        return lines;
    }

    /** Ranks against the current bag of this profile, with the families loaded and {@link PriceData} prices. */
    public static AccessoryRanker.Result rankForTest(AccessoryAdvisorConfig.Mode mode, int limit) {
        return AccessoryRanker.rank(input(bag()), mode, false, false, AccessoryAdvisorConfig.Goal.OFF, limit);
    }

    /** The same with the panel's other choices given. */
    public static AccessoryRanker.Result rankForTest(AccessoryAdvisorConfig.Mode mode, boolean onlyMaxed, boolean recombs,
                                                     AccessoryAdvisorConfig.Goal goal) {
        return AccessoryRanker.rank(input(bag()), mode, onlyMaxed, recombs, goal, 99);
    }

    /** What the hover of row {@code i} (-1: the not-for-sale line) says. */
    public static List<String> tipForTest(int i) {
        return (i < 0 ? notSoldTip : rowTips.get(i)).stream().map(Component::getString).toList();
    }

    /** Replaces the accessory list with "ID" -> "Name|TIER" entries (null puts the real list back). */
    public static void catalogForTest(Map<String, String> entries) {
        AccessoryCatalog.catalogForTest(entries);
        builtKey = "";
    }

    /** Forgets every bag, the built panel and the test catalog. */
    public static void clearForTest() {
        BAGS.clear();
        builtKey = "";
        readMenu = null;
        lastResult = null;
        lines = List.of();
        AccessoryCatalog.catalogForTest(null);
        rowY = rowX0 = rowX1 = new int[0];
        rowPlain = List.of();
        rowTips = List.of();
        notSoldTip = List.of();
        notSoldLine = -1;
        dragging = pressTaken = false;
    }

    /** The panel's box as last drawn: {x, y, w, h} in screen px (null before it drew). */
    public static int[] panelRectForTest() {
        float s = element.drawnScale();
        return lines.isEmpty() ? null : new int[]{element.drawnX(), element.drawnY(), Math.round(panelWidth * s),
                Math.round(panelHeight() * s)};
    }

    /** The mode button's screen center {x, y}. */
    public static int[] buttonCenterForTest() {
        return buttonCenterForTest(MODE);
    }

    /** The screen center of button {@code b}: 0 mode, 1 Only Maxed, 2 Recombs, 3 goal. */
    public static int[] buttonCenterForTest(int b) {
        float s = element.drawnScale();
        return new int[]{element.drawnX() + Math.round((btnX[b] + btnW[b] / 2f) * s),
                element.drawnY() + Math.round((b == MODE ? 6 : 7 + LINE) * s)};
    }

    /** The screen center {x, y} of name row {@code i} (-1: none), and the header's drag point left of the button. */
    public static int[] rowCenterForTest(int i) {
        if (i >= rowY.length) {
            return null;
        }
        float s = element.drawnScale();
        return new int[]{element.drawnX() + Math.round((rowX0[i] + rowX1[i]) / 2f * s), element.drawnY() + Math.round((rowY[i] + 4) * s)};
    }

    public static int[] headerPointForTest() {
        return new int[]{element.drawnX() + 3, element.drawnY() + 6};
    }

    public static int hoverForTest() {
        return hover;
    }

    public static List<String> rowNamesForTest() {
        return rowPlain;
    }
}
