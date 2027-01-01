package com.killer560.hub.autosecret;

import com.killer560.hub.autoroutes.RouteTimes.Dig;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Dungeon Autopilot's choice: pure, no Minecraft state. {@link Autopilot} builds {@link Candidate}s with a score and seconds; this picks one.
 * Solo: best score per second. Party: secrets and dropped keys first. Blood First: only the Blood Rush Split path. Ties go to the shorter action, then the room name.
 */
public final class AutopilotPlanner {

    /** Below this an action is treated as this long, so a zero-travel estimate cannot divide to infinity. */
    public static final double MIN_SECONDS = 0.5;

    /**
     * CRYPT: Auto Crypt's trip to a room with a crypt the client has seen ({@link AutoCrypt}), taken when it is the cheapest
     * score. PRINCE: its trip for the floor's Prince, part of every plan, where it costs the least.
     */
    public enum Kind { SECRET, CLEAR, PUZZLE, EXPLORE, KEY, CRYPT, PRINCE }

    /** What comes first of the work in one room: its clear or puzzle, then its route (its crypt node may take the Prince), then the Prince. */
    static int turn(Candidate c) {
        return c.kind() == Kind.SECRET ? 1 : c.kind() == Kind.PRINCE ? 2 : 0;
    }

    /**
     * One thing it could do next.
     * @param rushIndex the room's place on the Blood Rush Split path (0 = Entrance), -1 when off it
     * @param goBack    a SECRET that goes back to a room whose route already ran, for the secrets it missed ({@link #goBack}),
     *                  or Water Board left at its last lever, for its chest
     * @param crypts    the part of {@code gain} that is crypt bonus: a route's crypt nodes, a CRYPT's tombs
     */
    public record Candidate(Kind kind, String room, double gain, double seconds, boolean teammateInside, int rushIndex,
                            boolean goBack, int crypts, boolean ownPath) {
        public Candidate(Kind kind, String room, double gain, double seconds, boolean teammateInside, int rushIndex,
                         boolean goBack, int crypts) {
            this(kind, room, gain, seconds, teammateInside, rushIndex, goBack, crypts, false);
        }

        public Candidate(Kind kind, String room, double gain, double seconds, boolean teammateInside, int rushIndex) {
            this(kind, room, gain, seconds, teammateInside, rushIndex, false, 0);
        }

        public Candidate(Kind kind, String room, double gain, double seconds, boolean teammateInside, int rushIndex,
                         boolean goBack) {
            this(kind, room, gain, seconds, teammateInside, rushIndex, goBack, 0);
        }

        /** This candidate with {@code n} of its gain being crypt bonus; a CRYPT loses the gain of the crypts it gives up. */
        public Candidate withCrypts(int n) {
            n = Math.max(0, n);
            return new Candidate(kind, room, kind == Kind.CRYPT ? gain - Math.max(0, crypts - n) : gain, seconds,
                    teammateInside, rushIndex, goBack, n, ownPath);
        }

        Candidate withSeconds(double s) {
            return new Candidate(kind, room, gain, s, teammateInside, rushIndex, goBack, crypts, ownPath);
        }

        /** This candidate worth {@code g}. */
        Candidate withGain(double g) {
            return new Candidate(kind, room, g, seconds, teammateInside, rushIndex, goBack, crypts, ownPath);
        }

        /** A go-back for secrets the route leaves, each fetched on its own path ({@link SecretFetch}). */
        public Candidate onOwnPath() {
            return new Candidate(kind, room, gain, seconds, teammateInside, rushIndex, goBack, crypts, true);
        }

        public double rate() {
            return gain / Math.max(MIN_SECONDS, seconds);
        }

        public String describe() {
            return String.format(Locale.US, "%s %s %.3f/%.2fs=%.4f%s%s", kind, room, gain, seconds, rate(),
                    goBack ? " (go-back)" : "", teammateInside ? " (teammate)" : "");
        }
    }

    /**
     * A go-back priced like any secret room: the trip there plus only the missed nodes, worth only the secrets still missing ({@code gain}).
     */
    public static Candidate goBack(String room, double gain, double travel, double work, boolean teammateInside,
                                   int rushIndex) {
        return new Candidate(Kind.SECRET, room, gain, travel + work, teammateInside, rushIndex, true);
    }

    /** {@code all} without go-backs: once the secret score needed is covered, going back is never worth a trip. */
    static List<Candidate> withoutGoBacks(List<Candidate> all) {
        return all.stream().noneMatch(Candidate::goBack) ? all
                : all.stream().filter(c -> !c.goBack() || c.kind() != Kind.SECRET).toList();
    }

    /** The pick, why, and every candidate in the order it was weighed (best first); {@code tour}: the order it plans to
     *  take them in (by {@link #chooseTour}; empty from {@link #choose}). {@code stops}: that order's rooms with every step of a board
     *  in it, {@code end}: the seconds it takes; empty and 0 when {@link RunPlan} made none. */
    public record Choice(Candidate pick, String why, List<Candidate> ranked, List<Candidate> tour, List<String> stops, double end) {
        public Choice(Candidate pick, String why, List<Candidate> ranked, List<Candidate> tour) {
            this(pick, why, ranked, tour, List.of(), 0);
        }

        public Choice(Candidate pick, String why, List<Candidate> ranked) {
            this(pick, why, ranked, List.of());
        }
    }

    /** Trip times between candidates, in seconds: from where he is to one, and from where one's work ends to another. */
    public interface Travel {
        double fromHere(String key);

        double between(String fromKey, String toKey);
    }

    /** A {@link Travel} that knows his mana and breaker charges: trips and work are planned with them. Any other one costs its time alone, in the order of least travel. */
    public interface ManaTravel extends Travel {
        Mana mana();

        /** Null: they never run out. */
        default Charges charges() {
            return null;
        }

        /** The mana that comes back a second by the sword the server has him hold while he waits, or null: by the item in hand. */
        default Double manaResting() {
            return null;
        }

        /** The rooms in the order of the plan under way (null: none): kept unless another order is really better. */
        default List<String> underWay() {
            return null;
        }

        /** The room whose clear drops the key that {@code room} is still behind, or null: nothing past that door comes before it. */
        default String keyRoom(String room) {
            return null;
        }
    }

    static Mana mana(Travel travel) {
        return travel instanceof ManaTravel t ? t.mana() : null;
    }

    private static RunPlan plan(List<RunPlan.Stop> stops, double[] fromHere, double[][] between, Travel travel) {
        return new RunPlan(stops, fromHere, between, mana(travel), charges(travel)).resting(travel instanceof ManaTravel t ? t.manaResting() : null);
    }

    static Charges charges(Travel travel) {
        return travel instanceof ManaTravel t ? t.charges() : null;
    }

    /** The Dungeon Breaker's charges now, the most it holds (0: not known), what comes back a second, and the breaker nodes of each room's route. */
    public record Charges(double now, double max, double perSecond, Map<String, List<Dig>> digs) {
    }

    /** Mana now, the most there can be (0: not known), what an Etherwarp costs, and the rooms whose work uses none (traps). */
    public record Mana(double now, double max, double warp, java.util.Set<String> free) {
    }

    private static final Comparator<Candidate> BY_RATE = Comparator.comparingDouble(Candidate::rate).reversed()
            .thenComparingDouble(Candidate::seconds).thenComparing(Candidate::room);

    private AutopilotPlanner() {
    }

    /** @return the choice, or null when nothing is worth doing */
    public static Choice choose(boolean party, List<Candidate> all) {
        List<Candidate> pool = new ArrayList<>();
        for (Candidate c : all) {
            if (c.gain() > 0) {
                pool.add(c);
            }
        }
        if (!party) {
            pool.sort(BY_RATE);
            return pool.isEmpty() ? null : new Choice(pool.get(0), "Solo: best score per second", pool);
        }
        List<Candidate> secrets = new ArrayList<>();
        List<Candidate> rest = new ArrayList<>();
        for (Candidate c : pool) {
            if (c.kind() == Kind.SECRET || c.kind() == Kind.KEY) {
                secrets.add(c);
            } else if (!c.teammateInside()) {
                rest.add(c);
            }
        }
        secrets.sort(BY_RATE);
        rest.sort(BY_RATE);
        List<Candidate> ranked = new ArrayList<>(secrets);
        ranked.addAll(rest);
        if (!secrets.isEmpty()) {
            return new Choice(secrets.get(0), "Party: secrets first, best per second", ranked);
        }
        return rest.isEmpty() ? null : new Choice(rest.get(0), "Party: no secrets left it can reach - nobody else is on this one",
                ranked);
    }

    /**
     * {@link #choose}'s pools and tiers, but the whole order within a tier counts ({@link TourPlanner}), not the next action alone.
     * A key on the ground that is best by rate is still taken first.
     */
    public static Choice chooseTour(boolean party, List<Candidate> all, Travel travel, long budgetNanos) {
        Choice byRate = choose(party, all);
        if (byRate == null || byRate.pick().kind() == Kind.KEY || travel == null) {
            return byRate;
        }
        Kind tier = byRate.pick().kind();
        boolean secretTier = party && (tier == Kind.SECRET || tier == Kind.KEY);
        List<Candidate> pool = new ArrayList<>();
        for (Candidate c : byRate.ranked()) {
            if (c.kind() == Kind.KEY || c.gain() <= 0) {
                continue;
            }
            boolean secret = c.kind() == Kind.SECRET;
            if (!party || secretTier == secret || c.kind() == Kind.PRINCE) {
                pool.add(c);
            }
        }
        if (pool.size() <= 1) {
            return byRate;
        }
        int n = pool.size();
        double[] fromHere = new double[n];
        double[][] between = new double[n][n];
        double[] weight = new double[n];
        double[] work = new double[n];
        for (int i = 0; i < n; i++) {
            Candidate c = pool.get(i);
            fromHere[i] = Math.max(0, travel.fromHere(c.room()));
            weight[i] = c.gain();
            work[i] = Math.max(0, c.seconds() - fromHere[i]);
            for (int j = 0; j < n; j++) {
                between[i][j] = i == j ? 0 : Math.max(0, travel.between(c.room(), pool.get(j).room()));
            }
        }
        TourPlanner.Result res = TourPlanner.plan(fromHere, between, weight, work, budgetNanos);
        List<Candidate> tour = new ArrayList<>();
        for (int i : res.order()) {
            tour.add(pool.get(i));
        }
        int[] rateOrder = new int[n];
        for (int i = 0; i < n; i++) {
            rateOrder[i] = i;   // the pool is in rate order already
        }
        double[] mine = TourPlanner.evaluate(res.order(), fromHere, between, weight, work);
        double[] rate = TourPlanner.evaluate(rateOrder, fromHere, between, weight, work);
        String why = String.format(java.util.Locale.US, "%s: best order for score by the second (score-weighted wait %.1f,"
                        + " all in %.1f s; best-per-second-next %.1f, %.1f s)", party ? "Party, " + (secretTier
                        ? "secrets first" : "nothing left but this tier") : "Solo", mine[0], mine[1], rate[0], rate[1]);
        return new Choice(tour.get(0), why, byRate.ranked(), tour);
    }

    /**
     * Fastest to 300. Solo: every clear, puzzle and unexplored room plus the cheapest secrets covering what S+ needs, one visit per room, least travel first.
     * Party: the secret rooms covering the need first, then the rest. Exact up to 12 rooms, else the best order found within {@code budgetNanos}.
     */
    public static Choice chooseFastest(boolean party, List<Candidate> all, Travel travel, double secretScoreNeeded,
                                       boolean clearBeforeSecret, long budgetNanos) {
        return chooseFastest(party, all, travel, secretScoreNeeded, clearBeforeSecret, budgetNanos, Shape.NONE);
    }

    /** {@link #chooseFastest} with Allow Insta Clearing and the skip plan ({@link Shape}). */
    public static Choice chooseFastest(boolean party, List<Candidate> all, Travel travel, double secretScoreNeeded,
                                       boolean clearBeforeSecret, long budgetNanos, Shape shape) {
        return chooseFastest(party, all, travel, secretScoreNeeded, clearBeforeSecret, budgetNanos, shape, Map.of());
    }

    /**
     * {@link #chooseFastest} where some SECRET candidates also carry a room 300 needs (a trap room): {@code roomPart} maps their room to the room score in their gain.
     * Solo visits them like a clear.
     */
    public static Choice chooseFastest(boolean party, List<Candidate> all, Travel travel, double secretScoreNeeded,
                                       boolean clearBeforeSecret, long budgetNanos, Shape shape,
                                       Map<String, Double> roomPart) {
        return chooseFastest(party, all, travel, secretScoreNeeded, clearBeforeSecret, budgetNanos, shape, roomPart,
                List.of());
    }

    /**
     * {@link #chooseFastest} with the frontier: Solo also plans {@code later}, the work behind shut wither doors, priced by the trip past the doors.
     * Such a room can come first; the caller then opens the way, or takes the first reachable room ({@link #isLater}).
     */
    public static Choice chooseFastest(boolean party, List<Candidate> all, Travel travel, double secretScoreNeeded,
                                       boolean clearBeforeSecret, long budgetNanos, Shape shape,
                                       Map<String, Double> roomPart, List<Candidate> later) {
        return chooseFastest(party, all, travel, secretScoreNeeded, clearBeforeSecret, budgetNanos, shape, roomPart, later,
                Integer.MAX_VALUE);
    }

    /**
     * {@link #chooseFastest} with Auto Crypt: CRYPT candidates are weighed with the secret routes for the cheapest cover of
     * {@code secretScoreNeeded}. {@code cryptsLeft}: crypts the bonus still pays for; the routes chosen take their crypt
     * nodes off it first, so a crypt trip is planned only for what they leave short. {@link Integer#MAX_VALUE}: no such counting.
     */
    public static Choice chooseFastest(boolean party, List<Candidate> all, Travel travel, double secretScoreNeeded,
                                       boolean clearBeforeSecret, long budgetNanos, Shape shape,
                                       Map<String, Double> roomPart, List<Candidate> later, int cryptsLeft) {
        Choice with = fastest(party, all, travel, secretScoreNeeded, clearBeforeSecret, budgetNanos, shape, roomPart, later,
                cryptsLeft);
        if (travel == null || all.stream().noneMatch(Candidate::ownPath)) {
            return with;
        }
        // The cover is greedy, so an extra option can make a worse tour: the plan without them stays on offer, and a
        // missed secret never makes a floor slower.
        Choice without = fastest(party, all.stream().filter(c -> !c.ownPath()).toList(), travel, secretScoreNeeded,
                clearBeforeSecret, budgetNanos, shape, roomPart, later, cryptsLeft);
        return without != null && with != null && secretScore(without) >= Math.min(secretScoreNeeded, secretScore(with)) - 1e-9
                && tourSeconds(without, travel) < tourSeconds(with, travel) ? without : with;
    }

    private static double secretScore(Choice c) {
        return c.tour().stream().filter(k -> k.kind() == Kind.SECRET || k.kind() == Kind.CRYPT).mapToDouble(Candidate::gain)
                .sum();
    }

    /** The tour alone: each trip in order, and each candidate's work. */
    private static double tourSeconds(Choice c, Travel travel) {
        double total = 0.0;
        String prev = null;
        for (Candidate k : c.tour()) {
            double from = Math.max(0.0, travel.fromHere(k.room()));
            total += (prev == null ? from : Math.max(0.0, travel.between(prev, k.room()))) + Math.max(0.0, k.seconds() - from);
            prev = k.room();
        }
        return total;
    }

    private static Choice fastest(boolean party, List<Candidate> all, Travel travel, double secretScoreNeeded,
                                  boolean clearBeforeSecret, long budgetNanos, Shape shape,
                                  Map<String, Double> roomPart, List<Candidate> later, int cryptsLeft) {
        if (secretScoreNeeded <= 1e-9) {
            all = withoutGoBacks(all);   // the S+ needs no more secrets: Party's spares never send it back to a room
        }
        Choice byRate = choose(party, all);
        if (byRate == null || byRate.pick().kind() == Kind.KEY || travel == null) {
            return byRate;
        }
        List<Candidate> weigh = new ArrayList<>(byRate.ranked());
        if (!party) {
            weigh.addAll(later);
        }
        List<Candidate> needed = new ArrayList<>();
        List<Candidate> secrets = new ArrayList<>();
        double covered = 0;
        for (Candidate c : weigh) {
            if (c.gain() <= 0 || c.kind() == Kind.KEY) {
                continue;
            }
            Double room = party || c.goBack() ? null : roomPart.get(c.room());
            if (c.kind() == Kind.SECRET && room != null && room > 0) {
                needed.add(c);
                covered += Math.max(0, c.gain() - room);
            } else if (c.kind() == Kind.SECRET || c.kind() == Kind.CRYPT) {
                secrets.add(c);   // a crypt trip is score to choose, as a route is; never a visit every plan needs
            } else if (!party || c.kind() == Kind.PRINCE) {
                needed.add(c);
            }
        }
        if (party && secrets.isEmpty()) {
            return chooseTour(true, all, travel, budgetNanos);
        }
        if (needed.isEmpty() && secretScoreNeeded <= 1e-9 && !secrets.isEmpty()
                && (!party || secrets.stream().allMatch(c -> c.kind() == Kind.CRYPT))) {
            return null;   // only secrets or crypt trips are left and the score needs none: a route would be stopped at once
        }
        java.util.Set<String> visited = new java.util.HashSet<>();
        for (Candidate c : needed) {
            visited.add(c.room());
        }
        // Cheapest secrets first by seconds per score: a visited room's route alone, any other also its detour. With a
        // Skip Unnecessary Secrets plan, the planned rooms come first (a skipped room only if they no longer cover it).
        List<Candidate> bySecond = new ArrayList<>(secrets);
        java.util.Set<String> plan = shape.skipPlan();
        bySecond.sort(Comparator.comparingInt((Candidate c) -> plan == null || c.kind() == Kind.CRYPT
                        || plan.contains(c.room()) ? 0 : 1)
                .thenComparingDouble(c -> secretCost(c, visited, travel) / c.gain()).thenComparing(Candidate::room));
        List<Candidate> pool = bySecond;
        if (plan != null) {
            // The floor plan's rooms when they still cover the need on their own, else every secret room.
            List<Candidate> planned = bySecond.stream().filter(c -> c.kind() == Kind.CRYPT || plan.contains(c.room())).toList();
            double planGain = planned.stream().mapToDouble(Candidate::gain).sum();
            pool = covered + planGain >= secretScoreNeeded - 1e-9 ? planned : bySecond;
        }
        List<Candidate> chosen = cheapestCover(pool, c -> secretCost(c, visited, travel), secretScoreNeeded - covered);
        for (int pass = 0; pass < 3 && cryptsLeft != Integer.MAX_VALUE; pass++) {
            // The chosen routes' crypt nodes come off what the bonus still pays; crypt trips over that are cut, then covered again.
            int open = cryptsLeft;
            for (Candidate c : chosen) {
                open -= c.kind() == Kind.CRYPT ? 0 : c.crypts();
            }
            boolean cut = false;
            List<Candidate> capped = new ArrayList<>();
            for (Candidate c : pool) {
                if (c.kind() != Kind.CRYPT) {
                    capped.add(c);
                    continue;
                }
                int paid = Math.min(c.crypts(), Math.max(0, open));
                open -= chosen.contains(c) ? paid : 0;
                Candidate k = paid == c.crypts() ? c : c.withCrypts(paid);
                cut |= k != c && chosen.contains(c);
                if (k.gain() > 1e-9) {
                    capped.add(k);
                }
            }
            if (!cut) {
                break;
            }
            pool = capped;
            chosen = cheapestCover(pool, c -> secretCost(c, visited, travel), secretScoreNeeded - covered);
        }
        int cryptTrips = 0;
        for (Candidate c : chosen) {
            covered += c.gain();
            cryptTrips += c.kind() == Kind.CRYPT ? 1 : 0;
        }
        if (party && chosen.isEmpty()) {
            // The need is met: Party keeps going for the spare ones, crypt trips only for what the bonus still pays.
            List<Candidate> spare = withoutGoBacks(secrets);
            int open = cryptsLeft;
            for (Candidate c : spare) {
                if (c.kind() != Kind.CRYPT) {
                    chosen.add(c);
                    open = cryptsLeft == Integer.MAX_VALUE ? open : open - c.crypts();
                }
            }
            for (Candidate c : spare) {
                if (c.kind() == Kind.CRYPT) {
                    int paid = cryptsLeft == Integer.MAX_VALUE ? c.crypts() : Math.min(c.crypts(), Math.max(0, open));
                    open -= cryptsLeft == Integer.MAX_VALUE ? 0 : paid;
                    Candidate k = paid == c.crypts() ? c : c.withCrypts(paid);
                    if (k.gain() > 1e-9) {
                        chosen.add(k);
                    }
                }
            }
        }
        needed.addAll(chosen);
        if (party && clearBeforeSecret) {
            needed.addAll(clearsOf(chosen, byRate.ranked()));
        }
        if (needed.isEmpty()) {
            return byRate;
        }
        // Crypt trips come last: by then the next decision knows what the routes really left to make up.
        List<Candidate> last = new ArrayList<>();
        if (cryptTrips > 0 && needed.size() > cryptTrips) {
            for (Candidate c : chosen) {
                if (c.kind() == Kind.CRYPT) {
                    last.add(c);
                }
            }
            needed.removeAll(last);
        }
        Visits v = visits(needed, travel, budgetNanos, shape);
        if (!last.isEmpty()) {
            List<Candidate> tour = new ArrayList<>(v.tour());
            tour.addAll(last);
            v = new Visits(tour, v.rooms(), v.travel(), v.work(), v.note() + ", " + cryptTrips + CRYPT_TRIPS, v.stops(), v.end());
        }
        long behind = v.tour().stream().filter(k -> isLater(k, later)).map(Candidate::room).distinct().count();
        String why = String.format(Locale.US, "%s: fastest to %s - %d room visit(s), %d route(s) for %.1f of %.1f secret"
                        + " score, travel %.1f s, all in %.1f s%s%s", party ? "Party, secrets first" : "Solo",
                party ? "the secret need" : "300", v.rooms(), chosen.size() - cryptTrips, covered, secretScoreNeeded, v.travel(),
                v.travel() + v.work(), behind > 0 ? ", " + behind + " behind shut wither doors" : "", v.note());
        return new Choice(v.tour().get(0), why, byRate.ranked(), v.tour(), v.stops(), v.end());
    }

    /** The decide line's note when the plan takes crypt trips (Auto Crypt). */
    static final String CRYPT_TRIPS = " crypt trip(s)";

    /** Whether {@code c} is one of {@code later} (work behind a shut wither door, by identity). */
    public static boolean isLater(Candidate c, List<Candidate> later) {
        for (Candidate k : later) {
            if (k == c) {
                return true;
            }
        }
        return false;
    }

    /** The first of {@code c}'s tour it can take from here (not behind a shut door), as the pick; null when none. */
    public static Choice firstReachable(Choice c, List<Candidate> later, String why) {
        List<Candidate> tour = new ArrayList<>();
        for (Candidate k : c.tour()) {
            if (!isLater(k, later)) {
                tour.add(k);
            }
        }
        return tour.isEmpty() ? null : new Choice(tour.get(0), c.why() + why, c.ranked(), tour);
    }

    /**
     * The room a wither door was just opened for goes next: its clear or puzzle first, else its route; {@code c} when it is no candidate.
     */
    public static Choice roomFirst(Choice c, List<Candidate> all, String room, String why) {
        if (c == null || room == null || c.pick().room().equals(room)) {
            return c;
        }
        Candidate best = null;
        for (Candidate k : all) {
            if (k.room().equals(room) && k.gain() > 0 && !k.teammateInside() && (best == null || turn(k) < turn(best))) {
                best = k;
            }
        }
        return best == null ? c : new Choice(best, why + " (was: " + c.pick().describe() + ")", c.ranked(),
                fronted(c.tour(), best));
    }

    /**
     * {@link #roomFirst} for the secrets of the room he stands in, unless the plan {@code c} ends sooner by {@link #SURE} with them where it
     * has them: a route whose breaker nodes wait for charges is better taken once other work has filled them.
     */
    static Choice hereFirst(Choice c, List<Candidate> all, String here, Travel travel, Shape shape, String why) {
        Choice first = roomFirst(c, all, here, why);
        if (first == c || mana(travel) == null || c.stops().isEmpty() || !c.stops().contains(here)) {
            return first;
        }
        List<String> now = new ArrayList<>(c.stops());
        now.remove(here);
        now.add(0, here);
        double wait = endOf(now, first.tour(), travel, shape) - endOf(c.stops(), c.tour(), travel, shape);
        return wait > SURE ? c : first;
    }

    /** Seconds the rooms of {@code tour} take in the order of {@code stops}, waits for mana and breaker charges included. */
    private static double endOf(List<String> stops, List<Candidate> tour, Travel travel, Shape shape) {
        Map<String, List<Candidate>> rooms = new java.util.LinkedHashMap<>();
        for (Candidate c : tour) {
            rooms.computeIfAbsent(c.room(), k -> new ArrayList<>()).add(c);
        }
        List<String> keys = new ArrayList<>(rooms.keySet());
        double[] fromHere = keys.stream().mapToDouble(k -> Math.max(0, travel.fromHere(k))).toArray();
        double[][] between = keys.stream().map(a -> keys.stream().mapToDouble(b -> a.equals(b) ? 0
                : Math.max(0, travel.between(a, b))).toArray()).toArray(double[][]::new);
        List<RunPlan.Stop> all = stops(keys, rooms, fromHere, travel, boards(rooms), null, false);
        RunPlan plan = plan(all, fromHere, between, travel).insta(insta(keys, instaSaving(keys, rooms, shape), shape, travel));
        int[] order = underWay(plan, all, keys, stops);
        return order == null ? Double.MAX_VALUE : plan.run(order).end();
    }

    /** The puzzles of {@code rooms} that may be left early, with the seconds until each of their steps. */
    static Map<String, double[]> boards(Map<String, List<Candidate>> rooms) {
        Map<String, double[]> boards = new java.util.LinkedHashMap<>();
        if (AutoSecretConfig.getInstance().leavesTicTacToe()) {
            boards.put(TTT, TTT_WAITS);
        }
        if (AutoSecretConfig.getInstance().leavesQuiz()) {
            boards.put(QUIZ, QUIZ_WAITS);
        }
        boards.keySet().removeIf(b -> rooms.getOrDefault(b, List.of()).stream().noneMatch(c -> c.kind() == Kind.PUZZLE));
        return boards;
    }

    /** {@code here} when it is cleared and {@code take} has its fresh route: its secrets come before he leaves it. Null otherwise. */
    public static String secretsHere(List<Candidate> all, String here, java.util.Set<String> take) {
        boolean route = false;
        for (Candidate c : all) {
            if (c.room().equals(here) && c.kind() == Kind.CLEAR) {
                return null;
            }
            route |= c.room().equals(here) && c.kind() == Kind.SECRET && c.gain() > 0 && !c.goBack() && !c.teammateInside();
        }
        return route && take.contains(here) ? here : null;
    }

    /** A mob clear still worth something with no teammate in it (Clear First: mob clears only; puzzles keep their own switches). */
    public static boolean clearsLeft(List<Candidate> all) {
        for (Candidate c : all) {
            if (c.gain() > 0 && c.kind() == Kind.CLEAR && !c.teammateInside()) {
                return true;
            }
        }
        return false;
    }

    /**
     * A fixed order for the Run Mode switch: {@code clearsFirst} takes every clear, puzzle and unexplored room before any secret, else every secret first.
     * Each phase is one visit per room in least-travel order; clears in a teammate's room stay out, as in {@link #choose}.
     */
    public static Choice chooseOrdered(boolean clearsFirst, List<Candidate> all, Travel travel, boolean clearBeforeSecret,
                                       long budgetNanos) {
        return chooseOrdered(clearsFirst, all, travel, clearBeforeSecret, budgetNanos, Shape.NONE);
    }

    /** {@link #chooseOrdered} with Allow Insta Clearing ({@link Shape}). */
    public static Choice chooseOrdered(boolean clearsFirst, List<Candidate> all, Travel travel, boolean clearBeforeSecret,
                                       long budgetNanos, Shape shape) {
        return chooseOrdered(clearsFirst, all, travel, clearBeforeSecret, budgetNanos, shape, false);
    }

    /**
     * {@link #chooseOrdered}; {@code puzzlesWithSecrets}: puzzles are part of the secrets phase. When only Water Board's chest
     * is left of that phase, the clears are planned with it so they fill its wait.
     */
    public static Choice chooseOrdered(boolean clearsFirst, List<Candidate> all, Travel travel, boolean clearBeforeSecret,
                                       long budgetNanos, Shape shape, boolean puzzlesWithSecrets) {
        Choice byRate = choose(false, all);
        if (byRate == null || byRate.pick().kind() == Kind.KEY || travel == null) {
            return byRate;
        }
        List<Candidate> clears = new ArrayList<>();
        List<Candidate> secrets = new ArrayList<>();
        for (Candidate c : byRate.ranked()) {
            if (c.gain() <= 0 || c.kind() == Kind.KEY) {
                continue;
            }
            // The Prince of a room with a route to come waits for that visit; any other goes with the clears.
            if (c.kind() == Kind.SECRET || c.kind() == Kind.PRINCE && byRate.ranked().stream().anyMatch(k
                    -> k.kind() == Kind.SECRET && !k.goBack() && k.gain() > 0 && k.room().equals(c.room()))) {
                secrets.add(c);
            } else if (puzzlesWithSecrets && c.kind() == Kind.PUZZLE && !c.teammateInside()) {
                secrets.add(c);
            } else if (!c.teammateInside()) {
                clears.add(c);
            }
        }
        if (secrets.stream().anyMatch(c -> c.kind() != Kind.PUZZLE && !c.goBack())) {
            secrets = withoutGoBacks(secrets);   // a fixed order takes every fresh route first, go-backs after them
        }
        List<Candidate> phase = clearsFirst ? (clears.isEmpty() ? secrets : clears) : (secrets.isEmpty() ? clears : secrets);
        if (phase.isEmpty()) {
            return byRate;
        }
        if (phase == secrets && clearBeforeSecret) {
            phase = new ArrayList<>(secrets);
            phase.addAll(clearsOf(secrets, byRate.ranked()));
        }
        boolean chestOnly = puzzlesWithSecrets && phase != clears
                && secrets.stream().allMatch(c -> c.kind() == Kind.PUZZLE && c.goBack());
        if (chestOnly) {
            phase = new ArrayList<>(secrets);
            phase.addAll(clears);
        }
        Visits v = visits(phase, travel, budgetNanos, shape);
        String why = String.format(Locale.US, "%s: %s - %d room visit(s), travel %.1f s, all in %.1f s%s",
                clearsFirst ? "Clear First" : "Secret Then Clear", phase == clears ? "clears" : chestOnly
                        ? "clears while the chest waits" : puzzlesWithSecrets ? "secrets and puzzles" : "secrets", v.rooms(),
                v.travel(), v.travel() + v.work(), v.note());
        return new Choice(v.tour().get(0), why, byRate.ranked(), v.tour());
    }

    /**
     * Clear Room Before Secreting: the clears of the rooms {@code secrets} visits, so each is cleared in the same visit before its route; a teammate's room is left to him.
     */
    static List<Candidate> clearsOf(List<Candidate> secrets, List<Candidate> ranked) {
        java.util.Set<String> rooms = new java.util.HashSet<>();
        for (Candidate c : secrets) {
            rooms.add(c.room());
        }
        List<Candidate> out = new ArrayList<>();
        for (Candidate c : ranked) {
            if (c.kind() == Kind.CLEAR && c.gain() > 0 && !c.teammateInside() && rooms.contains(c.room())) {
                out.add(c);
            }
        }
        return out;
    }

    /** A plan of room visits: candidates in visit order, rooms visited, seconds of travel and of work (insta savings
     *  taken off), and a note for the decide line (each insta clear counted). {@code stops}, {@code end}: {@link Choice}'s. */
    record Visits(List<Candidate> tour, int rooms, double travel, double work, String note, List<String> stops, double end) {
    }

    /**
     * What {@link #visits} needs beyond the candidates. {@code neighbours}: rooms each has a door to; {@code instaSaving}: seconds a
     * room's clear saves when its first entry is an etherwarp while the map has not shown it; {@code skipPlan}: the rooms whose
     * secrets Skip Unnecessary Secrets takes (null: no plan).
     */
    public record Shape(Map<String, List<String>> neighbours, Map<String, Double> instaSaving, java.util.Set<String> skipPlan) {
        public static final Shape NONE = new Shape(Map.of(), Map.of(), null);
    }

    /**
     * {@link #workPlan}: the rooms whose secrets are taken, the trap room left undone (null: none), the room whose route the run
     * ends in (null: any), and what it was weighed on.
     */
    public record WorkPlan(java.util.Set<String> take, String undone, String last, String why) {
    }

    /** Seconds leaving a trap undone must save: less is within what the estimates are off by. */
    static final double UNDONE_MIN_SAVES = 0.3;
    /**
     * Seconds off the price of the route in the room he stands in, below nothing too: its start warp (0.3), which every other route needs
     * after its room's clear as well, and what leaving it costs (in his runs 22 of 24 rooms left so were gone back to, a trip of 1.3 s).
     */
    static final double STAY_SECONDS = 1.5;

    /**
     * Skip Unnecessary Secrets' floor plan: the cheapest set of secret rooms (reachable or behind shut wither doors) that covers {@code need}, by {@link #secretCost}.
     * {@code unseen}: what the rooms not identified yet should hold, their {@code seconds} the price: without them the need grows with each room found and the plan
     * comes back for secrets it walked away from. A trap of {@code roomPart} stays undone when the secrets that make up its points are quicker.
     * {@code need}: secret score wanted with that trap (null: none) left undone, NaN when it may not be. {@code here}: the room he stands in
     * (null: none), which costs no visit. {@code value}: the score a secret gives. Pure, for the testkit.
     */
    public static WorkPlan workPlan(List<Candidate> all, List<Candidate> unseen, Travel travel,
                                    java.util.function.Function<String, Double> need, Map<String, Double> roomPart,
                                    int cryptsLeft, String here, double value) {
        return workPlan(all, unseen, travel, need, roomPart, cryptsLeft, here, value, new ArrayList<>());
    }

    /** {@code each} gets the best plan of each choice about the traps: with them, and with one left undone. */
    static WorkPlan workPlan(List<Candidate> all, List<Candidate> unseen, Travel travel,
                             java.util.function.Function<String, Double> need, Map<String, Double> roomPart,
                             int cryptsLeft, String here, double value, List<WorkPlan> each) {
        List<String> options = new ArrayList<>(roomPart.keySet());
        options.add(0, null);
        WorkPlan best = null;
        double bestCost = 0;
        for (String undone : options) {
            java.util.Set<String> visited = new java.util.HashSet<>();
            if (here != null) {
                visited.add(here);
            }
            java.util.Set<String> take = new java.util.HashSet<>();
            List<Candidate> pool = new ArrayList<>(unseen);
            List<Candidate> traps = new ArrayList<>();
            double want = need.apply(undone);
            for (Candidate c : all) {
                if (c.gain() <= 0 || c.kind() == Kind.KEY || c.kind() == Kind.CRYPT) {
                    continue;
                }
                Double room = c.goBack() ? null : roomPart.get(c.room());
                if (c.kind() == Kind.SECRET && room == null) {
                    pool.add(c);
                } else if (!c.room().equals(undone)) {
                    visited.add(c.room());
                    if (c.kind() == Kind.SECRET) {
                        traps.add(c);
                        take.add(c.room());
                        want -= Math.max(0, c.gain() - room);
                    }
                }
            }
            if (undone != null && !(pool.stream().mapToDouble(Candidate::gain).sum() >= want - 1e-6)) {
                continue;   // not enough secrets to make up for it
            }
            double stay = want > 0 ? STAY_SECONDS : 0;
            pool.replaceAll(c -> c.room().equals(here) ? c.withSeconds(c.seconds() - stay) : c);
            java.util.function.ToDoubleFunction<Candidate> price = c -> unseen.contains(c) ? c.seconds()
                    : c.room().equals(here) ? c.seconds() - Math.max(0, travel.fromHere(here)) : secretCost(c, visited, travel);
            pool.sort(Comparator.comparingDouble((Candidate c) -> price.applyAsDouble(c) / c.gain()).thenComparing(Candidate::room));
            List<Candidate> chosen = List.of();
            for (int pass = 0, over = 0; pass < 3; pass++) {
                chosen = cheapestCover(pool, price, want + over);
                // Crypts past the five the bonus counts give nothing: cover what they were counted for with secrets.
                int extra = chosen.stream().mapToInt(Candidate::crypts).sum() - cryptsLeft;
                if (extra <= over) {
                    break;
                }
                over = extra;
            }
            double cost = 0;
            for (Candidate c : traps) {
                cost += secretCost(c, visited, travel) + nearest(c, visited, travel);   // its room is in visited: the work alone
            }
            List<Candidate> rooms = pool.stream().filter(c -> !unseen.contains(c)).toList();
            FinishPlan.Plan path = finish(rooms, chosen, unseen, travel, visited, want, value, cryptsLeft);
            cost += path.seconds();
            String last = path.last() < 0 ? null : rooms.get(path.last()).room();
            for (int i = 0; i < rooms.size(); i++) {
                if (path.in()[i]) {
                    take.add(rooms.get(i).room());
                    cost += rooms.get(i).room().equals(here) ? stay : 0;
                }
            }
            cost = withMana(cost, all, take, undone, visited, travel);
            // Short of the need the cost is Double.MAX_VALUE: every route is taken and there is no time to give.
            String trap = traps.isEmpty() ? "" : " with the trap";
            WorkPlan plan = new WorkPlan(take, undone, last, String.format(Locale.US, "%s%.1f secret score%s", best == null ? ""
                    : best.why() + "; without " + undone + ": ", want, path.seconds() == Double.MAX_VALUE
                    ? trap + ", more than the secrets known and expected so far give"
                    : String.format(Locale.US, " in %.1f s%s", cost, trap)));
            each.add(plan);
            if (best == null || cost < bestCost - UNDONE_MIN_SAVES) {
                best = plan;
                bestCost = cost;
            }
        }
        return best;
    }

    /**
     * What a floor plan of {@code seconds} (its routes, its trap and the trips) takes with the rest of the work and the mana all of
     * it uses: the longer of the time it is busy and the time that mana takes to come back. A trap gives time for the mana of the
     * rooms after it, where the secrets that would make up for it only use more. The plan's own seconds while no mana is known.
     */
    private static double withMana(double seconds, List<Candidate> all, java.util.Set<String> take, String undone,
                                   java.util.Set<String> visited, Travel travel) {
        Mana mana = mana(travel);
        if (mana == null || mana.max() <= 0) {
            return seconds;
        }
        double busy = seconds;
        double use = 0;
        java.util.Set<String> trips = new java.util.HashSet<>();
        for (Candidate c : all) {
            boolean route = c.kind() == Kind.SECRET;
            if (c.gain() <= 0 || c.kind() == Kind.KEY || c.kind() == Kind.CRYPT || c.room().equals(undone)
                    || route && !take.contains(c.room())) {
                continue;
            }
            double work = Math.max(0, c.seconds() - Math.max(0, travel.fromHere(c.room())));
            busy += route ? 0 : work;
            use += workMana(c, work, mana) + (trips.add(c.room()) ? RunPlan.tripMana(nearest(c, visited, travel), mana.warp()) : 0);
        }
        return Math.max(busy, (use - mana.now()) / (mana.max() * RunPlan.REGEN));
    }

    /**
     * {@link FinishPlan} over this decision: {@code rooms} (a site each, with every room of {@code visited} he still goes to),
     * starting from {@code chosen}. {@code value}: the score a secret gives.
     */
    private static FinishPlan.Plan finish(List<Candidate> rooms, List<Candidate> chosen, List<Candidate> unseen, Travel travel,
                                          java.util.Set<String> visited, double want, double value,
                                          int cryptsLeft) {
        List<String> sites = new ArrayList<>(visited);
        for (Candidate c : rooms) {
            if (!sites.contains(c.room())) {
                sites.add(c.room());
            }
        }
        int n = sites.size();
        double[] from = new double[n];
        double[][] between = new double[n][n];
        boolean[] go = new boolean[n];
        for (int i = 0; i < n; i++) {
            from[i] = Math.max(0, travel.fromHere(sites.get(i)));
            go[i] = visited.contains(sites.get(i));
            for (int j = 0; j < n; j++) {
                between[i][j] = i == j ? 0 : Math.max(0, travel.between(sites.get(i), sites.get(j)));
            }
        }
        List<FinishPlan.Route> routes = new ArrayList<>();
        boolean[] start = new boolean[rooms.size()];
        for (int i = 0; i < start.length; i++) {
            Candidate c = rooms.get(i);
            int site = sites.indexOf(c.room());
            double secrets = c.gain() - c.crypts();
            routes.add(new FinishPlan.Route(site, secrets, c.crypts(), c.seconds() - from[site],
                    (int) Math.round(secrets / value)));
            start[i] = chosen.contains(c);
        }
        List<Candidate> parts = new ArrayList<>(unseen);
        parts.sort(Comparator.comparingDouble(c -> c.seconds() / c.gain()));
        double[] gain = new double[parts.size() + 1];
        double[] seconds = new double[parts.size() + 1];
        for (int i = 0; i < parts.size(); i++) {
            gain[i + 1] = gain[i] + parts.get(i).gain();
            seconds[i + 1] = seconds[i] + parts.get(i).seconds();
        }
        return FinishPlan.best(from, between, go, routes, gain, seconds, want, cryptsLeft, start);
    }

    /** {@code travel} with {@code last} at the end of every plan: going on from it costs more than any order without that. */
    public static Travel endingIn(Travel travel, String last) {
        return last == null ? travel : new ManaTravel() {
            @Override
            public double fromHere(String key) {
                return travel.fromHere(key);
            }

            @Override
            public double between(String fromKey, String toKey) {
                return travel.between(fromKey, toKey) + (fromKey.equals(last) && !toKey.equals(last) ? 1000 : 0);
            }

            @Override
            public Mana mana() {
                return AutopilotPlanner.mana(travel);
            }

            @Override
            public Charges charges() {
                return AutopilotPlanner.charges(travel);
            }

            @Override
            public Double manaResting() {
                return travel instanceof ManaTravel t ? t.manaResting() : null;
            }

            @Override
            public List<String> underWay() {
                return travel instanceof ManaTravel t ? t.underWay() : null;
            }

            @Override
            public String keyRoom(String room) {
                return travel instanceof ManaTravel t ? t.keyRoom(room) : null;
            }
        };
    }

    /** Whether a plan that ends in {@code last} still has work in another room, here or in {@code later}. */
    static boolean workBefore(String last, List<Candidate> all, List<Candidate> later, java.util.Set<String> take) {
        return java.util.stream.Stream.concat(all.stream(), later.stream()).anyMatch(k -> k.gain() > 0 && !k.room().equals(last)
                && (k.kind() != Kind.SECRET || take.contains(k.room())));
    }

    /** Gain steps of {@link #cheapestCover} (a tenth of a secret score point) and the most steps it works over. */
    private static final double COVER_STEP = 0.1;
    private static final int COVER_MAX_STEPS = 1000;

    /**
     * The cheapest set of {@code pool} (each a whole room's route or go-back) whose gains reach {@code need}, by {@code price} seconds.
     * Exact 0/1 cover over gain in {@link #COVER_STEP} steps (gains rounded down); a tie keeps fewer rooms; short of the need, all of it. Pure, for the testkit.
     */
    public static List<Candidate> cheapestCover(List<Candidate> pool, java.util.function.ToDoubleFunction<Candidate> price,
                                                double need) {
        if (need <= 1e-9 || pool.isEmpty()) {
            return new ArrayList<>();
        }
        int n = pool.size();
        int[] g = new int[n];
        double[] cost = new double[n];
        long sum = 0;
        for (int i = 0; i < n; i++) {
            g[i] = (int) Math.floor(Math.max(0, pool.get(i).gain()) / COVER_STEP + 1e-6);
            cost[i] = price.applyAsDouble(pool.get(i));
            sum += g[i];
        }
        int u = (int) Math.ceil(need / COVER_STEP - 1e-6);
        if (sum < u || u > COVER_MAX_STEPS) {
            // Short of the need (all of it), or a need too big to step through: cheapest per point first, as before.
            List<Candidate> out = new ArrayList<>();
            double got = 0;
            for (Candidate c : pool) {
                if (got >= need - 1e-9) {
                    break;
                }
                out.add(c);
                got += c.gain();
            }
            return out;
        }
        double[][] best = new double[n + 1][u + 1];
        int[][] rooms = new int[n + 1][u + 1];
        java.util.Arrays.fill(best[0], Double.MAX_VALUE);
        best[0][0] = 0;
        for (int i = 0; i < n; i++) {
            System.arraycopy(best[i], 0, best[i + 1], 0, u + 1);
            System.arraycopy(rooms[i], 0, rooms[i + 1], 0, u + 1);
            for (int at = 0; at <= u; at++) {
                if (best[i][at] == Double.MAX_VALUE) {
                    continue;
                }
                int to = Math.min(u, at + g[i]);
                double c = best[i][at] + cost[i];
                if (c < best[i + 1][to] - 1e-9 || c <= best[i + 1][to] + 1e-9 && rooms[i][at] + 1 < rooms[i + 1][to]) {
                    best[i + 1][to] = c;
                    rooms[i + 1][to] = rooms[i][at] + 1;
                }
            }
        }
        // Walk back from the full need: a room is in the set where its row changed the state.
        boolean[] in = new boolean[n];
        int t = u;
        for (int i = n - 1; i >= 0 && t > 0; i--) {
            if (best[i][t] == best[i + 1][t] && rooms[i][t] == rooms[i + 1][t]) {
                continue;
            }
            for (int at = 0; at <= u; at++) {
                if (best[i][at] != Double.MAX_VALUE && Math.min(u, at + g[i]) == t
                        && Math.abs(best[i][at] + cost[i] - best[i + 1][t]) <= 1e-9 && rooms[i][at] + 1 == rooms[i + 1][t]) {
                    in[i] = true;
                    t = at;
                    break;
                }
            }
        }
        List<Candidate> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (in[i]) {
                out.add(pool.get(i));
            }
        }
        return out;
    }

    static Visits visits(List<Candidate> needed, Travel travel, long budgetNanos) {
        return visits(needed, travel, budgetNanos, Shape.NONE);
    }

    /** Seconds of Tic Tac Toe's ten spent waiting for the computer's replies, which Leave Rooms Early puts to other work. */
    static final double TTT_WAIT_SECONDS = 8;
    /** The rooms one board's replies can take (each visit is out and back between two replies of about 2 s). */
    private static final int TTT_GAP_ROOMS = 2;

    /**
     * Tic Tac Toe left early: the board's replies are time other rooms' work can run in. The board is tried at every place of {@code order};
     * the next {@value #TTT_GAP_ROOMS} rooms are gap visits out and back, and the cheapest whole tour wins (least travel on a tie).
     */
    static int[] tttGapOrder(int[] order, List<String> keys, double[] fromHere, double[][] between,
                             java.util.Map<String, List<Candidate>> rooms) {
        int t = -1;
        for (int i = 0; i < keys.size(); i++) {
            if (rooms.get(keys.get(i)).stream().anyMatch(c -> c.kind() == Kind.PUZZLE && c.room().equals("Tic Tac Toe"))) {
                t = i;
            }
        }
        if (t < 0 || order.length < 2) {
            return order;
        }
        List<Integer> rest = new ArrayList<>();
        int base = 0;
        for (int i : order) {
            if (i == t) {
                base = rest.size();
            } else {
                rest.add(i);
            }
        }
        double best = Double.MAX_VALUE;
        int at = base;
        for (int p = 0; p <= rest.size(); p++) {
            List<Integer> seq = new ArrayList<>(rest);
            seq.add(p, t);
            double cost = fromHere[seq.get(0)];
            for (int i = 1; i < seq.size(); i++) {
                cost += between[seq.get(i - 1)][seq.get(i)];
            }
            double waits = TTT_WAIT_SECONDS;
            for (int g = p + 1; g < seq.size() && g <= p + TTT_GAP_ROOMS; g++) {
                int x = seq.get(g);
                int after = g + 1 < seq.size() ? seq.get(g + 1) : -1;
                double out = between[t][x];
                double work = 0;
                for (Candidate c : rooms.get(keys.get(x))) {
                    work += Math.max(0, c.seconds() - fromHere[x]);
                }
                // back to the board instead of straight on to the next room, less the part of it the waits cover
                double extra = between[x][t] + (after < 0 ? 0 : between[t][after] - between[x][after]);
                double overlap = Math.min(waits / 2, out + work + between[x][t]);
                waits -= overlap;
                cost += extra - overlap;
            }
            if (cost < best - 0.05) {
                best = cost;
                at = p;
            }
        }
        List<Integer> seq = new ArrayList<>(rest);
        seq.add(at, t);
        return seq.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Seconds from Water Board's last lever to its chest unlocking. */
    static final double WATER_WAIT_SECONDS = com.killer560.hub.autopuzzles.AutoWater.LAST_WAIT_TICKS / 20.0;
    /** What opening Water Board's chest takes once he is at it. */
    static final double WATER_CHEST_SECONDS = 0.25;

    /** An order with Water Board moved, and the seconds of its last wait that other rooms fill (their extra travel taken off). */
    record WaterOrder(int[] order, double saves) {
    }

    /**
     * Water Board left early: after the last lever he goes on with the next rooms and comes back for the chest. Water Board is tried
     * at every place of {@code order} with the chest at every later one, and the soonest whole tour wins (ties keep the order).
     */
    static WaterOrder waterOrder(int[] order, List<String> keys, double[] fromHere, double[][] between,
                                 java.util.Map<String, List<Candidate>> rooms) {
        int w = -1;
        for (int i = 0; i < keys.size(); i++) {
            for (Candidate c : rooms.get(keys.get(i))) {
                if (c.kind() == Kind.PUZZLE && c.room().equals("Water Board")
                        && c.seconds() - fromHere[i] > WATER_WAIT_SECONDS + WATER_CHEST_SECONDS) {
                    w = i;
                }
            }
        }
        if (w < 0 || order.length < 2) {
            return new WaterOrder(order, 0);
        }
        List<Integer> rest = new ArrayList<>();
        int base = 0;
        for (int i : order) {
            if (i == w) {
                base = rest.size();
            } else {
                rest.add(i);
            }
        }
        int m = rest.size();
        double bestCost = Double.MAX_VALUE;
        double bestTravel = 0;
        int at = base;
        for (int k = 0; k <= m; k++) {
            int p = k == 0 ? base : k <= base ? k - 1 : k; // the given place first, so a tie keeps it
            double travel = 0;
            for (int g = 0; g <= m; g++) {
                int x = g < p ? rest.get(g) : g == p ? w : rest.get(g - 1);
                int prev = g == 0 ? -1 : g - 1 < p ? rest.get(g - 1) : g - 1 == p ? w : rest.get(g - 2);
                travel += prev < 0 ? fromHere[x] : between[prev][x];
            }
            double least = WATER_WAIT_SECONDS;
            double away = 0;
            for (int g = p; g < m; g++) {
                int x = rest.get(g);
                away += between[g == p ? w : rest.get(g - 1)][x];
                for (Candidate c : rooms.get(keys.get(x))) {
                    away += Math.max(0, c.seconds() - fromHere[x]);
                }
                double detour = between[x][w] + (g + 1 < m ? between[w][rest.get(g + 1)] - between[x][rest.get(g + 1)] : 0);
                least = Math.min(least, detour + Math.max(0, WATER_WAIT_SECONDS - away - between[x][w]));
            }
            if (travel + least < bestCost - 0.05) {
                bestCost = travel + least;
                bestTravel = travel;
                at = p;
            }
        }
        List<Integer> seq = new ArrayList<>(rest);
        seq.add(at, w);
        return new WaterOrder(seq.stream().mapToInt(Integer::intValue).toArray(), WATER_WAIT_SECONDS - (bestCost - bestTravel));
    }

    /** One visit per room (its clear and puzzle, then its route), the visits in the order of least travel. */
    static Visits visits(List<Candidate> needed, Travel travel, long budgetNanos, Shape shape) {
        java.util.Map<String, List<Candidate>> rooms = new java.util.LinkedHashMap<>();
        for (Candidate c : needed) {
            rooms.computeIfAbsent(c.room(), k -> new ArrayList<>()).add(c);
        }
        List<String> keys = new ArrayList<>(rooms.keySet());
        int n = keys.size();
        double[] fromHere = new double[n];
        double[][] between = new double[n][n];
        double work = 0;
        for (int i = 0; i < n; i++) {
            fromHere[i] = Math.max(0, travel.fromHere(keys.get(i)));
            for (int j = 0; j < n; j++) {
                between[i][j] = i == j ? 0 : Math.max(0, travel.between(keys.get(i), keys.get(j)));
            }
            for (Candidate c : rooms.get(keys.get(i))) {
                work += Math.max(0, c.seconds() - fromHere[i]);
            }
        }
        compared = null;
        // Allow Insta Clearing: a clear whose room is still unshown costs its saving less while no neighbor is visited before it.
        java.util.Map<String, Double> saving = instaSaving(keys, rooms, shape);
        Planned planned = mana(travel) == null ? null : soonest(keys, rooms, fromHere, between, (ManaTravel) travel,
                RunPlan.asBefore ? null : insta(keys, saving, shape, travel));
        int[] order = planned == null ? leastTravel(fromHere, between, budgetNanos) : planned.rooms();
        if (mana(travel) == null && AutoSecretConfig.getInstance().leavesTicTacToe()) {
            order = tttGapOrder(order, keys, fromHere, between, rooms);
        }
        double saved = 0;
        if (AutoSecretConfig.getInstance().leavesWaterBoard()) {
            WaterOrder water = waterOrder(order, keys, fromHere, between, rooms);
            order = water.order();
            saved = water.saves();
        }
        double counted = saved;
        if (!saving.isEmpty() && (planned == null || RunPlan.asBefore)) {
            order = instaOrder(order, keys, fromHere, between, saving, shape.neighbours());
        }
        List<String> held = heldInsta(order, keys, saving, shape.neighbours());
        for (String k : held) {
            saved += saving.get(k);
        }
        List<Candidate> tour = new ArrayList<>();
        for (int i : order) {
            List<Candidate> here = rooms.get(keys.get(i));
            here.sort(Comparator.comparingInt(AutopilotPlanner::turn));
            tour.addAll(here);
        }
        StringBuilder note = new StringBuilder();
        for (String k : held) {
            note.append(String.format(Locale.US, ", insta clear %s (-%.1f s)", k, saving.get(k)));
        }
        for (String k : saving.keySet()) {
            if (!held.contains(k)) {
                note.append(", no insta clear for ").append(k).append(" (a room next door comes first)");
            }
        }
        double moved = TourPlanner.travel(order, fromHere, between);
        return new Visits(tour, n, moved, Math.max(0, work - saved), note.toString(),
                planned == null || RunPlan.asBefore || !java.util.Arrays.equals(order, planned.rooms()) ? List.of() : planned.stops(),
                planned == null ? moved + work - saved : planned.end() - counted);
    }

    /** The rooms of {@code keys} whose clear is credited an insta clear, and its seconds. */
    private static Map<String, Double> instaSaving(List<String> keys, Map<String, List<Candidate>> rooms, Shape shape) {
        Map<String, Double> saving = new java.util.HashMap<>();
        for (String k : keys) {
            double s = shape.instaSaving().getOrDefault(k, 0.0);
            if (s > 0 && rooms.getOrDefault(k, List.of()).stream().anyMatch(c -> c.kind() == Kind.CLEAR)) {
                saving.put(k, s);
            }
        }
        return saving;
    }

    /** {@code saving} for {@link RunPlan}, null when there is none. */
    private static RunPlan.Insta insta(List<String> keys, Map<String, Double> saving, Shape shape, Travel travel) {
        if (saving.isEmpty()) {
            return null;
        }
        double warp = mana(travel) == null ? 0 : mana(travel).warp() * RunPlan.warpsPerSecond(Kind.CLEAR);
        double[] seconds = keys.stream().mapToDouble(k -> saving.getOrDefault(k, 0.0)).toArray();
        long[] near = keys.stream().mapToLong(k -> shape.neighbours().getOrDefault(k, List.of()).stream().mapToInt(keys::indexOf)
                .filter(i -> i >= 0).mapToLong(i -> 1L << i).reduce(0, (a, b) -> a | b)).toArray();
        return new RunPlan.Insta(seconds, java.util.Arrays.stream(seconds).map(s -> s * warp).toArray(), near);
    }

    /** An order of rooms, its stops by room (a board once for each of its steps) and the seconds it takes. */
    private record Planned(int[] rooms, List<String> stops, double end) {
    }

    /** The order {@link RunPlan} ends soonest with; Tic Tac Toe and the Quiz with their waits when they may be left early, so rooms are left near them to fill those. */
    private static Planned soonest(List<String> keys, Map<String, List<Candidate>> rooms, double[] fromHere, double[][] between,
                                 ManaTravel travel, RunPlan.Insta insta) {
        Map<String, double[]> boards = boards(rooms);
        List<RunPlan.Stop> stops = stops(keys, rooms, fromHere, travel, boards, null, true);
        RunPlan plan = plan(stops, fromHere, between, travel).insta(insta);
        int[] kept = underWay(plan, stops, keys, travel.underWay());
        int[] order = plan.best(kept);
        boards.remove(QUIZ);
        List<RunPlan.Stop> plain = stops(keys, rooms, fromHere, travel, boards, null, false);
        int[] near = RunPlan.light ? null : underWay(plan, stops, keys, java.util.Arrays.stream(plan(plain, fromHere, between, travel)
                .insta(insta).plain()).mapToObj(i -> keys.get(plain.get(i).site())).distinct().toList());
        double wide = plan.cost(order);
        double narrow = near == null ? Double.MAX_VALUE : plan.cost(near);
        boolean stands = near != null && (order == kept && !RunPlan.asBefore ? narrow < wide - RunPlan.KEEP : narrow <= wide + SURE);
        for (int i = 0; near != null && i < order.length; i++) {
            if (stops.get(order[i]).site() != stops.get(near[i]).site()) {
                compared = String.format(Locale.US, "%s order used, new %.1f s, plain %.1f s; stop %d: new %s, plain %s", stands ? "plain" : "new",
                        wide, narrow, i + 1, keys.get(stops.get(order[i]).site()), keys.get(stops.get(near[i]).site()));
                break;
            }
        }
        if (stands) {
            order = near;
        }
        return new Planned(java.util.Arrays.stream(order).map(i -> stops.get(i).site()).distinct().toArray(), names(order, stops, keys),
                plan.run(order).end());
    }

    private static List<String> names(int[] order, List<RunPlan.Stop> stops, List<String> keys) {
        return java.util.Arrays.stream(order).mapToObj(i -> keys.get(stops.get(i).site())).toList();
    }

    /**
     * Seconds the order that knows of key rooms and the Quiz's waits has to save on the plain one to be taken: with it, half as many of
     * his recorded floors ended later than by the plain order alone. The plan under way goes on unless the plain one is clearly sooner. Also what a room taken in a wait has to save ({@link #fill}).
     */
    private static final double SURE = 0.3;
    /** How the last plan's two orders differ (which one it used, their prices, the first stop they part at), or null: for the log. */
    static String compared;

    /** Where stop {@code i} stands in {@code rooms}, or -1. The steps a board has done since are its first ones there. */
    private static int place(List<String> rooms, List<RunPlan.Stop> stops, List<String> keys, int i) {
        String room = keys.get(stops.get(i).site());
        int step = 0;
        int left = 0;
        for (int j = 0; j < stops.size(); j++) {
            if (stops.get(j).site() == stops.get(i).site()) {
                left++;
                step += j < i ? 1 : 0;
            }
        }
        step += Math.max(0, java.util.Collections.frequency(rooms, room) - left);
        for (int at = 0; at < rooms.size(); at++) {
            if (rooms.get(at).equals(room) && step-- == 0) {
                return at;
            }
        }
        return -1;
    }

    /** {@code rooms}, the plan under way, as an order of today's stops, a stop new to it where it costs least; null when most are new or it cannot be gone. */
    private static int[] underWay(RunPlan plan, List<RunPlan.Stop> stops, List<String> keys, List<String> rooms) {
        List<Integer> order = new ArrayList<>();
        List<Integer> added = new ArrayList<>();
        List<Integer> steps = new ArrayList<>();   // a board's later ones the plan has no place for: where they cost least
        int[] where = new int[stops.size()];
        for (int i = 0; i < stops.size(); i++) {
            RunPlan.Stop s = stops.get(i);
            where[i] = rooms == null ? -1 : place(rooms, stops, keys, i);
            (where[i] >= 0 ? order : s.after() >= 0 && stops.get(s.after()).site() == s.site() ? steps : added).add(i);
        }
        if (order.size() <= added.size()) {
            return null;
        }
        order.sort(Comparator.comparingInt(i -> where[i]));
        added.addAll(steps);
        for (int stop : added) {
            List<Integer> best = null;
            double least = 0;
            for (int at = 0; at <= order.size(); at++) {
                List<Integer> with = new ArrayList<>(order);
                with.add(at, stop);
                double cost = plan.cost(with.stream().mapToInt(Integer::intValue).toArray());
                if (best == null || cost < least) {
                    best = with;
                    least = cost;
                }
            }
            order = best;
        }
        int[] out = order.stream().mapToInt(Integer::intValue).toArray();
        return plan.run(out) == null ? null : out;
    }

    /**
     * One stop for each room's whole work, but for one of {@code boards} its steps, each its seconds after the one before (the first from
     * now): together they give {@code points}, null for what its room's work gives. {@code keyRooms}: a room behind a shut door comes after
     * the room with its key.
     */
    private static List<RunPlan.Stop> stops(List<String> keys, Map<String, List<Candidate>> rooms, double[] fromHere, Travel travel,
                                            Map<String, double[]> boards, Double points, boolean keyRooms) {
        List<RunPlan.Stop> stops = new ArrayList<>();
        Mana mana = mana(travel);
        Charges charges = charges(travel);
        for (int i = 0; i < keys.size(); i++) {
            double seconds = 0;
            double use = 0;
            double gain = 0;
            List<Dig> digs = new ArrayList<>();
            double[] waits = boards.getOrDefault(keys.get(i), new double[0]);
            for (Candidate c : rooms.getOrDefault(keys.get(i), List.of())) {
                double s = Math.max(0, c.seconds() - fromHere[i]);
                if (charges != null && c.kind() == Kind.SECRET) {
                    for (Dig d : charges.digs().getOrDefault(c.room(), List.of())) {
                        digs.add(new Dig(seconds + d.at() * s, d.blocks()));
                    }
                }
                seconds += s;
                use += workMana(c, s, mana);
                gain += Math.max(0, c.gain());
            }
            if (waits.length == 0) {
                stops.add(new RunPlan.Stop(i, seconds, use, digs, gain, -1, 0, 0));
            }
            for (int k = 0; k < waits.length; k++) {
                stops.add(new RunPlan.Stop(i, BOARD_SECONDS, 0, List.of(), (gain > 0 ? gain : points) / waits.length,
                        k == 0 ? -1 : stops.size() - 1, waits[k],
                        k == waits.length - 1 && TTT.equals(keys.get(i)) ? TTT_REPLY : 0));
            }
        }
        for (int i = 0; keyRooms && travel instanceof ManaTravel t && i < stops.size(); i++) {
            RunPlan.Stop s = stops.get(i);
            String key = t.keyRoom(keys.get(s.site()));
            int first = -1;
            for (int j = 0; key != null && s.after() < 0 && j < stops.size(); j++) {
                first = keys.get(stops.get(j).site()).equals(key) ? j : first;
            }
            int back = first;   // two rooms that each wait for the other would leave no order at all
            while (back >= 0 && back != i) {
                back = stops.get(back).after();
            }
            if (first >= 0 && back < 0) {
                stops.set(i, new RunPlan.Stop(s.site(), s.seconds(), s.mana(), s.digs(), s.points(), first, s.gap(), s.tail()));
            }
        }
        return stops;
    }

    static double workMana(Candidate c, double seconds, Mana mana) {
        return mana == null || mana.free().contains(c.room()) ? 0 : seconds * RunPlan.warpsPerSecond(c.kind()) * mana.warp();
    }

    static final String TTT = "Tic Tac Toe";
    /** Seconds the computer takes to reply; the board is solved only once it answered his last square too, nobody needed there. */
    static final double TTT_REPLY = AutoSecretFeature.TTT_REPLY_TICKS / 20.0;
    /** Seconds until each of his squares on a new board: the first at once, the others after the computer's reply. */
    private static final double[] TTT_WAITS = {0, TTT_REPLY, TTT_REPLY, TTT_REPLY};
    static final String QUIZ = "Quiz";
    private static final double NEXT_QUESTION = (com.killer560.hub.puzzlesolvers.QuizState.NEXT_LINE_TICKS
            + com.killer560.hub.puzzlesolvers.QuizState.LATER_LOCK_TICKS) / 20.0;
    /** Seconds until Oruo's start and each of his questions. */
    private static final double[] QUIZ_WAITS = {0, com.killer560.hub.puzzlesolvers.QuizState.FIRST_LOCK_TICKS / 20.0, NEXT_QUESTION, NEXT_QUESTION};
    /** Seconds one step at a puzzle's board takes him (a square, an answer). */
    static final double BOARD_SECONDS = 0.45;

    /**
     * What the wait at a puzzle's board goes to: the first room of the soonest plan over the {@code tour} left with the board's own
     * steps in it, or no pick: stay there, or go back to it. So a room is taken now only when that beats taking it on a later way,
     * whatever it is: a clear, a route, a trap or another puzzle. {@code waits}: seconds until each step of the board, the first from
     * now, the others from the one before; the last one gives {@code points}. {@code can}: the rooms open to him now. Pure, for the testkit.
     */
    public static Choice inWait(List<Candidate> tour, Travel travel, String board, double[] waits, double points,
                                java.util.function.Predicate<String> can) {
        return inWait(tour, travel, board, waits, points, can, Shape.NONE);
    }

    /** {@link #inWait} with the insta clears of {@code shape}. */
    static Choice inWait(List<Candidate> tour, Travel travel, String board, double[] waits, double points,
                         java.util.function.Predicate<String> can, Shape shape) {
        Map<String, List<Candidate>> rooms = new java.util.LinkedHashMap<>();
        for (Candidate c : tour) {
            if (c.gain() > 0 && !c.room().equals(board)) {
                rooms.computeIfAbsent(c.room(), k -> new ArrayList<>()).add(c);
            }
        }
        List<String> keys = new ArrayList<>(rooms.keySet());
        keys.add(board);
        double[] fromHere = keys.stream().mapToDouble(k -> Math.max(0, travel.fromHere(k))).toArray();
        double[][] between = keys.stream().map(a -> keys.stream().mapToDouble(b -> a.equals(b) ? 0
                : Math.max(0, travel.between(a, b))).toArray()).toArray(double[][]::new);
        Map<String, double[]> boards = RunPlan.asBefore ? new java.util.LinkedHashMap<>() : boards(rooms);
        boards.put(board, waits);
        List<RunPlan.Stop> stops = stops(keys, rooms, fromHere, travel, boards, points, true);
        int first = stops.size() - waits.length;   // a room not open to him now fills no part of this wait
        stops.replaceAll(s -> s.site() == keys.size() - 1 || s.gap() > 0 || can.test(keys.get(s.site())) ? s
                : new RunPlan.Stop(s.site(), s.seconds(), s.mana(), s.digs(), s.points(), first, 0, s.tail()));
        RunPlan plan = plan(stops, fromHere, between, travel).insta(RunPlan.asBefore ? null
                : insta(keys, instaSaving(keys, rooms, shape), shape, travel));
        int[] order = plan.best(underWay(plan, stops, keys, travel instanceof ManaTravel t && !RunPlan.asBefore ? t.underWay() : null));
        String stay = "";
        if (stops.get(order[0]).site() == keys.size() - 1) {
            double[] rounds = new double[keys.size() - 1];   // there, the work and back; endless for a room shut to him
            for (int i = 0; i < rounds.length; i++) {
                rounds[i] = can.test(keys.get(i)) ? fromHere[i] + between[i][rounds.length] : Double.MAX_VALUE;
            }
            for (RunPlan.Stop s : stops) {
                if (s.site() < rounds.length) {
                    rounds[s.site()] += s.seconds();
                }
            }
            for (int i = 0; i < rounds.length; i++) {   // what the visit waits for mana (a pulse a second) and charges is time too
                int site = i;
                RunPlan.Run trip = rounds[i] > waits[0] ? null : plan.run(java.util.stream.IntStream.range(0, stops.size())
                        .filter(s -> stops.get(s).site() == site || s == first).toArray());
                rounds[i] += trip == null ? 0 : Math.ceil(trip.waited()) + trip.charging();
            }
            int near = -1;
            for (int i = 0; i < rounds.length; i++) {
                near = rounds[i] < Double.MAX_VALUE && (near < 0 || rounds[i] < rounds[near]) ? i : near;
            }
            int[] filled = fill(plan, order, stops, rounds, waits[0] * FILL);
            stay = near < 0 ? "; no room is open to him" : rounds[near] > waits[0] * FILL ? String.format(Locale.US,
                    "; no trip fits the %.1f s, the shortest is %s at %.1f s", waits[0], keys.get(near), rounds[near])
                    : "; a trip fits but none ends the run sooner";
            order = filled == null ? order : filled;
        }
        List<String> names = new ArrayList<>();
        List<Candidate> planned = new ArrayList<>();
        Candidate pick = null;
        boolean open = true;
        for (int i : order) {
            String at = keys.get(stops.get(i).site());
            names.add(at);
            open &= !at.equals(board);   // a board step comes first: nothing after it is for this wait
            if (!at.equals(board)) {
                List<Candidate> work = rooms.get(at);
                work.sort(Comparator.comparingInt(AutopilotPlanner::turn));
                planned.addAll(work);
                pick = pick == null && open ? work.get(0) : pick;
            }
        }
        RunPlan.Run run = plan.run(order);
        return new Choice(pick, String.format(Locale.US, "%s, all in %.1f s%s%s%s", String.join(" > ", names), run.end(),
                waiting(run.waited(), "mana"), waiting(run.charging(), "breaker charges"), pick == null ? stay : ""), tour, planned,
                names, run.end());
    }

    /** Share of a wait a room's round trip may take and still fill it: the trips are estimates. */
    private static final double FILL = 0.8;

    /**
     * {@code order} with one room of a round trip within {@code limit} seconds moved to its head, the one that ends the run soonest: by
     * {@link #SURE} at least. Judged by the end alone, which counts what it makes him wait for mana later: mana's standing price kept
     * him at the board.
     * Null when there is none.
     */
    private static int[] fill(RunPlan plan, int[] order, List<RunPlan.Stop> stops, double[] rounds, double limit) {
        int[] best = null;
        double soonest = plan.run(order).end() - SURE;
        for (int room = 0; room < rounds.length; room++) {
            int site = room;
            if (rounds[site] > limit) {
                continue;
            }
            int[] next = java.util.stream.IntStream.concat(java.util.Arrays.stream(order).filter(i -> stops.get(i).site() == site),
                    java.util.Arrays.stream(order).filter(i -> stops.get(i).site() != site)).toArray();
            RunPlan.Run run = plan.run(next);
            if (run != null && run.end() < soonest) {
                best = next;
                soonest = run.end();
            }
        }
        return best;
    }

    private static String waiting(double seconds, String what) {
        return seconds < 0.05 ? "" : String.format(Locale.US, ", %.1f s of it waiting for %s", seconds, what);
    }

    /** The insta rooms whose saving holds in {@code order}: none of their neighbours is visited before them. */
    static List<String> heldInsta(int[] order, List<String> keys, Map<String, Double> saving,
                                  Map<String, List<String>> neighbours) {
        List<String> held = new ArrayList<>();
        java.util.Set<String> visited = new java.util.HashSet<>();
        for (int i : order) {
            String k = keys.get(i);
            if (saving.containsKey(k) && neighbours.getOrDefault(k, List.of()).stream().noneMatch(visited::contains)) {
                held.add(k);
            }
            visited.add(k);
        }
        return held;
    }

    /**
     * Fastest Time with insta clears: each insta room whose saving the least-travel order loses (a neighbour comes first)
     * is tried just before that neighbour, biggest saving first, and kept there when travel less savings is lower.
     */
    static int[] instaOrder(int[] order, List<String> keys, double[] fromHere, double[][] between, Map<String, Double> saving,
                            Map<String, List<String>> neighbours) {
        int[] best = order;
        double bestCost = instaCost(best, keys, fromHere, between, saving, neighbours);
        List<String> byGain = new ArrayList<>(saving.keySet());
        byGain.sort(Comparator.comparingDouble((String k) -> -saving.get(k)).thenComparing(k -> k));
        // Every slot before its first neighbour is tried, and passes repeat while one helps, since moving one room can free another.
        for (int pass = 0; pass < 4; pass++) {
            boolean moved = false;
            for (String k : byGain) {
                if (heldInsta(best, keys, saving, neighbours).contains(k)) {
                    continue;
                }
                int me = keys.indexOf(k);
                List<Integer> rest = new ArrayList<>();
                for (int i : best) {
                    if (i != me) {
                        rest.add(i);
                    }
                }
                int first = 0;
                while (first < rest.size() && !neighbours.getOrDefault(k, List.of()).contains(keys.get(rest.get(first)))) {
                    first++;
                }
                for (int at = 0; at <= first; at++) {
                    List<Integer> trialList = new ArrayList<>(rest);
                    trialList.add(at, me);
                    int[] trial = trialList.stream().mapToInt(Integer::intValue).toArray();
                    double cost = instaCost(trial, keys, fromHere, between, saving, neighbours);
                    if (cost < bestCost - 1e-9) {
                        best = trial;
                        bestCost = cost;
                        moved = true;
                    }
                }
            }
            if (!moved) {
                break;
            }
        }
        return best;
    }

    private static double instaCost(int[] order, List<String> keys, double[] fromHere, double[][] between,
                                    Map<String, Double> saving, Map<String, List<String>> neighbours) {
        double cost = TourPlanner.travel(order, fromHere, between);
        for (String k : heldInsta(order, keys, saving, neighbours)) {
            cost -= saving.get(k);
        }
        return cost;
    }

    /** The order through every site with the least travel, open-ended (exact up to 12). */
    static int[] leastTravel(double[] fromHere, double[][] between, long budgetNanos) {
        return LeastWarpSearch.counted(fromHere, between, Math.max(0, budgetNanos) / 1_500_000L);
    }

    /** What taking {@code c} adds: its route, and when its room is not visited anyway, the trip there and back. */
    static double secretCost(Candidate c, java.util.Set<String> visited, Travel travel) {
        double work = Math.max(0, c.seconds() - Math.max(0, travel.fromHere(c.room())));
        return visited.contains(c.room()) ? work : work + 2 * nearest(c, visited, travel);
    }

    /** The trip to {@code c}'s room from here or from the nearest other room visited anyway. */
    static double nearest(Candidate c, java.util.Set<String> visited, Travel travel) {
        double near = Math.max(0, travel.fromHere(c.room()));
        for (String v : visited) {
            near = v.equals(c.room()) ? near : Math.min(near, Math.max(0, travel.between(v, c.room())));
        }
        return near;
    }

    /**
     * Seconds everything this choice still wants takes: the tour in order (trip here, each candidate's work, trips between), then every other ranked candidate worth score.
     * A dropped key is not counted.
     */
    public static double estimateSeconds(Choice c, Travel travel) {
        if (c == null) {
            return Double.NaN;
        }
        double total = 0.0;
        // By kind and room, not identity: the tour may hold a withCrypts copy of a ranked candidate.
        java.util.Set<String> counted = new java.util.HashSet<>();
        String prev = null;
        for (Candidate k : c.tour()) {
            double from = travel == null ? 0.0 : Math.max(0.0, travel.fromHere(k.room()));
            double work = Math.max(0.0, k.seconds() - from);
            double trip = prev == null || travel == null ? from : Math.max(0.0, travel.between(prev, k.room()));
            total += trip + work;
            prev = k.room();
            counted.add(k.kind() + "|" + k.room() + "|" + k.goBack());
        }
        for (Candidate k : c.ranked()) {
            if (!counted.contains(k.kind() + "|" + k.room() + "|" + k.goBack()) && k.kind() != Kind.KEY && k.gain() > 0) {
                total += Math.max(0.0, k.seconds());
            }
        }
        return total;
    }

    /**
     * Allow Insta Clearing at the step: when the pick's room is next door to a room credited an insta clear, that room's clear goes first (while the map has not shown it) if the detour costs less than it saves.
     */
    public static Choice instaNextDoor(Choice c, List<Candidate> all, Travel t, Shape sh) {
        return instaNextDoor(c, all, t, sh, null);
    }

    /**
     * {@link #instaNextDoor} on the whole way there: rooms on the door path from {@code from} to the pick are entered on the way and show their neighbours;
     * of several credited rooms, the biggest net saving goes first.
     */
    public static Choice instaNextDoor(Choice c, List<Candidate> all, Travel t, Shape sh, String from) {
        if (c == null || c.pick().kind() == Kind.KEY || !c.stops().isEmpty() && c.stops().get(0).equals(c.pick().room())) {
            return c;   // the plan has weighed every insta clear with the whole route (RunPlan.Insta)
        }
        Candidate best = instaBefore(c.pick().room(), all, t, sh, from);
        if (best == null) {
            return c;
        }
        java.util.Set<String> shown = shownOnTheWay(sh.neighbours(), from, c.pick().room());
        double net = instaNet(best, c.pick().room(), all, t, sh, from, shown);
        return new Choice(best, String.format(Locale.US, shown.contains(best.room())
                ? "insta clear %s first: the way to %s would show it on the map (saves %.1f s net)"
                : "insta clear %s first: a smaller insta clear before %s would show it on the map (saves %.1f s net)",
                best.room(), c.pick().room(), net), c.ranked(), fronted(c.tour(), best));
    }

    /**
     * The credited insta room whose saving beats the detour most on the trip from {@code from} to {@code at}, or null.
     * A credited room the way passes through that the trip to {@code at} would not show loses its saving. Pure, for the testkit.
     */
    public static Candidate instaBefore(String at, List<Candidate> all, Travel t, Shape sh, String from) {
        if (sh.instaSaving().isEmpty() || at == null) {
            return null;
        }
        java.util.Set<String> shown = shownOnTheWay(sh.neighbours(), from, at);
        // Standing in a room shows its neighbours already: no swap can save those.
        java.util.List<String> here = from == null ? java.util.List.of() : sh.neighbours().getOrDefault(from, java.util.List.of());
        Candidate best = null;
        double bestNet = 0;
        for (Candidate k : all) {
            Double save = sh.instaSaving().get(k.room());
            if (k.kind() != Kind.CLEAR || save == null || k.room().equals(at) || k.teammateInside() || !shown.contains(k.room()) || here.contains(k.room())) {
                continue;
            }
            double net = instaNet(k, at, all, t, sh, from, shown);
            if (net > bestNet) {
                best = k;
                bestNet = net;
            }
        }
        List<String> behind = best == null ? List.of() : sh.neighbours().getOrDefault(best.room(), List.of());
        for (Candidate k : all) {
            Double save = sh.instaSaving().get(k.room());
            if (k.kind() != Kind.CLEAR || save == null || k.room().equals(at) || k.teammateInside()
                    || shown.contains(k.room()) || !behind.contains(k.room())) {
                continue;
            }
            double net = instaNet(k, at, all, t, sh, from, shown) - save * (1 - PASS_KEEPS);
            if (net > bestNet) {
                best = k;
                bestNet = net;
            }
        }
        return best;
    }

    /**
     * Intentionally Insta Clear Bad Rooms: the bad room to insta clear next, or null when none is worth going to. Each is scored by its saving less
     * the savings of the other bad rooms the trip would show ({@link #shownOnTheWay}); best score first, nearest on a tie. Pure, for the testkit.
     */
    public static Candidate badRoomFirst(List<Candidate> all, java.util.Set<String> bad, Travel t, Shape sh, String from) {
        Candidate best = null;
        double bestNet = Double.NEGATIVE_INFINITY;
        for (Candidate k : all) {
            Double save = sh.instaSaving().get(k.room());
            if (k.kind() != Kind.CLEAR || save == null || k.gain() <= 0 || k.teammateInside() || !bad.contains(k.room())) {
                continue;
            }
            java.util.Set<String> shown = shownOnTheWay(sh.neighbours(), from, k.room());
            double net = save;
            for (Candidate x : all) {
                Double lost = sh.instaSaving().get(x.room());
                if (x.kind() == Kind.CLEAR && lost != null && x != k && bad.contains(x.room()) && shown.contains(x.room())) {
                    net -= lost;
                }
            }
            if (net > bestNet + 1e-9 || best != null && Math.abs(net - bestNet) <= 1e-9
                    && t.fromHere(k.room()) < t.fromHere(best.room())) {
                best = k;
                bestNet = net;
            }
        }
        return best;
    }

    /**
     * {@code k}'s saving less the detour and less the savings of credited rooms its way passes through that the way to {@code at} would not show.
     * Only rooms passed through count, not their neighbours. {@code shown}: {@link #shownOnTheWay} to {@code at}.
     */
    private static double instaNet(Candidate k, String at, List<Candidate> all, Travel t, Shape sh, String from,
                                   java.util.Set<String> shown) {
        double net = sh.instaSaving().get(k.room()) - detour(t, k.room(), at);
        java.util.Set<String> byK = new java.util.HashSet<>(doorPath(sh.neighbours(), from, k.room()));
        if (sh.neighbours().getOrDefault(k.room(), List.of()).contains(at)) {
            byK.add(at);
        }
        for (Candidate x : all) {
            Double lost = sh.instaSaving().get(x.room());
            if (x.kind() == Kind.CLEAR && lost != null && !x.room().equals(k.room()) && byK.contains(x.room())
                    && (x.room().equals(at) || !shown.contains(x.room()))) {
                net -= lost;
            }
        }
        return net;
    }

    /** Chance that warping past a room leaves its hidden neighbour hidden; measured on a small sample. */
    static final double PASS_KEEPS = 0.9;

    /**
     * A CLEAR pick credited an insta clear ({@code credited}) whose secrets this run takes ({@code wanted}) becomes its SECRET, so the trip lands on the route's start. {@code c} when nothing applies.
     */
    public static Choice instaRoute(Choice c, java.util.Set<String> credited, java.util.function.Predicate<String> wanted) {
        if (c == null || c.pick().kind() != Kind.CLEAR || !credited.contains(c.pick().room())
                || !wanted.test(c.pick().room())) {
            return c;
        }
        for (Candidate k : c.ranked()) {
            if (k.kind() == Kind.SECRET && !k.goBack() && k.gain() > 0 && k.room().equals(c.pick().room())
                    && !k.teammateInside()) {
                return new Choice(k, "its route on landing, the insta clear flips meanwhile (" + c.why() + ")", c.ranked(),
                        fronted(c.tour(), k));
            }
        }
        return c;
    }

    /** {@code c} with the CLEAR of {@code room} first while it is still a candidate: its insta clear did not flip it. */
    public static Choice unflippedFirst(Choice c, List<Candidate> all, String room) {
        if (room == null || c != null && c.pick().kind() == Kind.KEY) {
            return c;
        }
        for (Candidate k : all) {
            if (k.kind() == Kind.CLEAR && k.room().equals(room) && !k.teammateInside()) {
                return new Choice(k, "its insta clear did not flip it", c == null ? all : c.ranked(),
                        c == null ? List.of() : fronted(c.tour(), k));
            }
        }
        return c;
    }

    /** The rooms a trip from {@code from} to {@code at} shows on the map: those on its door path, their neighbours and
     *  {@code at}'s own, never {@code at} itself. */
    private static java.util.Set<String> shownOnTheWay(Map<String, List<String>> neighbours, String from, String at) {
        java.util.Set<String> shown = new java.util.HashSet<>(neighbours.getOrDefault(at, List.of()));
        for (String p : doorPath(neighbours, from, at)) {
            shown.add(p);
            shown.addAll(neighbours.getOrDefault(p, List.of()));
        }
        shown.remove(at);
        return shown;
    }

    /** What going through {@code via} first adds: the leg from it on to {@code at} beyond the straight trip.
     *  The trip into {@code via} itself is not counted, since its clear needs a visit anyway. */
    private static double detour(Travel t, String via, String at) {
        return Math.max(0, Math.max(0, t.between(via, at)) - Math.max(0, t.fromHere(at)));
    }

    /** The rooms strictly between {@code from} and {@code at} on the fewest-doors path (empty when next door, unknown or
     *  {@code from} is null). */
    static List<String> doorPath(Map<String, List<String>> neighbours, String from, String at) {
        if (from == null || from.equals(at) || !neighbours.containsKey(from)) {
            return List.of();
        }
        Map<String, String> back = new java.util.HashMap<>();
        java.util.ArrayDeque<String> q = new java.util.ArrayDeque<>();
        q.add(from);
        back.put(from, from);
        while (!q.isEmpty() && !back.containsKey(at)) {
            String x = q.poll();
            for (String n : neighbours.getOrDefault(x, List.of())) {
                if (back.putIfAbsent(n, x) == null) {
                    q.add(n);
                }
            }
        }
        if (!back.containsKey(at)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String x = back.get(at); !x.equals(from); x = back.get(x)) {
            out.add(x);
        }
        return out;
    }

    /** Rooms that can be insta cleared at all: the database's NORMAL, RARE and CHAMPION types; never PUZZLE, TRAP, FAIRY, BLOOD or ENTRANCE. */
    public static boolean instaType(String type) {
        return type != null && switch (type.toUpperCase(Locale.ROOT)) {
            case "NORMAL", "RARE", "CHAMPION" -> true;
            default -> false;
        };
    }

    public static Choice clearFirst(Choice c, List<Candidate> all, String clearedFirst) {
        if (c == null || c.pick().kind() == Kind.KEY) {
            return c;
        }
        boolean stillToClear = false;
        for (Candidate k : all) {
            stillToClear |= k.kind() == Kind.CLEAR && k.room().equals(clearedFirst);
        }
        // Only once its clear is over (no CLEAR left for it): a clear that never ran must not let its secrets jump ahead.
        if (clearedFirst != null && !stillToClear
                && !(c.pick().kind() == Kind.SECRET && c.pick().room().equals(clearedFirst))) {
            for (Candidate k : all) {
                if (k.kind() == Kind.SECRET && k.room().equals(clearedFirst) && k.gain() > 0) {
                    return new Choice(k, "cleared first - its secrets now (was: " + c.pick().describe() + ")", c.ranked(),
                            fronted(c.tour(), k));
                }
            }
        }
        if (c.pick().kind() != Kind.SECRET) {
            return c;
        }
        for (Candidate k : all) {
            if (k.kind() == Kind.CLEAR && k.room().equals(c.pick().room()) && !k.teammateInside()) {
                return new Choice(k, "clear first: mobs dead before its secrets (was: " + c.pick().describe() + ")",
                        c.ranked(), fronted(c.tour(), k), c.stops(), c.end());
            }
        }
        return c;
    }

    /** {@code c} with the PUZZLE candidate for {@code room} taken first ({@code why}); {@code c} when it is no candidate. */
    public static Choice puzzleFirst(Choice c, List<Candidate> all, String room, String why) {
        if (c == null || c.pick().kind() == Kind.PUZZLE && c.pick().room().equals(room)) {
            return c;
        }
        for (Candidate k : all) {
            if (k.kind() == Kind.PUZZLE && k.room().equals(room) && !k.teammateInside()) {
                return new Choice(k, why + " (was: " + c.pick().describe() + ")", c.ranked(), fronted(c.tour(), k));
            }
        }
        return c;
    }

    /**
     * {@code room}'s stops moved to right after the last stop of {@code after} (the tour's end without one): a room the executor holds until another one is begun is planned where it can really go.
     * The pick is the new first.
     */
    public static Choice after(Choice c, String room, String after) {
        if (c == null || c.tour().isEmpty()) {
            return c;
        }
        List<Candidate> moved = new ArrayList<>();
        List<Candidate> out = new ArrayList<>();
        for (Candidate k : c.tour()) {
            (k.room().equals(room) ? moved : out).add(k);
        }
        int at = out.size();
        for (int i = out.size() - 1; i >= 0; i--) {
            if (out.get(i).room().equals(after)) {
                at = i + 1;
                break;
            }
        }
        out.addAll(at, moved);
        return moved.isEmpty() || out.equals(c.tour()) ? c : new Choice(out.get(0), c.why(), c.ranked(), out);
    }

    /**
     * Solo 300's blood door: of the places before 300 ({@code detour[0..places-1]}, seconds the door's visit adds, NaN where it cannot go) the cheapest, earliest of equals,
     * or -1 when even that costs more than {@code allowance}.
     */
    public static int bloodOnTheWay(double[] detour, int places, double allowance) {
        int best = -1;
        for (int i = 0; i < places; i++) {
            if (!Double.isNaN(detour[i]) && detour[i] <= allowance + 1e-9 && (best < 0 || detour[i] < detour[best] - 1e-9)) {
                best = i;
            }
        }
        return best;
    }

    /** The tour it now takes: {@code first}, then the rest in the order planned (empty stays empty: picked by rate). */
    private static List<Candidate> fronted(List<Candidate> tour, Candidate first) {
        if (tour.isEmpty()) {
            return tour;
        }
        List<Candidate> out = new ArrayList<>();
        out.add(first);
        for (Candidate t : tour) {
            if (t != first) {
                out.add(t);
            }
        }
        return out;
    }

    /**
     * Blood any time: the Watcher sends mobs for about {@code watcher} seconds after the blood door opens, and blood camp waits for the last.
     * Opened before tour step i, it runs beside the min(watcher, seconds of tour left) after it and costs that place's trip.
     * @param steps  seconds of each tour step, in order
     * @param detour seconds the door's visit costs before step i (0 = now .. steps.length = after the last step, the old
     *               place), NaN where it cannot go
     * @return the place that saves the most time over the end, or -1 when none saves any
     */
    public static int bloodOpenAt(double[] steps, double[] detour, double watcher) {
        double left = 0;
        for (double s : steps) {
            left += s;
        }
        double atEnd = detour[steps.length];
        int best = -1;
        double bestGain = 0;
        for (int i = 0; i < steps.length; i++) {
            double gain = Math.min(watcher, left) - (detour[i] - (Double.isNaN(atEnd) ? 0 : atEnd));
            if (!Double.isNaN(detour[i]) && gain > bestGain + 1e-9) {
                bestGain = gain;
                best = i;
            }
            left -= steps[i];
        }
        return best;
    }

    /** Blood First: the uncleared room furthest back on the rush path (a teammate's room left to them), or null. */
    public static Choice chooseBloodFirst(List<Candidate> all) {
        List<Candidate> rush = new ArrayList<>();
        for (Candidate c : all) {
            if (c.kind() == Kind.CLEAR && c.rushIndex() >= 0 && c.gain() > 0 && !c.teammateInside()) {
                rush.add(c);
            }
        }
        rush.sort(Comparator.comparingInt(Candidate::rushIndex).thenComparing(Candidate::room));
        return rush.isEmpty() ? null : new Choice(rush.get(0), "Blood First: clearing the blood rush path in order", rush);
    }
}
