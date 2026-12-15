package com.killer560.hub.reforge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModLog;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The Blacksmith's basic reforges, read once from reforges.json (built by {@code tools/reforge-table/build_reforges.py}). */
public final class ReforgeTable {

    static final String RESOURCE = "/assets/killer560smod/reforge/reforges.json";

    public record Reforge(String name, String modifier, String type, Map<String, Map<String, Double>> stats) {
    }

    /** Panel categories per reforge group, in display order, by what each reforge mainly boosts. */
    private static final Map<String, String> CATEGORIES = Map.of(
            "SWORD/ROD", "Damage:Epic;Critical:Sharp,Spicy,Odd;Attack Speed:Fast,Gentle;Mana:Heroic;All-Round:Fair,Legendary",
            "BOW", "Strength:Grand,Fine;Crit Damage:Deadly,Rapid,Unreal;Crit Chance:Hasty,Awkward;Crit and Mana:Neat,Rich",
            "ARMOR", "Damage:Fierce;Health and Defense:Titanic,Heavy,Clean;Mana:Wise,Smart;All-Round:Pure,Mythic,Light",
            "EQUIPMENT", "Critical:Menacing;Health and Defense:Colossal,Hefty,Stained;Mana:Brilliant,Astute;"
                    + "All-Round:Blended,Honored,Soft",
            "AXE", "Strength and Crit:Great,Rugged;Foraging Fortune:Double-Bit,Lush;Movement Speed:Lumberjack's",
            "PICKAXE", "Mining Speed:Excellent,Sturdy;Mining Fortune:Fortunate,Unyielding;Movement Speed:Prospector's",
            "FARMING_TOOL", "Farming Fortune:Robust,Green Thumb;Movement Speed:Zooming,Peasant's");

    private static List<Reforge> all;

    private ReforgeTable() {
    }

    public static synchronized List<Reforge> all() {
        if (all == null) {
            List<Reforge> out = new ArrayList<>();
            try (InputStream in = ReforgeTable.class.getResourceAsStream(RESOURCE)) {
                JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                for (JsonElement e : root.getAsJsonArray("reforges")) {
                    JsonObject o = e.getAsJsonObject();
                    Map<String, Map<String, Double>> stats = new LinkedHashMap<>();
                    for (Map.Entry<String, JsonElement> r : o.getAsJsonObject("s").entrySet()) {
                        Map<String, Double> s = new LinkedHashMap<>();
                        r.getValue().getAsJsonObject().entrySet().forEach(x -> s.put(x.getKey(), x.getValue().getAsDouble()));
                        stats.put(r.getKey(), s);
                    }
                    out.add(new Reforge(o.get("n").getAsString(), o.get("m").getAsString(), o.get("t").getAsString(), stats));
                }
            } catch (Exception e) {
                ModLog.get("killer560smod-reforge").error("[Reforge Helper] could not read " + RESOURCE, e);
            }
            all = List.copyOf(out);
        }
        return all;
    }

    /** The reforge whose modifier or name key is {@code key}, or null. */
    public static Reforge byKey(String key) {
        for (Reforge r : all()) {
            if (r.modifier.equals(key) || ReforgeHelperConfig.key(r.name).equals(key)) {
                return r;
            }
        }
        return null;
    }

    /** The reforge groups an item of lore type {@code category} rolls on (a gauntlet takes sword and pickaxe ones). */
    static List<String> typesFor(String category) {
        return switch (category) {
            case "SWORD", "LONGSWORD", "FISHING_ROD", "FISHING_WEAPON" -> List.of("SWORD/ROD");
            case "GAUNTLET" -> List.of("SWORD/ROD", "PICKAXE");
            case "BOW", "SHORT_BOW" -> List.of("BOW");
            case "HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS", "CARNIVAL_MASK" -> List.of("ARMOR");
            case "NECKLACE", "CLOAK", "BELT", "GLOVES", "BRACELET" -> List.of("EQUIPMENT");
            case "AXE" -> List.of("AXE");
            case "HOE", "FARMING_TOOL" -> List.of("FARMING_TOOL");
            case "PICKAXE", "DRILL" -> List.of("PICKAXE");
            default -> List.of();
        };
    }

    /** The reforges an item of lore type {@code category} rolls, by panel category; unlisted ones go under "Other". */
    static Map<String, List<Reforge>> grouped(String category) {
        Map<String, List<Reforge>> out = new LinkedHashMap<>();
        for (String type : typesFor(category)) {
            List<Reforge> left = new ArrayList<>(all().stream().filter(r -> r.type.equals(type)).toList());
            for (String group : CATEGORIES.getOrDefault(type, "").split(";")) {
                String[] parts = group.split(":");
                for (String name : parts.length < 2 ? new String[0] : parts[1].split(",")) {
                    left.stream().filter(r -> r.name.equals(name)).findFirst().ifPresent(r -> {
                        left.remove(r);
                        out.computeIfAbsent(parts[0], k -> new ArrayList<>()).add(r);
                    });
                }
            }
            if (!left.isEmpty()) {
                out.computeIfAbsent("Other", k -> new ArrayList<>()).addAll(left);
            }
        }
        return out;
    }
}
