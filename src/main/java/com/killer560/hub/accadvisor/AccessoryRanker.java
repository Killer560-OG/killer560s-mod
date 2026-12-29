package com.killer560.hub.accadvisor;

import com.killer560.hub.accadvisor.AccessoryAdvisorConfig.Goal;
import com.killer560.hub.accadvisor.AccessoryAdvisorConfig.Mode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

/**
 * Works out which accessories to buy next, from what the bag holds, the accessory list, recipes and prices. Pure: no game
 * state, so the testkit can call it with fixture data.
 * <p>
 * Magical Power per rarity is Hypixel's table (Common 3 ... Mythic 22, Divine 28, Special and Very Special 0; patch 0.27.3
 * "Removed Accessory Power from SPECIAL tier accessories"). Only the best member of an upgrade family counts, so a buy gains
 * the difference to the best owned member's own "Accessory Power" line. Hegemony Artifact counts twice. An accessory
 * crafted out of a recombobulated one is taken to keep the recombobulation; a bought or forged one starts at its base
 * rarity. A family with no member also costs a bag slot when the bag is full.
 */
public final class AccessoryRanker {

    /** One accessory Hypixel lists: id, display name, base rarity. */
    public record Acc(String id, String name, String tier) {
    }

    /** An owned accessory: the rarity it shows, the power its lore gives (-1: not shown), whether it is recombobulated. */
    public record Owned(String rarity, int power, boolean recombed) {
        int mp(String id) {
            return power >= 0 ? power : AccessoryRanker.mp(id, rarity);
        }
    }

    /** What the items list says about an accessory besides its rarity. */
    public record Facts(boolean soulbound, boolean noRecomb, String how, String needs) {
        static final Facts NONE = new Facts(false, false, null, "");
    }

    /** Everything the ranking reads. {@code slotCoins}: one more bag slot, {@code freeSlots}: empty ones (-1 unknown). */
    public record Input(Map<String, Acc> catalog, Map<String, String> familyOf, Set<String> ignored, Map<String, Owned> owned,
                        ToDoubleFunction<String> price, Map<String, List<AccessoryRecipes.Recipe>> recipes,
                        Function<String, Facts> facts, double slotCoins, int freeSlots) {
    }

    /** One suggested buy. {@code upgrade}: its family is already in the bag. {@code price} is everything it takes:
     *  {@code recomb} and {@code slot} are the parts of it for a Recombobulator and a bag slot. {@code source}: how, empty
     *  when it is simply bought. */
    public record Row(String id, String name, int mpGain, double price, boolean upgrade, String source, double recomb,
                      double slot, String needs) {
        public double coinsPerMp() {
            return price / mpGain;
        }
    }

    /** The next accessory of a family that would add power but is not for sale, with how it is earned (null: unknown)
     *  and what it requires (empty: nothing). */
    public record NotSold(String name, int mpGain, String how, String needs) {
    }

    /** Ranked rows (at most the limit), how many families have nothing for sale and which, and the whole plan's totals
     *  (0 without a goal). */
    public record Result(List<Row> rows, int unpriced, List<NotSold> notSold, int planBuys, int planMp, double planCoins) {
    }

    /** In Best Overall a family's top member wins when its coins per MP is within this factor of the family's best step. */
    static final double SKIP_AHEAD = 1.25;
    private static final String RECOMBOBULATOR = "RECOMBOBULATOR_3000";
    private static final List<String> LADDER = List.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE");
    private static final String PULSE = "PULSE_RING";
    /** The Pulse Ring rises by charging it: Thunder in a Bottle (50,000 charge each) each rarity of {@link #LADDER} takes. */
    private static final int[] PULSE_BOTTLES = {0, 0, 3, 20, 100};

    private static final Comparator<Row> PER_MP = Comparator.comparingDouble(Row::coinsPerMp).thenComparing(Row::id);
    private static final Comparator<Row> CHEAPEST = Comparator.comparingDouble(Row::price).thenComparing(Row::id);
    private static final Comparator<Row> MOST = Comparator.comparingInt(Row::mpGain).reversed().thenComparing(CHEAPEST);

    private AccessoryRanker() {
    }

    public static int mp(String id, String tier) {
        int base = switch (tier == null ? "COMMON" : tier.toUpperCase(Locale.ROOT).replace(' ', '_')) {
            case "SPECIAL", "VERY_SPECIAL" -> 0;
            case "UNCOMMON" -> 5;
            case "RARE" -> 8;
            case "EPIC" -> 12;
            case "LEGENDARY" -> 16;
            case "MYTHIC", "ADMIN" -> 22;
            case "DIVINE", "SUPREME" -> 28; // the items list still writes Divine as SUPREME
            default -> 3; // COMMON
        };
        return "HEGEMONY_ARTIFACT".equals(id) ? base * 2 : base;
    }

    /** The rarity a Recombobulator makes of {@code tier}; the same one where it adds no power. */
    private static String recombed(String tier) {
        int i = LADDER.indexOf(tier);
        return i < 0 || i == LADDER.size() - 1 ? tier : LADDER.get(i + 1);
    }

    public static Result rank(Input in, Mode mode, boolean onlyMaxed, boolean recombs, Goal goal, int limit) {
        Map<String, List<String>> families = new HashMap<>();
        for (String id : in.catalog().keySet()) {
            if (!in.ignored().contains(id)) {
                families.computeIfAbsent(in.familyOf().getOrDefault(id, id), k -> new ArrayList<>(4)).add(id);
            }
        }
        Map<String, Integer> familyMp = new HashMap<>();
        Map<String, Set<String>> familyOwned = new HashMap<>();
        in.owned().forEach((id, o) -> {
            String f = in.familyOf().getOrDefault(id, id);
            familyMp.merge(f, o.mp(id), Math::max);
            familyOwned.computeIfAbsent(f, k -> new HashSet<>()).add(id);
        });
        List<List<Row>> steps = new ArrayList<>();
        List<NotSold> notSold = new ArrayList<>();
        families.forEach((family, ids) -> {
            boolean upgrade = familyOwned.containsKey(family);
            if ((mode == Mode.UPGRADE_ONLY && !upgrade) || (mode == Mode.BUY_NEW && upgrade)) {
                return;
            }
            List<Row> rows = family(in, ids, familyMp.getOrDefault(family, 0), familyOwned.getOrDefault(family, Set.of()),
                    onlyMaxed, recombs, notSold);
            if (!rows.isEmpty()) {
                steps.add(rows);
            }
        });
        // A known way first, then the most power, then what needs no unlock.
        notSold.sort(Comparator.<NotSold, Boolean>comparing(u -> u.how() == null)
                .thenComparing(NotSold::mpGain, Comparator.reverseOrder()).thenComparing(u -> !u.needs().isEmpty())
                .thenComparing(NotSold::name));
        List<Row> out = new ArrayList<>();
        boolean plan = goal != Goal.OFF;
        if (plan) {
            out = plan(steps, goal, 0);
            // The empty slots run out inside this plan: work it out again with every new family paying for its slot.
            if (in.freeSlots() > 0 && out.stream().filter(r -> !r.upgrade()).count() > in.freeSlots()) {
                out = plan(steps, goal, in.slotCoins());
            }
        } else {
            for (List<Row> s : steps) {
                switch (mode) {
                    case CHEAPEST_PER_MP -> out.addAll(bestPerId(s));
                    case CHEAPEST -> out.add(s.stream().min(CHEAPEST).orElseThrow());
                    case MOST_MP -> out.add(s.stream().min(MOST).orElseThrow());
                    default -> out.add(bestStep(s));
                }
            }
        }
        out.sort(mode == Mode.CHEAPEST ? CHEAPEST : mode == Mode.MOST_MP ? MOST : PER_MP);
        return new Result(List.copyOf(out.subList(0, Math.min(limit, out.size()))), notSold.size(), List.copyOf(notSold),
                plan ? out.size() : 0, plan ? out.stream().mapToInt(Row::mpGain).sum() : 0,
                plan ? out.stream().mapToDouble(Row::price).sum() : 0);
    }

    /** Every priced step up of one family that no other step of the same accessory beats on both price and power. */
    private static List<Row> family(Input in, List<String> ids, int have, Set<String> owned, boolean onlyMaxed,
                                    boolean recombs, List<NotSold> notSold) {
        int top = 0;
        for (String id : ids) {
            top = Math.max(top, mp(id, in.catalog().get(id).tier()));
        }
        boolean upgrade = !owned.isEmpty();
        double slot = upgrade || in.freeSlots() != 0 ? 0 : in.slotCoins();
        double recombCoins = recombs ? in.price().applyAsDouble(RECOMBOBULATOR) : 0;
        Predicate<String> bound = id -> in.facts().apply(id).soulbound();
        List<Row> out = new ArrayList<>();
        NotSold next = null;
        for (String id : ids) {
            Acc a = in.catalog().get(id);
            if (onlyMaxed && mp(id, a.tier()) < top) {
                continue;
            }
            Facts f = in.facts().apply(id);
            String name = a.name() == null ? id : a.name();
            String up = recombed(a.tier());
            boolean canRecomb = recombCoins > 0 && !f.noRecomb();
            List<Row> mine = new ArrayList<>(4);
            Owned o = in.owned().get(id);
            if (o != null) {
                if (canRecomb && !o.recombed() && o.mp(id) == have) {
                    add(mine, new Row(id, name, mp(id, recombed(o.rarity())) - mp(id, o.rarity()), recombCoins, true,
                            "Recombobulate", recombCoins, 0, ""));
                }
            } else {
                for (AccessoryRecipes.Quote q : AccessoryRecipes.quotes(id, owned, in.recipes(), in.price(), bound, 0)) {
                    boolean keeps = q.used() != null && in.owned().get(q.used()).recombed() && !f.noRecomb();
                    String needs = q.needs().isEmpty() ? f.needs() : q.needs();
                    add(mine, new Row(id, name, mp(id, keeps ? up : a.tier()) - have, q.coins() + slot, upgrade, q.source(), 0,
                            slot, needs));
                    if (canRecomb && !keeps) {
                        add(mine, new Row(id, name, mp(id, up) - have, q.coins() + slot + recombCoins, upgrade, q.source(),
                                recombCoins, slot, needs));
                    }
                }
                int gain = mp(id, a.tier()) - have;
                if (mine.isEmpty() && gain > 0 && (next == null || gain < next.mpGain())) {
                    next = new NotSold(name, gain, f.how(), f.needs());
                }
            }
            if (PULSE.equals(id)) {
                pulse(in, a, o, have, mine, slot);
            }
            for (Row r : mine) {
                if (mine.stream().noneMatch(b -> beats(b, r, mine))) {
                    out.add(r);
                }
            }
        }
        if (out.isEmpty() && next != null) {
            notSold.add(next);
        }
        return out;
    }

    private static boolean beats(Row b, Row r, List<Row> in) {
        return b != r && b.mpGain() >= r.mpGain() && b.price() <= r.price()
                && (b.mpGain() > r.mpGain() || b.price() < r.price() || in.indexOf(b) < in.indexOf(r));
    }

    private static void add(List<Row> to, Row r) {
        if (r.mpGain() > 0) {
            to.add(r);
        }
    }

    /** The Pulse Ring's charged rarities, bought as Thunder in a Bottle on top of the ring. */
    private static void pulse(Input in, Acc a, Owned o, int have, List<Row> mine, double slot) {
        double bottle = in.price().applyAsDouble("THUNDER_IN_A_BOTTLE");
        Row ring = mine.stream().filter(r -> r.recomb() == 0).min(CHEAPEST).orElse(null);
        if (bottle <= 0 || (o == null && ring == null)) {
            return;
        }
        boolean recombed = o != null && o.recombed();
        int from = o == null ? 1 : Math.max(1, LADDER.indexOf(o.rarity()) - (recombed ? 1 : 0));
        for (int t = from + 1; t < PULSE_BOTTLES.length; t++) {
            double coins = (PULSE_BOTTLES[t] - PULSE_BOTTLES[from]) * bottle + (o == null ? ring.price() : 0);
            add(mine, new Row(a.id(), a.name(), mp(a.id(), recombed ? recombed(LADDER.get(t)) : LADDER.get(t)) - have, coins,
                    o != null, "Charge", 0, o == null ? slot : 0, ""));
        }
    }

    private static List<Row> bestPerId(List<Row> steps) {
        Map<String, Row> best = new HashMap<>();
        for (Row r : steps) {
            best.merge(r.id(), r, (a, b) -> PER_MP.compare(a, b) <= 0 ? a : b);
        }
        return new ArrayList<>(best.values());
    }

    /** The family's best coins per MP, or its biggest step when that costs at most {@link #SKIP_AHEAD} times as much per
     *  MP: buying the top member at once beats buying each lower one and replacing it. */
    private static Row bestStep(List<Row> steps) {
        Row best = steps.stream().min(PER_MP).orElseThrow();
        Row top = best;
        for (Row r : steps) {
            if (r.mpGain() > top.mpGain() && r.coinsPerMp() <= best.coinsPerMp() * SKIP_AHEAD) {
                top = r;
            }
        }
        return top;
    }

    /**
     * The exact cheapest set of buys for a goal: at most one step per family (so no low tier is paid for and then replaced),
     * either the least coins for at least {@code goal.mp} more power or the most power for at most {@code goal.coins}.
     * {@code least[g]} is the least coins for exactly g more power from the families looked at so far. When everything for
     * sale together stays under the power asked for, the plan is the most there is.
     */
    private static List<Row> plan(List<List<Row>> families, Goal goal, double newSlot) {
        int max = 0;
        int widest = 0;
        for (List<Row> s : families) {
            int g = s.stream().mapToInt(Row::mpGain).max().orElse(0);
            max += g;
            widest = Math.max(widest, g);
        }
        if (goal.mp > 0) {
            max = Math.min(max, goal.mp + widest);
        }
        double[] least = new double[max + 1];
        Arrays.fill(least, Double.POSITIVE_INFINITY);
        least[0] = 0;
        Row[][] chosen = new Row[families.size()][];
        for (int f = 0; f < chosen.length; f++) {
            double[] next = least.clone();
            Row[] pick = chosen[f] = new Row[max + 1];
            for (Row row : families.get(f)) {
                Row r = newSlot > 0 && !row.upgrade() ? new Row(row.id(), row.name(), row.mpGain(), row.price() + newSlot,
                        false, row.source(), row.recomb(), newSlot, row.needs()) : row;
                for (int g = r.mpGain(); g <= max; g++) {
                    double coins = least[g - r.mpGain()] + r.price();
                    if (coins < next[g]) {
                        next[g] = coins;
                        pick[g] = r;
                    }
                }
            }
            least = next;
        }
        int at = 0;
        for (int g = 1; g <= max; g++) {
            boolean better = goal.mp > 0 ? at < goal.mp || least[g] < least[at] : least[g] <= goal.coins;
            if (better && least[g] < Double.POSITIVE_INFINITY) {
                at = g;
            }
        }
        List<Row> out = new ArrayList<>();
        for (int f = chosen.length - 1; f >= 0; f--) {
            Row r = chosen[f][at];
            if (r != null) {
                out.add(r);
                at -= r.mpGain();
            }
        }
        return out;
    }
}
