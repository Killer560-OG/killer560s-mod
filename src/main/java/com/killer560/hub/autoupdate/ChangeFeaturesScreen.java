package com.killer560.hub.autoupdate;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.modules.pack.ModuleSet;
import com.killer560.hub.util.RemoveFor20;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Change features, for a jar built from a pick of modules: tick the features to keep or add, Apply, and the next start
 * runs a jar of exactly those (Auto Update's {@link AutoUpdateFeature#applyPicks}). In offer mode it lists only the new
 * features of an update, none ticked; whatever is left unticked is never offered again.
 */
public class ChangeFeaturesScreen extends Screen implements MenuThemedScreen {

    /** Not offered before 2.0 (the Remove for 2.0 list). */
    private static final Set<String> BEFORE_20_HIDDEN = Set.of("mining", "foraging", "gardenplotmenu", "antimacro");
    private static final int ROW = 22;

    private record Row(String id, String name, String header, boolean always) {
    }

    private final Screen parent;
    private final boolean offer;
    private final List<Row> rows = new ArrayList<>();
    private final Set<String> ticked = new LinkedHashSet<>();
    private boolean cheat = "cheat".equals(FeaturePicks.variant());
    private String status = "";
    private int scroll;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;

    private ChangeFeaturesScreen(Screen parent, boolean offer) {
        super(Component.literal(offer ? "New features" : "Change Features"));
        this.parent = parent;
        this.offer = offer;
        if (offer) {
            FeaturePicks.offered().forEach((id, name) -> rows.add(new Row(id, name, null, false)));
            return;
        }
        ticked.addAll(FeaturePicks.wanted());
        JsonObject catalog = FeaturePicks.catalog();
        if (catalog == null) {
            status = "This jar carries no feature list: build it again on the website.";
            return;
        }
        List<JsonObject> features = new ArrayList<>();
        for (JsonElement e : catalog.getAsJsonArray("modules")) {
            JsonObject m = e.getAsJsonObject();
            if ("feature".equals(AutoUpdater.str(m, "kind"))
                    && (RemoveFor20.ACTIVE || !BEFORE_20_HIDDEN.contains(AutoUpdater.str(m, "id")))) {
                features.add(m);
            }
        }
        for (String category : ModuleSet.CATEGORIES) {
            for (boolean cheatBlock : new boolean[]{false, true}) {
                String header = category + (cheatBlock ? " (Cheat)" : "");
                for (JsonObject m : features) {
                    if (category.equals(AutoUpdater.str(m, "category")) && cheatBlock == bool(m, "cheat")) {
                        rows.add(new Row(AutoUpdater.str(m, "id"), AutoUpdater.str(m, "name"), header, bool(m, "always")));
                        header = null;
                    }
                }
            }
        }
    }

    /** Change features for this picked jar. */
    public static ChangeFeaturesScreen open(Screen parent) {
        return new ChangeFeaturesScreen(parent, false);
    }

    /** The new features an update offered. */
    static ChangeFeaturesScreen offer(Screen parent) {
        return new ChangeFeaturesScreen(parent, true);
    }

    private static boolean bool(JsonObject o, String key) {
        return o.has(key) && o.get(key).getAsBoolean();
    }

    private int visibleRows() {
        return Math.max(1, (panelH - 30 - 58) / ROW);
    }

    /** Header rows take a line of their own. */
    private List<Object> lines() {
        List<Object> out = new ArrayList<>();
        for (Row r : rows) {
            if (r.header() != null) {
                out.add(r.header());
            }
            out.add(r);
        }
        return out;
    }

    @Override
    protected void init() {
        panelW = Math.min(this.width - 20, 360);
        panelH = Math.min(this.height - 20, 320);
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        List<Object> lines = lines();
        scroll = Math.max(0, Math.min(scroll, lines.size() - visibleRows()));
        int y = panelY + 34;
        for (int i = scroll; i < Math.min(lines.size(), scroll + visibleRows()); i++, y += ROW) {
            if (lines.get(i) instanceof Row r) {
                addRenderableWidget(SettingsButtonWidget.builder(label(r), btn -> {
                    if (!ticked.remove(r.id())) {
                        ticked.add(r.id());
                    }
                    btn.setMessage(label(r));
                }).bounds(panelX + 12, y, panelW - 24, 20).build()).active = !r.always();
            }
        }
        int by = panelY + panelH - 24;
        int bw = (panelW - 24 - 12) / 3;
        if (offer) {
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Add Ticked"), b -> answer(true))
                    .bounds(panelX + 12, by, bw, 18).build());
            addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Skip"), b -> answer(false))
                    .bounds(panelX + 12 + 2 * (bw + 6), by, bw, 18).build());
            return;
        }
        addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Apply"), b -> apply(new ArrayList<>(ticked)))
                .bounds(panelX + 12, by, bw, 18).build());
        if (!"cheat".equals(BuildInfo.variant())) {
            // a cheat feature needs the cheat build; after the restart its features are listed here too
            addRenderableWidget(SettingsButtonWidget.builder(cheatLabel(), b -> {
                cheat = !cheat;
                b.setMessage(cheatLabel());
            }).bounds(panelX + 12 + bw + 6, by, bw, 18).build());
        }
        addRenderableWidget(SettingsButtonWidget.builder(Component.literal("Cancel"), b -> onClose())
                .bounds(panelX + 12 + 2 * (bw + 6), by, bw, 18).build());
    }

    private Component label(Row r) {
        String mark = r.always() ? "§7[always] " : ticked.contains(r.id()) ? "§a[x] " : "§8[ ] ";
        return Component.literal(mark + "§r" + r.name());
    }

    private Component cheatLabel() {
        return Component.literal("Cheat Build: " + (cheat ? "§aON" : "§cOFF"));
    }

    private void answer(boolean add) {
        Set<String> taken = add ? Set.copyOf(ticked) : Set.of();
        FeaturePicks.answered(taken);
        if (taken.isEmpty()) {
            onClose();
            return;
        }
        List<String> ids = new ArrayList<>(FeaturePicks.wanted());
        taken.stream().filter(id -> !ids.contains(id)).forEach(ids::add);
        apply(ids);
    }

    private void apply(List<String> ids) {
        String variant = cheat ? "cheat" : BuildInfo.variant();
        status = "Building your jar...";
        if (!AutoUpdateFeature.applyPicks(ids, variant, this::done)) {
            status = "Auto Update is busy; try again in a moment.";
        }
    }

    private void done(AutoUpdater.Outcome o) {
        status = switch (o.status()) {
            case STAGED, ALREADY_STAGED -> "Ready: restart the game to get your features.";
            case UP_TO_DATE -> "Nothing to change.";
            default -> "Could not change features: " + o.status() + (o.detail() == null ? "" : " " + o.detail());
        };
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int before = scroll;
        scroll = Math.max(0, Math.min(scroll - (int) Math.signum(scrollY), lines().size() - visibleRows()));
        if (scroll != before) {
            rebuildWidgets();
        }
        return true;
    }

    @Override
    public String themeId() {
        return UpdatedScreen.THEME_ID;
    }

    @Override
    public int[] themedPanelBounds() {
        return new int[]{panelX, panelY, panelW, panelH};
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(graphics, this.width, this.height);
        ScreenChrome.frame(graphics, panelX, panelY, panelW, panelH);
        ScreenChrome.header(graphics, panelX, panelY, panelW, offer ? "New features in this update" : "Change Features");
        List<Object> lines = lines();
        int y = panelY + 34;
        for (int i = scroll; i < Math.min(lines.size(), scroll + visibleRows()); i++, y += ROW) {
            if (lines.get(i) instanceof String header) {
                ScreenChrome.text(graphics, header, panelX + 14, y + 6,
                        header.endsWith("(Cheat)") ? MenuStyle.RED : MenuStyle.DIM);
            }
        }
        String hint = !status.isEmpty() ? status : offer ? "Tick the ones to add; the rest are not offered again."
                : "Changes take effect after a restart.";
        ScreenChrome.text(graphics, hint, panelX + 14, panelY + panelH - 38, MenuStyle.DIM);
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        if (offer && !FeaturePicks.offered().isEmpty()) {
            FeaturePicks.answered(Set.of());
        }
        McCompat.setScreen(this.minecraft, parent);
    }

    /** Testkit: the listed ids in order, ticked ones marked with "+". */
    public String rowsForTest() {
        StringBuilder sb = new StringBuilder();
        for (Row r : rows) {
            sb.append(sb.length() == 0 ? "" : ",").append(ticked.contains(r.id()) || r.always() ? "+" : "").append(r.id());
        }
        return sb.toString();
    }

    /** Testkit: ticks or unticks one id, then {@code apply} runs Apply. */
    public void setForTest(String id, boolean on) {
        if (on) {
            ticked.add(id);
        } else {
            ticked.remove(id);
        }
    }

    public void applyForTest() {
        apply(new ArrayList<>(ticked));
    }

    public String statusForTest() {
        return status;
    }
}
