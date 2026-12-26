package app.illustsort;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** User labels and derived feature blobs have separate lifetimes. A photo gets one vote. */
final class Examples {
    static final int OMIT=-1, ASSIGNED=0, PICKED=1, MAX=128;
    /** Assigned by the app together with a similar picture. Keeps its vector but never teaches. */
    static final int TOGETHER=-2;
    static int kind(Verdict choice) {
        return !choice.ready()?OMIT:choice.together()?TOGETHER:ASSIGNED;
    }
    /** Enough for a first answer. Only albums that need more go on to MAX. */
    static final int FIRST=16;
    static final class Mark {
        final String stamp,label;
        final int kind;
        Mark(String stamp,String label,int kind) { this.stamp=stamp;this.label=label;this.kind=kind; }
    }
    final Map<String,Mark> marks=new LinkedHashMap<>();
    final Map<String,String> cache=new HashMap<>();
    final Map<String,Photo> personal=new LinkedHashMap<>(), active=new LinkedHashMap<>();
    private static final int RECENT=6;
    private final Map<String,String> activeLabels=new HashMap<>();
    private final Map<String,List<Photo>> albums=new LinkedHashMap<>();
    /** Chosen but not analysed yet. A review of the first ones decides whether they are needed. */
    final Map<String,List<Photo>> waiting=new LinkedHashMap<>();
    int missing;
    /** Per album: examples in use, and first ones not analysed yet. */
    private final Map<String,Integer> ready=new HashMap<>(), unread=new HashMap<>();
    /** Examples in use now, and how many there will be once everything planned is read. */
    int[] progress(String label,java.util.Set<String> weak) {
        int now=ready.getOrDefault(label,0), all=now+unread.getOrDefault(label,0);
        if (weak!=null && weak.contains(label)) all+=waiting.getOrDefault(label,List.of()).size();
        return new int[]{now,all};
    }

    Mark locate(Photo photo,Move move) {
        Mark mark=marks.get(photo.key);
        if (mark==null) return null;
        // Older versions stored the pre-move fingerprint. Require a matching manual move.
        if (!mark.stamp.equals(photo.fingerprint()) && !((mark.kind==ASSIGNED || mark.kind==TOGETHER) &&
                move!=null && !move.automatic && move.matches(photo))) return null;
        if (mark.kind>=0) personal.put(photo.key,photo);
        return mark;
    }
    void album(Photo p) { albums.computeIfAbsent(p.album(),k->new ArrayList<>()).add(p); }
    String label(Photo p) { return personal.containsKey(p.key)?marks.get(p.key).label:p.album(); }

    String activeLabel(Photo p) { return activeLabels.getOrDefault(p.key,p.album()); }

    static int limit(int labels,int budget) {
        return Math.max(1,Math.min(MAX,budget/Math.max(1,labels)));
    }
    static <T> List<T> sample(List<T> pinned,List<T> manual,List<T> normal,int limit) {
        return sample(pinned,manual,normal,limit,item->false);
    }
    static <T> List<T> sample(List<T> pinned,List<T> manual,List<T> normal,int limit,
                              java.util.function.Predicate<T> cached) {
        List<T> out=new ArrayList<>(limit);
        for (List<T> group:List.of(pinned,manual))
            out.addAll(group.subList(0,Math.min(group.size(),limit-out.size())));
        int remaining=limit-out.size();
        if (normal.size()<=remaining) { out.addAll(normal); return out; }
        // Preserve existing representatives when a slot changes. Resampling an entire
        // large album after each confirmation would waste nearly all of its cache.
        int recent=Math.min(RECENT,remaining);
        out.addAll(normal.subList(0,recent));
        if (out.size()==limit) return out;
        List<T> unseen=new ArrayList<>();
        for (int i=recent;i<normal.size();i++) {
            T item=normal.get(i);
            if (cached.test(item)) out.add(item); else unseen.add(item);
            if (out.size()==limit) return out;
        }
        remaining=limit-out.size();
        if (remaining==1) out.add(unseen.get(unseen.size()-1));
        else out.addAll(Rules.sample(unseen,remaining));
        return out;
    }
    /** The user's own examples, the newest pictures and finished work always count. */
    static <T> List<T> later(List<T> chosen,int kept,java.util.function.Predicate<T> cached) {
        List<T> open=new ArrayList<>();
        int ready=0;
        for (int i=0;i<chosen.size();i++)
            if (i<kept || cached.test(chosen.get(i))) ready++; else open.add(chosen.get(i));
        int more=Math.min(open.size(),Math.max(0,FIRST-ready));
        if (more>0) open.removeAll(new java.util.HashSet<>(Rules.sample(open,more)));
        return open;
    }
    private boolean cached(Photo photo) { return photo.fingerprint().equals(cache.get(photo.key)); }
    void prepare(Set<String> labels) {
        Map<String,List<Photo>> pins=new HashMap<>(),direct=new HashMap<>();
        // Database order is newest confirmation first, independent of the date of capture.
        for (Map.Entry<String,Mark> e:marks.entrySet()) {
            Photo p=personal.get(e.getKey());
            Mark m=e.getValue();
            if (p!=null && labels.contains(m.label))
                (m.kind==PICKED?pins:direct).computeIfAbsent(m.label,k->new ArrayList<>()).add(p);
        }
        // At most 48 MiB of 2x768 float vectors, or one fifth of a small Java heap.
        int budget=(int)Math.min(8192L,Runtime.getRuntime().maxMemory()/(5L*Engine.FEATURE_BYTES));
        int cap=limit(labels.size(),budget);
        for (String label:labels) {
            List<Photo> chosen=sample(pins.getOrDefault(label,List.of()),direct.getOrDefault(label,List.of()),
                    albums.getOrDefault(label,List.of()),cap,this::cached);
            int kept=Math.min(chosen.size(),pins.getOrDefault(label,List.of()).size()+direct.getOrDefault(label,List.of()).size()+RECENT);
            List<Photo> later=later(chosen,kept,this::cached);
            if (!later.isEmpty()) waiting.put(label,later);
            Set<Photo> skipped=new java.util.HashSet<>(later);
            for (Photo p:chosen) {
                if (skipped.contains(p)) continue;
                active.put(p.key,p);
                activeLabels.put(p.key,label);
                if (cached(p)) ready.merge(label,1,Integer::sum);
                else { missing++; unread.merge(label,1,Integer::sum); }
            }
        }
        albums.clear();
        cache.clear();
    }
}
