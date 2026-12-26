package com.killer560.hub.util;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.appender.AbstractOutputStreamAppender;
import org.apache.logging.log4j.core.config.AppenderControl;
import org.apache.logging.log4j.core.config.AppenderRef;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Whoever writes latest.log waits for the disk, and a write that hangs holds the file's lock against every other thread that logs. So
 * what the root logger writes to a stream (latest.log, the console) is written by one thread, in order: the game's own lines too.
 */
public final class LogQueue extends AbstractAppender {

    private static final ThreadPoolExecutor WRITER = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(20_000), r -> {
                Thread t = new Thread(r, "killer560smod-log");
                t.setDaemon(true);
                return t;
            }, new ThreadPoolExecutor.CallerRunsPolicy());

    /** Write on the calling thread: the game is closing, or a test reads each line the moment it is logged. */
    private static volatile boolean inline = Boolean.getBoolean("killer560.test.logInline");

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(LogQueue::close, "killer560smod-log-exit"));
    }

    private static final String NAME = "killer560smod-log-queue";

    private final List<AppenderControl> to = new CopyOnWriteArrayList<>();

    private LogQueue() {
        super(NAME, null, null, true, Property.EMPTY_ARRAY);
    }

    private void take(LoggerConfig root) {
        for (Appender a : root.getAppenders().values()) {
            if (!(a instanceof AbstractOutputStreamAppender<?>)) continue;
            AppenderRef ref = root.getAppenderRefs().stream().filter(r -> a.getName().equals(r.getRef())).findFirst().orElse(null);
            to.add(new AppenderControl(a, ref == null ? null : ref.getLevel(), ref == null ? null : ref.getFilter()));
        }
    }

    /** Takes over the root logger's stream appenders; run again, it takes those added since (a second queue of this name is refused). */
    public static void install() {
        LoggerConfig root = ((LoggerContext) LogManager.getContext(false)).getConfiguration().getRootLogger();
        LogQueue queue = root.getAppenders().get(NAME) instanceof LogQueue installed ? installed : new LogQueue();
        queue.take(root);
        if (!queue.isStarted()) {
            queue.start();
            root.addAppender(queue, null, null);
        }
        for (AppenderControl a : queue.to) root.removeAppender(a.getAppenderName());
    }

    @Override
    public void append(LogEvent event) {
        if (inline) {
            write(event);
            return;
        }
        LogEvent kept = Log4jLogEvent.createMemento(event, false);
        kept.getMessage().getFormattedMessage(); // now: an argument can change before the writer gets to it
        WRITER.execute(() -> write(kept));
        if (event.getLevel().isMoreSpecificThan(Level.ERROR)) drain();
    }

    private void write(LogEvent event) {
        for (AppenderControl a : to) a.callAppender(event);
    }

    /** Waits for every queued line to reach the log (a crash report, a bug report and an ERROR need them there). */
    public static void drain() {
        try {
            WRITER.submit(() -> { }).get(4, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
    }

    /** From here on every line is written by its caller. */
    public static void close() {
        inline = true;
        drain();
    }
}
