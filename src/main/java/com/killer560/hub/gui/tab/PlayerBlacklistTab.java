package com.killer560.hub.gui.tab;

import com.killer560.hub.blacklist.PlayerBlacklist;
import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.modules.Modules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Player Blacklist (Dungeons): its switches, then the list itself with a reason box each. See {@link PlayerBlacklist}. */
public class PlayerBlacklistTab extends IslandFeatureTab {

    /** Rows built at once, newest first; {@code /blacklist remove} reaches the rest. */
    private static final int SHOWN = 60;

    public PlayerBlacklistTab() {
        super("Player Blacklist", PlayerBlacklist.CFG, false, "Warns about listed players.");
    }

    @Override
    protected void rows(Rows r) {
        r.toggle("Warning Sound", "sound");
        if (Modules.installed("autokick")) {
            r.toggle("Kick On Join", "kickOnJoin");
        }
    }

    @Override
    public List<AbstractWidget> buildWidgets(int x, int top, int width, Runnable rebuild) {
        List<AbstractWidget> w = super.buildWidgets(x, top, width, rebuild);
        if (!cfg.isEnabledRaw() && !isSearchScan()) {
            return w;
        }
        Font font = Minecraft.getInstance().font;
        AbstractWidget last = w.get(w.size() - 1);
        int y = last.getY() + last.getHeight() + 8;
        List<PlayerBlacklist.Entry> all = PlayerBlacklist.entries();
        w.add(SectionHeaders.row(x, y, width, "Your List", false));
        y += 16;

        int buttonW = 80;
        int boxX = boxLabel(w, "Player Name", x, y, 18);
        CommitEditBox name = new CommitEditBox(font, boxX, y, x + width - buttonW - 4 - boxX, 18, Component.literal("Player Name"));
        name.setMaxLength(16);
        Runnable add = () -> {
            if (PlayerBlacklist.add(name.getValue().trim(), "") != null) {
                rebuild.run();
            } else {
                name.rejected();
            }
        };
        name.onEnter(add);
        w.add(name);
        w.add(SettingsButtonWidget.builder(Component.literal("+ Add Player"), b -> add.run())
                .bounds(x + width - buttonW, y, buttonW, 18).build());
        y += 24;

        if (isSearchScan()) {
            return w; // the names on the list are no settings to search
        }
        int nameW = 100;
        int removeW = 54;
        for (int i = all.size() - 1; i >= Math.max(0, all.size() - SHOWN); i--) {
            PlayerBlacklist.Entry e = all.get(i);
            PlayerBlacklist.refresh(e);
            w.add(new StringWidget(x, y, nameW, 18, Component.literal(e.name()), font));
            CommitEditBox reason = new CommitEditBox(font, x + nameW + 4, y, width - nameW - removeW - 8, 18, Component.literal("Reason"));
            reason.setMaxLength(PlayerBlacklist.MAX_REASON);
            reason.setValue(e.reason());
            reason.setHint(Component.literal("§8Reason"));
            reason.setResponder(v -> PlayerBlacklist.setReason(e, v));
            reason.applies(PlayerBlacklist::save);
            w.add(reason);
            w.add(SettingsButtonWidget.builder(Component.literal("§cRemove"), b -> {
                PlayerBlacklist.remove(e);
                rebuild.run();
            }).bounds(x + width - removeW, y, removeW, 18).build());
            y += 22;
        }
        if (all.size() > SHOWN) {
            w.add(new StringWidget(x, y, width, 12, Component.literal("§7" + (all.size() - SHOWN)
                    + " older ones are not shown; /blacklist remove NAME takes one off."), font));
        }
        return w;
    }
}
