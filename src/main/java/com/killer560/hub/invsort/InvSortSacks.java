package com.killer560.hub.invsort;

import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SackCommands;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fetch Missing From Sacks: every item the layout needs that no storage page held is asked for with
 * {@code /gfs <item_id> <amount>}, one at a time through {@link SackCommands} (Skyblock only, waits for the reply, stops on
 * unknown-command). Staged: what storage cannot supply is known before it starts, so those asks go first, at least 1 s apart
 * and only between storage menus; after storage the inventory is recounted and only what is still short is asked.
 */
final class InvSortSacks {

    private static final Logger LOGGER = ModLog.get("killer560smod-invsort");
    private static final Pattern MOVED = Pattern.compile("^Moved ([\\d,]+) .+ from your Sacks to your inventory\\.$");
    private static final Pattern NONE = Pattern.compile("^You have no .+ in your Sacks!$");
    private static final Pattern FULL = Pattern.compile("^Your inventory is full!$");
    /** Only plain item ids go to /gfs: a rune or attribute id never names a sack item. */
    private static final Pattern PLAIN_ID = Pattern.compile("[A-Z0-9_]+");

    private static final int MAX_TRIES = 5;

    private static InvSortSacks active;

    private record Ask(String id, int amount) {
    }

    /** A reply is trusted to have its inventory update behind it this long after it (a recount before could ask again). */
    private static final long SETTLE_MS = 300;

    private final InventoryLayout layout;
    private final Deque<Ask> todo = new ArrayDeque<>();
    private final Set<String> missing = new LinkedHashSet<>();
    /** Ids whose ask came back empty or only partly filled: the sacks are out of them, so the recount never asks again. */
    private final Set<String> spent = new HashSet<>();
    private Ask sent;
    private int movedNow = -1;
    private boolean noneNow;
    private boolean cooldownNow;
    private int tries;
    private long retryAtMs;
    private long repliedAtMs;
    private boolean fullNow;
    private boolean full;
    private boolean recounted;
    private int fetched;

    /**
     * @param asks item id to how many to fetch: during the storage visits, what storage cannot supply (known before it
     *             starts); with {@link #tick} after storage the asks are recounted from the real inventory first
     */
    InvSortSacks(InventoryLayout layout, Map<String, Integer> asks) {
        this.layout = layout;
        queue(asks);
        active = this;
    }

    private void queue(Map<String, Integer> asks) {
        for (Map.Entry<String, Integer> e : asks.entrySet()) {
            if (PLAIN_ID.matcher(e.getKey()).matches()) {
                todo.add(new Ask(e.getKey(), e.getValue()));
            } else {
                missing.add(e.getKey());
            }
        }
    }

    /**
     * What the layout still lacks: per item id, the amounts its slots want (the amount saved with the layout, 1 for a
     * layout saved before amounts were kept) minus what the inventory holds now, storage's items included. Items the
     * storage covered in full are absent, one it covered partly keeps only the shortfall.
     */
    static Map<String, Integer> shortfall(InventoryLayout layout, net.minecraft.world.entity.player.Inventory inv) {
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        lacking(layout, inv).forEach((key, n) -> out.merge(InvSortMatch.id(key).toUpperCase(Locale.ROOT), n, Integer::sum));
        return out;
    }

    /** Per want key (exact or id only): how many the layout wants minus what the inventory holds; short keys only. */
    static Map<String, Integer> lacking(InventoryLayout layout, net.minecraft.world.entity.player.Inventory inv) {
        Map<String, Integer> out = new java.util.LinkedHashMap<>();
        Map<String, Integer> wanted = new java.util.LinkedHashMap<>();
        layout.wants().forEach((slot, key) -> wanted.merge(key, layout.counts().getOrDefault(slot, 1), Integer::sum));
        for (Map.Entry<String, Integer> w : wanted.entrySet()) {
            int held = 0;
            for (int i = 0; i < 36; i++) {
                var stack = inv.getItem(i);
                if (!stack.isEmpty() && InvSortMatch.matches(stack, w.getKey())) {
                    held += stack.getCount();
                }
            }
            if (w.getValue() > held) {
                out.put(w.getKey(), w.getValue() - held);
            }
        }
        return out;
    }

    static void register() {
        ChatObserver.subscribe(m -> {
            InvSortSacks s = active;
            if (s != null && s.sent != null) {
                s.onChat(ChatObserver.strip(m));
            }
        });
    }

    private void onChat(String plain) {
        Matcher m = MOVED.matcher(plain);
        if (SackCommands.isCooldown(plain)) {
            cooldownNow = true;
        } else if (m.matches()) {
            movedNow = Integer.parseInt(m.group(1).replace(",", ""));
        } else if (NONE.matcher(plain).matches()) {
            noneNow = true;
        } else if (FULL.matcher(plain).matches()) {
            fullNow = true;
        } else {
            return;
        }
        SackCommands.answered();
    }

    /** Items found in neither storage nor the sacks. */
    java.util.Collection<String> missing() {
        return missing;
    }

    int fetched() {
        return fetched;
    }

    void release() {
        if (active == this) {
            active = null;
        }
    }

    /**
     * Reads the answer to the last /gfs, if one came.
     * @return true while the answer is still awaited (or a refused ask waits to be sent again)
     */
    private boolean settle() {
        if (sent == null) {
            return false;
        }
        if (SackCommands.awaiting() && movedNow < 0 && !noneNow && !fullNow && !cooldownNow) {
            return true;
        }
        if (cooldownNow && movedNow < 0 && !noneNow && !fullNow && tries < MAX_TRIES) {
            // Hypixel refused it ("on cooldown"): nothing was looked up, so ask the same thing again after the gap.
            LOGGER.info("[InvSort] /gfs {} {} refused (cooldown), asking again in 1 s (try {})", sent.id(), sent.amount(), ++tries);
            retryAtMs = System.currentTimeMillis() + 1000;
            todo.addFirst(sent);
            sent = null;
            cooldownNow = false;
            return true;
        }
        tries = 0;
        cooldownNow = false;
        if (movedNow > 0) {
            fetched++;
        } else {
            missing.add(sent.id());
        }
        if (movedNow < sent.amount()) {
            spent.add(sent.id());
        }
        LOGGER.info("[InvSort] /gfs {} {}: moved {}, none {}, full {}", sent.id(), sent.amount(), movedNow, noneNow, fullNow);
        full |= fullNow;
        repliedAtMs = System.currentTimeMillis();
        sent = null;
        movedNow = -1;
        noneNow = false;
        fullNow = false;
        return false;
    }

    /** Sends the next ask if the gap and the reply wait allow it. @return true when a /gfs went out this call */
    private boolean sendNext(Minecraft client, boolean mayAct) {
        if (todo.isEmpty() || !mayAct || System.currentTimeMillis() < retryAtMs) {
            return false;
        }
        Ask next = todo.peek();
        if (!SackCommands.sendPaced(client, next.id().toLowerCase(Locale.ROOT) + " " + next.amount())) {
            if (!SackCommands.available(client)) { // not Skyblock, or an unknown-command reply: nothing more to ask
                todo.forEach(a -> missing.add(a.id()));
                todo.clear();
            }
            return false;
        }
        sent = todo.poll();
        return true;
    }

    /** During the storage visits: handles a reply and sends the next early ask. @return true when a /gfs went out now */
    boolean pump(Minecraft client, boolean mayAct) {
        return !settle() && sendNext(client, mayAct);
    }

    /** After storage, one step. @return true when everything was asked (or it had to give up). */
    boolean tick(Minecraft client, boolean mayAct) {
        if (settle()) {
            return false;
        }
        if (!recounted) {
            if (System.currentTimeMillis() - repliedAtMs < SETTLE_MS) {
                return false;
            }
            recounted = true;
            // The real inventory decides now: storage's stacks and every early reply are in it, so nothing it just got is asked again.
            todo.clear();
            Map<String, Integer> now = shortfall(layout, client.player.getInventory());
            now.keySet().removeAll(spent);
            queue(now);
        }
        if (full) {
            todo.forEach(a -> missing.add(a.id()));
            todo.clear();
        }
        if (todo.isEmpty()) {
            return true;
        }
        sendNext(client, mayAct);
        return false;
    }
}
