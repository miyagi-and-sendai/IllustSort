package app.illustsort;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Serializes foreground and Android JobScheduler passes, including transfers and undo. */
final class Organizer {
    enum Phase { IDLE, READING, LEARNING, SCANNING, SAVING, TESTING }
    interface Listener { void state(boolean refresh); }
    static Organizer get(Context context) {
        return ((GalleryApp)context.getApplicationContext()).organizer();
    }
    private final Context context;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Store store;
    private final Map<Integer,Consumer<Boolean>> jobs=new HashMap<>();
    final SharedPreferences prefs;
    Set<String> chosen;
    AlbumExclusions excluded;
    Gallery gallery;
    Listener listener;
    Phase phase=Phase.IDLE;
    int step, total;
    private long lastReport;
    private volatile boolean cancelled;
    private boolean readAfter, autoAfter, requested;
    String message="";
    boolean afterTransfer,showAcceleration;
    private boolean existingPass,rechecking,refining,refined;

    Organizer(Context context) {
        this.context=context;
        store=new Store(context);
        prefs=context.getSharedPreferences("library",Context.MODE_PRIVATE);
        excluded=new AlbumExclusions(prefs.getStringSet("excludedAlbums",Collections.emptySet()));
        chosen=Collections.unmodifiableSet(new HashSet<>(prefs.getStringSet("chosen",Collections.emptySet())));
    }
    boolean busy() { return phase!=Phase.IDLE; }
    boolean sortingExisting() { return existingPass; }
    boolean rechecking() { return rechecking; }
    /** Started by the user for one run. Stopping it must not pause the schedule. */
    boolean oneTime() { return existingPass || rechecking; }
    void attach(Listener screen) {
        listener=screen;
        // Reading more examples can wait. The person using the app cannot.
        if (refining) cancelled=true;
    }
    void detach(Listener screen) {
        if (listener!=screen) return;
        listener=null;
        if (!busy() && refinable(gallery)) SortJob.kick(context,4_000);
    }
    /** More examples to read, or earlier careful answers to compare again. */
    private boolean refinable(Gallery g) {
        if (!BuildConfig.ART || g==null || !enabled() || g.examples.isEmpty()) return false;
        if (prefs.getBoolean("compareAgain",false) || !prefs.getBoolean("vectors",false)) return true;
        if (g.book.waiting.isEmpty()) return false;
        Set<String> weak=reviewed(new AlbumRanking(g.book));
        return weak==null || !Collections.disjoint(weak,g.book.waiting.keySet());
    }
    /** Null when the examples changed after the last review. */
    private Set<String> reviewed(AlbumRanking examples) {
        return examples.signature().equals(prefs.getString("reviewed",null))?
                prefs.getStringSet("weak",Collections.emptySet()):null;
    }
    private void review(AlbumRanking examples,Set<String> weak) {
        prefs.edit().putString("reviewed",examples.signature()).putStringSet("weak",new HashSet<>(weak)).apply();
    }
    private void refine(Gallery current) {
        refining=refined=true;
        cancelled=false;
        phase=Phase.LEARNING; step=total=0;
        notifyUI(false);
        worker.execute(()->runModel(current,current.recheckable(),Collections.emptyList(),false,true));
    }
    boolean configured() { return !BuildConfig.ART || !chosen.isEmpty(); }
    boolean started() { return prefs.getBoolean("started",false); }
    boolean paused() { return prefs.getBoolean("paused",false); }
    boolean enabled() { return SortJob.enabled(context); }
    boolean moving() { return SortJob.autoMove(context); }
    boolean oldPhotos() { return !BuildConfig.ART && prefs.getBoolean("includeExisting",false); }
    int frequency() { return SortJob.frequency(context); }
    boolean live() { return enabled() && frequency()==0; }

    void frequency(int value) {
        if (busy()) return;
        prefs.edit().putInt("frequency",Cadence.valid(value)).apply();
        SortJob.arm(context);
        if (live()) read(true);
        else notifyUI(true);
    }

    void testAcceleration() {
        if (busy()) return;
        phase=Phase.TESTING; step=total=0;
        notifyUI(false);
        worker.execute(()->{
            try { Acceleration.test(context); }
            catch (RuntimeException | LinkageError | OutOfMemoryError e) {
                Acceleration.disable(context);
                main.post(()->failure(e,"가속 시험을 마치지 못해 CPU로 설정했어요."));
                return;
            }
            main.post(()->{
                showAcceleration=true;
                phase=Phase.IDLE;
                if (readAfter || autoAfter || !jobs.isEmpty()) {
                    boolean run=autoAfter || !jobs.isEmpty();
                    readAfter=autoAfter=false;
                    read(run);
                } else notifyUI(true);
            });
        });
    }

    void runNow() {
        if (busy() || !enabled()) return;
        requested=true;
        read(true);
    }

    /** The request lives only for this run. Never widen the background job's scope. */
    void sortExisting(boolean move) {
        if (busy() || !configured() || gallery==null || !started()) return;
        if (move && !moving()) {
            message="자동 이동 설정이 바뀌었어요. 다시 확인해 주세요.";
            notifyUI(true);
            return;
        }
        int confirmedCount=gallery.remainingExisting;
        existingPass=true;
        cancelled=false;
        phase=Phase.READING;
        step=total=0;
        notifyUI(true);
        worker.execute(()->{
            try {
                Gallery batch=Gallery.read(context,store,chosen,excluded,true);
                if (batch.reset || batch.remainingExisting!=confirmedCount) {
                    main.post(()->complete("검사할 목록이 바뀌었어요. 수량을 다시 확인해 주세요.",false));
                    return;
                }
                if (batch.unavailable!=0 || batch.examples.isEmpty()
                        || !batch.albums.keySet().containsAll(chosen)) {
                    main.post(()->complete("기존 그림은 그대로 두었어요. 참고 앨범과 사진 권한을 확인해 주세요.",false));
                    return;
                }
                List<Photo> todo=batch.pending();
                if (cancelled || todo.isEmpty()) {
                    main.post(()->complete(cancelled?"기존 그림 정리를 멈췄어요.":"기존 그림을 모두 확인했어요.",false));
                    return;
                }
                // Suggestions can follow the first examples. A move waits for all that are needed.
                runModel(batch,todo,Collections.emptyList(),move,move);
            } catch (Exception | OutOfMemoryError e) {
                main.post(()->failure(e,"기존 그림을 불러오지 못했어요. 사진 권한과 저장 공간을 확인해 주세요."));
            }
        });
    }

    /** Compare undecided photos again. Never moves anything within this run. */
    void recheck() {
        if (busy() || !configured() || gallery==null || !started()) return;
        Gallery current=gallery;
        List<Photo> todo=current.recheckable();
        if (todo.isEmpty() || current.examples.isEmpty()) {
            message=todo.isEmpty()?"다시 분류할 그림이 없어요.":"참고 앨범과 사진 권한을 확인해 주세요.";
            notifyUI(true);
            return;
        }
        rechecking=true;
        cancelled=false;
        phase=current.book.missing>0?Phase.LEARNING:Phase.SCANNING;
        step=0; total=phase==Phase.LEARNING?current.book.missing:todo.size();
        // A new match must reach the next scheduled pass even if the gallery is unchanged.
        prefs.edit().remove("settled").apply();
        notifyUI(true);
        worker.execute(()->runModel(current,todo,Collections.emptyList(),false,false));
    }

    void stopOneTime() {
        if (!oneTime()) return;
        cancelled=true;
        autoAfter=false;
    }

    void activate(boolean move,boolean oldPhotos) {
        if (busy() || !configured()) return;
        prefs.edit().putBoolean("started",true).putBoolean("paused",false)
                .putBoolean("move",move).putBoolean("includeExisting",!BuildConfig.ART && oldPhotos).apply();
        cancelled=false;
        SortJob.arm(context);
        if (oldPhotos) SortJob.kick(context,800);
        read(true);
    }
    void pause() {
        prefs.edit().putBoolean("paused",true).apply();
        cancelled=true; autoAfter=false;
        SortJob.arm(context);
        if (!busy()) notifyUI(true);
    }
    void resume() { activate(prefs.getBoolean("move",false),oldPhotos()); }

    static Set<String> planned(Context context) {
        return context.getSharedPreferences("library",Context.MODE_PRIVATE).getStringSet("planned",Collections.emptySet());
    }
    private void plan(Set<String> keys) {
        Set<String> next=new HashSet<>(planned(context));
        if (next.addAll(keys)) prefs.edit().putStringSet("planned",next).apply();
    }
    /** Usable at once, before the folder exists. The first moved or copied picture creates it. */
    boolean addAlbum(String key) {
        if (busy() || gallery==null || excluded.excludes(key)) return false;
        plan(Collections.singleton(key));
        Set<String> next=new HashSet<>(chosen);
        if (next.add(key)) {
            chosen=Collections.unmodifiableSet(next);
            prefs.edit().putStringSet("chosen",chosen)
                    .putLong("selectionRevision",prefs.getLong("selectionRevision",0)+1).apply();
        }
        gallery.plan(key);
        return true;
    }
    /** An album with pictures follows the ordinary rules again. */
    private void settlePlans(Gallery current) {
        Set<String> keep=new HashSet<>();
        for (String key:planned(context)) {
            Gallery.Album album=current.albums.get(key);
            if (chosen.contains(key) && (album==null || album.planned)) keep.add(key);
        }
        if (!keep.equals(planned(context))) prefs.edit().putStringSet("planned",keep).apply();
    }

    void choose(Set<String> albums) { choose(albums,Collections.emptySet()); }
    void choose(Set<String> albums,Set<String> created) {
        if (busy()) return;
        plan(created);
        if (!chosen.equals(albums)) {
            if (started() && gallery!=null && !gallery.recheckable().isEmpty())
                message="참고 앨범을 바꿨어요. ‘설정 → 확인 필요 다시 분류’로 남은 그림을 다시 비교할 수 있어요.";
            chosen=Collections.unmodifiableSet(new HashSet<>(albums));
            prefs.edit().putStringSet("chosen",chosen)
                    .putLong("selectionRevision",prefs.getLong("selectionRevision",0)+1).apply();
            gallery=null;
        }
        SortJob.arm(context);
        read(enabled());
    }

    void exclude(Set<String> albums) {
        if (busy()) { message="정리가 끝난 뒤 다시 설정해 주세요."; notifyUI(true); return; }
        AlbumExclusions next=new AlbumExclusions(albums);
        if (excluded.keys.equals(next.keys)) return;
        if (BuildConfig.ART) {
            for (String key:chosen) if (next.excludes(key)) {
                message="참고 앨범은 이미 검사에서 제외돼요.";
                notifyUI(true);
                return;
            }
        }
        excluded=next;
        // Exclusions affect which sources are visible, never the training examples or
        // review decisions. Invalidate the job shortcut without invalidating predictions.
        prefs.edit().putStringSet("excludedAlbums",next.keys).remove("settled").apply();
        gallery=null;
        read(live());
    }

    void mediaChanged() {
        readAfter=true; autoAfter=true;
    }
    void background(int id,Consumer<Boolean> finished) {
        jobs.put(id,finished);
        refined=false;
        if (!busy()) read(true);
        else mediaChanged();
    }
    void drop(int id) {
        jobs.remove(id);
        if (jobs.isEmpty() && listener==null && phase!=Phase.SAVING) cancelled=true;
    }
    private void endJobs(boolean retry) {
        List<Consumer<Boolean>> waiting=new ArrayList<>(jobs.values());
        jobs.clear();
        for (Consumer<Boolean> done:waiting) done.accept(retry);
    }

    void read(boolean analyse) {
        if (busy()) { readAfter=true; autoAfter|=analyse; return; }
        phase=Phase.READING; step=total=0;
        boolean background=analyse && listener==null && !jobs.isEmpty() && !requested;
        notifyUI(false);
        worker.execute(()->{
            try {
                // Read before enumeration. A photo arriving mid-pass must invalidate the mark.
                String mark=Gallery.checkpoint(context);
                boolean unchanged=background && mark!=null && mark.equals(prefs.getString("settled",null));
                Gallery snapshot=unchanged ? null : Gallery.read(context,store,chosen,excluded);
                boolean settled=snapshot!=null && mark!=null && snapshot.settled(moving());
                main.post(()->{
                    if (unchanged) {
                        phase=Phase.IDLE;
                        if (listener!=null || readAfter || autoAfter) {
                            readAfter=autoAfter=false;
                            read(true);
                            return;
                        }
                        prefs.edit().putLong("lastCheck",System.currentTimeMillis()).apply();
                        Log.i("LocalGallery","Unchanged gallery, no image query or inference");
                        endJobs(false);
                        return;
                    }
                    gallery=snapshot;
                    settlePlans(snapshot);
                    if (snapshot.reset) message="갤러리 정보가 초기화되어 기존 사진을 다시 보호했어요.";
                    phase=Phase.IDLE;
                    boolean run=(analyse || autoAfter) && enabled() && (!BuildConfig.ART || !snapshot.examples.isEmpty());
                    autoAfter=false;
                    if (readAfter) { readAfter=false; read(run || analyse); return; }
                    boolean manualCheck=requested;
                    requested=false;
                    if (run && scan(snapshot)) return;
                    boolean more=refinable(snapshot);
                    if (settled && enabled() && !more) prefs.edit().putString("settled",mark).apply();
                    if (run) prefs.edit().putLong("lastCheck",System.currentTimeMillis()).apply();
                    if (more && !refined && listener==null && !jobs.isEmpty()) { refine(snapshot); return; }
                    if (manualCheck) message=run?"새로 정리할 사진이 없어요.":"참고 앨범과 사진 권한을 확인해 주세요.";
                    notifyUI(true);
                    endJobs(false);
                });
            } catch (Exception e) {
                main.post(()->{ gallery=null; failure(e,"갤러리 접근 권한을 확인해 주세요."); });
            }
        });
    }

    boolean change(List<Photo> photos,String label) {
        if (busy() || gallery==null || photos.isEmpty()) return false;
        if (BuildConfig.ART && !Rules.SKIP.equals(label) &&
                (!chosen.contains(label) || excluded.excludes(label) || !gallery.albums.containsKey(label)))
            return false;
        Map<Photo,Verdict> changes=new HashMap<>();
        for (Photo photo:photos) {
            Verdict current=gallery.answers.get(photo.key);
            if (current==null || current.done || excluded.excludes(photo.album())
                    || !photo.same(gallery.inputs.get(photo.key))) return false;
            changes.put(photo,current.change(label));
        }
        String rev=gallery.revision;
        changes.forEach((photo,choice)->{
             gallery.answers.put(photo.key,choice);
             if (choice.ready()) {
                 gallery.book.marks.put(photo.key,new Examples.Mark(photo.fingerprint(),choice.label,Examples.ASSIGNED));
                 gallery.book.personal.put(photo.key,photo);
             } else gallery.book.personal.remove(photo.key);
         });
        worker.execute(()->{
            try { store.saveChoices(changes,rev); }
            catch (RuntimeException e) { main.post(()->{message="변경을 저장하지 못했어요.";read(false);}); }
        });
        return true;
    }

    Runnable rankAlbums(List<Photo> photos,Consumer<Map<String,Double>> deliver) {
        Gallery snapshot=gallery;
        java.util.concurrent.atomic.AtomicBoolean closed=new java.util.concurrent.atomic.AtomicBoolean();
        worker.execute(()->{
            AlbumRanking.Aggregate total=new AlbumRanking.Aggregate();
            try {
                AlbumRanking ranking=new AlbumRanking(snapshot.book);
                Map<Photo,Map<String,Float>> known=new java.util.LinkedHashMap<>();
                Set<String> changed=new HashSet<>();
                for (Photo p:photos) {
                    if (closed.get()) return;
                    Map<String,Float> scores=store.scores(p,ranking);
                    known.put(p,scores);
                    for (String label:ranking.labels()) if (!scores.containsKey(label)) changed.add(label);
                }
                if (!changed.isEmpty() && changed.size()<ranking.labels().size()) {
                    // Most albums are unchanged. Show their order now and place the others next.
                    AlbumRanking.Aggregate early=new AlbumRanking.Aggregate();
                    for (Map<String,Float> scores:known.values()) early.add(scores);
                    Map<String,Double> means=early.means();
                    main.post(()->{ if (!closed.get() && gallery==snapshot) deliver.accept(means); });
                }
                if (!changed.isEmpty()) try (Engine engine=new Engine(context)) {
                    Set<String> partial=new HashSet<>();
                    int loaded=0;
                    // Pictures not analysed yet are left to the next pass instead of making the user wait.
                    for (Photo p:snapshot.examples.values()) {
                        String label=snapshot.book.activeLabel(p);
                        if (closed.get()) return;
                        if (!changed.contains(label)) continue;
                        if (engine.reference(p,label,store)) loaded++; else partial.add(label);
                    }
                    if (loaded>0) for (Map.Entry<Photo,Map<String,Float>> e:known.entrySet()) {
                        if (closed.get()) return;
                        if (e.getValue().keySet().containsAll(ranking.labels())) continue;
                        try {
                            Map<String,Float> scores=engine.rank(e.getKey(),store);
                            e.getValue().putAll(scores);
                            Map<String,Float> lasting=new HashMap<>(e.getValue());
                            lasting.keySet().removeAll(partial);
                            store.saveScores(e.getKey(),ranking,lasting);
                        } catch (IOException | SecurityException | IllegalArgumentException unavailable) { /* Skip this photo. */ }
                    }
                }
                for (Map<String,Float> scores:known.values()) total.add(scores);
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                Log.w("LocalGallery","Album suggestions unavailable: "+e.getClass().getSimpleName());
            }
            Map<String,Double> means=total.means();
            main.post(()->{ if (!closed.get() && gallery==snapshot) deliver.accept(means); });
        });
        return ()->closed.set(true);
    }

    void loadExampleAlbum(String album,Consumer<List<Photo>> callback) {
        worker.execute(()->{
            List<Photo> result=new ArrayList<>();
            try {
                String volume=album.substring(0,album.indexOf(':'));
                String version=android.provider.MediaStore.getVersion(context,volume);
                if (version!=null) try (android.database.Cursor rows=context.getContentResolver().query(
                        android.provider.MediaStore.Images.Media.getContentUri(volume),Photo.COLUMNS,
                        "relative_path=? AND is_pending=0 AND is_trashed=0",new String[]{Rules.folder(album)},
                        "generation_added DESC, _id DESC")) {
                    if (rows!=null) while (rows.moveToNext()) {
                        Photo photo=new Photo(rows,volume,version);
                        if (photo.available && album.equals(photo.album())) result.add(photo);
                    }
                }
            } catch (RuntimeException unavailable) { result.clear(); }
            main.post(()->callback.accept(result));
        });
    }

    void editExamples(List<Photo> photos,String label) {
         if (busy() || gallery==null || photos.isEmpty()) return;
         if (!label.isEmpty() && (BuildConfig.ART ? !chosen.contains(label) ||
                 !gallery.albums.containsKey(label) : !java.util.Arrays.asList(Rules.CATS).contains(label))) return;
         phase=Phase.READING; step=total=0;
         notifyUI(false);
         worker.execute(()->{
             try {
                 List<Photo> valid=new ArrayList<>();
                 for (Photo p:photos) {
                     if (label.isEmpty() || (!excluded.excludes(p.album()) && p.same(Gallery.current(context,p))))
                         valid.add(p);
                 }
                 store.markExamples(valid,label);
                 prefs.edit().remove("settled").apply();
                 main.post(()->complete(valid.isEmpty()?"사진이 바뀌었어요. 다시 골라 주세요.":
                         valid.size()+(label.isEmpty()?"장을 예시에서 뺐어요.":"장을 "+Rules.title(label)+" 예시로 추가했어요. ‘설정 → 확인 필요 다시 분류’로 남은 그림을 다시 비교할 수 있어요."),false));
             } catch (RuntimeException e) { main.post(()->failure(e,"분류 예시를 저장하지 못했어요.")); }
         });
     }

     private boolean scan(Gallery current) {
        List<Photo> todo=current.pending();
        ArrayList<Transfer.Item> ready=new ArrayList<>();
        if (moving()) {
            for (Photo p:current.inputs.values()) {
                Verdict known=current.answers.get(p.key);
                if (!current.previous.contains(p.key) && known!=null && known.ready() && !known.manual)
                    ready.add(new Transfer.Item(p,known));
            }
        }
        if (todo.isEmpty() && ready.isEmpty()) return false;
        cancelled=false;
        phase=!todo.isEmpty() && current.book.missing>0 ? Phase.LEARNING : Phase.SCANNING;
        total=phase==Phase.LEARNING?current.book.missing:todo.size()+ready.size();
        step=0;
        notifyUI(true);
        worker.execute(()->runModel(current,todo,ready,true,false));
        return true;
    }

    private Verdict autoTransfer(Transfer.Item item,Gallery g,long batch) {
        if (cancelled || !moving() || !item.choice.ready() || item.choice.manual) return item.choice;
        try {
            Rules.Pass pass=g.existingPass?Rules.Pass.EXISTING:Rules.Pass.NEW;
            Photo after=Transfer.apply(context,chosen,excluded,item,true,store,pass,batch);
            store.moved(item,after,g.revision);
            Transfer.refresh(context,List.of(item.source.album(),after.album()));
            return item.choice.finished();
        } catch (Exception e) {
            String why=problem(e);
            Verdict deferred=new Verdict(Rules.CHECK,item.choice.label,why,item.choice.example,true,false);
            store.save(item.source,deferred,g.revision);
            Log.w("LocalGallery","Automatic move deferred: "+e.getClass().getSimpleName());
            return deferred;
        }
    }
    private static String problem(Exception e) {
        return e instanceof IOException && e.getMessage()!=null && e.getMessage().endsWith("요.")?
                e.getMessage():"앨범의 쓰기 권한과 저장 공간을 확인해 주세요.";
    }

    /** Returns the albums with an example that cannot be read now. */
    private Set<String> learn(Engine model,Map<Photo,String> examples,int before,int all) throws Exception {
        Map<Photo,String> fresh=new java.util.LinkedHashMap<>();
        Set<String> partial=new HashSet<>();
        examples.forEach((p,label)->{ if (!cancelled && !model.reference(p,label,store)) fresh.put(p,label); });
        int done=0;
        if (!fresh.isEmpty()) try (PhotoPipeline files=new PhotoPipeline(context,new ArrayList<>(fresh.keySet()))) {
            for (Map.Entry<Photo,String> e:fresh.entrySet()) {
                if (cancelled) break;
                try { files.learn(model,e.getKey(),e.getValue(),store); }
                catch (IOException | SecurityException | IllegalArgumentException unavailable) { badRefs++; partial.add(e.getValue()); }
                report(Phase.LEARNING,before+ ++done,all);
            }
        }
        Log.i("LocalGallery","References: reused "+(examples.size()-fresh.size())+", analysed "+done+", failed "+badRefs);
        return partial;
    }
    private int badRefs;
    /** Pictures reviewed before 0.8.2 have no stored vectors, so their album list would open slowly. */
    private void keepVectors(Gallery g,Engine model,AlbumRanking ranking,Set<String> partial) throws Exception {
        if (prefs.getBoolean("vectors",false)) return;
        for (Photo p:g.inputs.values()) {
            if (cancelled) return;
            Verdict v=g.answers.get(p.key);
            if (v==null || v.done || v.label.equals(Rules.SKIP) || store.hasFeature(p)) continue;
            try {
                Map<String,Float> scores=model.rank(p,store);
                scores.keySet().removeAll(partial);
                store.saveScores(p,ranking,scores);
            } catch (IOException | SecurityException | IllegalArgumentException unavailable) { /* Skip this photo. */ }
        }
        if (!cancelled) prefs.edit().putBoolean("vectors",true).apply();
    }

    /** With grow, albums that need more examples get them before anything is decided. */
    private void runModel(Gallery g,List<Photo> todo,List<Transfer.Item> ready,boolean allowMove,boolean grow) {
        int examined=0, failed=0, attempted=0;
        badRefs=0;
        BatchSummary result=new BatchSummary();
        long begin=SystemClock.elapsedRealtime(), batch=System.currentTimeMillis();
        int all=todo.size()+ready.size(), hits;
        try (Engine model=todo.isEmpty() && !grow?null:new Engine(context)) {
            Set<String> partial=new HashSet<>(), grown=new HashSet<>();
            boolean careful=false;
            if (model!=null && !g.examples.isEmpty()) {
                 if (g.book.missing>0) report(Phase.LEARNING,0,g.book.missing);
                 Map<Photo,String> first=new java.util.LinkedHashMap<>();
                 for (Photo example:g.examples.values()) first.put(example,g.book.activeLabel(example));
                 partial.addAll(learn(model,first,0,g.book.missing));
                 if (BuildConfig.ART && !cancelled && badRefs==first.size()) throw new IOException("참고할 그림을 읽을 수 없어요.");
                 if (!cancelled && !g.book.waiting.isEmpty()) {
                     AlbumRanking now=new AlbumRanking(g.book);
                     Set<String> weak=reviewed(now);
                     if (weak==null) review(now,weak=model.weak());
                     weak=new HashSet<>(weak);
                     weak.retainAll(g.book.waiting.keySet());
                     careful=!weak.isEmpty() && !grow;
                     if (grow && !weak.isEmpty()) {
                         prefs.edit().putBoolean("compareAgain",true).apply();
                         Map<Photo,String> more=new java.util.LinkedHashMap<>();
                         for (String label:weak) for (Photo p:g.book.waiting.get(label)) more.put(p,label);
                         partial.addAll(learn(model,more,0,more.size()));
                         grown=weak;
                     }
                 }
                 if (!cancelled && !grown.isEmpty()) review(new AlbumRanking(g.book,grown),Collections.emptySet());
                 if (careful) prefs.edit().putBoolean("compareAgain",true).apply();
                 model.careful(careful);
             }
             if (refining && !prefs.getBoolean("compareAgain",false)) { todo=Collections.emptyList(); all=0; }
             if (!cancelled) report(Phase.SCANNING,0,all);
            for (Transfer.Item item:ready) {
                if (cancelled) break;
                Verdict outcome=autoTransfer(item,g,batch);
                if (outcome!=item.choice) result.add(outcome);
                report(Phase.SCANNING,++attempted,all);
            }
            AlbumRanking ranking=new AlbumRanking(g.book,grown);
            List<Photo> fresh=new ArrayList<>();
            for (Photo p:todo) if (!store.hasFeature(p)) fresh.add(p);
            Set<Photo> unread=new HashSet<>(fresh);
            try (PhotoPipeline files=new PhotoPipeline(context,fresh)) {
                for (Photo photo:todo) {
                    if (cancelled) break;
                    try {
                        Verdict v=unread.contains(photo)?files.classify(model,photo,store):model.recall(photo,store);
                        if (v==null) throw new IOException("사진이 바뀌었어요.");
                        store.save(photo,v,g.revision);
                        v.scores.keySet().removeAll(partial);
                        store.saveScores(photo,ranking,v.scores);
                        examined++;
                        result.add(allowMove && v.ready()?autoTransfer(new Transfer.Item(photo,v),g,batch):v);
                    } catch (IOException | SecurityException | IllegalArgumentException e) {
                        failed++;
                        if (e instanceof PhotoPipeline.Unreadable && photo.same(Gallery.current(context,photo))) {
                            Verdict broken=Verdict.unreadable();
                            store.save(photo,broken,g.revision);
                            result.add(broken);
                        }
                    }
                    report(Phase.SCANNING,++attempted,all);
                }
                hits=files.hits();
            }
            if (refining) keepVectors(g,model,ranking,partial);
            if (!cancelled && !careful && (refining || rechecking)) prefs.edit().remove("compareAgain").apply();
            int moved=result.moved();
            String summary=(cancelled?"중단  ·  ":"")+examined+"장 분석"+(moved>0?"  ·  "+moved+"장 이동":"")+
                    (failed>0?"  ·  "+failed+"장 읽기 실패":"")+(badRefs>0?"  ·  예시 "+badRefs+"장 건너뜀":"");
            Log.i("LocalGallery","Processed "+examined+", moved "+moved+", errors "+failed+", reused "+hits+", ms "+(SystemClock.elapsedRealtime()-begin));
            boolean stopped=cancelled;
            main.post(()->{
                if (!stopped && !rechecking && !refining) {
                    if (!g.existingPass) prefs.edit().putLong("lastCheck",System.currentTimeMillis()).apply();
                    SortNotice.publish(context,prefs,result);
                }
                complete(refining?"":summary,false);
            });
        } catch (Exception | LinkageError | OutOfMemoryError e) {
            main.post(()->failure(e,"분석을 마치지 못했어요. 다시 시도해 주세요."));
        }
    }

    void save(List<Transfer.Item> batch,boolean move) {
        if (busy() || gallery==null || batch.isEmpty()) return;
        phase=Phase.SAVING; total=batch.size(); step=0;
        String rev=gallery.revision;
        notifyUI(false);
        worker.execute(()->{
            long when=System.currentTimeMillis();
            int ok=0,failed=0;
            String error="";
            Set<String> changed=new HashSet<>();
            for (Transfer.Item item:batch) {
                try {
                    Photo after=Transfer.apply(context,chosen,excluded,item,move,store,Rules.Pass.MANUAL,when);
                    if (move) {
                        store.moved(item,after,rev);
                        changed.add(item.source.album());
                    } else store.save(item.source,item.choice.finished(),rev);
                    changed.add(item.volume+":"+item.destination);
                    ok++;
                } catch (Exception e) {
                    failed++;
                    if (error.isEmpty()) error=problem(e);
                    Log.w("LocalGallery","Transfer skipped: "+e.getClass().getSimpleName());
                }
                report(Phase.SAVING,ok+failed,batch.size());
            }
            Transfer.refresh(context,changed);
            String summary=ok+"장 "+(move?"이동":"복사")+" 완료"+
                    (failed!=0?"  ·  "+failed+"장 건너뜀\n"+error:"");
            main.post(()->complete(summary,true));
        });
    }

    void undo(List<Move> moves) {
        if (busy() || moves.isEmpty() || gallery==null) return;
        phase=Phase.SAVING; total=moves.size(); step=0;
        String rev=gallery.revision;
        notifyUI(false);
        worker.execute(()->{
            int ok=0, failed=0;
            String why="";
            Set<String> changed=new HashSet<>();
            for (Move m:moves) {
                try {
                    Photo restored=Transfer.undo(context,m);
                    store.restored(m,restored,rev);
                    changed.add(m.current.album());
                    changed.add(restored.album());
                    ok++;
                } catch (Exception e) { failed++; if (why.isEmpty()) why=problem(e); }
                report(Phase.SAVING,ok+failed,moves.size());
            }
            Transfer.refresh(context,changed);
            String summary=ok+"장 되돌림"+(failed==0?"":"  ·  "+failed+"장 건너뜀\n"+why);
            main.post(()->complete(summary,true));
        });
    }

    private void report(Phase p,int n,int max) {
        long now=SystemClock.elapsedRealtime();
        if (n!=0 && n!=max && now-lastReport<200) return;
        lastReport=now;
        main.post(()->{phase=p; step=n; total=max; notifyUI(false);});
    }

    private void complete(String summary,boolean transfer) {
        boolean interrupted=cancelled && !refining;
        existingPass=rechecking=refining=false;
        afterTransfer=transfer;
        message=listener!=null || transfer ? summary : "";
        phase=Phase.IDLE;
        readAfter=false;
        boolean next=autoAfter && !interrupted;
        autoAfter=false;
        read(next);
    }
    private void failure(Throwable error,String summary) {
        existingPass=rechecking=refining=false;
        Log.e("LocalGallery","Task failed with "+error.getClass().getSimpleName());
        phase=Phase.IDLE;
        readAfter=autoAfter=requested=false;
        message=summary;
        notifyUI(true);
        endJobs(true);
    }
    private void notifyUI(boolean refresh) { if (listener!=null) listener.state(refresh); }
}
