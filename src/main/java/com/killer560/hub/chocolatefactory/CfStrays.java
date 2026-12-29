package com.killer560.hub.chocolatefactory;

import com.killer560.hub.chocolatefactory.ChocolateFactoryConfig.Opt;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.itemrarity.ItemRarity;
import com.killer560.hub.util.Alerts;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.SoundChoice;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Stray rabbits: which ones were caught, the 30 s timer after an egg, and what keeps the menu from closing. */
public final class CfStrays {

    static final Pattern GAINED = Pattern.compile("(?:(?:gained|received) \\+?|^\\+)([\\d,]+) Chocolate");
    private static final Pattern AMOUNT = Pattern.compile("\\+([\\d,]+) Chocolate");
    private static final Set<Integer> claimed = new HashSet<>();
    private static boolean special;
    private static boolean any;
    /** Milliseconds left on the stray timer; it only runs while the factory is open. */
    private static long timerMs;
    private static long timerAt;
    private static long lastDing;

    private CfStrays() {
    }

    /** Reads the strays on show: which are waiting and which were just caught. */
    static void read(List<ItemStack> top, CfData d) {
        any = false;
        special = false;
        for (int i = 0; i < Math.min(27, top.size()); i++) {
            if (i == ChocolateFactoryMenu.INFO_SLOT) {
                continue;
            }
            String name = ItemNbt.plainName(top.get(i));
            if (name.endsWith("CAUGHT!")) {
                if (claimed.add(i)) {
                    Matcher m = AMOUNT.matcher(String.join(" ", ItemNbt.lore(top.get(i))));
                    String rarity = rarity(top.get(i));
                    d.strayCount.merge(rarity, 1L, Long::sum);
                    d.strayChoc.merge(rarity, m.find() ? Math.max(0, CfData.amount(m.group(1))) : 0L, Long::sum);
                    CfData.changed();
                }
                continue;
            }
            claimed.remove(i);
            boolean golden = name.contains("Golden Rabbit");
            special |= golden;
            any |= golden || name.contains("CLICK ME!");
        }
    }

    /** The rarity the name's color stands for, spelled as the saved counts have it; Common for any other color. */
    private static String rarity(ItemStack stack) {
        Optional<TextColor> color = stack.getHoverName().visit((style, text) ->
                text.isBlank() || style.getColor() == null ? Optional.empty() : Optional.of(style.getColor()),
                net.minecraft.network.chat.Style.EMPTY);
        String name = color.map(c -> ItemRarity.byColor(c.getValue())).filter(r -> r.compareTo(ItemRarity.DIVINE) <= 0)
                .orElse(ItemRarity.COMMON).name();
        return name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT);
    }

    static boolean shouldFlash() {
        ChocolateFactoryMenu.State st = ChocolateFactoryHelper.state();
        if (st == null || st.strays().isEmpty()) {
            return false;
        }
        return CfOverlay.cfg().is(Opt.STRAY_FLASH_ALL) ? any : special;
    }

    static List<CfOverlay.Text> lines(CfData d) {
        if (d.strayCount.isEmpty()) {
            return List.of();
        }
        List<CfOverlay.Text> out = new ArrayList<>();
        out.add(new CfOverlay.Text("Stray Tracker", "", com.killer560.hub.gui.ThemeAccent.accent(0xFFFF9020)));
        long chocolate = 0;
        for (String r : new String[]{"Common", "Uncommon", "Rare", "Epic", "Legendary", "Mythic", "Divine"}) {
            Long n = d.strayCount.get(r);
            if (n != null) {
                long c = d.strayChoc.getOrDefault(r, 0L);
                chocolate += c;
                out.add(new CfOverlay.Text(r, n + (c > 0 ? " (+" + CfStats.number(c) + ")" : ""), 0xFFFFFFFF));
            }
        }
        double perSecond = d.perSecond(System.currentTimeMillis());
        if (perSecond > 0) {
            out.add(new CfOverlay.Text("From strays", "+" + CfStats.time((long) (chocolate / perSecond), 3), 0xFF55FF55));
        }
        return out;
    }

    public static void reset() {
        CfData d = CfData.get();
        d.strayCount.clear();
        d.strayChoc.clear();
        CfData.changed();
        CfData.save();
    }

    static boolean shift() {
        com.mojang.blaze3d.platform.Window w = Minecraft.getInstance().getWindow();
        return McInput.isNativeKeyDown(w, com.mojang.blaze3d.platform.InputConstants.KEY_LSHIFT)
                || McInput.isNativeKeyDown(w, com.mojang.blaze3d.platform.InputConstants.KEY_RSHIFT);
    }

    /** A meal egg or a hitman claim: strays can follow for 30 s. */
    static void eggFound() {
        timerMs = 30_000;
        timerAt = 0;
    }

    static void tick(boolean factoryOpen, long now) {
        if (timerMs <= 0) {
            return;
        }
        if (!factoryOpen) {
            timerMs = 30_000;
            timerAt = 0;
            return;
        }
        if (timerAt > 0) {
            timerMs = Math.max(0, timerMs - (now - timerAt));
        }
        timerAt = now;
        if (CfOverlay.active(Opt.STRAY_TIMER) && timerMs > 0 && timerMs < CfOverlay.cfg().strayDing() * 1000L
                && now - lastDing >= 1000) {
            lastDing = now;
            Alerts.playSound(SoundChoice.PLING.sound(), 1.0f, 2.0f);
        }
    }

    static List<CfOverlay.Text> timerLines() {
        return timerMs <= 0 ? List.of() : List.of(new CfOverlay.Text("Stray Timer",
                String.format(java.util.Locale.US, "%.1fs", timerMs / 1000.0), 0xFF55FFFF));
    }

    /** Whether leaving this menu is being held back (Shift lets it through), saying why when it is. */
    static boolean blockClose(AbstractContainerScreen<?> screen, String title) {
        if (shift()) {
            return false;
        }
        String why = null;
        if (title.equals(ChocolateFactoryMenu.TITLE)) {
            ChocolateFactoryMenu.State st = ChocolateFactoryHelper.state();
            if (CfOverlay.cfg().is(Opt.STRAY_BLOCK_CLOSE) && st != null && !st.strays().isEmpty()) {
                why = "A stray rabbit is waiting";
            } else if (CfOverlay.cfg().is(Opt.STRAY_TIMER) && CfOverlay.cfg().is(Opt.STRAY_TIMER_BLOCK) && timerMs > 0) {
                why = "The stray timer is running";
            }
        } else if (title.endsWith(" Egg") && CfOverlay.cfg().is(Opt.RABBIT_FISH)
                && screen.getMenu().slots.stream().anyMatch(s -> ItemNbt.plainName(s.getItem()).equals("Rabbit the Fish"))) {
            why = "Rabbit the Fish is here";
        }
        if (why == null) {
            return false;
        }
        Alerts.playSound(SoundChoice.PLING.sound(), 1.0f, 0.6f);
        ModChat.send(CfOverlay.CHAT, ModChat.bad(why), ModChat.dim(" - hold Shift to close anyway"));
        return true;
    }
}
