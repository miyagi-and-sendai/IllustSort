package app.illustsort;

import java.util.LinkedHashSet;
import java.util.Set;

/** A group still awaiting an album never includes photos already staged for transfer. */
final class ReviewSelection {
    final Set<String> transfers=new LinkedHashSet<>();
    final Set<String> group=new LinkedHashSet<>();

    static boolean reviewTab(String key) {
        return Rules.CHECK.equals(key) || Rules.SKIP.equals(key);
    }
    boolean grouping() { return !group.isEmpty(); }
    Set<String> current() { return grouping()?group:transfers; }
    void toggle(String id,boolean ready) {
        Set<String> target=ready?transfers:group;
        if (!target.remove(id)) target.add(id);
    }
    void assigned(String id,String label) {
        group.remove(id);
        if (reviewTab(label)) transfers.remove(id);
        else transfers.add(id);
    }
    void clear() { transfers.clear(); group.clear(); }
}
