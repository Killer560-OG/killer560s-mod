package com.killer560.hub.phonelink;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** How good the picture was that one phone got, for the log: looked at every {@link #STEP_S} seconds, told about once a minute and at the end. */
final class PhoneQuality {

    static final int STEP_S = 5;
    private static final int SAMPLES_A_LINE = 12, MOST = 20_000;
    /** Seconds of picture after which the estimate is told by itself: does it climb, or is that all there is? */
    private static final int[] EARLY = {5, 10, 30};

    private enum What { PIXELS, FPS, SENT, ROOM, TRIP, LOST, QP }

    private static final class Span {
        private final Map<What, List<Double>> all = new EnumMap<>(What.class);
        private final Map<String, Integer> reasons = new TreeMap<>();
        private int samples;

        private void add(What w, double v) { all.computeIfAbsent(w, k -> new ArrayList<>()).add(v); }

        /** The middle one, or the one a share of the way up. */
        private double at(What w, double share) {
            List<Double> l = all.getOrDefault(w, List.of()).stream().sorted().toList();
            return l.isEmpty() ? Double.NaN : l.get((int) Math.round((l.size() - 1) * share));
        }

        private String size(double share) {
            double p = at(What.PIXELS, share);
            return Double.isNaN(p) ? "?" : (long) p / 100_000 + "x" + (long) p % 100_000;
        }

        private String text() {
            return String.format(Locale.ROOT, "picture %s typical, %s smallest; %.0f fps typical, %.0f lowest; sent %.0f kbit/s typical, %.0f lowest; room for %.0f typical, %.0f lowest; "
                            + "round trip %.0f ms typical, %.0f worst; lost %.1f%% typical, %.1f%% worst; coarseness %.0f of 51 typical, %.0f worst; held back by %s",
                    size(0.5), size(0), at(What.FPS, 0.5), at(What.FPS, 0), at(What.SENT, 0.5), at(What.SENT, 0), at(What.ROOM, 0.5), at(What.ROOM, 0),
                    at(What.TRIP, 0.5), at(What.TRIP, 1), at(What.LOST, 0.5), at(What.LOST, 1), at(What.QP, 0.5), at(What.QP, 1), reasons).replace("NaN", "?");
        }
    }

    private final long since = System.nanoTime();
    private final Span whole = new Span();
    private Span minute = new Span();
    private Map<String, Object> before;
    private long beforeAt;
    private boolean ended;
    private String codec = "-";
    private final double[] early = {Double.NaN, Double.NaN, Double.NaN};
    private long watchedSince;
    private double highest = Double.NaN;

    /** The estimate now, in kbit/s; asked for twice a second while the phone watches. */
    synchronized void room(double kbit) {
        long now = System.nanoTime();
        if (watchedSince == 0) watchedSince = now;
        highest = Double.isNaN(highest) ? kbit : Math.max(highest, kbit);
        for (int i = 0; i < EARLY.length; i++) {
            if (Double.isNaN(early[i]) && now - watchedSince >= EARLY[i] * 1_000_000_000L) early[i] = kbit;
        }
    }

    private String climb() {
        return "; " + codec + String.format(Locale.ROOT, "; room after 5/10/30 s of picture %.0f/%.0f/%.0f, highest %.0f", early[0], early[1], early[2], highest).replace("NaN", "-");
    }

    private static double number(Map<String, Object> m, String k) { return m.get(k) instanceof Number n ? n.doubleValue() : Double.NaN; }

    /** One look at the library's numbers. @return a line for the log once a minute, else null */
    synchronized String look(Map<String, Object> now, boolean watched) {
        long at = System.nanoTime();
        Map<String, Object> then = before;
        double s = (at - beforeAt) / 1e9;
        before = watched ? now : null;
        beforeAt = at;
        codec = String.valueOf(now.get("mimeType")).replace("video/", "");
        if (!watched || then == null || ended || whole.samples >= MOST) return null;
        double frames = number(now, "framesEncoded") - number(then, "framesEncoded"), packets = number(now, "packetsSent") - number(then, "packetsSent");
        for (Span p : new Span[]{whole, minute}) {
            p.samples++;
            add(p, What.PIXELS, number(now, "frameWidth") * 100_000 + number(now, "frameHeight"));
            add(p, What.FPS, frames / s);
            add(p, What.SENT, (number(now, "bytesSent") - number(then, "bytesSent")) * 8 / 1000 / s);
            add(p, What.ROOM, number(now, "availableOutgoingBitrate") / 1000);
            add(p, What.TRIP, number(now, "currentRoundTripTime") * 1000);
            add(p, What.LOST, packets > 0 ? Math.clamp(100 * (number(now, "packetsLost") - number(then, "packetsLost")) / packets, 0, 100) : Double.NaN);
            add(p, What.QP, frames > 0 ? (number(now, "qpSum") - number(then, "qpSum")) / frames : Double.NaN);
            p.reasons.merge(String.valueOf(now.get("qualityLimitationReason")).toLowerCase(Locale.ROOT), 1, Integer::sum);
        }
        if (minute.samples < SAMPLES_A_LINE) return null;
        String said = minute.text();
        minute = new Span();
        return said;
    }

    private static void add(Span p, What w, double v) {
        if (!Double.isNaN(v)) p.add(w, v);
    }

    /** The line for the end, once; null after that. */
    synchronized String end() {
        if (ended) return null;
        ended = true;
        return "after " + (System.nanoTime() - since) / 1_000_000_000 + " s; " + (whole.samples == 0 ? "no picture, or only for a moment" : whole.samples * STEP_S + " s of picture: " + whole.text()) + climb();
    }
}
