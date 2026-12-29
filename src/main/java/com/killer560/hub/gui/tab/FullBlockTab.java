package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.secrets.SecretsConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Full Block settings: a master toggle, then an independent toggle per block type's expanded interaction hitbox (built only while the
 *  master is ON), a Flat/Full Box shape for Buttons, and Dungeons Only (all 4 types) / Boss Only (Levers/Buttons) restrictions. See
 *  {@link com.killer560.hub.secrets.SecretsFeature} for the mechanic and {@link com.killer560.hub.secrets.DungeonState} for the restrictions. */
public class FullBlockTab extends BaseTab {

    public FullBlockTab() {
        super("Full Block");
    }

    /** Only added to {@link SecretsTab} behind {@code BuildVariant.CHEAT_FEATURES_ENABLED} - red title. */
    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;

        widgets.add(onOffButton("Full Block", () -> cfg().isMasterEnabled(), v -> cfg().setMasterEnabled(v), () -> cfg().save(),
                requestRebuild, contentX, y, 220, 20));
        y += 26;

        if (!SecretsConfig.getInstance().isMasterEnabled() && !isSearchScan()) {
            return widgets;
        }

        SecretsConfig cfg0 = SecretsConfig.getInstance();
        widgets.add(onOffButton("Ignore Useless Blocks", cfg0::isIgnoreUseless, cfg0::setIgnoreUseless, cfg0::save,
                null, contentX, y, 220, 20));
        y += 24;
        widgets.add(onOffButton("Lights Device: Solve Levers Only", cfg0::isLightsSolveOnly, cfg0::setLightsSolveOnly, cfg0::save,
                null, contentX, y, 220, 20));
        y += 24;
        y = blockType(widgets, contentX, y, requestRebuild, "Levers",
                cfg0::isLeversEnabled, cfg0::setLeversEnabled,
                cfg0::getLeverShape, cfg0::setLeverShape,
                cfg0::getLeverWidthPct, cfg0::setLeverWidthPct, cfg0::getLeverHeightPct, cfg0::setLeverHeightPct,
                cfg0::getLeverLengthPct, cfg0::setLeverLengthPct);
        y = blockType(widgets, contentX, y, requestRebuild, "Buttons",
                cfg0::isButtonsEnabled, cfg0::setButtonsEnabled,
                cfg0::getButtonShape, cfg0::setButtonShape,
                cfg0::getButtonWidthPct, cfg0::setButtonWidthPct, cfg0::getButtonHeightPct, cfg0::setButtonHeightPct,
                cfg0::getButtonLengthPct, cfg0::setButtonLengthPct);
        y = blockType(widgets, contentX, y, requestRebuild, "Chests",
                cfg0::isChestsEnabled, cfg0::setChestsEnabled,
                cfg0::getChestShape, cfg0::setChestShape,
                cfg0::getChestWidthPct, cfg0::setChestWidthPct, cfg0::getChestHeightPct, cfg0::setChestHeightPct,
                cfg0::getChestLengthPct, cfg0::setChestLengthPct);
        y = blockType(widgets, contentX, y, requestRebuild, "Wither Essence",
                cfg0::isEssenceEnabled, cfg0::setEssenceEnabled,
                cfg0::getEssenceShape, cfg0::setEssenceShape,
                cfg0::getEssenceWidthPct, cfg0::setEssenceWidthPct, cfg0::getEssenceHeightPct, cfg0::setEssenceHeightPct,
                cfg0::getEssenceLengthPct, cfg0::setEssenceLengthPct);
        y += 4;
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Where It Applies", true));
        y += 16;

        widgets.add(onOffButton("Dungeons Only", () -> cfg().isDungeonsOnly(), v -> cfg().setDungeonsOnly(v), () -> cfg().save(),
                null, contentX, y, 220, 20));
        y += 24;

        widgets.add(onOffButton("Boss Only (Levers/Buttons)", () -> cfg().isBossOnly(), v -> cfg().setBossOnly(v), () -> cfg().save(),
                null, contentX, y, 220, 20));

        return widgets;
    }

    /** One block type: its on/off toggle, then (while on) its Shape, then (only on Custom) its three size sliders.
     *  Buttons cycle Flat / Full / Custom, levers Full / 1.8.9 / Custom; the other types cycle Full / Custom. */
    private static SecretsConfig cfg() {
        return SecretsConfig.getInstance();
    }

    private static int blockType(List<AbstractWidget> widgets, int x, int y, Runnable requestRebuild, String name,
                                 java.util.function.BooleanSupplier enabled, java.util.function.Consumer<Boolean> setEnabled,
                                 java.util.function.Supplier<SecretsConfig.Shape> shape,
                                 java.util.function.Consumer<SecretsConfig.Shape> setShape,
                                 java.util.function.IntSupplier w, java.util.function.IntConsumer setW,
                                 java.util.function.IntSupplier h, java.util.function.IntConsumer setH,
                                 java.util.function.IntSupplier l, java.util.function.IntConsumer setL) {
        widgets.add(onOffButton(name, () -> enabled.getAsBoolean(), v -> setEnabled.accept(v), () -> SecretsConfig.getInstance().save(), requestRebuild, x, y, 220, 20));
        y += 24;
        if (!enabled.getAsBoolean() && !isSearchScan()) {
            return y + 2;
        }
        widgets.add(SettingsButtonWidget.cycling(shapeText(name, shape.get()), (btn, dir) -> {
                    setShape.accept(nextShape(dir, shape.get(), name));
                    SecretsConfig.getInstance().save();
                    requestRebuild.run();
                }).bounds(x + 10, y, 210, 20).build());
        y += 24;
        if (shape.get() == SecretsConfig.Shape.CUSTOM || isSearchScan()) {
            y = sizeSlider(widgets, x + 10, y, "Width", w, setW);
            y = sizeSlider(widgets, x + 10, y, "Height", h, setH);
            y = sizeSlider(widgets, x + 10, y, "Length", l, setL);
        }
        return y + 2;
    }

    /** The ring a block type's Shape button cycles; left click forward, right click back, wrapping. */
    private static SecretsConfig.Shape nextShape(int dir, SecretsConfig.Shape current, String name) {
        SecretsConfig.Shape[] ring = switch (name) {
            case "Buttons" -> new SecretsConfig.Shape[] {SecretsConfig.Shape.FLAT, SecretsConfig.Shape.FULL, SecretsConfig.Shape.CUSTOM};
            case "Levers" -> new SecretsConfig.Shape[] {SecretsConfig.Shape.FULL, SecretsConfig.Shape.V1_8_9, SecretsConfig.Shape.CUSTOM};
            default -> new SecretsConfig.Shape[] {SecretsConfig.Shape.FULL, SecretsConfig.Shape.CUSTOM};
        };
        int i = java.util.Arrays.asList(ring).indexOf(current);
        return ring[Math.floorMod(i + (dir < 0 ? -1 : 1), ring.length)];
    }

    private static Component shapeText(String name, SecretsConfig.Shape shape) {
        String label = switch (shape) {
            case FLAT -> "Flat";
            case FULL -> "Full";
            case CUSTOM -> "Custom";
            case V1_8_9 -> "1.8.9";
        };
        return Component.literal(singular(name) + " Shape: \u00a7b" + label);
    }

    private static String singular(String name) {
        return switch (name) {
            case "Levers" -> "Lever";
            case "Buttons" -> "Button";
            case "Chests" -> "Chest";
            default -> "Essence";
        };
    }

    /** One Normal-to-Full slider: far left is the normal button size, far right a full block along that axis. */
    private static int sizeSlider(List<AbstractWidget> widgets, int x, int y, String name,
                                  java.util.function.IntSupplier get, java.util.function.IntConsumer set) {
        widgets.add(new com.killer560.hub.gui.ThemedSliderButton(x, y, 220, 18, sizeLabel(name, get.getAsInt()),
                get.getAsInt() / 100.0) {
            @Override
            protected void updateMessage() {
                setMessage(sizeLabel(name, (int) Math.round(this.value * 100.0)));
            }

            @Override
            protected void applyValue() {
                int pct = (int) Math.round(this.value * 100.0);
                if (pct == get.getAsInt()) {
                    return; // a drag fires this per mouse event; only a changed percentage is worth a file write
                }
                set.accept(pct);
                saveOnRelease(() -> SecretsConfig.getInstance().save());
            }
        });
        return y + 22;
    }

    private static Component sizeLabel(String name, int pct) {
        String value = pct <= 0 ? "Normal" : pct >= 100 ? "Full" : pct + "%";
        return Component.literal(name + ": §b" + value);
    }


}
