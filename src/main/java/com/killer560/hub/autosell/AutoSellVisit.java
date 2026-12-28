package com.killer560.hub.autosell;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One Auto Sell visit to a sell screen: which stack to click next, whether the server has answered every click, and why each stack left was not sold. No Minecraft types.
 * Clicks are tracked per SLOT, not per identity (Hypixel sells the clicked stack only). A per-identity cap keeps a shift-click that MOVES a stack from being clicked again:
 * an identity is never clicked more times than the most stacks of it ever seen in one scan.
 */
final class AutoSellVisit {

    /** Ticks after a click with no answer from the server before it is reported as timed out. */
    static final int ANSWER_TIMEOUT_TICKS = 20;
    /** Ticks without a menu update before the stacks left are judged. */
    static final int QUIET_TICKS = 2;
    /** How often one slot is clicked again after a ghost sell (see {@link #track}). */
    static final int MAX_RETRIES = 2;
    /** Ticks an answered click's stack may sit untouched in its slot before it counts as refused and is clicked again. */
    static final int REFUSED_RETRY_TICKS = 10;
    /** A ghost sell's stack is back within this many ticks of the click; one back later was bought back, never resold. */
    static final int GHOST_RETURN_TICKS = 20;
    /** Past his ping: the server's own tick and one of jitter before a click's answer can be in. */
    static final int ANSWER_SLACK_TICKS = 2;

    record Stack(int slot, String identity, int count) {
    }

    interface Lists {
        boolean onSell(String identity);

        boolean onNever(String identity);
    }

    private static final class Click {
        final int slot;
        final String identity;
        final int count;
        final int stateId;
        final int tick;
        boolean answered;
        /** The slot was seen without this stack after the click (sold, or a ghost sell's trip into the menu). */
        boolean goneSeen;

        Click(int slot, String identity, int count, int stateId, int tick) {
            this.slot = slot;
            this.identity = identity;
            this.count = count;
            this.stateId = stateId;
            this.tick = tick;
        }
    }

    private final Set<String> listAtStart;
    private final Map<Integer, Click> clicks = new LinkedHashMap<>();
    private final Map<String, Integer> clicksPerIdentity = new HashMap<>();
    private final Map<String, Integer> mostSeen = new HashMap<>();
    private Integer lastStateId;
    private int lastStateChangeTick;
    private int lastClickTick;
    private final Map<Integer, Integer> retriesBySlot = new HashMap<>();
    private int ghostRetries;
    /** Every click sent, a stack's second and third tries too. */
    private int sent;

    /** @param listAtStart the sell list when the visit began (upper case), to tell a mid-visit addition apart. */
    AutoSellVisit(Set<String> listAtStart) {
        this.listAtStart = Set.copyOf(listAtStart);
    }

    static boolean sellable(Lists lists, String identity) {
        return identity != null && !lists.onNever(identity) && lists.onSell(identity);
    }

    /** Whether this identity was not on the sell list when the visit began. */
    boolean addedMidVisit(String identity) {
        return identity != null && !listAtStart.contains(identity);
    }

    /** @return the next stack to click, reading the lists afresh, or null when nothing is left to click. */
    Stack next(List<Stack> stacks, Lists lists) {
        Map<String, Integer> seen = new HashMap<>();
        for (Stack s : stacks) {
            if (s.identity() != null) {
                seen.merge(s.identity(), 1, Integer::sum);
            }
        }
        seen.forEach((id, n) -> mostSeen.merge(id, n, Math::max));
        for (Stack s : stacks) {
            if (!sellable(lists, s.identity()) || doneAt(s)) {
                continue;
            }
            if (clicksPerIdentity.getOrDefault(s.identity(), 0) >= mostSeen.getOrDefault(s.identity(), 0)) {
                continue; // already clicked as many times as there were stacks: this is one that moved, not sold
            }
            return s;
        }
        return null;
    }

    /**
     * Ghost sells: call with every scan. A clicked slot seen empty (or holding something else) and then holding the clicked identity again within {@link #GHOST_RETURN_TICKS} came BACK; one the server answered that never left for {@link #REFUSED_RETRY_TICKS} was refused.
     * Either is forgotten as clicked, so {@link #next} offers it again, at most {@link #MAX_RETRIES} times per slot.
     */
    void track(List<Stack> stacks, int tick) {
        Map<Integer, Stack> bySlot = new HashMap<>();
        for (Stack s : stacks) {
            bySlot.put(s.slot(), s);
        }
        java.util.Iterator<Click> it = clicks.values().iterator();
        while (it.hasNext()) {
            Click c = it.next();
            Stack now = bySlot.get(c.slot);
            boolean holds = now != null && c.identity.equals(now.identity());
            if (!holds) {
                c.goneSeen = true;
                continue;
            }
            boolean cameBack = c.goneSeen && tick - c.tick <= GHOST_RETURN_TICKS;
            boolean refused = !c.goneSeen && c.answered && tick - c.tick >= REFUSED_RETRY_TICKS;
            if ((cameBack || refused) && retriesBySlot.getOrDefault(c.slot, 0) < MAX_RETRIES) {
                retriesBySlot.merge(c.slot, 1, Integer::sum);
                clicksPerIdentity.merge(c.identity, -1, Integer::sum);
                ghostRetries++;
                it.remove();
            }
        }
    }

    /** Clicks forgotten by {@link #track} so the stack is sold again. */
    int ghostRetries() {
        return ghostRetries;
    }

    void clicked(Stack s, int stateId, int tick) {
        clicks.put(s.slot(), new Click(s.slot(), s.identity(), s.count(), stateId, tick));
        clicksPerIdentity.merge(s.identity(), 1, Integer::sum);
        lastClickTick = tick;
        sent++;
    }

    int clickCount() {
        return clicks.size();
    }

    private boolean doneAt(Stack s) {
        Click c = clicks.get(s.slot());
        return c != null && c.identity.equals(s.identity());
    }

    /**
     * Call every tick with the menu's state id and his ping in ticks. A change after a click means the server has answered
     * it, but only once the click is a round trip old: until then the change can be an earlier click's answer.
     */
    void observe(int stateId, int tick, int pingTicks) {
        if (lastStateId == null || stateId != lastStateId) {
            lastStateId = stateId;
            lastStateChangeTick = tick;
        }
        int age = Math.min(pingTicks + ANSWER_SLACK_TICKS, ANSWER_TIMEOUT_TICKS - 1);
        for (Click c : clicks.values()) {
            if (stateId != c.stateId && tick - c.tick >= age) {
                c.answered = true;
            }
        }
    }

    /**
     * True once every click has been answered (or has waited {@link #ANSWER_TIMEOUT_TICKS}) and the menu has been quiet for {@link #QUIET_TICKS}:
     * one update can arrive for an earlier click after a later one went out. No click is sent while this is awaited.
     */
    boolean settled(int tick) {
        boolean timedOut = false;
        for (Click c : clicks.values()) {
            if (!c.answered) {
                if (tick - c.tick < ANSWER_TIMEOUT_TICKS) {
                    return false;
                }
                timedOut = true;
            }
        }
        return clicks.isEmpty() || timedOut || tick - lastStateChangeTick >= QUIET_TICKS
                || tick - lastClickTick >= ANSWER_TIMEOUT_TICKS; // a menu that never goes quiet
    }

    /**
     * One line per stack left that the visit did not sell, with the reason; also counts what sold. Stacks of an identity on neither list fold into one "not on the sell list" line.
     */
    List<String> report(List<Stack> stacks, Lists lists, int tick) {
        List<String> lines = new ArrayList<>();
        Map<Integer, Stack> bySlot = new HashMap<>();
        for (Stack s : stacks) {
            bySlot.put(s.slot(), s);
        }
        int sold = 0;
        for (Click c : clicks.values()) {
            Stack now = bySlot.get(c.slot);
            boolean stillThere = now != null && c.identity.equals(now.identity()) && now.count() >= c.count;
            if (!stillThere && c.answered) {
                sold++;
            } else if (!stillThere) {
                // Gone only in the client's own guess of the click: a refused one is put back by the server's answer.
                lines.add("slot " + c.slot + " " + c.identity + " x" + c.count + ": not known - clicked, and the visit ended before the server answered");
            } else if (c.answered) {
                lines.add("slot " + c.slot + " " + c.identity + " x" + c.count + ": refused - clicked, the server answered and the stack is still there");
            } else {
                lines.add("slot " + c.slot + " " + c.identity + " x" + c.count + ": timed out - clicked, no answer from the server in "
                        + Math.max(0, tick - c.tick) + " ticks");
            }
        }
        List<String> notListed = new ArrayList<>();
        for (Stack s : stacks) {
            if (clicks.containsKey(s.slot()) && clicks.get(s.slot()).identity.equals(s.identity())) {
                continue; // reported above
            }
            if (s.identity() == null) {
                lines.add("slot " + s.slot() + ": not clicked - no identity could be read from the item");
            } else if (lists.onNever(s.identity())) {
                lines.add("slot " + s.slot() + " " + s.identity() + " x" + s.count() + ": not clicked - on the never-sell list"
                        + (lists.onSell(s.identity()) ? " (also on the sell list; never-sell wins)" : ""));
            } else if (!lists.onSell(s.identity())) {
                notListed.add(s.identity() + "@" + s.slot());
            } else if (retriesBySlot.containsKey(s.slot())) {
                lines.add("slot " + s.slot() + " " + s.identity() + " x" + s.count() + ": refused - clicked "
                        + retriesBySlot.get(s.slot()) + " time(s) and put back by the server each time");
            } else {
                int n = clicksPerIdentity.getOrDefault(s.identity(), 0);
                // Only a stack next() held back for its identity's cap is a moved one; any other was simply not reached.
                lines.add("slot " + s.slot() + " " + s.identity() + " x" + s.count() + (n > 0 && n >= mostSeen.getOrDefault(s.identity(), 0)
                        ? ": not clicked - on the sell list, but " + s.identity() + " was already clicked " + n
                                + " time(s), as many as stacks were seen (a moved stack, not a sold one)"
                        : ": not clicked - on the sell list, but the visit ended before it was reached"));
            }
        }
        if (!notListed.isEmpty()) {
            lines.add(notListed.size() + " stack(s) not on the sell list: " + String.join(", ", notListed));
        }
        lines.add(0, "visit result: " + sent + " click(s) on " + clicks.size() + " stack(s), " + sold + " sold");
        return lines;
    }
}
