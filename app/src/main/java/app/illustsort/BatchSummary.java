package app.illustsort;

import java.util.ArrayList;
import java.util.List;

/** Counts refer to this pass only, never the backlog, the filenames or the album titles. */
final class BatchSummary {
    static final String REVIEW="review", CANDIDATES="candidates", HISTORY="history";
    private int moved,review,suggestions;

    void add(Verdict result) {
        if (Rules.SKIP.equals(result.label)) return;
        if (result.done) moved++;
        else if (result.ready()) suggestions++;
        else review++;
    }
    int moved() { return moved; }
    boolean empty() { return moved+review+suggestions==0; }
    String destination() { return review>0 ? REVIEW : suggestions>0 ? CANDIDATES : HISTORY; }
    String description() {
        List<String> parts=new ArrayList<>();
        if (moved>0) parts.add(moved+"장 이동");
        if (suggestions>0) parts.add(suggestions+"장 추천");
        if (review>0) parts.add(review+"장 확인 필요");
        return String.join("  ·  ",parts);
    }
}
