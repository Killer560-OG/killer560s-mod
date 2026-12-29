package com.killer560.hub.gui.tab;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.phonelink.PhoneApp;
import com.killer560.hub.phonelink.PhoneConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** The Phone App card: the switches, pairing a phone and the paired devices. See {@link PhoneApp}. */
public class PhoneAppTab extends BaseTab {

    public PhoneAppTab() {
        super("Phone App");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int x, int y, int w, Runnable rebuild) {
        List<AbstractWidget> out = new ArrayList<>();
        PhoneConfig cfg = PhoneConfig.getInstance();
        if (isOnScreenBuild()) {
            Screen shown = McCompat.screen(Minecraft.getInstance());
            PhoneApp.watch(() -> {
                if (McCompat.screen(Minecraft.getInstance()) == shown) rebuild.run();
            });
        }
        if (masterClosed(out, "Phone App", cfg::isEnabled, cfg::setEnabled, cfg::save, rebuild, x, y, w)) return out;
        y += 26;
        out.add(onOffButton("Phone Can Control", cfg::isControl, cfg::setControl, cfg::save, rebuild, x, y, w, 18));
        y += 24;
        out.add(onOffButton("Phone Can Play", cfg::isPlay, cfg::setPlay, cfg::save, rebuild, x, y, w, 18));
        if (cfg.isPlay() || isSearchScan()) {
            y += 24;
            out.add(onOffButton("Open a Router Port", cfg::isPort, cfg::setPort, cfg::save, rebuild, x, y, w, 18));
            if (cfg.isPort() && !PhoneApp.routerPort().isEmpty()) y = text(out, "§7Router port: " + PhoneApp.routerPort() + ".", x, y + 21, w) - 20;
            if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
                y += 24;
                out.add(chatSwitch(cfg, x, y, w));
            }
        }
        y += 24;
        out.add(onOffButton("Close Game When Phone Leaves", cfg::isCloseAway, cfg::setCloseAway, cfg::save, rebuild, x, y, w, 18));
        y += 26;

        PhoneApp.Pair pair = PhoneApp.pair();
        boolean busy = pair.state() == PhoneApp.PairState.WAITING || pair.state() == PhoneApp.PairState.CODE || pair.state() == PhoneApp.PairState.DIGITS;
        out.add(button(busy ? "Cancel Pairing" : "Pair a Phone", busy ? PhoneApp::cancelPairing : PhoneApp::startPairing, x, y, w));
        y += 24;
        switch (pair.state()) {
            case CODE -> {
                y = text(out, "§eType this code in the app on your phone: §f" + pair.code(), x, y, w);
                y = text(out, "§7It works once, for 5 minutes. Do not show it on a stream.", x, y, w);
            }
            case DIGITS -> {
                y = text(out, "§eType the 6 numbers your phone shows. You have one try.", x, y, w);
                int bx = boxLabel(out, "Numbers", x, y, 18);
                CommitEditBox box = new CommitEditBox(Minecraft.getInstance().font, bx, y, x + w - bx, 18, Component.literal("Numbers"));
                box.setMaxLength(6);
                box.setResponder(s -> {
                    if (s.matches("\\d{6}")) {
                        box.setFocused(false);
                        PhoneApp.typeDigits(s);
                    }
                });
                out.add(box);
                y += 22;
            }
            case WAITING -> y = text(out, "§7" + pair.message(), x, y, w);
            case DONE -> y = text(out, "§a" + pair.message(), x, y, w);
            case FAILED -> y = text(out, "§c" + pair.message(), x, y, w);
            default -> {
            }
        }
        y += 4;
        for (PhoneApp.Paired p : PhoneApp.paired()) {
            int nameW = Math.min(150, w / 3);
            CommitEditBox name = new CommitEditBox(Minecraft.getInstance().font, x, y, nameW, 18, Component.literal("Device Name"));
            name.setMaxLength(24);
            name.setValue(p.name());
            name.applies(() -> PhoneApp.rename(p.id(), name.getValue()));
            out.add(name);
            text(out, p.seenAt() == 0 ? "§7not seen yet" : "§7last seen " + ago(p.seenAt()), x + nameW + 6, y + 5, w - nameW - 84);
            out.add(button("Unpair", () -> PhoneApp.unpair(p.id()), x + w - 70, y, 70));
            y += 22;
        }
        if (BuildVariant.CHEAT_FEATURES_ENABLED && (cfg.isControl() || cfg.isPlay() || isSearchScan())) {
            y += 4;
            out.add(SectionHeaders.row(x, y, w, "Cheat", true));
            y += 14;
            out.add(chatSwitch(cfg, x, y, w));
        }
        return out;
    }

    private AbstractWidget chatSwitch(PhoneConfig cfg, int x, int y, int w) {
        return onOffButton("Phone Can Send Chat", cfg::isChat, cfg::setChat, cfg::save, null, x, y, w, 18);
    }

    private static String ago(long at) {
        long min = Math.max(0, System.currentTimeMillis() - at) / 60_000;
        return min < 1 ? "just now" : min < 60 ? min + " min ago" : min < 48 * 60 ? min / 60 + " h ago" : min / 1440 + " days ago";
    }

    private static SettingsButtonWidget button(String label, Runnable action, int x, int y, int w) {
        return SettingsButtonWidget.builder(Component.literal(label), btn -> action.run()).bounds(x, y, w, 18).build();
    }

    private static int text(List<AbstractWidget> out, String line, int x, int y, int w) {
        for (String part : MenuStyle.wrap(line, Math.max(40, w - 2), 4)) {
            out.add(new StringWidget(x, y, w, 10, Component.literal(part), Minecraft.getInstance().font));
            y += 11;
        }
        return y;
    }
}
