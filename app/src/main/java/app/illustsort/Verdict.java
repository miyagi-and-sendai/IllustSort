package app.illustsort;

final class Verdict {
    final String label, hint, detail, example;
    final boolean manual, done;
    java.util.Map<String,Float> scores=java.util.Collections.emptyMap();
    Verdict(String label, String hint, String detail, String example, boolean manual, boolean done) {
        this.label = label;
        this.hint = hint;
        this.detail = detail;
        this.example = example;
        this.manual = manual;
        this.done = done;
    }
    Verdict(String label, String hint, String detail, String example) {
        this(label, hint, detail, example, false, false);
    }
    static final String UNREADABLE="사진을 읽지 못했어요. 파일이 손상되었거나 지원하지 않는 형식일 수 있어요.";
    /** Recorded, so that one broken file does not restart every periodic pass. */
    static Verdict unreadable() { return new Verdict(Rules.CHECK, "", UNREADABLE, ""); }
    /** Neither a choice of the user nor a deferred move. */
    boolean recheckable() { return !done && !manual && label.equals(Rules.CHECK); }
    static Verdict skip(String why) { return new Verdict(Rules.SKIP, "", why, ""); }
    Verdict change(String chosen) {
        return new Verdict(chosen, hint, detail, example, true, false);
    }
    Verdict finished() { return new Verdict(label, hint, detail, example, manual, true); }
    boolean ready() { return !done && !label.equals(Rules.CHECK) && !label.equals(Rules.SKIP); }
}
