package com.killer560.hub.itembrowser;

import com.killer560.hub.util.Backoff;
import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import net.minecraft.ChatFormatting;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fetches and caches the Skyblock item catalog from Hypixel's public {@code /v2/resources/skyblock/items} endpoint (no API
 * key). Fields used: {@code material}/{@code item_model}/{@code skin} for the icon ({@link SkyblockItemStackFactory});
 * {@code tier}/{@code category}/{@code category_display}/{@code npc_sell_price}/{@code description} for the tooltip;
 * {@code recipes}/{@code requirements}/{@code catacombs_requirements}/{@code generator}/{@code generator_tier}/
 * {@code museum}/{@code salvage}/{@code salvages} for {@link ItemCraftView}. Almost no item still carries a {@code recipes}
 * entry, so {@code recipeIngredients} is null on purpose.
 * <p>
 * Cached to disk (only the fields this mod uses), refreshed in the background if missing or older than
 * {@link #CACHE_TTL_MS}; the previous cache keeps serving {@link #getItems()} meanwhile. The cache stores the
 * already-flattened fields, so a reload never re-runs the requirement/recipe humanizers.
 */
public final class SkyblockItemRepository {

    private static final Logger LOGGER = ModLog.get("killer560smod-itembrowser");
    private static final String ITEMS_URL = ModNet.url("hypixel", "https://api.hypixel.net/v2/resources/skyblock/items");
    private static final Path CACHE_PATH =
            ModPaths.config("killer560smod-itembrowser-items-cache.json");
    private static final long CACHE_TTL_MS = 12L * 60 * 60 * 1000;
    /** Bump when the cache gains a field. An older cache is still served but treated as stale, so one refresh rewrites it
     *  (schema 2 added leather {@code color}, 3 added {@code unstackable}, 4 {@code durability}). */
    private static final int CACHE_SCHEMA = 4;
    /** Wait after a first failed download, doubled by each further one up to {@link #RETRY_MAX_MS}. */
    private static final long RETRY_MS = 5L * 60 * 1000;
    private static final long RETRY_MAX_MS = 60L * 60 * 1000;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    /** Hypixel's {@code %%color_name%%} description tokens mapped to the vanilla section-sign code. {@code critter} isn't
     *  a color (an icon-substitution token) and is dropped. */
    private static final Map<String, String> DESCRIPTION_COLOR_TOKENS = Map.ofEntries(
            Map.entry("black", "§0"), Map.entry("dark_green", "§2"),
            Map.entry("dark_aqua", "§3"), Map.entry("dark_purple", "§5"),
            Map.entry("gold", "§6"), Map.entry("gray", "§7"),
            Map.entry("dark_gray", "§8"), Map.entry("blue", "§9"),
            Map.entry("green", "§a"), Map.entry("aqua", "§b"),
            Map.entry("red", "§c"), Map.entry("light_purple", "§d"),
            Map.entry("yellow", "§e"), Map.entry("white", "§f"),
            Map.entry("italic", "§o")
    );
    private static final Pattern DESCRIPTION_TOKEN = Pattern.compile("%%([a-z_]+)%%");

    private static volatile List<SkyblockItemEntry> items = List.of();
    private static volatile Map<String, SkyblockItemEntry> byId = Map.of();
    /** Display name -> id, for names only one item has. */
    private static volatile Map<String, String> idByName = Map.of();
    private static volatile long lastFetchAtMs = 0;
    /** Failed downloads in a row, and when the next may start by itself. Written while {@link #refreshing} is held. */
    private static int failures;
    private static volatile long retryAtMs = 0;
    private static final AtomicBoolean refreshing = new AtomicBoolean(false);
    private static volatile boolean triedCache = false;
    /** True while the loaded cache was written by an older {@link #CACHE_SCHEMA}; cleared by a successful refresh. */
    private static volatile boolean schemaStale = false;

    /**
     * Ids the catalog marks {@code unstackable} or {@code has_uuid} (each copy is unique, so none stack). Kept beside the
     * entries, not in {@link SkyblockItemEntry}. Only grows within a session, the safe direction for the Bazaar Flipper,
     * which reads it to size purchases.
     */
    private static final java.util.Set<String> UNSTACKABLE = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private SkyblockItemRepository() {
    }

    /** Whether the catalog says {@code id} never stacks ({@code unstackable} or {@code has_uuid}). */
    public static boolean isUnstackable(String id) {
        if (id == null) {
            return false;
        }
        ensureLoaded();
        return UNSTACKABLE.contains(id);
    }

    public static List<SkyblockItemEntry> getItems() {
        ensureLoaded();
        return items;
    }

    /** How many different minions Hypixel's list has; 0 while nothing has loaded it. Loads nothing. */
    public static int minionCount() {
        int n = 0;
        for (SkyblockItemEntry entry : items) if (entry.id().endsWith("_GENERATOR_1")) n++;
        return n;
    }

    /** Item id lookup, used to resolve a recipe's ingredient ids back into a {@link SkyblockItemEntry} for the grid icons. */
    public static SkyblockItemEntry findById(String id) {
        if (id == null) {
            return null;
        }
        ensureLoaded();
        return byId.get(id);
    }

    /** The id of the only item with this display name; null when none, or more than one, has it. */
    public static String idForName(String name) {
        ensureLoaded();
        return name == null ? null : idByName.get(name);
    }

    /** The catalog entry for {@code id} from the on-disk cache alone (the compactor preview reads it). A cache older than
     *  {@link #CACHE_SCHEMA} starts a single refresh so leather color reaches the disk even with the Item Browser off;
     *  everything else here stays download-free. */
    public static SkyblockItemEntry findOnDisk(String id) {
        if (id == null) {
            return null;
        }
        loadCacheOnce();
        if (schemaStale && System.currentTimeMillis() >= retryAtMs) {
            refreshAsync();
        }
        return byId.get(id);
    }

    /** Loads the on-disk cache (any age) on first use so the panel has data immediately, then starts a background refresh
     *  if it is missing or stale. Safe every frame: after the first call each check is a cheap volatile read. */
    private static void loadCacheOnce() {
        if (!triedCache) {
            triedCache = true;
            loadFromDisk();
        }
    }

    private static void ensureLoaded() {
        loadCacheOnce();
        // A failed refresh leaves lastFetchAtMs where it was, so without retryAtMs every frame would start another request.
        long now = System.currentTimeMillis();
        if (now - lastFetchAtMs > CACHE_TTL_MS && now >= retryAtMs) {
            refreshAsync();
        }
    }

    public static void refreshAsync() {
        if (!refreshing.compareAndSet(false, true)) {
            return;
        }
        CompletableFuture.supplyAsync(SkyblockItemRepository::fetchAndParse).whenComplete((fetched, error) -> {
            boolean ok = error == null && fetched != null && !fetched.isEmpty();
            long now = System.currentTimeMillis();
            if (ok) {
                setItems(fetched);
                lastFetchAtMs = now;
                schemaStale = false;
            }
            failures = ok ? 0 : failures + 1;
            long wait = ok ? 0 : Backoff.ms(failures, RETRY_MS, RETRY_MAX_MS);
            retryAtMs = now + wait;
            refreshing.set(false); // last: every frame asks
            if (ok) {
                saveToDisk(fetched);
            } else {
                LOGGER.warn("[ItemBrowser] Real item catalog refresh failed - keeping previous data, next try in {} min.",
                        wait / 60_000, error);
            }
        });
    }

    private static void setItems(List<SkyblockItemEntry> newItems) {
        items = newItems;
        Map<String, SkyblockItemEntry> index = new HashMap<>(newItems.size() * 2);
        Map<String, String> names = new HashMap<>(newItems.size() * 2);
        for (SkyblockItemEntry entry : newItems) {
            index.put(entry.id(), entry);
            if (entry.name() != null) {
                names.merge(ChatFormatting.stripFormatting(entry.name()), entry.id(), (a, b) -> "");
            }
        }
        names.values().removeIf(String::isEmpty);
        byId = index;
        idByName = names;
    }

    private static List<SkyblockItemEntry> fetchAndParse() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(ITEMS_URL))
                    .timeout(java.time.Duration.ofSeconds(60))
                    .header("User-Agent", "Killer560sMod-ItemBrowser/1.0")
                    .GET()
                    .build();
            HttpResponse<String> response = ModNet.send(HTTP, request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                return List.of();
            }
            JsonObject root = JsonParser.parseString(response.body()).getAsJsonObject();
            if (!root.has("success") || !root.get("success").getAsBoolean() || !root.has("items")) {
                return List.of();
            }
            return parseHypixelItems(root.getAsJsonArray("items"));
        } catch (Exception e) {
            return List.of();
        }
    }

    /** Parses Hypixel's raw item shape (the live response and, since it mimics it, {@link #loadFromDisk}'s cache file). */
    private static List<SkyblockItemEntry> parseHypixelItems(JsonArray array) {
        List<SkyblockItemEntry> result = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            JsonObject item = element.getAsJsonObject();
            if (!item.has("id") || !item.has("name") || !item.has("material")) {
                continue;
            }
            String id = item.get("id").getAsString();
            String name = item.get("name").getAsString();
            String material = item.get("material").getAsString();
            String itemModel = item.has("item_model") ? item.get("item_model").getAsString() : null;
            String skinValue = null;
            String skinSignature = null;
            if (item.has("skin") && item.get("skin").isJsonObject()) {
                JsonObject skin = item.getAsJsonObject("skin");
                skinValue = skin.has("value") ? skin.get("value").getAsString() : null;
                skinSignature = skin.has("signature") ? skin.get("signature").getAsString() : null;
            }
            String tier = item.has("tier") ? item.get("tier").getAsString() : null;
            String category = item.has("category") ? item.get("category").getAsString()
                    : (item.has("category_display") ? item.get("category_display").getAsString() : null);
            Double npcSellPrice = item.has("npc_sell_price") ? item.get("npc_sell_price").getAsDouble() : null;
            String description = item.has("description") ? cleanDescription(item.get("description").getAsString()) : null;
            // Leather armor's "color" is a string "r,g,b" (e.g. "139,0,0"); absent or unparseable -> null.
            String rawColor = item.has("color") && item.get("color").isJsonPrimitive() ? item.get("color").getAsString() : null;
            Integer dyeColor = DyeColors.parse(rawColor);

            if (flag(item, "unstackable") || flag(item, "has_uuid")) {
                UNSTACKABLE.add(id);
            }

            RecipeData recipe = parseRecipe(item);
            List<String> obtainLines = buildObtainLines(item);

            result.add(new SkyblockItemEntry(id, name, material, itemModel, skinValue, skinSignature,
                    tier, category, npcSellPrice, description,
                    recipe == null ? null : recipe.ingredients, recipe == null ? null : recipe.outputId,
                    recipe == null ? 0 : recipe.outputCount, obtainLines, dyeColor,
                    item.has("durability") ? item.get("durability").getAsInt() : 0));
        }
        return result;
    }

    private static boolean flag(JsonObject item, String key) {
        try {
            return item.has(key) && item.get(key).isJsonPrimitive() && item.get(key).getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    private record RecipeData(List<String> ingredients, String outputId, int outputCount) {
    }

    /** Hypixel's {@code recipes[0]} shape: a 3x3 {@code matrix} of one-letter symbols (or a blank for an empty cell)
     *  resolved through {@code ingredient_symbols}. Returns null when {@code recipes} is absent. */
    private static RecipeData parseRecipe(JsonObject item) {
        if (!item.has("recipes") || !item.get("recipes").isJsonArray() || item.getAsJsonArray("recipes").isEmpty()) {
            return null;
        }
        try {
            JsonObject recipe = item.getAsJsonArray("recipes").get(0).getAsJsonObject();
            JsonArray matrix = recipe.has("matrix") ? recipe.getAsJsonArray("matrix") : null;
            if (matrix == null || matrix.size() != 9) {
                return null;
            }
            JsonObject symbols = recipe.has("ingredient_symbols") ? recipe.getAsJsonObject("ingredient_symbols") : new JsonObject();
            List<String> ingredients = new ArrayList<>(9);
            for (JsonElement cell : matrix) {
                String symbol = cell.getAsString();
                if (symbol == null || symbol.isBlank()) {
                    ingredients.add(null);
                } else if (symbols.has(symbol)) {
                    ingredients.add(symbols.get(symbol).getAsString());
                } else {
                    // Fallback: some symbols map straight to their own item id with no symbols table entry.
                    ingredients.add(symbol);
                }
            }
            String outputId = null;
            int outputCount = 1;
            if (recipe.has("output") && recipe.get("output").isJsonObject()) {
                JsonObject output = recipe.getAsJsonObject("output");
                outputId = output.has("item_id") ? output.get("item_id").getAsString() : null;
                if (output.has("count")) {
                    outputCount = output.get("count").getAsInt();
                }
            }
            if (recipe.has("count")) {
                outputCount = recipe.get("count").getAsInt();
            }
            return new RecipeData(ingredients, outputId, outputCount);
        } catch (Exception e) {
            return null;
        }
    }

    /** Pre-formatted "how do I get this" lines built only from the fields the catalog has for this item. */
    private static List<String> buildObtainLines(JsonObject item) {
        // The on-disk cache stores the already-derived lines under "obtain_lines_cache" instead of the raw sub-fields:
        // reading that back avoids a second parser for the cache file.
        if (item.has("obtain_lines_cache") && item.get("obtain_lines_cache").isJsonArray()) {
            return item.getAsJsonArray("obtain_lines_cache").asList().stream().map(JsonElement::getAsString)
                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        }
        List<String> lines = new ArrayList<>();
        for (String key : new String[]{"requirements", "catacombs_requirements"}) {
            if (item.has(key) && item.get(key).isJsonArray()) {
                for (JsonElement el : item.getAsJsonArray(key)) {
                    if (el.isJsonObject()) {
                        lines.add(humanizeRequirement(el.getAsJsonObject()));
                    }
                }
            }
        }
        if (item.has("generator")) {
            String resource = titleCase(item.get("generator").getAsString());
            String tierText = item.has("generator_tier") ? " (Tier " + item.get("generator_tier").getAsInt() + ")" : "";
            lines.add("Produced by a " + resource + " minion" + tierText);
        }
        if (item.has("museum") && item.get("museum").getAsBoolean()) {
            lines.add("Can be donated to the Museum");
        }
        if (item.has("npc_sell_price")) {
            lines.add("Sells to an NPC for " + formatNumber(item.get("npc_sell_price").getAsDouble()) + " coins");
        }
        if (item.has("salvage") && item.get("salvage").isJsonObject()) {
            JsonObject salvage = item.getAsJsonObject("salvage");
            if (salvage.has("item_id")) {
                int amount = salvage.has("amount") ? salvage.get("amount").getAsInt() : 1;
                lines.add("Salvages into " + amount + "x " + titleCase(salvage.get("item_id").getAsString()));
            }
        }
        if (item.has("salvages") && item.get("salvages").isJsonArray()) {
            for (JsonElement el : item.getAsJsonArray("salvages")) {
                if (!el.isJsonObject()) {
                    continue;
                }
                JsonObject s = el.getAsJsonObject();
                int amount = s.has("amount") ? s.get("amount").getAsInt() : 1;
                String what = s.has("essence_type") ? titleCase(s.get("essence_type").getAsString()) + " Essence"
                        : (s.has("type") ? titleCase(s.get("type").getAsString()) : "Materials");
                lines.add("Salvages into " + amount + "x " + what);
            }
        }
        return lines;
    }

    /** Builds one plain-English line from a requirement object: known {@code type}s get a tailored phrasing, anything
     *  else a line built from whatever fields it has. */
    private static String humanizeRequirement(JsonObject req) {
        String type = req.has("type") ? req.get("type").getAsString() : "";
        try {
            switch (type) {
                case "SKILL":
                    return "Requires " + titleCase(getStr(req, "skill")) + " skill level " + getInt(req, "level");
                case "SLAYER":
                    return "Requires " + titleCase(getStr(req, "slayer_boss_type")) + " Slayer level " + getInt(req, "level");
                case "DUNGEON_SKILL":
                    return "Requires " + titleCase(getStr(req, "dungeon_type")) + " level " + getInt(req, "level");
                case "DUNGEON_TIER":
                    return "Requires " + titleCase(getStr(req, "dungeon_type")) + " Floor " + getInt(req, "tier") + " completed";
                case "GARDEN_LEVEL":
                    return "Requires Garden level " + getInt(req, "level");
                case "CRIMSON_ISLE_REPUTATION":
                    return "Requires " + getInt(req, "reputation") + " " + titleCase(getStr(req, "faction")) + " reputation";
                case "KUUDRA_COMPLETION":
                    return "Requires Kuudra tier " + titleCase(getStr(req, "kuudra_tier")) + " completed";
                case "HEART_OF_THE_MOUNTAIN":
                    return "Requires Heart of the Mountain tier " + getInt(req, "tier");
                case "COLLECTION":
                    return "Requires " + titleCase(getStr(req, "collection")) + " collection level " + getInt(req, "tier");
                case "PROFILE_AGE":
                    return "Requires a profile at least " + getInt(req, "days") + " day(s) old";
                case "ANY_OF":
                case "ONE_OF":
                    if (req.has("requirements") && req.get("requirements").isJsonArray() && !req.getAsJsonArray("requirements").isEmpty()) {
                        return "Requires any of: " + humanizeRequirement(req.getAsJsonArray("requirements").get(0).getAsJsonObject())
                                .replaceFirst("^Requires ", "");
                    }
                    return "Requires one of several conditions (see in-game)";
                default:
                    return "Requires " + titleCase(type);
            }
        } catch (Exception e) {
            return "Requires " + titleCase(type);
        }
    }

    private static String getStr(JsonObject obj, String key) {
        return obj.has(key) ? obj.get(key).getAsString() : "";
    }

    private static int getInt(JsonObject obj, String key) {
        return obj.has(key) ? obj.get(key).getAsInt() : 0;
    }

    private static String formatNumber(double value) {
        return value == Math.floor(value) ? String.format(Locale.US, "%,d", (long) value) : String.format(Locale.US, "%,.1f", value);
    }

    private static String titleCase(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String[] words = raw.toLowerCase(Locale.ROOT).split("[_\\s]+");
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (w.isEmpty()) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    /** Converts {@code %%color_name%%} tokens into section-sign codes (see {@link #DESCRIPTION_COLOR_TOKENS}); an
     *  unrecognized token is stripped. */
    private static String cleanDescription(String raw) {
        Matcher matcher = DESCRIPTION_TOKEN.matcher(raw);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            sb.append(raw, last, matcher.start());
            String code = DESCRIPTION_COLOR_TOKENS.get(matcher.group(1));
            if (code != null) {
                sb.append(code);
            }
            last = matcher.end();
        }
        sb.append(raw.substring(last));
        return sb.toString();
    }

    private static void loadFromDisk() {
        if (!Files.exists(CACHE_PATH)) {
            return;
        }
        try {
            String json = Files.readString(CACHE_PATH, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            long cachedAt = root.has("cachedAtMs") ? root.get("cachedAtMs").getAsLong() : 0;
            int schema = root.has("schema") ? root.get("schema").getAsInt() : 1;
            List<SkyblockItemEntry> cached = parseHypixelItems(root.getAsJsonArray("items"));
            if (!cached.isEmpty()) {
                setItems(cached);
                lastFetchAtMs = cachedAt;
                if (schema < CACHE_SCHEMA) {
                    // Written before the current fields existed (no leather color): serve it, but mark it stale
                    // so the next refresh rewrites it. Zero makes ensureLoaded refresh now; findOnDisk does too.
                    lastFetchAtMs = 0;
                    schemaStale = true;
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[ItemBrowser] Failed to read real item catalog cache.", e);
        }
    }

    /** Writes back in the raw Hypixel shape {@link #parseHypixelItems} reads, so a reload uses the same parser. */
    private static void saveToDisk(List<SkyblockItemEntry> toSave) {
        try {
            Files.createDirectories(CACHE_PATH.getParent());
            JsonObject root = new JsonObject();
            root.addProperty("cachedAtMs", lastFetchAtMs);
            root.addProperty("schema", CACHE_SCHEMA);
            JsonArray array = new JsonArray();
            for (SkyblockItemEntry entry : toSave) {
                JsonObject obj = new JsonObject();
                obj.addProperty("id", entry.id());
                obj.addProperty("name", entry.name());
                obj.addProperty("material", entry.material());
                if (entry.durability() != 0) {
                    obj.addProperty("durability", entry.durability());
                }
                if (entry.itemModel() != null) {
                    obj.addProperty("item_model", entry.itemModel());
                }
                if (entry.skinValue() != null) {
                    JsonObject skin = new JsonObject();
                    skin.addProperty("value", entry.skinValue());
                    if (entry.skinSignature() != null) {
                        skin.addProperty("signature", entry.skinSignature());
                    }
                    obj.add("skin", skin);
                }
                if (entry.tier() != null) {
                    obj.addProperty("tier", entry.tier());
                }
                if (entry.category() != null) {
                    obj.addProperty("category", entry.category());
                }
                if (entry.npcSellPrice() != null) {
                    obj.addProperty("npc_sell_price", entry.npcSellPrice());
                }
                if (UNSTACKABLE.contains(entry.id())) {
                    obj.addProperty("unstackable", true);
                }
                if (entry.description() != null) {
                    obj.addProperty("description", entry.description());
                }
                if (entry.dyeColor() != null) {
                    obj.addProperty("color", DyeColors.format(entry.dyeColor()));
                }
                if (entry.recipeIngredients() != null) {
                    JsonArray recipes = new JsonArray();
                    JsonObject recipe = new JsonObject();
                    JsonObject symbols = new JsonObject();
                    JsonArray matrix = new JsonArray();
                    for (String ingredient : entry.recipeIngredients()) {
                        if (ingredient == null) {
                            matrix.add(" ");
                        } else {
                            symbols.addProperty(ingredient, ingredient);
                            matrix.add(ingredient);
                        }
                    }
                    recipe.add("matrix", matrix);
                    recipe.add("ingredient_symbols", symbols);
                    JsonObject output = new JsonObject();
                    if (entry.recipeOutputId() != null) {
                        output.addProperty("item_id", entry.recipeOutputId());
                    }
                    output.addProperty("count", entry.recipeOutputCount());
                    recipe.add("output", output);
                    recipes.add(recipe);
                    obj.add("recipes", recipes);
                }
                if (!entry.obtainLines().isEmpty()) {
                    JsonArray obtainLines = new JsonArray();
                    entry.obtainLines().forEach(obtainLines::add);
                    obj.add("obtain_lines_cache", obtainLines);
                }
                array.add(obj);
            }
            root.add("items", array);
            Files.writeString(CACHE_PATH, root.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[ItemBrowser] Failed to write real item catalog cache.", e);
        }
    }
}
