package com.killer560.hub.chocolatefactory;

import com.killer560.hub.chocolatefactory.ChocolateFactoryConfig.Opt;
import com.killer560.hub.chocolatefactory.ChocolateFactoryMenu.Buyable;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.hud.ContainerOverlayElement;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.OutgoingChat;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the factory's menus show on top: the stats panel, highlights and level numbers, tooltip lines, the goal
 * reminder, shop and hitman tables, and what a click or key does there. Contents are rebuilt on the tick, never per frame.
 */
public final class CfOverlay {

    public static final String PANEL_ID = "chocolate_info_line";
    static final String CHAT = "Chocolate Factory";

    /** One line of a panel: label in white, value in {@code color}. */
    record Text(String label, String value, int color) {
        String plain() {
            return value.isEmpty() ? label : label.isEmpty() ? value : label + ": " + value;
        }
    }

    /** A movable box of lines. */
    private static final class Panel {
        final ContainerOverlayElement element;
        List<Text> lines = List.of();

        Panel(String id, String name, int autoX, int autoY, java.util.function.BooleanSupplier on) {
            element = ContainerOverlayElement.register(id, name, 150, 40, autoX, autoY, on, this::draw);
            element.previewSize(() -> new int[]{width(), height()});
        }

        int width() {
            Font font = Minecraft.getInstance().font;
            int w = 0;
            for (Text t : lines) {
                w = Math.max(w, font.width(t.plain()));
            }
            return lines.isEmpty() ? 150 : w + 8;
        }

        int height() {
            return Math.max(1, lines.size()) * 10 + 5;
        }

        void draw(GuiGraphicsExtractor g, int x, int y) {
            Font font = Minecraft.getInstance().font;
            g.fill(x, y, x + width(), y + height(), 0xC0101010);
            g.outline(x, y, width(), height(), ThemeAccent.accent(0xFFFF9020));
            int ty = y + 3;
            for (Text t : lines) {
                int tx = x + 4;
                if (!t.label().isEmpty()) {
                    String label = t.value().isEmpty() ? t.label() : t.label() + ": ";
                    g.text(font, label, tx, ty, t.value().isEmpty() ? t.color() : 0xFFE0E0E0, true);
                    tx += font.width(label);
                }
                g.text(font, t.value(), tx, ty, t.color(), true);
                ty += 10;
            }
        }

        /** Draws at the element's place, {@code autoX} being its right edge when {@code rightAligned}. */
        void show(GuiGraphicsExtractor g, int autoX, int autoY, boolean rightAligned) {
            if (!lines.isEmpty()) {
                element.draw(g, rightAligned ? Math.max(2, autoX - width()) : autoX, autoY, width(), height(), this::draw);
            }
        }

        boolean hit(double mx, double my) {
            return !lines.isEmpty() && element.hits(mx, my);
        }
    }

    private static Panel stats;
    private static Panel reminder;
    private static Panel shop;
    private static Panel hitman;
    private static Panel strayTimerBox;
    private static Panel strayBox;
    private static Panel tooltipBox;

    /** The open factory's priced and levelled items. */
    private static List<Buyable> buyables = List.of();
    private static int bestSlot = -1;
    private static int affordableSlot = -1;
    private static boolean milestonesUnclaimed;
    /** The hoppity shop's and collection's slots to mark. */
    private static final List<Integer> marked = new ArrayList<>();
    private static long lastChocolateClick;
    private static long lastKeyClick;
    private static long lastTooltip;
    private static long lastRebuild;

    private CfOverlay() {
    }

    static ChocolateFactoryConfig cfg() {
        return ChocolateFactoryConfig.getInstance();
    }

    static boolean active(Opt o) {
        return cfg().active() && cfg().is(o);
    }

    static void register() {
        stats = new Panel(PANEL_ID, "Chocolate Factory Stats", 20, 40, () -> cfg().isEnabled() && cfg().isInfoLine());
        reminder = new Panel("chocolate_reminder", "Chocolate Factory Reminder", 390, 90, () -> on(Opt.REMINDER));
        shop = new Panel("chocolate_shop", "Chocolate Shop Price", 20, 150, () -> on(Opt.SHOP_PRICES));
        hitman = new Panel("chocolate_hitman", "Hitman Slot Costs", 20, 100, () -> on(Opt.HITMAN_COSTS));
        strayTimerBox = new Panel("chocolate_stray_timer", "Stray Timer", 300, 40, () -> on(Opt.STRAY_TIMER));
        strayBox = new Panel("chocolate_stray_tracker", "Stray Tracker", 300, 200, () -> on(Opt.STRAY_TRACKER));
        tooltipBox = new Panel("chocolate_tooltip", "Chocolate Factory Tooltip", 10, 150, () -> on(Opt.TOOLTIP_MOVE));
        ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("CfOverlay.tick", CfOverlay::tick));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> CfData.save()); // the tick's save stops with the world
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof AbstractContainerScreen<?> container && !title(container).isEmpty()) {
                attach(client, container);
            }
        });
        ItemTooltipCallback.EVENT.register((stack, context, type, lines) -> {
            try {
                tooltip(stack, lines);
            } catch (RuntimeException e) {
                ChocolateFactoryHelper.LOGGER.error("[ChocolateFactory] tooltip failed", e);
            }
        });
        // The reminder, with "always", also over the game.
        net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "chocolatefactory_reminder"),
                (g, delta) -> {
                    if (on(Opt.REMINDER) && cfg().is(Opt.REMINDER_ALWAYS) && McCompat.screen(Minecraft.getInstance()) == null) {
                        reminder.show(g, 390, 90, false);
                    }
                });
    }

    private static boolean on(Opt o) {
        return cfg().isEnabled() && cfg().is(o);
    }

    /** The menus this draws over, else "". */
    private static String title(AbstractContainerScreen<?> screen) {
        String t = screen.getTitle().getString();
        return switch (t) {
            case ChocolateFactoryMenu.TITLE, "Chocolate Factory Milestones", "Chocolate Shop Milestones", "Chocolate Shop",
                    "Hoppity", "Rabbit Hitman", "SkyBlock Menu" -> t;
            default -> t.startsWith("Chocolate ") && t.endsWith(" Egg") ? t : "";
        };
    }

    private static boolean statsMenu(String title) {
        return title.startsWith("Chocolate ") && !title.endsWith(" Egg") || title.equals("Hoppity");
    }

    static boolean chocolateScreen() {
        return McCompat.screen(Minecraft.getInstance()) instanceof AbstractContainerScreen<?> s && statsMenu(title(s));
    }

    private static List<ItemStack> top(AbstractContainerScreen<?> screen) {
        AbstractContainerMenu menu = screen.getMenu();
        int n = Math.max(0, Math.min(54, menu.slots.size() - 36));
        List<ItemStack> top = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            top.add(menu.getSlot(i).getItem());
        }
        return top;
    }

    /** Called by the helper each time the factory's items change. */
    static void read(List<ItemStack> top, ChocolateFactoryMenu.State state) {
        long now = System.currentTimeMillis();
        CfData d = CfData.get();
        long place = d.leaderboard;
        d.readFactory(top, now);
        buyables = ChocolateFactoryMenu.buyables(top);
        for (ItemStack stack : top) {
            if (ItemNbt.plainName(stack).equals("Hoppity's Collection")) {
                Matcher m = COLLECTION.matcher(String.join(" ", ItemNbt.lore(stack)));
                if (m.find()) {
                    d.totalRabbits = Integer.parseInt(m.group(1));
                }
            }
        }
        ChocolateFactoryMenu.Upgrade best = best(state, false);
        ChocolateFactoryMenu.Upgrade affordable = best(state, true);
        bestSlot = best == null ? -1 : best.slot();
        affordableSlot = affordable == null ? -1 : affordable.slot();
        if (d.bestCost != (best == null ? 0 : best.cost())) {
            d.bestCost = best == null ? 0 : best.cost();
            CfAlerts.bestChanged(now);
        }
        int milestones = ChocolateFactoryMenu.findByName(top, "Milestones", 53);
        milestonesUnclaimed = String.join(" ", ChocolateFactoryMenu.lore(top, milestones)).contains("unclaimed reward");
        CfAlerts.factoryRead(d, place);
        CfStrays.read(top, d);
        lastRebuild = 0;
    }

    private static final Pattern COLLECTION = Pattern.compile("Rabbits Found:.*?\\d+/(\\d+)");

    /** The cheapest chocolate per extra chocolate-per-second; the Time Tower only when picked. */
    static ChocolateFactoryMenu.Upgrade best(ChocolateFactoryMenu.State st, boolean affordableOnly) {
        ChocolateFactoryMenu.Upgrade best = null;
        for (ChocolateFactoryMenu.Upgrade u : st.upgrades()) {
            if (u.slot() == st.timeTowerSlotAny() && !cfg().is(Opt.INCLUDE_TOWER) || affordableOnly && st.chocolate() < u.cost()) {
                continue;
            }
            if (best == null || u.effectiveCost() < best.effectiveCost()) {
                best = u;
            }
        }
        return best;
    }

    // ---- rebuilding the boxes ----

    private static void tick(Minecraft client) {
        try {
            if (!cfg().active()) {
                return;
            }
            AbstractContainerScreen<?> screen = McCompat.screen(client) instanceof AbstractContainerScreen<?> s ? s : null;
            String title = screen == null ? "" : title(screen);
            long now = System.currentTimeMillis();
            CfAlerts.tick(client, now, title);
            // Once a second is how fast the numbers move; a new reading or menu rebuilds at once.
            if (now - lastRebuild < (title.equals("Hoppity") || title.isEmpty() ? 1000 : 500)) {
                return;
            }
            lastRebuild = now;
            CfData d = CfData.get();
            reminder.lines = cfg().is(Opt.REMINDER) ? reminderLines(d, now) : List.of();
            stats.lines = statsMenu(title) && cfg().isInfoLine() ? statsLines(d, now) : List.of();
            marked.clear();
            shop.lines = title.equals("Chocolate Shop") && cfg().is(Opt.SHOP_PRICES) ? shopLines(top(screen), d, now) : List.of();
            hitman.lines = title.equals("Rabbit Hitman") && cfg().is(Opt.HITMAN_COSTS) ? hitmanLines(top(screen), d) : List.of();
            if (title.endsWith("Milestones")) {
                d.readMilestones(top(screen));
            }
            if (title.equals("Hoppity")) {
                CfAlerts.hoppityShopSeen(d, now);
                List<ItemStack> top = top(screen);
                for (int i = 0; i < top.size() && cfg().is(Opt.SHOP_HIGHLIGHT); i++) {
                    if (ItemNbt.lore(top.get(i)).contains("Click to trade!")) {
                        marked.add(i);
                    }
                }
            }
            strayBox.lines = title.equals(ChocolateFactoryMenu.TITLE) && cfg().is(Opt.STRAY_TRACKER)
                    ? CfStrays.lines(d) : List.of();
        } catch (RuntimeException e) {
            ChocolateFactoryHelper.LOGGER.error("[ChocolateFactory] overlay tick failed", e);
        }
    }

    private static int color(CfStats.Tone tone) {
        return switch (tone) {
            case ACCENT -> ThemeAccent.onDark(ThemeAccent.light(0xFFFFAA00));
            case TITLE -> ThemeAccent.onDark(ThemeAccent.accent(0xFFFF9020));
            case GOOD -> 0xFF55FF55;
            case BAD -> 0xFFFF5555;
            case QUIET -> 0xFFAAAAAA;
        };
    }

    private static List<Text> statsLines(CfData d, long now) {
        if (d.savedAt == 0) {
            return List.of();
        }
        List<Text> out = new ArrayList<>();
        for (CfStats.Row r : CfStats.rows(d, now, cfg().statsLines())) {
            out.add(r.value().isEmpty() ? new Text(r.label(), "", color(r.tone())) : new Text(r.label(), r.value(), color(r.tone())));
        }
        return out;
    }

    private static List<Text> reminderLines(CfData d, long now) {
        if (d.goal <= 0) {
            return List.of();
        }
        long secs = d.secondsFor(d.goal - d.chocolate, now);
        return List.of(secs == 0 ? new Text("Goal Reached! Buy", d.goalName, color(CfStats.Tone.GOOD))
                : new Text(d.goalName, secs < 0 ? "never" : "in " + CfStats.time(secs, 2), color(CfStats.Tone.ACCENT)));
    }

    private static final Pattern COINS = Pattern.compile("Cost ([\\d,]+) Coins");
    private static final Pattern SPENT = Pattern.compile("Chocolate Spent: ([\\d,]+)");

    private static List<Text> hitmanLines(List<ItemStack> top, CfData d) {
        List<Long> left = new ArrayList<>();
        for (ItemStack stack : top) {
            Matcher m = COINS.matcher(String.join(" ", ItemNbt.lore(stack)));
            if (m.find()) {
                left.add(CfData.amount(m.group(1)));
            }
        }
        if (left.isEmpty()) {
            return List.of();
        }
        List<Text> out = new ArrayList<>();
        int accent = color(CfStats.Tone.ACCENT);
        out.add(new Text("Hitman Slot Progress", "", color(CfStats.Tone.TITLE)));
        if (d.hitmanSlots >= 0) {
            out.add(new Text("Purchased Slots", "" + d.hitmanSlots, color(CfStats.Tone.GOOD)));
        }
        out.add(new Text("Remaining Slots", "" + left.size(), color(CfStats.Tone.BAD)));
        out.add(new Text("Total Remaining", CfStats.number(left.stream().mapToLong(Long::longValue).sum()) + " Coins", accent));
        left.sort(null);
        for (int i = 0; i < Math.min(5, left.size()); i++) {
            out.add(new Text("Next " + (i + 1), CfStats.number(left.get(i)) + " Coins", accent));
        }
        return out;
    }

    /** Coins per million chocolate for everything the shop sells for chocolate, best first. */
    private static List<Text> shopLines(List<ItemStack> top, CfData d, long now) {
        PriceData.touchFromOtherFeature();
        record Product(String name, double perMillion, long chocolate, boolean extra) {
        }
        List<Product> products = new ArrayList<>();
        long spent = -1;
        for (ItemStack stack : top) {
            List<String> lore = ItemNbt.lore(stack);
            Matcher s = SPENT.matcher(String.join(" ", lore));
            if (s.find()) {
                spent = CfData.amount(s.group(1));
            }
            Long cost = ChocolateFactoryMenu.parseCost(lore);
            int at = lore.indexOf("Cost");
            if (cost == null || cost <= 0 || at < 0 || !lore.get(at + 1).endsWith("Chocolate")) {
                continue;
            }
            String id = ItemNbt.skyblockId(stack);
            double price = id == null ? 0 : PriceData.unitPrice(id) * Math.max(1, stack.getCount());
            if (price <= 0) {
                continue;
            }
            // Items in the price besides chocolate are not priced; the row says so.
            boolean extra = at + 2 < lore.size() && !lore.get(at + 2).isBlank();
            products.add(new Product(ItemNbt.plainName(stack), price / cost * 1_000_000, cost, extra));
        }
        products.sort((a, b) -> Double.compare(b.perMillion(), a.perMillion()));
        List<Text> out = new ArrayList<>();
        int accent = color(CfStats.Tone.ACCENT);
        out.add(new Text("Coins per million chocolate", "", color(CfStats.Tone.TITLE)));
        out.add(new Text("Chocolate available", CfStats.number(d.chocolate + d.made(now)), accent));
        if (spent >= 0) {
            out.add(new Text("Chocolate spent", CfStats.number(spent), accent));
        }
        for (Product p : products) {
            long secs = d.secondsFor(p.chocolate() - d.chocolate, now);
            out.add(new Text(p.name(), CfStats.number(Math.round(p.perMillion())) + (p.extra() ? " + items" : "")
                    + (secs == 0 ? "" : secs < 0 ? " (never)" : " (in " + CfStats.time(secs, 2) + ")"), accent));
        }
        return out;
    }

    // ---- drawing over the menu ----

    private static void attach(Minecraft client, AbstractContainerScreen<?> screen) {
        lastRebuild = 0;
        ScreenEvents.afterExtract(screen).register((s, g, mouseX, mouseY, partialTick) -> {
            try {
                render(screen, g);
            } catch (RuntimeException e) {
                ChocolateFactoryHelper.LOGGER.error("[ChocolateFactory] render failed", e);
            }
        });
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) ->
                !cfg().active() || !click(client, screen, event.x(), event.y(), McInput.button(event)));
        ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> !cfg().active() || !key(client, screen, event));
    }

    private static void render(AbstractContainerScreen<?> screen, GuiGraphicsExtractor g) {
        if (!cfg().active()) {
            return;
        }
        String title = title(screen);
        AbstractContainerScreenAccessor acc = (AbstractContainerScreenAccessor) screen;
        int left = acc.killer560smod$getLeftPos();
        int top = acc.killer560smod$getTopPos();
        g.nextStratum();
        boolean factory = title.equals(ChocolateFactoryMenu.TITLE);
        if (factory) {
            decorate(screen, g, left, top);
        }
        for (int slot : marked) {
            box(screen, g, slot, left, top, 0xFF55FF55);
        }
        if (title.equals("SkyBlock Menu")) {
            if (cfg().is(Opt.MENU_SHORTCUT) && screen.getMenu().slots.size() > SHORTCUT_SLOT) {
                Slot slot = screen.getMenu().getSlot(SHORTCUT_SLOT);
                if (shortcut == null) {
                    shortcut = new ItemStack(Items.COOKIE);
                }
                g.item(shortcut, left + slot.x, top + slot.y);
            }
            return;
        }
        stats.show(g, left - 6, top, true);
        reminder.show(g, left + acc.killer560smod$getImageWidth() + 6, top, false);
        shop.show(g, left + acc.killer560smod$getImageWidth() + 6, top + 20, false);
        hitman.show(g, left + acc.killer560smod$getImageWidth() + 6, top + 20, false);
        strayBox.show(g, left + acc.killer560smod$getImageWidth() + 6, top + 40, false);
        if (factory) {
            strayTimerBox.lines = cfg().is(Opt.STRAY_TIMER) ? CfStrays.timerLines() : List.of();
            strayTimerBox.show(g, left, top - 30, false);
            if (System.currentTimeMillis() - lastTooltip < 100) {
                tooltipBox.show(g, left - 6, top + acc.killer560smod$getImageHeight() / 2, true);
            }
            if (cfg().is(Opt.STRAY_FLASH) && CfStrays.shouldFlash()) {
                int alpha = (int) ((2 + Math.sin(System.currentTimeMillis() / 1000.0)) * 255 / 8);
                g.fill(0, 0, screen.width, screen.height, alpha << 24 | ThemeAccent.light(0xFF00EEFF) & 0xFFFFFF);
            }
        }
    }

    private static final int SHORTCUT_SLOT = 16;
    /** Made on first draw: item components are not bound when this class loads. */
    private static ItemStack shortcut;

    private static void decorate(AbstractContainerScreen<?> screen, GuiGraphicsExtractor g, int left, int top) {
        CfData d = CfData.get();
        ChocolateFactoryMenu.State st = ChocolateFactoryHelper.state();
        if (st == null) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        if (cfg().isHighlightBestUpgrade()) {
            for (Buyable b : buyables) {
                if (!b.maxed() && (b.prestige() ? d.thisPrestige : st.chocolate()) >= b.cost()) {
                    if (b.slot() != affordableSlot) {
                        // The best affordable one has the helper's green outline.
                        box(screen, g, b.slot(), left, top, 0xFFFFFF55);
                    }
                }
            }
            if (bestSlot >= 0 && bestSlot < screen.getMenu().slots.size()) {
                Slot slot = screen.getMenu().getSlot(bestSlot);
                g.text(font, "✦", left + slot.x + 11, top + slot.y - 1, ThemeAccent.light(0xFFFFAA00), true);
            }
        }
        if (cfg().is(Opt.BARN_WARNING) && CfAlerts.barnFull(d)) {
            box(screen, g, slotOf("Rabbit Barn"), left, top, 0xFFFF5555);
        }
        if (milestonesUnclaimed && cfg().isHighlightBestUpgrade()) {
            box(screen, g, 53, left, top, 0xFFFF5555);
        }
        long now = System.currentTimeMillis();
        if (cfg().isTimeTowerReminder() && st.timeTowerSlot() >= 0) {
            if (d.towerMax > 0 && d.charges(now) >= d.towerMax) {
                box(screen, g, st.timeTowerSlot(), left, top, 0xFFFF5555);
            } else if (st.timeTowerActive()) {
                box(screen, g, st.timeTowerSlot(), left, top, 0xFFFF55FF);
            }
        }
        if (cfg().is(Opt.STACK_SIZES)) {
            for (Buyable b : buyables) {
                if (b.level() <= 0 || b.slot() >= screen.getMenu().slots.size() || b.prestige()) {
                    continue;
                }
                Slot slot = screen.getMenu().getSlot(b.slot());
                String tip = b.maxed() ? "✔" : "" + b.level();
                g.text(font, tip, left + slot.x + 17 - font.width(tip), top + slot.y + 9,
                        b.maxed() ? 0xFF55FF55 : b.rabbit() ? rabbitColor(b.level()) : 0xFFFFFFFF, true);
            }
        }
    }

    /** The employee's rank color, by level. */
    static int rabbitColor(int level) {
        return level < 10 ? 0xFFFFFFFF : level < 75 ? 0xFF55FF55 : level < 125 ? 0xFF5555FF : level < 175 ? 0xFFAA00AA
                : level < 200 ? 0xFFFFAA00 : level < 220 ? 0xFFFF55FF : level <= 225 ? 0xFF55FFFF : 0xFFFF5555;
    }

    private static int slotOf(String prefix) {
        for (Buyable b : buyables) {
            if (b.name().startsWith(prefix)) {
                return b.slot();
            }
        }
        return -1;
    }

    private static void box(AbstractContainerScreen<?> screen, GuiGraphicsExtractor g, int index, int left, int top, int color) {
        if (index >= 0 && index < screen.getMenu().slots.size()) {
            Slot slot = screen.getMenu().getSlot(index);
            g.outline(left + slot.x - 1, top + slot.y - 1, 18, 18, color);
        }
    }

    // ---- tooltips ----

    private static void tooltip(ItemStack stack, List<Component> lines) {
        if (!cfg().active() || !(McCompat.screen(Minecraft.getInstance()) instanceof AbstractContainerScreen<?> screen)
                || !title(screen).equals(ChocolateFactoryMenu.TITLE)) {
            return;
        }
        Slot hovered = ((AbstractContainerScreenAccessor) screen).killer560smod$getHoveredSlot();
        if (hovered == null || hovered.getItem() != stack || hovered.index >= 54) {
            return;
        }
        CfData d = CfData.get();
        long now = System.currentTimeMillis();
        if (cfg().is(Opt.EXTRA_TOOLTIP)) {
            extraLines(hovered.index, lines, d, now);
        }
        if (cfg().is(Opt.STRAY_TIME) && hovered.index < 27 && hovered.index != ChocolateFactoryMenu.INFO_SLOT) {
            for (String line : ItemNbt.lore(stack)) {
                Matcher m = CfStrays.GAINED.matcher(line);
                if (m.find() && d.perSecond(now) > 0) {
                    lines.add(colored("+" + CfStats.time((long) (CfData.amount(m.group(1)) / d.perSecond(now)), 2)
                            + " of production", ChatFormatting.GREEN));
                    break;
                }
            }
        }
        if (cfg().is(Opt.COMPACT_TOOLTIP) && hovered.index == ChocolateFactoryMenu.INFO_SLOT
                && (cfg().is(Opt.COMPACT_ALWAYS) || now - lastChocolateClick < 1000) && !lines.isEmpty()) {
            // The name and the production rate.
            Component rate = lines.stream().filter(l -> l.getString().contains("per second")).findFirst().orElse(null);
            Component name = lines.getFirst();
            lines.clear();
            lines.add(name);
            if (rate != null) {
                lines.add(rate);
            }
        }
        if (cfg().is(Opt.TOOLTIP_MOVE) && hovered.index < 45) {
            List<Text> moved = new ArrayList<>(lines.size());
            for (Component line : lines) {
                int rgb = line.getStyle().getColor() == null ? 0xE0E0E0 : line.getStyle().getColor().getValue();
                moved.add(new Text("", line.getString(), 0xFF000000 | rgb));
            }
            tooltipBox.lines = moved;
            lastTooltip = now;
            lines.clear();
        }
    }

    private static Component colored(String s, ChatFormatting color) {
        return Component.literal(s).withStyle(color);
    }

    private static void extraLines(int slot, List<Component> lines, CfData d, long now) {
        Buyable b = buyables.stream().filter(x -> x.slot() == slot && !x.prestige()).findFirst().orElse(null);
        ChocolateFactoryMenu.State st = ChocolateFactoryHelper.state();
        if (b == null || st == null) {
            return;
        }
        boolean tower = slot == st.timeTowerSlot();
        String perCharge = "One charge will give: " + CfStats.number(Math.floor(d.raw * d.towerBonus * 3600));
        if (b.maxed()) {
            if (tower) {
                lines.add(colored(perCharge, ChatFormatting.GRAY));
            }
            return;
        }
        long secs = d.secondsFor(b.cost() - d.chocolate, now);
        lines.add(colored("-----------------", ChatFormatting.DARK_GRAY));
        lines.add(colored("Time until upgrade: " + (secs < 0 ? "Never" : secs == 0 ? "Now" : CfStats.time(secs)),
                ChatFormatting.YELLOW));
        st.upgrades().stream().filter(u -> u.slot() == slot).findFirst().ifPresent(u -> {
            lines.add(colored(String.format(Locale.US, "Extra: %.2f choc/s", u.extraCps()), ChatFormatting.GOLD));
            lines.add(colored("Effective Cost: " + CfStats.number(Math.round(u.effectiveCost() * 100) / 100.0), ChatFormatting.GOLD));
            if (tower) {
                lines.add(colored(perCharge, ChatFormatting.GRAY));
            }
        });
    }

    // ---- clicks and keys ----

    /** True when the click is handled here and must not reach the menu. */
    private static boolean click(Minecraft client, AbstractContainerScreen<?> screen, double mx, double my, int button) {
        String title = title(screen);
        if (stats.hit(mx, my)) {
            StringBuilder b = new StringBuilder(client.getUser().getName()).append("'s Chocolate Factory Stats");
            stats.lines.forEach(t -> b.append('\n').append(t.plain()));
            client.keyboardHandler.setClipboard(b.toString());
            ModChat.send(CHAT, ModChat.text("Stats copied to the clipboard."));
            return true;
        }
        if (reminder.hit(mx, my)) {
            clearGoal(CfData.get());
            return true;
        }
        Slot hovered = ((AbstractContainerScreenAccessor) screen).killer560smod$getHoveredSlot();
        if (hovered == null || hovered.index >= screen.getMenu().slots.size() - 36) {
            return false;
        }
        int slot = hovered.index;
        if (title.equals("SkyBlock Menu")) {
            if (!cfg().is(Opt.MENU_SHORTCUT) || slot != SHORTCUT_SLOT) {
                return false;
            }
            OutgoingChat.command("chocolatefactory");
            return true;
        }
        if (slot >= 45 && slot != 45 && CfStrays.blockClose(screen, title)) {
            return true;
        }
        if (title.equals(ChocolateFactoryMenu.TITLE) && slot == ChocolateFactoryMenu.INFO_SLOT) {
            lastChocolateClick = System.currentTimeMillis();
        }
        if (cfg().is(Opt.REMINDER) && statsMenu(title)) {
            setGoal(hovered.getItem(), button);
        }
        if (cfg().is(Opt.MIDDLE_CLICK) && title.equals(ChocolateFactoryMenu.TITLE) && (button == 0
                || button == 1) && middleClickable(client, slot, button)
                && screen.getMenu().getCarried().isEmpty()) {
            send(client, screen, slot);
            return true;
        }
        return false;
    }

    private static boolean middleClickable(Minecraft client, int slot, int button) {
        ChocolateFactoryMenu.State st = ChocolateFactoryHelper.state();
        if (st == null) {
            return false;
        }
        boolean tower = slot == st.timeTowerSlot();
        boolean rabbit = buyables.stream().anyMatch(b -> b.slot() == slot && b.rabbit());
        boolean upgrade = buyables.stream().anyMatch(b -> b.slot() == slot);
        return (slot == ChocolateFactoryMenu.INFO_SLOT || upgrade || st.strays().contains(slot))
                && !(tower && button == 1) && !(rabbit && CfStrays.shift());
    }

    private static void send(Minecraft client, AbstractContainerScreen<?> screen, int slot) {
        client.gameMode.handleContainerInput(screen.getMenu().containerId, slot, 2, ContainerInput.CLONE, client.player);
    }

    /** Clicking something you cannot afford yet makes it the goal; clicking it again drops it. */
    private static void setGoal(ItemStack item, int button) {
        String name = ItemNbt.plainName(item);
        if (name.startsWith("Time Tower") && button == 1) {
            return;
        }
        List<String> lore = ItemNbt.lore(item);
        CfData d = CfData.get();
        long now = System.currentTimeMillis();
        Long cost = ChocolateFactoryMenu.parseCost(lore);
        long goal;
        String goalName = name;
        if (cost != null) {
            goal = cost;
            for (Buyable b : buyables) {
                if (b.name().equals(name)) {
                    goalName = b.next();
                }
            }
        } else {
            Matcher m = CfData.MILESTONE_NEEDS.matcher(String.join(" ", lore));
            if (!m.find() || d.allTime < 0) {
                return;
            }
            long needed = CfData.amount(m.group(1));
            // What the current chocolate has to reach for the all-time total to get there.
            goal = d.chocolate + needed - d.allTime;
            goalName = CfStats.number(needed) + " Chocolate Milestone";
        }
        if (goalName.equals(d.goalName) || d.secondsFor(goal - d.chocolate, now) == 0) {
            clearGoal(d);
            return;
        }
        d.goal = goal;
        d.goalName = goalName;
        CfData.changed();
        lastRebuild = 0;
    }

    private static void clearGoal(CfData d) {
        d.goal = 0;
        d.goalName = "";
        CfData.changed();
        reminder.lines = List.of();
        lastRebuild = 0;
    }

    private static boolean key(Minecraft client, AbstractContainerScreen<?> screen, net.minecraft.client.input.KeyEvent event) {
        String title = title(screen);
        if ((event.key() == InputConstants.KEY_ESCAPE || client.options.keyInventory.matches(event))
                && CfStrays.blockClose(screen, title)) {
            return true;
        }
        if (!cfg().is(Opt.KEYBINDS) || !title.equals(ChocolateFactoryMenu.TITLE)) {
            return false;
        }
        // The number row presses the employees, 1 for Rabbit Bro to 7 for Rabbit Dog; no hotbar swaps in here.
        for (int i = 0; i < 9; i++) {
            if (!client.options.keyHotbarSlots[i].matches(event)) {
                continue;
            }
            long now = System.currentTimeMillis();
            if (i < 7 && now - lastKeyClick >= 200 && screen.getMenu().slots.size() >= 90
                    && screen.getMenu().getCarried().isEmpty()) {
                lastKeyClick = now;
                send(client, screen, 28 + i);
            }
            return true;
        }
        return false;
    }

    // ---- for the testkit ----

    public static List<String> panelText() {
        return stats.lines.stream().map(Text::plain).toList();
    }

    public static List<String> boxText(String which) {
        Panel p = switch (which) {
            case "reminder" -> reminder;
            case "shop" -> shop;
            case "hitman" -> hitman;
            case "strays" -> strayBox;
            default -> stats;
        };
        return p.lines.stream().map(Text::plain).toList();
    }
}
