package com.killer560.hub.puzzlesolvers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the Quiz itself has shown on one server since that server's last update. Oruo always offers the right answer, so an option that was
 * missing from another round of the same question is wrong, and so is one he called wrong. Kept in the learned answers' file.
 */
final class QuizFacts {

    static final QuizFacts MAIN = new QuizFacts("main");
    static final QuizFacts ALPHA = new QuizFacts("alpha");
    private static final int MAX = 200;
    /** Alpha updates every few days and never says so: what it showed counts for this long. */
    private static final long ALPHA_MS = 24 * 3_600_000L;

    private final String server;
    /** Main: the update its join message names. Alpha: when the first of these facts came, in ms. */
    private String since = "";
    /** Question to the options that can still be right, for a question with one answer. */
    private final Map<String, Set<String>> left = new LinkedHashMap<>();
    /** Question to the options called wrong, for a question with several right answers (Which of these ...). */
    private final Map<String, Set<String>> wrong = new LinkedHashMap<>();
    /** Question to every option he called wrong, kept past an update and alpha's day: a guess takes another one. */
    private final Map<String, Set<String>> missed = new LinkedHashMap<>();

    private QuizFacts(String server) {
        this.server = server;
    }

    static QuizFacts of(boolean alpha) { return alpha ? ALPHA : MAIN; }

    /** The server names its latest update; another one than before may have changed any count. True when it is another one. */
    boolean update(String name) {
        if (name.equals(since)) return false;
        since = name;
        left.clear();
        wrong.clear();
        return true;
    }

    /** Whether the answer table was checked for the update this server runs. Never known on alpha. */
    boolean checked() { return this == MAIN && (since.isEmpty() || since.equals(QuizAnswers.checkedFor())); }

    /** The offered options that can still be right. */
    List<String> narrow(String question, List<String> options) {
        List<String> can = new ArrayList<>(options);
        if (this == ALPHA) {
            long now = System.currentTimeMillis();
            if (!since.matches("\\d{1,18}") || now - Long.parseLong(since) > ALPHA_MS) update(String.valueOf(now));
        }
        if (!oneAnswer(question)) {
            can.removeAll(wrong.getOrDefault(question, Set.of()));
            return can;
        }
        Set<String> before = left.get(question);
        if (before != null) can.retainAll(before);
        // Nothing the earlier rounds left is offered any more: the answer changed without a word.
        if (can.isEmpty()) can.addAll(options);
        keep(left, question, can);
        return can;
    }

    /** The options a guess picks from: those never called wrong, or all of them when each was (so those calls are out of date). */
    List<String> unmissed(String question, List<String> options) {
        Set<String> called = missed.getOrDefault(question, Set.of());
        List<String> open = options.stream().filter(o -> !called.contains(o)).toList();
        return open.isEmpty() ? options : open;
    }

    void right(String question, String answer) {
        if (missed.containsKey(question)) missed.get(question).remove(answer);
        if (oneAnswer(question)) keep(left, question, List.of(answer));
        else if (wrong.containsKey(question)) wrong.get(question).remove(answer);
    }

    /** @param offered the three options it was one of */
    void wrong(String question, String answer, List<String> offered) {
        Set<String> called = new LinkedHashSet<>(missed.getOrDefault(question, Set.of()));
        called.add(answer);
        keep(missed, question, called);
        Set<String> texts = (oneAnswer(question) ? left : wrong).computeIfAbsent(question, k -> new LinkedHashSet<>());
        if (!oneAnswer(question)) {
            texts.add(answer);
            return;
        }
        texts.remove(answer);
        // It was all the earlier rounds had left, so those are out of date: one of the two others is right.
        if (texts.isEmpty()) texts.addAll(offered);
        texts.remove(answer);
    }

    static boolean oneAnswer(String question) { return !question.startsWith("Which of these"); }

    private static void keep(Map<String, Set<String>> map, String question, Collection<String> texts) {
        map.put(question, new LinkedHashSet<>(texts));
        if (map.size() > MAX) map.remove(map.keySet().iterator().next());
    }

    void write(StringBuilder out) {
        out.append("#since\t").append(server).append('\t').append(since).append('\n');
        left.forEach((q, a) -> line(out, "#left\t", q, a));
        wrong.forEach((q, a) -> line(out, "#wrong\t", q, a));
        missed.forEach((q, a) -> line(out, "#missed\t", q, a));
    }

    private void line(StringBuilder out, String tag, String question, Set<String> texts) {
        out.append(tag).append(server).append('\t').append(question).append('\t').append(String.join("\t", texts)).append('\n');
    }

    /** Takes one line of {@link #write}; false for any other line. */
    static boolean read(String line) {
        String[] f = line.split("\t");
        if (f.length < 3 || !f[0].equals("#since") && !f[0].equals("#left") && !f[0].equals("#wrong")
                && !f[0].equals("#missed")) return false;
        QuizFacts facts = of("alpha".equals(f[1]));
        if (f[0].equals("#since")) facts.since = f[2];
        else keep(f[0].equals("#left") ? facts.left : f[0].equals("#wrong") ? facts.wrong : facts.missed, f[2], Arrays.asList(f).subList(3, f.length));
        return true;
    }
}
