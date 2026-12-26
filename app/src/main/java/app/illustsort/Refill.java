package app.illustsort;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the examples that weak albums still need while the app is open. The NPU is fast enough for that.
 * It takes one picture at a time on the shared worker, so whatever the user asks for comes next.
 * Everything read is stored at once. Stopping loses nothing.
 */
final class Refill {
    enum Step { OFF, WAIT, READ, COMPARE }
    /** When to look again while something holds it back. */
    static final long REST=20_000, SOON=3_000;
    private static final int LOW=15;

    /**
     * Without the NPU the examples wait until the user leaves, as before.
     * @param left examples to read, or -1 before that is known
     * @param compare whether undecided pictures should be compared again afterwards
     * @param free whether the user is not in the middle of a choice
     */
    static Step next(boolean npu,boolean screen,boolean enabled,boolean busy,boolean strained,int left,boolean compare,boolean free) {
        if (!npu || !screen || !enabled || busy) return Step.OFF;
        if (left==0 && !compare) return Step.OFF;
        if (strained) return Step.WAIT;
        return left!=0?Step.READ:free?Step.COMPARE:Step.WAIT;
    }
    /** Why reading has to rest, or an empty text. */
    static String strain(int thermal,boolean saving,int battery,boolean charging) {
        return thermal>=Cooling.SEVERE?"폰이 뜨거워서":saving?"절전 중이라":battery>=0 && battery<=LOW && !charging?"배터리가 적어서":"";
    }
    /** One line for the home screen. */
    static String text(boolean npu,Step step,String strain,int left,int examples) {
        if (step==Step.READ) return left<0?"예시를 확인하고 있어요":"예시 더 읽는 중  ·  "+left+"장 남음";
        if (step==Step.WAIT && left!=0) return strain+" 예시 읽기를 쉬고 있어요. 나아지면 이어서 읽어요"+(left>0?"  ·  "+left+"장 남음":"");
        if (step==Step.WAIT || step==Step.COMPARE) return "예시를 다 읽었어요. 곧 남은 그림을 다시 비교해요";
        if (left==0) return "필요한 예시를 모두 읽었어요  ·  "+examples+"장";
        return npu?"더 읽을 예시가 있어요":"앱을 닫아 두면 예시를 더 읽어요";
    }

    /** One line for an album in the list. */
    static String count(int now,int all,boolean reading) {
        return now>=all?"예시 "+now+"장":"예시 "+now+"/"+all+"장"+(reading?"  ·  읽는 중":"");
    }

    final Gallery gallery;
    private final AlbumRanking ranking;
    private final Map<Photo,String> first;
    private final Map<String,List<Photo>> waiting;
    /** Null until the first examples were reviewed. */
    private Set<String> weak;
    private final ArrayDeque<Map.Entry<Photo,String>> queue=new ArrayDeque<>();
    private Engine engine;
    private PhotoPipeline files;
    private boolean opened,closed;
    /** Per album, since the gallery was read: read now, could not be read. */
    private final Map<String,Integer> added=new java.util.concurrent.ConcurrentHashMap<>(), lost=new java.util.concurrent.ConcurrentHashMap<>();
    int[] progress(String label,Set<String> known) {
        int[] n=gallery.book.progress(label,known);
        int more=added.getOrDefault(label,0);
        return new int[]{n[0]+more,Math.max(n[0]+more,n[1]-lost.getOrDefault(label,0))};
    }
    /** Written by the worker, read by the screen. */
    volatile int left=-1;
    /** Examples beyond the first ones are stored but not in use yet. */
    volatile boolean grown;

    Refill(Gallery gallery,AlbumRanking ranking,Set<String> weak) {
        this.gallery=gallery; this.ranking=ranking; this.weak=weak;
        first=new LinkedHashMap<>();
        for (Photo p:gallery.examples.values()) first.put(p,gallery.book.activeLabel(p));
        waiting=new LinkedHashMap<>(gallery.book.waiting);
    }
    interface Reviewed { void save(AlbumRanking ranking,Set<String> weak); }

    /** Reads at most one picture, on the worker. False when it was closed for another run. */
    boolean step(android.content.Context context,Store store,Set<String> failed,boolean[] read,Reviewed reviewed) throws Exception {
        if (closed) return false;
        if (!opened) {
            opened=true;
            engine=new Engine(context);
            Map<Photo,String> fresh=new LinkedHashMap<>();
            first.forEach((p,label)->{ 
                if (engine.reference(p,label,store)) return;
                if (failed.contains(p.key)) lost.merge(label,1,Integer::sum); else fresh.put(p,label);
            });
            fill(context,fresh);
        } else if (!queue.isEmpty()) {
            Map.Entry<Photo,String> e=queue.remove();
            try { files.learn(engine,e.getKey(),e.getValue(),store); read[0]=true; added.merge(e.getValue(),1,Integer::sum); }
            catch (java.io.IOException | SecurityException | IllegalArgumentException unavailable) { failed.add(e.getKey().key); lost.merge(e.getValue(),1,Integer::sum); }
        }
        if (!queue.isEmpty()) { if (left>=0) left=queue.size(); return true; }
        if (left<0) {
            if (weak==null) reviewed.save(ranking,weak=engine.weak());
            Map<Photo,String> fresh=new LinkedHashMap<>();
            for (String label:weak) for (Photo p:waiting.getOrDefault(label,List.of())) {
                if (store.hasFeature(p)) grown=true;
                else if (failed.contains(p.key)) lost.merge(label,1,Integer::sum);
                else fresh.put(p,label);
            }
            fill(context,fresh);
        } else if (read[0]) grown=true;
        left=queue.size();
        return true;
    }
    private void fill(android.content.Context context,Map<Photo,String> fresh) {
        if (files!=null) files.close();
        files=null;
        queue.addAll(fresh.entrySet());
        if (!fresh.isEmpty()) files=new PhotoPipeline(context,new java.util.ArrayList<>(fresh.keySet()));
    }
    /** On the worker. Another run needs the memory and the NPU. */
    void close() {
        if (closed) return;
        closed=true;
        if (files!=null) files.close();
        try { if (engine!=null) engine.close(); }
        catch (Exception e) { android.util.Log.w("LocalGallery","Models not closed: "+e.getClass().getSimpleName()); }
    }
}
