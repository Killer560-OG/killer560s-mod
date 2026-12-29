package com.killer560.hub.util;

import org.slf4j.Logger;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * One shared price download that repeats only while something uses it: a feature that is switched on, on Skyblock
 * ({@link #neededBy}), or a menu that read it in the last {@link #USED_MS} ({@link #used}). With neither, nothing is
 * fetched; the last answer stays readable (until {@link #whenIdle} drops it), and the next user gets a new one within
 * {@link #CHECK_SECONDS} when it is old.
 */
public final class FeedLoop {

    private static final Logger LOGGER = ModLog.get("killer560smod-feeds");
    private static final long USED_MS = 15 * 60_000L;
    private static final long CHECK_SECONDS = 5;
    /** One timer for every feed: a check reads a few switches. */
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-feeds");
        t.setDaemon(true);
        return t;
    });

    private final String name;
    private final LongSupplier periodMs;
    private final LongSupplier lastEndMs;
    private final Runnable fetch;
    private final Map<String, BooleanSupplier> features = new ConcurrentHashMap<>();
    private final List<Runnable> drops = new CopyOnWriteArrayList<>();
    private final AtomicBoolean started = new AtomicBoolean();
    private volatile long usedAtMs;
    /** When something last used the feed; 0 once {@link #drops} ran. Timer thread only, like {@link #logged}. */
    private long neededAtMs;
    private String logged = "";

    /**
     * @param lastEndMs when the last fetch ended, failed or not (0: never): the next is due {@code periodMs} later
     * @param fetch     starts one and returns; does nothing while one runs
     */
    public FeedLoop(String name, LongSupplier periodMs, LongSupplier lastEndMs, Runnable fetch) {
        this.name = name;
        this.periodMs = periodMs;
        this.lastEndMs = lastEndMs;
        this.fetch = fetch;
    }

    /** {@code feature} reads this feed whenever {@code on} is true. Called once, from the feature's own registration. */
    public void neededBy(String feature, BooleanSupplier on) {
        features.put(feature, on);
        start();
    }

    /** A menu or screen reads the feed now, whatever is switched on. Cheap enough to call on every draw; any thread. */
    public void used() {
        boolean idle = !usedLately();
        usedAtMs = System.currentTimeMillis();
        if (idle) {
            start();
            TIMER.execute(this::check);
        }
    }

    /** {@code drop} throws the last answer away, for a feed whose old prices something would act on: it runs once when
     *  nothing has used the feed, and nothing was fetched, for {@link #USED_MS}. */
    public void whenIdle(Runnable drop) {
        drops.add(drop);
    }

    private boolean usedLately() {
        return System.currentTimeMillis() - usedAtMs <= USED_MS;
    }

    /** Everything that needs the feed now, for the log; empty when nothing does. */
    public String users() {
        StringBuilder out = new StringBuilder();
        if (SkyblockGate.isOnSkyblock()) {
            features.forEach((feature, on) -> {
                if (on.getAsBoolean()) {
                    out.append(out.isEmpty() ? "" : ", ").append(feature);
                }
            });
        }
        if (usedLately()) {
            out.append(out.isEmpty() ? "" : ", ").append("an open menu");
        }
        return out.toString();
    }

    private void start() {
        if (started.compareAndSet(false, true)) {
            TIMER.scheduleWithFixedDelay(this::check, CHECK_SECONDS, CHECK_SECONDS, TimeUnit.SECONDS);
        }
    }

    private void check() {
        try {
            boolean settled = JoinDefer.settled(); // asked every time, so a world is known to have settled when a user turns up
            String users = users();
            if (!users.equals(logged)) {
                LOGGER.info("[Feeds] {}: {}", name, users.isEmpty() ? "nothing uses it, paused" : "used by " + users);
                logged = users;
            }
            long now = System.currentTimeMillis();
            long age = now - lastEndMs.getAsLong();
            if (!users.isEmpty()) {
                neededAtMs = now;
                if (age >= periodMs.getAsLong() && (settled || usedLately() && JoinDefer.noWorld())) {
                    fetch.run();
                }
            } else if (neededAtMs != 0 && now - neededAtMs > USED_MS && age > USED_MS) {
                neededAtMs = 0;
                drops.forEach(Runnable::run);
            }
        } catch (Throwable t) { // a throw would end the schedule
            LOGGER.error("[Feeds] {} check failed", name, t);
        }
    }
}
