package com.killer560.hub.autosecret;

import com.killer560.hub.autoroutes.RouteTimes.Dig;
import com.killer560.hub.autosecret.AutopilotPlanner.Candidate;
import com.killer560.hub.autosecret.AutopilotPlanner.Charges;
import com.killer560.hub.autosecret.AutopilotPlanner.Choice;
import com.killer560.hub.autosecret.AutopilotPlanner.Kind;
import com.killer560.hub.autosecret.AutopilotPlanner.Mana;
import com.killer560.hub.autosecret.AutopilotPlanner.ManaTravel;
import com.killer560.hub.autosecret.AutopilotPlanner.Shape;
import com.killer560.hub.autosecret.AutopilotPlanner.Travel;
import com.killer560.hub.autosecret.AutopilotPlanner.WorkPlan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A run gone through step by step by the plan's own prices: the end of any list of steps ({@link #end}), and the run as decisions one room at
 * a time, planned again after each, would play it ({@link #play}: {@link RunPlan#asBefore}). That comes on sets of rooms and orders no single
 * plan proposes, so it is one more option at each decision ({@link #quickest}). Pure.
 */
final class Playout {
    /** What {@link RunPlan#asBefore} takes an insta clear to save: {@code table}, the seconds the clear table gives the room, else its estimate. */
    static double guess(double table, double estimate) {
        return (Math.max(Double.isNaN(table) ? estimate : table / 1.22, 1.9) - 0.55) * 0.85;
    }

    /** One thing done in one go: a room's clear, its route, a puzzle, or the next step of a puzzle left between its steps. */
    record Step(String room, Kind kind) {
    }

    /**
     * What a run starts from. {@code work}: everything he may do, priced from where he stands; {@code unseen}, {@code need}, {@code roomPart},
     * {@code cryptsLeft}, {@code value}, {@code here}: {@link AutopilotPlanner#workPlan}'s; {@code board}, {@code waits}: the puzzle he is
     * between two steps of, or null, and the seconds until each step left; {@code shape}: insta clears as they are priced, {@code guess}: as
     * {@link RunPlan#asBefore} guesses them; {@code quizFirst}: the Quiz is started before anything else; {@code gap}: the rooms a puzzle's wait
     * may go to.
     */
    record Start(List<Candidate> work, List<Candidate> unseen, ManaTravel travel, java.util.function.Function<String, Double> need,
                 Map<String, Double> roomPart, int cryptsLeft, double value, String here, String board, double[] waits, Shape shape,
                 Shape guess, boolean quizFirst, java.util.function.Predicate<String> gap) {
    }

    /** A puzzle left between its steps: seconds until each step left, the first at {@link #open} on the run's clock. */
    private static final class Board {
        double[] waits;
        int next;
        double open;
    }

    /** More steps than any floor has. */
    private static final int MOST = 200;
    /** Seconds a new plan has to save on one that stands. */
    private static final double SAVES = 1e-6;

    private final Start start;
    /** What is left, its seconds the work alone. */
    private final List<Candidate> left = new ArrayList<>();
    private final Map<String, Board> boards = new LinkedHashMap<>();
    private final Set<String> been = new HashSet<>();
    private final RunPlan.Stock mana;
    private final RunPlan.Stock charges;
    private final Mana most;
    private final Charges breaker;
    private String at;
    private boolean moved;
    private double t;
    private double tail;
    private double got;
    private int crypts;
    private List<String> kept;
    private final List<Step> played = new ArrayList<>();
    private Step next;
    /**
     * For {@link #doorSaves}: the rooms behind a shut door, when it is open, and the step before which he clicks it (-1: it is clicked); the
     * shares of their estimates his rooms take in time and in mana.
     */
    private Set<String> shut = Set.of();
    private double opens;
    private int click = -1;
    private double answer;
    private double fall;
    private double pace = 1;
    private double thirst = 1;

    Playout(Start s) {
        start = s;
        at = s.here();
        kept = s.travel().underWay();
        most = s.travel().mana();
        breaker = s.travel().charges();
        RunPlan stocks = new RunPlan(List.of(), new double[0], new double[0][], most, breaker).resting(s.travel().manaResting());
        mana = stocks.mana;
        charges = stocks.charges;
        mana.start();
        charges.start();
        for (Candidate c : s.work()) {
            if (c.gain() > 0 && c.kind() != Kind.KEY && !c.room().equals(s.board())) {
                left.add(c.withSeconds(Math.max(0, c.seconds() - Math.max(0, s.travel().fromHere(c.room())))));
            }
        }
        if (s.board() != null) {
            begin(s.board(), s.waits());
        }
    }

    private Playout(Playout o) {
        start = o.start;
        at = o.at;
        moved = o.moved;
        t = o.t;
        tail = o.tail;
        got = o.got;
        crypts = o.crypts;
        kept = o.kept;
        most = o.most;
        breaker = o.breaker;
        mana = o.mana.copy();
        charges = o.charges.copy();
        left.addAll(o.left);
        been.addAll(o.been);
        o.boards.forEach((k, b) -> {
            Board c = new Board();
            c.waits = b.waits;
            c.next = b.next;
            c.open = b.open;
            boards.put(k, c);
        });
    }

    private void begin(String room, double[] waits) {
        Board b = new Board();
        b.waits = waits;
        b.open = t + waits[0];
        boards.put(room, b);
    }

    private double trip(String to) {
        return to.equals(at) ? 0
                : Math.max(0, moved ? start.travel().between(at, to) : start.travel().fromHere(to));
    }

    /** {@code seconds} go by that use {@code need} mana and break {@code digs} ({@link Dig#at}: seconds into them). */
    private void spend(double seconds, double need, List<Dig> digs) {
        double past = 0;
        double held = 0;
        for (Dig d : digs) {
            charges.use(d.at() - past, 0);
            held += charges.use(0, Math.min(d.blocks(), charges.max));
            past = d.at();
        }
        charges.use(seconds - past, 0);
        double dry = mana.use(seconds + held, need * thirst);
        charges.use(dry, 0);
        t += seconds + held + dry;
    }

    private void rest(double seconds) {
        mana.rest(seconds);
        charges.rest(seconds);
        t += seconds;
    }

    private void go(String room) {
        if (shut.contains(room)) {
            shut = Set.of();
            rest(Math.max(0, opens - t));
        }
        double s = trip(room);
        spend(s, RunPlan.tripMana(s, most.warp()), List.of());
        at = room;
        moved = true;
        been.add(room);
    }

    /** Does {@code s}; false when there is no such thing to do. {@code undone}: the trap left out. */
    private boolean take(Step s, String undone) {
        Board b = boards.get(s.room());
        if (b != null) {
            step(s.room(), b);
            return true;
        }
        Candidate c = find(s);
        if (c == null) {
            return false;
        }
        double[] waits = c.kind() == Kind.PUZZLE ? AutopilotPlanner.boards(Map.of(c.room(), List.of(c))).get(c.room()) : null;
        if (waits != null) {
            begin(c.room(), waits);
            left.remove(c);
            step(c.room(), boards.get(c.room()));
            return true;
        }
        double seconds = c.seconds();
        double save = c.kind() == Kind.CLEAR && !been.contains(c.room()) && start.shape().neighbours().getOrDefault(c.room(), List.of())
                .stream().noneMatch(been::contains) ? start.shape().instaSaving().getOrDefault(c.room(), 0.0) : 0;
        double part = c.kind() == Kind.SECRET ? part(c, undone) : 1;
        go(c.room());
        seconds = (seconds - save) * part * pace;
        List<Dig> digs = new ArrayList<>();
        if (breaker != null && c.kind() == Kind.SECRET && !c.goBack()) {
            for (Dig d : breaker.digs().getOrDefault(c.room(), List.of())) {
                digs.add(new Dig(d.at() * seconds, d.blocks()));
            }
        }
        spend(seconds, AutopilotPlanner.workMana(c, seconds, most), digs);
        left.remove(c);
        if (c.kind() == Kind.SECRET) {
            got += c.gain() - (c.goBack() ? 0 : start.roomPart().getOrDefault(c.room(), 0.0));
            crypts += c.crypts();
            left.replaceAll(k -> k.kind() == Kind.SECRET && k.room().equals(c.room()) && !k.goBack()   // its route has run
                    ? AutopilotPlanner.goBack(k.room(), k.gain(), 0, k.seconds(), false, -1).onOwnPath() : k);
        }
        return true;
    }

    /** The share of the route {@code c} the run still needs, when it ends in it: secrets come one by one, a trap is run whole. */
    private double part(Candidate c, String undone) {
        if (c.goBack() || start.roomPart().containsKey(c.room()) || most.free().contains(c.room()) || !boards.isEmpty() || rooms(undone)) {
            return 1;
        }
        double lacks = need(undone);
        return Math.clamp(Math.ceil(lacks / start.value() - 1e-6) * start.value() / c.gain(), 0, 1);
    }

    private void step(String room, Board b) {
        go(room);
        rest(Math.max(0, b.open - t));
        spend(AutopilotPlanner.BOARD_SECONDS, 0, List.of());
        if (++b.next < b.waits.length) {
            b.open = t + b.waits[b.next];
            return;
        }
        boards.remove(room);
        if (AutopilotPlanner.TTT.equals(room)) {
            tail = Math.max(tail, t + AutopilotPlanner.TTT_REPLY);
        }
    }

    private Candidate find(Step s) {
        for (Candidate c : left) {
            if (c.kind() == s.kind() && c.room().equals(s.room())) {
                return c;
            }
        }
        return null;
    }

    private boolean route(Candidate c) {
        return c.kind() == Kind.SECRET && (c.goBack() || !start.roomPart().containsKey(c.room())) || c.kind() == Kind.CRYPT;
    }

    /** Whether something but secrets is left to do. */
    private boolean rooms(String undone) {
        if (!boards.isEmpty()) {
            return true;
        }
        for (Candidate c : left) {
            if (!route(c) && !(c.kind() == Kind.SECRET && c.room().equals(undone))) {
                return true;
            }
        }
        return false;
    }

    /** Secret score still short with {@code undone} left out. */
    private double need(String undone) {
        return Math.max(0, start.need().apply(undone) - got);
    }

    /** Plays one more step as {@link RunPlan#asBefore} decides it; false once the run is over. */
    boolean play() {
        Step s = played.size() >= MOST ? null : next != null ? next : decide();
        next = next == s ? null : next;
        if (s == null || !take(s, null)) {
            return false;
        }
        played.add(s);
        return true;
    }

    private Step decide() {
        String board = boards.containsKey(AutopilotPlanner.QUIZ) ? AutopilotPlanner.QUIZ : boards.isEmpty() ? null : boards.keySet().iterator().next();
        ManaTravel travel = travel();
        double need = need(null);
        List<Candidate> all = new ArrayList<>();
        for (Candidate c : left) {
            if (!route(c) || need > 1e-9) {
                all.add(c.withSeconds(c.seconds() + travel.fromHere(c.room())));
            }
        }
        if (board == null && start.quizFirst() && find(new Step(AutopilotPlanner.QUIZ, Kind.PUZZLE)) != null
                && travel.keyRoom(AutopilotPlanner.QUIZ) == null) {
            return new Step(AutopilotPlanner.QUIZ, Kind.PUZZLE);
        }
        Step stay = board == null ? null : new Step(board, Kind.PUZZLE);
        if (all.isEmpty()) {
            return stay;
        }
        RunPlan.asBefore = true;
        try {
            WorkPlan plan = AutopilotPlanner.workPlan(all, start.unseen(), travel, u -> need(u, start.need().apply(u)), start.roomPart(),
                    Math.max(0, start.cryptsLeft() - crypts), at, start.value());
            all.removeIf(c -> c.room().equals(plan.undone()) && !route(c));
            double sum = 0;
            for (Candidate c : all) {
                sum += c.kind() == Kind.SECRET && plan.take().contains(c.room())
                        ? Math.max(0, c.gain() - (c.goBack() ? 0 : start.roomPart().getOrDefault(c.room(), 0.0))) : 0;
            }
            Travel ending = AutopilotPlanner.endingIn(travel, plan.last());
            Shape shape = new Shape(start.guess().neighbours(), guess(), plan.take());
            Choice c = AutopilotPlanner.chooseFastest(false, all, ending, sum, false, board == null ? 3_000_000L : 1_000_000L, shape,
                    start.roomPart());
            if (board != null) {
                return waiting(board, stay, c, ending);
            }
            String here = AutopilotPlanner.secretsHere(all, at, plan.take());
            if (here != null && here.equals(plan.last()) && AutopilotPlanner.workBefore(here, all, List.of(), plan.take())) {
                here = null;
            }
            c = AutopilotPlanner.instaNextDoor(AutopilotPlanner.roomFirst(c, all, here, ""), all, travel, shape, at);
            if (c == null) {
                return null;
            }
            List<Candidate> tour = c.tour().isEmpty() ? List.of(c.pick()) : c.tour();
            kept = tour.stream().map(Candidate::room).distinct().toList();
            return first(tour, true);
        } finally {
            RunPlan.asBefore = false;
        }
    }

    private double need(String undone, double whole) {
        return Double.isNaN(whole) ? whole : Math.max(0, whole - got);
    }

    /** What the wait at {@code board} goes to; an answer already open is given once the room he stands in is done. */
    private Step waiting(String board, Step stay, Choice c, Travel travel) {
        if (c == null) {
            return stay;
        }
        Board b = boards.get(board);
        double[] waits = java.util.Arrays.copyOfRange(b.waits, b.next, b.waits.length);
        waits[0] = Math.max(0, b.open - t);
        boolean open = waits[0] <= 0 && board.equals(AutopilotPlanner.QUIZ);
        List<Candidate> tour = c.tour().isEmpty() ? List.of(c.pick()) : c.tour();
        Choice w = AutopilotPlanner.inWait(tour, travel, board, waits, 13.9, r -> start.gap().test(r)
                && (!open || r.equals(at)) && ((ManaTravel) travel).keyRoom(r) == null);
        return w.pick() == null ? stay : first(w.tour().stream().filter(k -> k.room().equals(w.pick().room())).toList(),
                !board.equals(AutopilotPlanner.QUIZ));
    }

    /** The first work of {@code tour}, with the route after a clear of the same room when {@code route}. */
    private Step first(List<Candidate> tour, boolean route) {
        String room = tour.get(0).room();
        List<Candidate> work = new ArrayList<>(left.stream().filter(c -> c.room().equals(room)).toList());
        work.sort(Comparator.comparingInt(AutopilotPlanner::turn));
        Candidate c = work.get(0);
        if (route && c.kind() != Kind.SECRET && tour.stream().anyMatch(k -> k.room().equals(room) && k.kind() == Kind.SECRET && !k.goBack())) {
            next = new Step(room, Kind.SECRET);
        }
        return new Step(room, c.kind());
    }

    /** {@link Start#guess}'s insta clears that still hold. */
    private Map<String, Double> guess() {
        Map<String, Double> out = new HashMap<>();
        start.guess().instaSaving().forEach((k, v) -> {
            if (!k.equals(at) && !been.contains(k) && start.guess().neighbours().getOrDefault(k, List.of()).stream()
                    .noneMatch(n -> n.equals(at) || been.contains(n))) {
                out.put(k, v);
            }
        });
        return out;
    }

    /** The trips, mana and charges as they are now. */
    private ManaTravel travel() {
        Mana m = new Mana(mana.left, most.max(), most.warp(), most.free());
        Map<String, List<Dig>> digs = new HashMap<>();
        for (Candidate c : left) {
            if (breaker != null && c.kind() == Kind.SECRET && !c.goBack() && breaker.digs().containsKey(c.room())) {
                digs.put(c.room(), breaker.digs().get(c.room()));
            }
        }
        Charges dig = breaker == null ? null : new Charges(charges.left, breaker.max(), breaker.perSecond(), digs);
        List<String> order = kept;
        return new ManaTravel() {
            @Override
            public double fromHere(String key) {
                return trip(key);
            }

            @Override
            public double between(String a, String b) {
                return start.travel().between(a, b);
            }

            @Override
            public Mana mana() {
                return m;
            }

            @Override
            public Charges charges() {
                return dig;
            }

            @Override
            public Double manaResting() {
                return start.travel().manaResting();
            }

            @Override
            public List<String> underWay() {
                return order;
            }

            @Override
            public String keyRoom(String room) {
                String key = start.travel().keyRoom(room);
                return key != null && find(new Step(key, Kind.CLEAR)) == null ? null : key;
            }
        };
    }

    // ---- the end of a list of steps ----

    /** Seconds until the run is over by {@code steps} alone, endless when they leave something needed. */
    double end(List<Step> steps) {
        return new Playout(this).follow(steps);
    }

    /** Share by which a plan's rooms may take more mana than their estimates. */
    static final double DOUBT = 0.25;
    /** Seconds a door's trip may take longer than its price. */
    private static final double SLACK = 0.5;

    /**
     * Seconds sooner the run by {@code steps} ends when the shut door before {@code behind} is opened in this wait, {@code trip} seconds there
     * and as many back, than when it is opened on the way in: it takes {@code answer} and {@code fall} seconds then, which a room on this side
     * may fill. The answers he is late for, and the mana the trip and the shorter stand take from the rooms after it, are played to the end.
     * The less of it as planned and with rooms that take {@code doubt} more mana. Rooms done sooner than planned leave him standing for the
     * answer after a late one: below 0 when the run ends later with rooms of half their time or none and the trip {@link #SLACK} longer.
     * Null when the steps lead to no end.
     */
    Double doorSaves(List<Step> steps, Set<String> behind, double trip, double answer, double fall, double doubt) {
        if (steps == null || end(steps) == Double.MAX_VALUE) {
            return null;
        }
        int in = 0;
        while (in < steps.size() && !behind.contains(steps.get(in).room())) {
            in++;
        }
        List<List<Step>> ways = new ArrayList<>(List.of(steps));
        for (String room : steps.stream().skip(in).map(Step::room).filter(k -> !behind.contains(k)).distinct().toList()) {
            List<Step> with = new ArrayList<>(steps.subList(0, in));
            steps.stream().skip(in).filter(k -> k.room().equals(room)).forEach(with::add);
            steps.stream().skip(in).filter(k -> !k.room().equals(room)).forEach(with::add);
            ways.add(with);
        }
        double saves = Double.MAX_VALUE;
        for (double[] d : new double[][]{{1, 1}, {1 + doubt, 1}, {1, 0.5}, {1, 0}}) {
            double stays = Double.MAX_VALUE;
            double goes = Double.MAX_VALUE;
            for (List<Step> way : ways) {
                Playout stay = new Playout(this);
                Playout go = new Playout(this);
                stay.thirst = go.thirst = d[0];
                stay.pace = go.pace = d[1];
                stay.shut = go.shut = behind;
                stay.click = in;
                stay.answer = answer;
                stay.fall = fall;
                go.spend(trip, RunPlan.tripMana(trip, most.warp()), List.of());
                go.rest(d[1] < 1 ? answer + SLACK : answer);
                go.opens = go.t + fall;
                go.spend(trip, RunPlan.tripMana(trip, most.warp()), List.of());
                stays = Math.min(stays, stay.follow(way));
                goes = Math.min(goes, go.follow(way));
            }
            saves = d[1] < 1 && goes <= stays + SAVES ? saves : Math.min(saves, stays - goes);
        }
        return saves;
    }

    /** The trap room {@code steps} leave undone, or null. */
    String undone(List<Step> steps) {
        for (Candidate c : left) {
            if (c.kind() == Kind.SECRET && !route(c) && steps.stream().noneMatch(s -> s.room().equals(c.room()))) {
                return c.room();
            }
        }
        return null;
    }

    private double follow(List<Step> steps) {
        String undone = undone(steps);
        double whole = start.need().apply(undone);
        if (Double.isNaN(whole)) {
            return Double.MAX_VALUE;
        }
        for (Step s : steps) {
            if (click-- == 0) {
                rest(answer);
                opens = t + fall;
            }
            if (s.kind() == Kind.SECRET && need(undone) <= 1e-6) {
                Candidate c = find(s);
                if (c == null || route(c)) {
                    continue;
                }
            }
            if (keyRoomShut(s.room())) {
                return Double.MAX_VALUE;
            }
            if (take(s, undone)) {
                played.add(s);
            }
        }
        if (rooms(undone)) {
            return Double.MAX_VALUE;
        }
        double lacks = need(undone);
        for (Candidate u : start.unseen().stream().sorted(Comparator.comparingDouble((Candidate k) -> k.seconds() / k.gain())).toList()) {
            double part = Math.clamp(lacks / u.gain(), 0, 1);
            t += part * u.seconds();
            lacks -= part * u.gain();
        }
        return lacks > 1e-6 ? Double.MAX_VALUE : Math.max(t, tail);
    }

    private boolean keyRoomShut(String room) {
        String key = start.travel().keyRoom(room);
        return key != null && !key.equals(room) && find(new Step(key, Kind.CLEAR)) != null;
    }

    /** The steps of the plan {@code c}, which takes the secrets of {@code take}; null when it has no order of steps. */
    List<Step> steps(Choice c, Set<String> take) {
        if (c == null || c.stops().isEmpty()) {
            return null;
        }
        List<String> rooms = new ArrayList<>(c.stops());
        if (c.pick() != null) {
            rooms.remove(c.pick().room());
            rooms.add(0, c.pick().room());
        }
        Set<String> had = new HashSet<>();
        List<Step> out = new ArrayList<>();
        for (String room : rooms) {
            List<Candidate> work = new ArrayList<>(left.stream().filter(k -> k.room().equals(room) && (!route(k) || take.contains(room))).toList());
            work.sort(Comparator.comparingInt(AutopilotPlanner::turn));
            if (boards.containsKey(room) || !work.isEmpty() && work.get(0).kind() == Kind.PUZZLE
                    && AutopilotPlanner.boards(Map.of(room, work)).containsKey(room)) {
                out.add(new Step(room, Kind.PUZZLE));
                work.removeIf(k -> k.kind() == Kind.PUZZLE);
            }
            if (had.add(room)) {
                work.forEach(k -> out.add(new Step(room, k.kind())));
            }
        }
        return out;
    }

    /** {@code steps} without what is done, and with what is new put where it costs least; null when that leads nowhere. */
    List<Step> fit(List<Step> steps) {
        Map<Step, Integer> has = new LinkedHashMap<>();
        left.forEach(c -> has.merge(new Step(c.room(), c.kind()), 1, Integer::sum));
        boards.forEach((k, b) -> has.put(new Step(k, Kind.PUZZLE), b.waits.length - b.next));
        for (Candidate c : left) {
            double[] waits = c.kind() == Kind.PUZZLE ? AutopilotPlanner.boards(Map.of(c.room(), List.of(c))).get(c.room()) : null;
            if (waits != null) {
                has.put(new Step(c.room(), c.kind()), waits.length);
            }
        }
        List<Step> out = new ArrayList<>();
        for (int i = steps.size() - 1; i >= 0; i--) {   // from the end: a board's steps done since are its first ones
            if (has.merge(steps.get(i), -1, Integer::sum) >= 0) {
                out.add(0, steps.get(i));
            }
        }
        List<Step> extra = new ArrayList<>();
        has.forEach((s, n) -> {
            for (int i = n; s.kind() != Kind.SECRET && s.kind() != Kind.CRYPT && i > 0; i--) {
                extra.add(s);
            }
        });
        for (Step s : extra) {
            out = put(out, s);
        }
        while (out != null && end(out) == Double.MAX_VALUE) {   // short of secrets: the route that ends it soonest
            List<Step> best = null;
            double least = Double.MAX_VALUE;
            double gain = 0;
            for (Candidate c : left) {
                Step s = new Step(c.room(), c.kind());
                if (c.kind() == Kind.SECRET && java.util.Collections.frequency(out, s)
                        < left.stream().filter(k -> k.kind() == Kind.SECRET && k.room().equals(c.room())).count()) {
                    List<Step> with = put(out, s);
                    double rate = with == null ? Double.MAX_VALUE : clock(with);
                    if (with != null && (rate - clock(out)) / c.gain() < least) {
                        best = with;
                        least = (rate - clock(out)) / c.gain();
                    }
                }
            }
            out = best;
        }
        return out;
    }

    /** {@code steps} with {@code s} in the best place, by the clock alone. */
    private List<Step> put(List<Step> steps, Step s) {
        List<Step> best = null;
        double least = Double.MAX_VALUE;
        for (int i = 0; steps != null && i <= steps.size(); i++) {
            List<Step> with = new ArrayList<>(steps);
            with.add(i, s);
            double c = clock(with);
            if (c < least) {
                best = with;
                least = c;
            }
        }
        return best;
    }

    /** Seconds {@code steps} take, whatever they leave. */
    private double clock(List<Step> steps) {
        Playout p = new Playout(this);
        for (Step s : steps) {
            if (p.keyRoomShut(s.room())) {
                return Double.MAX_VALUE;
            }
            p.take(s, "");
        }
        return Math.max(p.t, p.tail);
    }

    /** This run once {@code s} is done, to be played on from there. */
    Playout after(Step s) {
        Playout p = new Playout(this);
        p.take(s, null);
        return p;
    }

    /** What goes from decision to decision: the plan under way, and the run played on from where its first step ends, one decision a tick. */
    static final class Ahead {
        private List<Step> plan;
        private Playout playing;
        private boolean over;
        private boolean lost;
        /** What {@link #playing} starts from: asked again before anything is done, it plays on. */
        private String since;

        private void from(Playout start) {
            playing = new Playout(start);
            over = false;
        }

        /**
         * Whether {@link #choose} has a way to weigh {@code mine} against. A run's first decision has no ticks before it: the run is played on
         * here, no longer than {@code until} ({@link System#nanoTime}); over later than {@code weigh}, it is weighed from the next decision on.
         */
        boolean ready(Playout now, long weigh, long until) {
            if (plan != null || over || lost) {
                return true;
            }
            if (playing == null || !playing.played.isEmpty() && !now.has(playing.played.get(0))) {
                playing = new Playout(now);
            }
            do {
                play();
            } while (!over && System.nanoTime() < until);
            return over && System.nanoTime() < weigh;
        }

        /** Plays one more decision; false when there is none left. */
        boolean play() {
            over |= playing != null && !playing.play();
            return playing != null && !over;
        }

        /**
         * The steps to take from {@code now}: the run played on, the plan under way or {@code mine}, whichever ends first (the first of them on
         * a tie). While neither of the first two is there, the one step the played run takes: whatever is found to end sooner later on still
         * starts from there. Null when no way is known to reach the end.
         */
        List<Step> choose(Playout now, List<Step> mine) {
            if (plan == null && !over && !lost) {
                return playing == null || playing.played.isEmpty() ? null : List.of(playing.played.remove(0));
            }
            List<List<Step>> ways = new ArrayList<>();
            ways.add(playing == null || !over ? null : now.fit(playing.played));
            ways.add(plan == null ? null : now.fit(plan));
            ways.add(mine);
            ways.removeIf(java.util.Objects::isNull);
            ways.replaceAll(w -> now.needed(now.inTurn(w)));
            ways.removeIf(List::isEmpty);
            plan = now.quickest(ways);
            lost = plan == null;
            String at = lost ? null : now.state() + plan.get(0);
            if (at == null || !at.equals(since)) {
                from(lost ? now : now.after(plan.get(0)));
            }
            since = at;
            return plan;
        }
    }

    /** {@code steps} without the secrets the run no longer needs once it gets to them. */
    private List<Step> needed(List<Step> steps) {
        Playout p = new Playout(this);
        p.follow(steps);
        return p.played;
    }

    /** What is left to do, in short. */
    private String state() {
        StringBuilder out = new StringBuilder().append(left.size());
        boards.forEach((k, b) -> out.append(k).append(b.waits.length - b.next));
        return out.toString();
    }

    private boolean has(Step s) {
        return boards.containsKey(s.room()) || find(s) != null;
    }

    /** {@code steps} with each room no wait of a puzzle may go to ({@link Start#gap}) after the step it may follow: the Quiz's last waits for him. */
    private List<Step> inTurn(List<Step> steps) {
        Map<String, Integer> open = new HashMap<>();
        boards.forEach((k, b) -> open.put(k, b.waits.length - b.next));
        List<Step> wait = new ArrayList<>(steps);
        List<Step> out = new ArrayList<>();
        while (!wait.isEmpty()) {
            Step s = wait.stream().filter(k -> open.isEmpty() || open.containsKey(k.room()) || start.gap().test(k.room())
                    || open.equals(Map.of(AutopilotPlanner.QUIZ, 1))).findFirst().orElse(wait.get(0));
            wait.remove(s);
            out.add(s);
            Candidate c = open.containsKey(s.room()) || s.kind() != Kind.PUZZLE ? null : find(s);
            double[] waits = c == null ? null : AutopilotPlanner.boards(Map.of(c.room(), List.of(c))).get(c.room());
            if (waits != null) {
                open.put(s.room(), waits.length);
            }
            open.computeIfPresent(s.room(), (k, n) -> s.kind() != Kind.PUZZLE ? n : n > 1 ? n - 1 : null);
        }
        return out;
    }

    /** The first of {@code ways} none ends sooner than; null when none leads to the end. */
    List<Step> quickest(List<List<Step>> ways) {
        List<Step> best = null;
        double least = Double.MAX_VALUE;
        for (List<Step> w : ways) {
            double e = end(w);
            if (e < least - SAVES) {
                best = w;
                least = e;
            }
        }
        return best;
    }
}
