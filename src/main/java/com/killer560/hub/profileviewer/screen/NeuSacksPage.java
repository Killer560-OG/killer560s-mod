package com.killer560.hub.profileviewer.screen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.pricetooltip.PriceData;
import com.killer560.hub.profileviewer.api.ProfileViewerApi;
import com.killer560.hub.profileviewer.data.ProfileExtras;
import com.killer560.hub.profileviewer.data.SbProfile;
import com.killer560.hub.profileviewer.item.ItemIcons;
import com.killer560.hub.profileviewer.item.LegacyItems;
import com.killer560.hub.util.ModNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * NEU Classic's Sacks page (its SacksPage over pv_sacks): every sack with its value and item count, 7 x 4 a page; click
 * one for its items, Back to return. Value and Items of the open sack in the left box, under its name; the price source
 * and sorting buttons below. The sack list is the item repo's {@code constants/sacks.json}, fetched once.
 */
final class NeuSacksPage {
    private static final String SACKS_URL = "https://raw.githubusercontent.com/NotEnoughUpdates/NotEnoughUpdates-REPO/master/constants/sacks.json";
    private static final Pattern RUNE = Pattern.compile("^RUNE_(\\w+)_(\\d)$");
    private static final String ALL = "All";
    private static final int PER_PAGE = 28;
    private static final String BAZAAR_HEAD = "c232e3820897429157619b0ee099fec0628f602fff12b695de54aef11d923ad7";
    private static final Identifier LEFT = Identifier.withDefaultNamespace("transferable_list/unselect"),
            LEFT_ON = Identifier.withDefaultNamespace("transferable_list/unselect_highlighted"),
            RIGHT = Identifier.withDefaultNamespace("transferable_list/select"),
            RIGHT_ON = Identifier.withDefaultNamespace("transferable_list/select_highlighted");

    private static CompletableFuture<JsonObject> repo;

    /** One grid cell: a sack (opens) or an item of the open sack. */
    private record Entry(String name, String id, long amount, double value) {
    }

    private record Model(double value, long items, List<Entry> entries) {
    }

    private final ProfileViewerScreen s;
    private String sack = ALL;
    private int page;
    private boolean npc, byQuantity;
    private Model model;
    private String modelKey;
    private SbProfile modelFor;
    private ItemStack bazaarIcon;

    NeuSacksPage(ProfileViewerScreen s) {
        this.s = s;
    }

    /** Left and right arrows turn the page (ArrowPagesUtils). */
    boolean key(int glfwKey) {
        if (glfwKey != com.mojang.blaze3d.platform.InputConstants.KEY_LEFT && glfwKey != com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT) return false;
        page += glfwKey == com.mojang.blaze3d.platform.InputConstants.KEY_LEFT ? -1 : 1;
        return true;
    }

    void draw(GuiGraphicsExtractor g, SbProfile p, ProfileExtras ex, int mx, int my) {
        int l = s.panelX, t = s.panelY;
        g.blitSprite(RenderPipelines.GUI_TEXTURED, PvStyleChrome.NEU_SACKS, l, t, PvStyleChrome.NEU_W, PvStyleChrome.NEU_H);
        if (repo == null || repo.isDone() && repo.getNow(null) == null && modelFor != p) {
            repo = ProfileViewerApi.getKeylessJson(ModNet.url("github-raw", SACKS_URL));
            modelFor = p;
        }
        if (ex == null) {
            message(g, "§7Loading...", l, t);
            return;
        }
        if (!ex.misc.sacksApi()) {
            message(g, "§cApi Info Missing", l, t);
            return;
        }
        JsonObject json = repo.getNow(null);
        if (json == null || !(json.get("sacks") instanceof JsonObject sacks)) {
            message(g, repo.isDone() ? "§cMissing Repo Data" : "§7Loading...", l, t);
            return;
        }
        PriceData.touch();
        if (!sack.equals(ALL) && !sacks.has(sack)) sack = ALL;
        String key = System.identityHashCode(ex) + " " + sack + npc + byQuantity + PriceData.generation();
        if (!key.equals(modelKey)) {
            modelKey = key;
            model = build(sacks, ex.misc.sacks());
        }
        int pages = Math.max(1, (model.entries.size() + PER_PAGE - 1) / PER_PAGE);
        page = Math.max(0, Math.min(pages - 1, page));
        boolean hov = !s.dropdownOpen;

        PvStyleChrome.neuShadowed(g, sack.equals(ALL) ? "§2All Sacks" : "§2" + sack + " Sack", 0xFFFFFFFF, l + 78, t + 74, 105);
        PvStyleChrome.neuAligned(g, "Value", 0xFFFFAA00, commas((long) model.value), 0xFFFFFFFF, l + 27, t + 91, 102);
        PvStyleChrome.neuAligned(g, "Items", 0xFF00AA00, commas(model.items), 0xFFFFFFFF, l + 27, t + 108, 102);

        for (int i = page * PER_PAGE; i < Math.min(model.entries.size(), (page + 1) * PER_PAGE); i++) {
            Entry e = model.entries.get(i);
            int at = i - page * PER_PAGE, x = l + 168 + 37 * (at % 7), y = t + 20 + 41 * (at / 7);
            g.blitSprite(RenderPipelines.GUI_TEXTURED, PvStyleChrome.NEU_INV_TAB, x, y, 20, 20);
            centered(g, "§6" + PvStyleChrome.neuShort(Math.round(e.value)), x + 10, y - 8);
            centered(g, "§7" + PvStyleChrome.neuShort(e.amount), x + 10, y + 22);
            ItemStack icon = ItemIcons.catalogIcon(e.id);
            g.item(icon, x + 2, y + 2);
            boolean isSack = sack.equals(ALL);
            if (isSack) s.hotspots.add(new ProfileViewerScreen.Hotspot(x, y, 20, 20, () -> open(e.name)));
            if (hov && mx > x && mx < x + 20 && my > y && my < y + 20) {
                List<Component> tip = new ArrayList<>();
                tip.add(isSack ? Component.literal("§2" + e.name + " Sack") : Component.literal("§2").append(icon.getHoverName()));
                tip.add(Component.literal("§7Items Stored: §a" + commas(e.amount)));
                tip.add(Component.literal("§7Total Value: §6" + commas((long) e.value)));
                if (isSack) tip.add(Component.literal("§eClick for more details"));
                s.pendingTooltip = tip;
            }
        }
        if (!sack.equals(ALL)) {
            g.fill(l + 168, t + 180, l + 248, t + 195, 0x64000000);
            centered(g, "§2Back", l + 208, t + 183);
            s.hotspots.add(new ProfileViewerScreen.Hotspot(l + 168, t + 180, 80, 15, () -> open(ALL)));
        }
        if (bazaarIcon == null) {
            String tex = "{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + BAZAAR_HEAD + "\"}}}";
            bazaarIcon = LegacyItems.skull(Base64.getEncoder().encodeToString(tex.getBytes(java.nio.charset.StandardCharsets.UTF_8)), null);
        }
        button(g, l + 54, t + 155, npc ? new ItemStack(Items.GOLD_NUGGET) : bazaarIcon, () -> npc = !npc, mx, my, hov,
                "§6Select price source", "Bazaar", "NPC", npc);
        button(g, l + 76, t + 155, new ItemStack(byQuantity ? Items.HOPPER : Items.GOLD_INGOT), () -> byQuantity = !byQuantity,
                mx, my, hov, "§6Select sorting mode", "Value", "Quantity", byQuantity);
        if (pages > 1) {
            if (page > 0) arrow(g, true, l + 278, t + 180, mx, my);
            if (page < pages - 1) arrow(g, false, l + 315, t + 180, mx, my);
            String text = (page + 1) + "/" + pages;
            var font = Minecraft.getInstance().font;
            g.text(font, text, l + 300 - font.width(text) / 2, t + 182, 0xFF000000, false);
        }
    }

    private void open(String name) {
        sack = name;
        page = 0;
    }

    private Model build(JsonObject sacks, Map<String, Long> counts) {
        List<Entry> entries = new ArrayList<>();
        double total = 0;
        long items = 0;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Map.Entry<String, JsonElement> e : sacks.entrySet()) {
            String name = e.getKey();
            boolean open = name.equals(sack);
            double value = 0;
            long amount = 0;
            List<Entry> inside = new ArrayList<>();
            if (name.equals("Rune")) { // runes are not listed in the repo: whatever the profile holds, each valued 1
                for (Map.Entry<String, Long> c : counts.entrySet()) {
                    Matcher m = RUNE.matcher(c.getKey());
                    if (!m.matches()) continue;
                    String id = m.group(1) + "_RUNE;" + m.group(2);
                    inside.add(new Entry(id, id, c.getValue(), c.getValue()));
                    value += c.getValue();
                    amount += c.getValue();
                }
                items += amount;
            } else if (e.getValue() instanceof JsonObject o && o.get("contents") instanceof com.google.gson.JsonArray contents) {
                for (JsonElement c : contents) {
                    String id = c.getAsString().replace('-', ':');
                    long n = counts.getOrDefault(id, 0L);
                    double v = n * price(id);
                    inside.add(new Entry(id, id, n, v));
                    value += v;
                    amount += n;
                    if (seen.add(id)) { // an item in two sacks counts once in the total
                        total += v;
                        items += n;
                    }
                }
            }
            if (open) {
                sort(inside);
                return new Model(value, amount, inside);
            }
            if (sack.equals(ALL) && e.getValue() instanceof JsonObject o && o.has("item")) {
                entries.add(new Entry(name, o.get("item").getAsString(), amount, value));
            }
        }
        return new Model(total, items, entries);
    }

    private void sort(List<Entry> list) {
        list.sort(Comparator.comparingDouble((Entry e) -> byQuantity ? e.amount : e.value).reversed());
    }

    private double price(String id) {
        PriceData.ItemInfo info = PriceData.item(id);
        double sell = info == null || info.npcPrice() == null ? 0 : info.npcPrice();
        if (npc) return sell;
        Double buy = PriceData.bazaarBuy(id), instant = PriceData.bazaarSell(id);
        if (buy == null && instant == null) return sell;
        return Math.max(buy == null ? 0 : buy, instant == null ? 0 : instant);
    }

    /** A 20 x 20 pv_elements button with an item on it; its hover lists both choices with the current one marked. */
    private void button(GuiGraphicsExtractor g, int x, int y, ItemStack icon, Runnable action, int mx, int my, boolean hov,
                        String title, String first, String second, boolean secondOn) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, PvStyleChrome.NEU_INV_TAB, x, y, 20, 20);
        g.item(icon, x + 2, y + 2);
        s.hotspots.add(new ProfileViewerScreen.Hotspot(x, y, 20, 20, action));
        if (hov && mx >= x && mx < x + 20 && my >= y && my < y + 20) {
            s.pendingTooltip = List.of(Component.literal(title),
                    Component.literal(secondOn ? "§7 " + first : "§7 §2> " + first),
                    Component.literal(secondOn ? "§7 §2> " + second : "§7 " + second),
                    Component.empty(), Component.literal("§eClick to switch!"));
        }
    }

    private void arrow(GuiGraphicsExtractor g, boolean left, int x, int y, int mx, int my) {
        boolean on = mx >= x && mx < x + 7 && my >= y && my < y + 11;
        g.blitSprite(RenderPipelines.GUI_TEXTURED, left ? (on ? LEFT_ON : LEFT) : (on ? RIGHT_ON : RIGHT), x - 5, y - 2, 16, 16);
        s.hotspots.add(new ProfileViewerScreen.Hotspot(x - 2, y - 1, 11, 13, () -> page += left ? -1 : 1));
    }

    private static void centered(GuiGraphicsExtractor g, String text, int cx, int y) {
        var font = Minecraft.getInstance().font;
        g.text(font, text, cx - font.width(text) / 2, y, 0xFFFFFFFF, true);
    }

    private static void message(GuiGraphicsExtractor g, String text, int l, int t) {
        centered(g, text, l + 250, t + 97);
    }

    private static String commas(long v) {
        return String.format(Locale.ROOT, "%,d", v);
    }
}
