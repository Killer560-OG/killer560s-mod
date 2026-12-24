package com.killer560.hub.gui;

import com.killer560.hub.gui.tab.BaseTab;
import com.killer560.hub.gui.tab.MenuCategories;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The mod menu's search (once 'star mob'
 * and 'wither esp' found nothing, though Dungeon Mob Highlight boxes starred mobs and the withers).
 * <p>
 * Every query word must be found, in any order, somewhere in a feature: its card name, its card description and hover
 * text, the label of every row it builds (with its collapsed sections and switched-off rows laid open, see
 * {@link BaseTab#searchScanWidgets}) and each row's tooltip. A word matches the start of a word ("star" finds Starred),
 * the same word with a plural or -ed/-ing ending ("hitboxes", "glowing"), or a word from {@link #SYNONYMS} ("esp" finds a
 * Highlight row, "effects" a Potion one); a word of four letters or more inside a longer word counts a little. The phrase
 * aliases of {@link SearchAliases} still apply. Features rank by where their words were found: a card name equal to the
 * query first, then names that start with it or hold every word, then descriptions; settings follow, best first.
 * Spaces and separators are ignored ("auto pilot" finds Autopilot), and when no card matched, words a typo away are listed last.
 * <p>
 * Fast: the text of every tab is read once per search (the first keystroke after the box was empty), kept, and matched
 * from memory on every later keystroke; nothing is rebuilt per key. {@link #lastIndexNanos} and {@link #lastQueryNanos}
 * are for the testkit.
 */
public final class MenuSearch {

    private MenuSearch() {
    }

    /** One hit: a feature card ({@code feature}) or one of its rows. */
    public record Hit(BaseTab tab, String label, boolean feature, double score) {
    }

    /** Words a player types for the same thing. Each group is equivalent both ways; words are matched stemmed. */
    private static final String[][] SYNONYMS = {
            {"esp", "highlight", "hitbox", "glow", "outline", "box", "wallhack", "xray", "chams"},
            {"miniboss", "yellow", "champion"},
            {"effect", "potion", "buff"},
            {"relic", "cauldron"},
            {"flask", "fiesta", "bottle"},
            {"dump", "deposit", "stash", "unload"},
            {"mob", "monster", "enemy", "entity"},
            {"waypoint", "marker", "beacon", "pin"},
            {"prefix", "alias", "command name", "shortcut name"},
            {"hud", "overlay", "display"},
            {"keybind", "key", "hotkey", "bind", "shortcut", "keybinding"},
            {"sound", "audio", "mute", "noise", "volume", "sfx"},
            {"hide", "hider", "remove", "invisible", "hidden"},
            {"color", "colour", "tint"},
            {"gray", "grey"},
            {"channel", "party chat", "chat mode", "chat channel"},
            {"armor", "armour"},
            {"timer", "countdown", "clock", "split", "stopwatch"},
            {"chat", "message", "msg"},
            {"auction", "ah"},
            {"auto copy", "autocopy", "copy price"},
            {"accessory", "accessories", "talisman", "talismans", "mp", "magical power"},
            {"bazaar", "bz"},
            {"teleport", "tp", "warp"},
            {"etherwarp", "ew", "aotv"},
            {"dungeon", "catacomb", "cata"},
            {"terminal", "term"},
            {"inventory", "inv"},
            {"fps", "performance", "lag", "optimize"},
            {"brightness", "fullbright", "gamma"},
            {"cooldown", "cd"},
            {"health", "hp", "heart"},
            {"experience", "xp", "exp"},
            {"nick", "nickname", "nametag"},
            {"map", "minimap"},
            {"party", "pt"},
            {"damage", "dmg"},
            {"profit", "money", "coin"},
            {"solver", "solve", "puzzle"},
            {"trigger", "triggerbot", "tb"},
            {"auto", "automatic", "macro"},
            {"leap", "spirit"},
            {"route", "path", "pathfind"},
            {"tracker", "track", "log", "logger"},
            {"cape", "cosmetic"},
            {"skin", "reskin", "theme"},
            {"tooltip", "lore"},
            {"warning", "alert", "notify", "notification", "alarm"},
            {"zoom", "magnify"},
            {"ghost", "phantom", "desync"},
            {"caption", "subtitle", "transcript"},
    };

    /** Stemmed word -> the stemmed words it stands for (itself excluded). */
    private static final Map<String, Set<String>> SYN = new HashMap<>();

    static {
        for (String[] group : SYNONYMS) {
            for (String a : group) {
                String sa = stem(a);
                Set<String> set = SYN.computeIfAbsent(sa, k -> new LinkedHashSet<>());
                for (String b : group) {
                    String sb = stem(b);
                    if (!sb.equals(sa)) {
                        set.add(sb);
                    }
                }
            }
        }
    }

    /** Lower case, plural and -ed/-ing endings off, a doubled last letter undone ("starred" -> "star"). */
    static String stem(String w) {
        int n = w.length();
        if (n <= 3) {
            return w;
        }
        String s = w;
        if (s.endsWith("ies") && n > 4) {
            s = s.substring(0, n - 3) + "y";
        } else if (s.endsWith("ses") || s.endsWith("xes") || s.endsWith("ches") || s.endsWith("shes") || s.endsWith("zes")) {
            s = s.substring(0, n - 2);
        } else if (s.endsWith("s") && !s.endsWith("ss") && !s.endsWith("us") && !s.endsWith("is")) {
            s = s.substring(0, n - 1);
        } else if (s.endsWith("ing") && n > 5) {
            s = s.substring(0, n - 3);
        } else if (s.endsWith("ed") && n > 4) {
            s = s.substring(0, n - 2);
        } else {
            return s;
        }
        int m = s.length();
        if (m > 3 && s.charAt(m - 1) == s.charAt(m - 2) && "lsz".indexOf(s.charAt(m - 1)) < 0) {
            s = s.substring(0, m - 1);
        }
        return s;
    }

    /** The words of {@code text} (lower case, split on anything not a letter or digit), each with its stem. */
    static String[][] words(String text) {
        if (text == null || text.isEmpty()) {
            return new String[0][];
        }
        String plain = ChatFormatting.stripFormatting(text);
        String[] raw = (plain == null ? text : plain).toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        List<String[]> out = new ArrayList<>(raw.length);
        for (String r : raw) {
            if (!r.isEmpty()) {
                out.add(new String[]{r, stem(r)});
            }
        }
        return out.toArray(new String[0][]);
    }

    /** The words joined by single spaces ("Hide Effect Icons (HUD)" -> "hide effect icons hud"). */
    static String norm(String[][] words) {
        return java.util.Arrays.stream(words).map(w -> w[0]).collect(java.util.stream.Collectors.joining(" "));
    }

    /** One typed word's forms: itself, its stem and each synonym, with how much a match through each counts. */
    private record Form(String text, String stem, double weight) {
    }

    private static List<Form> forms(String word) {
        List<Form> out = new ArrayList<>();
        String s = stem(word);
        out.add(new Form(word, s, 1.0));
        Set<String> seen = new LinkedHashSet<>();
        seen.add(s);
        for (String key : new String[]{word, s}) {
            Set<String> syn = SYN.get(key);
            if (syn != null) {
                for (String t : syn) {
                    if (seen.add(t)) {
                        out.add(new Form(t, t, 0.8));
                    }
                }
            }
        }
        return out;
    }

    /** How well one typed word (its forms) is found among {@code text}'s words: 0 when it is not. */
    private static double wordScore(List<Form> forms, String[][] text) {
        double best = 0;
        for (Form f : forms) {
            boolean typed = f.weight >= 1.0;
            for (String[] t : text) {
                double s;
                if (t[0].equals(f.text) || t[1].equals(f.stem)) {
                    s = 1.0;
                } else if (t[0].startsWith(f.text) && (typed || f.text.length() >= 3)) {
                    s = 0.85;
                } else if (typed && f.text.length() >= 4 && t[0].contains(f.text)) {
                    s = 0.4;
                } else {
                    continue;
                }
                s *= f.weight;
                if (s > best) {
                    best = s;
                    if (best >= 1.0) {
                        return best;
                    }
                }
            }
        }
        return best;
    }

    private record Row(String label, String labelNorm, String labelSq, String[][] labelWords, String[][] tipWords) {
    }

    /** The words joined with no separator, so "auto pilot", "auto-pilot" and "autopilot" read the same. */
    private static String squash(String norm) {
        return norm.replace(" ", "");
    }

    /** Typos allowed in a word of this length: none under 4 letters, 1 up to 8, 2 beyond. */
    private static int allowed(int len) {
        return len < 4 ? 0 : len <= 8 ? 1 : 2;
    }

    /** Edit distance (insert, delete, change, swap of neighbors) of a and b, or max + 1 once it passes max. */
    static int distance(String a, String b, int max) {
        int la = a.length();
        int lb = b.length();
        if (Math.abs(la - lb) > max) {
            return max + 1;
        }
        int[] prev2 = new int[lb + 1];
        int[] prev = new int[lb + 1];
        int[] cur = new int[lb + 1];
        for (int j = 0; j <= lb; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= la; i++) {
            cur[0] = i;
            int rowMin = i;
            for (int j = 1; j <= lb; j++) {
                int v = Math.min(Math.min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    v = Math.min(v, prev2[j - 2] + 1);
                }
                cur[j] = v;
                rowMin = Math.min(rowMin, v);
            }
            if (rowMin > max) {
                return max + 1;
            }
            int[] t = prev2;
            prev2 = prev;
            prev = cur;
            cur = t;
        }
        return prev[lb];
    }

    /** Distance of typed {@code q} to {@code t} or to the start of {@code t} (a typo while typing), over the allowance: -1. */
    private static int near(String q, String t) {
        int k = allowed(q.length());
        if (k == 0) {
            return -1;
        }
        int d = distance(q, t, k);
        for (int n = q.length() - 1; n <= q.length() + 1 && d > 0; n++) {
            if (n < t.length()) {
                d = Math.min(d, distance(q, t.substring(0, n), k));
            }
        }
        return d <= k ? d : -1;
    }

    /** Cost of typed word {@code q} against {@code text}'s words: 0 for a word it starts, else its typos; -1 when absent. */
    private static int wordTypos(String q, String[][] text) {
        int best = -1;
        for (String[] t : text) {
            int d = t[0].startsWith(q) ? 0 : near(q, t[0]);
            if (d >= 0 && (best < 0 || d < best)) {
                best = d;
            }
        }
        return best;
    }

    /** Typo cost of every typed word found in either word list, or -1 when one is found in neither. */
    private static int allTypos(String[][] qw, String[][] a, String[][] b) {
        int sum = 0;
        for (String[] w : qw) {
            int x = wordTypos(w[0], a);
            int y = b == null ? -1 : wordTypos(w[0], b);
            int d = x < 0 ? y : y < 0 ? x : Math.min(x, y);
            if (d < 0) {
                return -1;
            }
            sum += d;
        }
        return sum;
    }

    private static final class Doc {
        final BaseTab tab;
        final String name;
        final String[][] nameWords;
        final String nameSq;
        String desc;
        String[][] descWords;
        String descSq;
        final List<Row> rows = new ArrayList<>();
        /** The chat commands this card owns ({@link SearchCommands}), lower case, no "/". */
        final List<String> commands = new ArrayList<>();

        Doc(BaseTab tab) {
            this(tab, tab.name);
        }

        Doc(BaseTab tab, String name) {
            this.tab = tab;
            this.name = name;
            this.nameWords = words(name);
            this.nameSq = squash(norm(nameWords));
        }

        void setDesc(String text) {
            desc = text;
            descWords = words(text);
            descSq = squash(norm(descWords));
        }
    }

    /** The menu search's matching (synonyms, aliases, dropped separators, typos) over plain names and texts that are no tabs. */
    public static final class TextIndex {
        private final List<Doc> docs = new ArrayList<>();

        public void add(String name, String text) {
            Doc d = new Doc(null, name);
            d.setDesc(text);
            docs.add(d);
        }

        /** The places (in {@link #add} order) of what matches, best first. */
        public List<Integer> search(String query) {
            double[] score = new double[docs.size()];
            for (String variant : SearchAliases.variants(query)) {
                String[][] qw = words(variant);
                if (qw.length == 0) {
                    continue;
                }
                List<List<Form>> qf = java.util.Arrays.stream(qw).map(w -> forms(w[0])).toList();
                String norm = norm(qw);
                for (int i = 0; i < score.length; i++) {
                    score[i] = Math.max(score[i], Math.max(featureScore(docs.get(i), qf, norm), squashFeature(docs.get(i), squash(norm))));
                }
            }
            if (java.util.Arrays.stream(score).allMatch(s -> s <= 0)) {
                String[][] qw = words(query);
                for (int i = 0; i < score.length && qw.length > 0; i++) {
                    int typos = allTypos(qw, docs.get(i).nameWords, null);
                    score[i] = typos < 0 ? 0 : 10 - typos;
                }
            }
            return java.util.stream.IntStream.range(0, score.length).filter(i -> score[i] > 0).boxed()
                    .sorted(Comparator.comparingDouble((Integer i) -> -score[i])).toList();
        }
    }

    private static final Map<BaseTab, Doc> INDEX = new IdentityHashMap<>();
    private static List<BaseTab> indexedLeaves = List.of();
    /** How many of {@link #indexedLeaves} have their rows read; the rest have only their names, card texts and commands. */
    private static int rowsRead;

    /** Testkit: how long the last index build (its steps added up), its longest step and the last query took. */
    public static volatile long lastIndexNanos;
    public static volatile long worstStepNanos;
    public static volatile long lastQueryNanos;
    /** Testkit: how many times the index was built. */
    public static volatile int indexBuilds;

    /** Drops the read text (the menu opened again, or the search box was emptied). */
    public static void invalidate() {
        INDEX.clear();
        indexedLeaves = List.of();
        rowsRead = 0;
    }

    /**
     * Reads the rows of the tabs not read yet, for about {@code budgetNanos}; true while some are left. A tab's rows are
     * read by building the tab, and all of them at once stalled the first typed key for 0.4 to 0.8 s.
     */
    public static boolean step(List<BaseTab> leaves, long budgetNanos) {
        long t0 = System.nanoTime();
        start(leaves);
        if (rowsRead >= indexedLeaves.size()) {
            return false;
        }
        long spent;
        do {
            readRows(INDEX.get(indexedLeaves.get(rowsRead++)));
            spent = System.nanoTime() - t0;
        } while (rowsRead < indexedLeaves.size() && spent < budgetNanos);
        lastIndexNanos += spent;
        worstStepNanos = Math.max(worstStepNanos, spent);
        return rowsRead < indexedLeaves.size();
    }

    /** Lists the tabs with what is known without building any: names, card texts and commands. */
    private static void start(List<BaseTab> leaves) {
        if (!INDEX.isEmpty() && leaves.equals(indexedLeaves)) {
            return;
        }
        INDEX.clear();
        Map<String, List<String>> commandsByTab = new HashMap<>();
        try {
            for (Map.Entry<String, String> e : SearchCommands.owners().entrySet()) {
                if (e.getValue() != null) {
                    commandsByTab.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey().toLowerCase(Locale.ROOT));
                }
            }
        } catch (RuntimeException ignored) {
        }
        for (BaseTab leaf : leaves) {
            Doc d = new Doc(leaf);
            StringBuilder desc = new StringBuilder();
            append(desc, leaf.cardDescription());
            append(desc, FeatureDescriptions.get(leaf));
            append(desc, CardBlurbs.get(leaf));
            d.setDesc(desc.toString());
            List<String> cmds = commandsByTab.get(leaf.getClass().getSimpleName());
            if (cmds != null) {
                d.commands.addAll(cmds);
            }
            INDEX.put(leaf, d);
        }
        indexedLeaves = new ArrayList<>(leaves);
        rowsRead = 0;
        indexBuilds++;
        lastIndexNanos = 0;
        worstStepNanos = 0;
    }

    /** Builds the tab once and reads its rows, their tooltips and the card's long text. */
    private static void readRows(Doc d) {
        BaseTab leaf = d.tab;
        String category = MenuCategories.legacyCategory(leaf);
        StringBuilder desc = new StringBuilder(d.desc);
        Set<String> seen = new LinkedHashSet<>();
        List<AbstractWidget> scan;
        try {
            scan = leaf.searchScanWidgets();
        } catch (RuntimeException e) {
            scan = List.of();
        }
        try {
            append(desc, FeatureCards.longText(leaf, leaf.masterToggle(scan)));
        } catch (RuntimeException ignored) {
        }
        for (AbstractWidget w : scan) {
            String text;
            try {
                text = ChatFormatting.stripFormatting(w.getMessage().getString());
            } catch (RuntimeException e) {
                continue;
            }
            addRow(d, text, w, category, seen, desc);
        }
        for (String extra : leaf.searchExtraTexts()) {
            addRow(d, extra, null, category, seen, desc);
        }
        d.setDesc(desc.toString());
    }

    /** A row this long, or holding a sentence break, is a line of explanation, not a setting: its words count for the
     *  feature (like its description) but it is never listed as a setting hit. */
    private static final int MAX_LABEL = 48;

    private static void addRow(Doc d, String text, AbstractWidget w, String category, Set<String> seen, StringBuilder notes) {
        if (text == null) {
            return;
        }
        text = text.trim();
        if (!text.isEmpty() && (text.charAt(0) == '▶' || text.charAt(0) == '▼')) {
            text = text.substring(1).trim();
        }
        int colon = text.indexOf(':');
        String label = colon > 0 ? text.substring(0, colon).trim() : text;
        if (label.isEmpty() || !seen.add(label.toLowerCase(Locale.ROOT))) {
            return;
        }
        if (label.length() > MAX_LABEL || label.contains(". ")) {
            append(notes, text);
            return;
        }
        String tip = null;
        try {
            String scope = w == null ? null : SettingTooltips.scopeOf(w);
            tip = SettingTooltips.describeScoped(scope != null ? scope : d.name, category, text);
        } catch (RuntimeException ignored) {
        }
        String labelNorm = norm(words(label));
        d.rows.add(new Row(label, labelNorm, squash(labelNorm), words(text), words(tip)));
    }

    private static void append(StringBuilder sb, String s) {
        if (s != null && !s.isBlank()) {
            sb.append(' ').append(s);
        }
    }

    /**
     * Every hit for {@code query} among {@code leaves} (skipping those {@code hidden} says to), features first, best first.
     */
    public static List<Hit> search(String query, List<BaseTab> leaves, Predicate<BaseTab> hidden) {
        step(leaves, Long.MAX_VALUE);
        return searchRead(query, leaves, hidden);
    }

    /** {@link #search} over the rows {@link #step} has read so far. */
    static List<Hit> searchRead(String query, List<BaseTab> leaves, Predicate<BaseTab> hidden) {
        List<Hit> features = new ArrayList<>();
        List<Hit> settings = new ArrayList<>();
        if (query == null || query.isBlank()) {
            return features;
        }
        start(leaves);
        long t0 = System.nanoTime();
        Map<BaseTab, Double> featureScore = new LinkedHashMap<>();
        Map<BaseTab, Map<String, Double>> rowScore = new LinkedHashMap<>();
        for (String variant : SearchAliases.variants(query)) {
            String[][] qw = words(variant);
            if (qw.length == 0) {
                continue;
            }
            List<List<Form>> qf = java.util.Arrays.stream(qw).map(w -> forms(w[0])).toList();
            String norm = norm(qw);
            String sq = squash(norm);
            for (BaseTab leaf : leaves) {
                if (hidden.test(leaf)) {
                    continue;
                }
                Doc d = INDEX.get(leaf);
                if (d == null) {
                    continue;
                }
                double f = Math.max(Math.max(featureScore(d, qf, norm), commandScore(d, qw)), squashFeature(d, sq));
                if (f > 0) {
                    featureScore.merge(leaf, f, Math::max);
                }
                for (Row r : d.rows) {
                    double s = Math.max(rowScore(d, r, qf, norm), squashRow(r, sq));
                    if (s > 0) {
                        rowScore.computeIfAbsent(leaf, k -> new LinkedHashMap<>()).merge(r.label, s, Math::max);
                    }
                }
            }
        }
        // A feature whose words are spread over its name, description and rows (no single place holds them all).
        for (String variant : SearchAliases.variants(query)) {
            String[][] qw = words(variant);
            if (qw.length < 2) {
                continue;
            }
            List<List<Form>> qf = java.util.Arrays.stream(qw).map(w -> forms(w[0])).toList();
            for (BaseTab leaf : leaves) {
                if (hidden.test(leaf) || featureScore.containsKey(leaf) || rowScore.containsKey(leaf)) {
                    continue;
                }
                Doc d = INDEX.get(leaf);
                if (d == null) {
                    continue;
                }
                double total = 0;
                boolean all = true;
                for (List<Form> forms : qf) {
                    double best = Math.max(wordScore(forms, d.nameWords) * 10, wordScore(forms, d.descWords) * 4);
                    for (Row r : d.rows) {
                        best = Math.max(best, Math.max(wordScore(forms, r.labelWords) * 5, wordScore(forms, r.tipWords) * 2));
                    }
                    if (best <= 0) {
                        all = false;
                        break;
                    }
                    total += best;
                }
                if (all) {
                    featureScore.put(leaf, total * 0.5);
                }
            }
        }
        for (Map.Entry<BaseTab, Double> e : featureScore.entrySet()) {
            features.add(new Hit(e.getKey(), e.getKey().name, true, e.getValue()));
        }
        for (Map.Entry<BaseTab, Map<String, Double>> e : rowScore.entrySet()) {
            BaseTab leaf = e.getKey();
            List<Map.Entry<String, Double>> rows = new ArrayList<>(e.getValue().entrySet());
            rows.sort(Map.Entry.<String, Double>comparingByValue().reversed());
            int n = 0;
            for (Map.Entry<String, Double> r : rows) {
                if (featureScore.containsKey(leaf) && r.getKey().equalsIgnoreCase(leaf.name)) {
                    continue;
                }
                settings.add(new Hit(leaf, r.getKey(), false, r.getValue()));
                if (++n == 3) {
                    break;
                }
            }
        }
        Comparator<Hit> best = Comparator.comparingDouble(Hit::score).reversed();
        features.sort(best);
        settings.sort(best);
        List<Hit> out = new ArrayList<>(features.size() + settings.size());
        out.addAll(features);
        out.addAll(settings);
        if (features.isEmpty() && rowsRead >= indexedLeaves.size()) {
            fuzzy(query, leaves, hidden, out, best);
        }
        lastQueryNanos = System.nanoTime() - t0;
        return out;
    }

    /** A card whose name has the typed letters with the separators dropped ("autopilot" for "Auto Pilot"). */
    private static double squashFeature(Doc d, String sq) {
        if (sq.length() < 4) {
            return 0;
        }
        if (d.nameSq.equals(sq)) {
            return 1010;
        }
        if (d.nameSq.startsWith(sq)) {
            return 210;
        }
        if (sq.length() >= 5 && d.nameSq.contains(sq)) {
            return 110;
        }
        return sq.length() >= 5 && d.descSq.contains(sq) ? 8 : 0;
    }

    private static double squashRow(Row r, String sq) {
        if (sq.length() < 4) {
            return 0;
        }
        if (r.labelSq.equals(sq)) {
            return 60;
        }
        if (r.labelSq.startsWith(sq)) {
            return 25;
        }
        return sq.length() >= 5 && r.labelSq.contains(sq) ? 12 : 0;
    }

    /** Last resort, only when nothing matched a card: cards and rows whose words the query nearly spells, fewest typos
     *  first, appended after every exact hit. */
    private static void fuzzy(String query, List<BaseTab> leaves, Predicate<BaseTab> hidden, List<Hit> out, Comparator<Hit> best) {
        String[][] qw = words(query);
        if (qw.length == 0) {
            return;
        }
        String sq = squash(norm(qw));
        List<Hit> feats = new ArrayList<>();
        List<Hit> sets = new ArrayList<>();
        for (BaseTab leaf : leaves) {
            Doc d = hidden.test(leaf) ? null : INDEX.get(leaf);
            if (d == null) {
                continue;
            }
            int cost = allTypos(qw, d.nameWords, null);
            int whole = near(sq, d.nameSq);
            if (whole >= 0 && (cost < 0 || whole < cost)) {
                cost = whole;
            }
            if (cost >= 0) {
                feats.add(new Hit(leaf, leaf.name, true, 10 - cost));
            }
            List<Hit> rows = new ArrayList<>();
            for (Row r : d.rows) {
                int c = allTypos(qw, r.labelWords, null);
                int w = near(sq, r.labelSq);
                if (w >= 0 && (c < 0 || w < c)) {
                    c = w;
                }
                if (c >= 0) {
                    rows.add(new Hit(leaf, r.label, false, 10 - c));
                }
            }
            rows.sort(best);
            sets.addAll(rows.subList(0, Math.min(3, rows.size())));
        }
        feats.sort(best);
        sets.sort(best);
        out.addAll(feats);
        out.addAll(sets);
    }

    /** A feature card's score: every word in its name or description, 0 when one is missing from both. */
    private static double featureScore(Doc d, List<List<Form>> qf, String norm) {
        double total = 0;
        boolean allInName = true;
        for (List<Form> forms : qf) {
            double n = wordScore(forms, d.nameWords);
            double s = Math.max(n * 10, wordScore(forms, d.descWords) * 4);
            if (s <= 0) {
                return 0;
            }
            if (n < 0.8) {
                allInName = false;
            }
            total += s;
        }
        String name = d.name.toLowerCase(Locale.ROOT);
        String plainName = norm(d.nameWords);
        if (plainName.equals(norm)) {
            total += 1000;
        } else if (plainName.startsWith(norm) || name.startsWith(norm)) {
            total += 200;
        } else if (allInName) {
            total += 100;
        }
        return total;
    }

    /** A card owning the typed chat command: like an exact card name ("invsort", "/invsort"); the command and more words
     *  ("/ar add") a little less; the start of a command of four letters or more less again. */
    private static double commandScore(Doc d, String[][] qw) {
        if (d.commands.isEmpty() || qw.length == 0) {
            return 0;
        }
        String first = qw[0][0];
        if (d.commands.contains(first)) {
            // A one-letter command (/k, /c) is also every first keystroke: it ranks, but not over everything.
            return first.length() < 2 ? 300 : qw.length == 1 ? 1000 : 500;
        }
        return qw.length == 1 && first.length() >= 4 && d.commands.stream().anyMatch(c -> c.startsWith(first)) ? 150 : 0;
    }

    /** A row's score: every word in its label, its tooltip or the feature's name, and at least one in the row itself. */
    private static double rowScore(Doc d, Row r, List<List<Form>> qf, String norm) {
        double total = 0;
        boolean own = false;
        for (List<Form> forms : qf) {
            double l = wordScore(forms, r.labelWords) * 5;
            double t = wordScore(forms, r.tipWords) * 2;
            double n = wordScore(forms, d.nameWords) * 1.5;
            double s = Math.max(l, Math.max(t, n));
            if (s <= 0) {
                return 0;
            }
            if (l > 0 || t > 0) {
                own = true;
            }
            total += s;
        }
        if (!own) {
            return 0;
        }
        if (r.labelNorm.equals(norm)) {
            total += 50;
        } else if (r.labelNorm.startsWith(norm)) {
            total += 20;
        }
        return total;
    }
}
