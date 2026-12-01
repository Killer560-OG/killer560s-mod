package com.killer560.hub.autosecret;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Party Inner Loop's roles (party-inner-loop-1129, killer560 2026-11-29: "It should assign roles more based off of
 * something fixed than something that each player has to decide ... It should never change their settings"). Pure, no
 * Minecraft state: every client in the party feeds it the same member states and gets the same owner for every task, so
 * nobody has to agree on anything at run time. A member's own settings are law: this only says which TASKS a member
 * leaves to someone else, never what order, phase or switch they run with.
 * <p>
 * A task key is {@code KIND:room} ({@code SECRET:Museum}, {@code CLEAR:Museum}, {@code PUZZLE:Water Board}) or
 * {@code DOOR:<cell>}. A member claims its current target (weight 0) and the next tasks of its planned tour (weight 1, 2,
 * 3); a claim it could not carry out with its own settings is not counted. Two claims on one task: the lower weight wins,
 * then the fewer map cells from the member to the task, then the smaller name (case ignored). Never "who asked first".
 */
public final class PartyLoopPlan {

    public static final String BLOOD = "blood";
    public static final String MAIN = "main";
    public static final String DONE = "done";
    /** Planned tasks a member shares after its target. */
    public static final int NEXT_MAX = 3;

    private PartyLoopPlan() {
    }

    /**
     * One player's shared state.
     * @param phase  {@link #BLOOD} (its Blood Rush / Blood First under way), {@link #MAIN} or {@link #DONE} (stopped)
     * @param autos  puzzle rooms (lower case) whose auto is on for it
     * @param target its current task key or "" ; {@code next} its planned next ones
     * @param cell   the map grid cell it stands in, -1 unknown
     */
    public record Member(String name, String phase, boolean bloodFirst, boolean stopAfterBlood, String mode, boolean puzzles,
                         Set<String> autos, boolean routes, boolean clears, String target, List<String> next, int cell) {
        boolean running() {
            return !DONE.equals(phase);
        }

        /** Its own settings let it do {@code task}. */
        boolean can(String task) {
            if (!running()) {
                return false;
            }
            String kind = kind(task);
            return switch (kind) {
                case "SECRET" -> routes;
                case "CLEAR" -> clears;
                case "PUZZLE" -> puzzles && autos.contains(room(task).toLowerCase(Locale.ROOT));
                default -> true;
            };
        }
    }

    /** Map cells from a grid cell to a task's nearest cell, -1 when unknown. Every client uses the same map. */
    public interface Distance {
        int cells(int fromCell, String task);
    }

    public static String kind(String task) {
        int i = task.indexOf(':');
        return i < 0 ? "" : task.substring(0, i);
    }

    public static String room(String task) {
        int i = task.indexOf(':');
        return i < 0 ? task : task.substring(i + 1);
    }

    private record Claim(String task, String member, int weight, int cells) {
    }

    private static final Comparator<Claim> BEST = Comparator.comparingInt(Claim::weight)
            .thenComparingInt(c -> c.cells() < 0 ? Integer.MAX_VALUE : c.cells())
            .thenComparing(c -> c.member().toLowerCase(Locale.ROOT));

    /** @return every claimed task and the member it goes to (sorted by task, the same on every client) */
    public static Map<String, String> owners(List<Member> members, Distance distance) {
        Map<String, Claim> best = new TreeMap<>();
        for (Member m : members) {
            List<String> tasks = new ArrayList<>();
            boolean hasTarget = m.target() != null && !m.target().isEmpty();
            if (hasTarget) {
                tasks.add(m.target());
            }
            tasks.addAll(m.next());
            for (int w = 0; w < tasks.size(); w++) {
                String t = tasks.get(w);
                if (!m.can(t)) {
                    continue;
                }
                int weight = hasTarget ? w : w + 1;   // the target 0, its planned next 1, 2, 3
                Claim c = new Claim(t, m.name(), weight, distance.cells(m.cell(), t));
                Claim old = best.get(t);
                if (old == null || BEST.compare(c, old) < 0) {
                    best.put(t, c);
                }
            }
        }
        Map<String, String> out = new TreeMap<>();
        best.forEach((t, c) -> out.put(t, c.member()));
        return out;
    }

    /** Owned, and not by {@code self}. */
    public static boolean ownedByOther(Map<String, String> owners, String self, String task) {
        String o = owners.get(task);
        return o != null && !o.equalsIgnoreCase(self);
    }

    /** {@code self} is not rushing while another running member is: the rush path's rooms and doors are theirs. */
    public static boolean leaveRushToOthers(List<Member> members, String self) {
        boolean selfRushing = false;
        boolean otherRushing = false;
        for (Member m : members) {
            if (!BLOOD.equals(m.phase())) {
                continue;
            }
            if (m.name().equalsIgnoreCase(self)) {
                selfRushing = true;
            } else {
                otherRushing = true;
            }
        }
        return otherRushing && !selfRushing;
    }

    /**
     * A secret room with one secret left goes to the member nearest it among those who take secrets and are past their
     * rush ({@link #MAIN}), ties by name. {@code self} skips it when someone else is that member and {@code self} has a
     * bigger room to take instead (killer560: "skip really small secret rooms ... much more optimal for us to go and
     * secret a larger room").
     */
    public static boolean leaveSmallRoom(List<Member> members, String self, String task, int secretsLeft,
                                         boolean selfHasBiggerRoom, Distance distance) {
        if (secretsLeft != 1 || !selfHasBiggerRoom || !"SECRET".equals(kind(task))) {
            return false;
        }
        Member keeper = null;
        int keeperCells = Integer.MAX_VALUE;
        for (Member m : members) {
            if (!MAIN.equals(m.phase()) || !m.routes()) {
                continue;
            }
            int d = distance.cells(m.cell(), task);
            int cells = d < 0 ? Integer.MAX_VALUE : d;
            if (keeper == null || cells < keeperCells
                    || cells == keeperCells && m.name().compareToIgnoreCase(keeper.name()) < 0) {
                keeper = m;
                keeperCells = cells;
            }
        }
        return keeper != null && keeperCells != Integer.MAX_VALUE && !keeper.name().equalsIgnoreCase(self);
    }
}
