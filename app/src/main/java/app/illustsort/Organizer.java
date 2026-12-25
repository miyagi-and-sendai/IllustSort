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
    private boolean existingPass,rechecking;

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
                runModel(batch,todo,Collections.emptyList(),move);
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
        worker.execute(()->runModel(current,todo,Collections.emptyList(),false));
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
                    if (settled && enabled()) prefs.edit().putString("settled",mark).apply();
                    if (run) prefs.edit().putLong("lastCheck",System.currentTimeMillis()).apply();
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
                List<Photo> missing=new ArrayList<>();
                for (Photo p:photos) {
                    if (closed.get()) return;
                    Map<String,Float> scores=store.scores(p,ranking);
                    if (scores.isEmpty()) missing.add(p); else total.add(scores);
                }
                if (!missing.isEmpty() && !ranking.labels.isEmpty()) try (Engine engine=new Engine(context)) {
                    int loaded=0;
                    for (Photo p:snapshot.examples.values()) {
                        if (closed.get()) return;
                        try { engine.reference(p,snapshot.book.activeLabel(p),store); loaded++; }
                        catch (IOException | SecurityException | IllegalArgumentException unavailable) { /* Skip this example. */ }
                    }
                    if (loaded>0) for (Photo p:missing) {
                        if (closed.get()) return;
                        try {
                            Map<String,Float> scores=engine.rank(p);
                            total.add(scores);
                            if (loaded==snapshot.examples.size()) store.saveScores(p,ranking,scores);
                        } catch (IOException | SecurityException | IllegalArgumentException unavailable) { /* Skip this photo. */ }
                    }
                }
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
        worker.execute(()->runModel(current,todo,ready,true));
        return true;
    }

    private Verdict autoTransfer(Transfer.Item item,Gallery g,long batch) {
        if (cancelled || !moving() || !item.choice.ready() || item.choice.manual) return item.choice;
        try {
            Rules.Pass pass=g.existingPass?Rules.Pass.EXISTING:Rules.Pass.NEW;
            Photo after=Transfer.apply(context,chosen,excluded,item,true,store,pass,batch);
            store.moved(item,after,g.revision);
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

    private void runModel(Gallery g,List<Photo> todo,List<Transfer.Item> ready,boolean allowMove) {
        int examined=0, failed=0, badRefs=0, attempted=0;
        BatchSummary result=new BatchSummary();
        long begin=SystemClock.elapsedRealtime(), batch=System.currentTimeMillis();
        int all=todo.size()+ready.size();
        try (PhotoPipeline files=new PhotoPipeline(context,todo);
             Engine model=todo.isEmpty()?null:new Engine(context)) {
            if (model!=null && !g.examples.isEmpty()) {
                 int fresh=0, reused=0;
                 if (g.book.missing>0) report(Phase.LEARNING,0,g.book.missing);
                 for (Photo example:g.examples.values()) {
                     if (cancelled) break;
                     try {
                         if (!model.reference(example,g.book.activeLabel(example),store)) { reused++; continue; }
                         fresh++;
                     } catch (IOException | SecurityException | IllegalArgumentException e) { badRefs++; }
                     if (g.book.missing>0) report(Phase.LEARNING,fresh+badRefs,g.book.missing);
                 }
                 Log.i("LocalGallery","References: reused "+reused+", new "+fresh+", failed "+badRefs);
                 if (BuildConfig.ART && !cancelled && reused+fresh==0) throw new IOException("참고할 그림을 읽을 수 없어요.");
             }
             if (!cancelled) report(Phase.SCANNING,0,all);
            for (Transfer.Item item:ready) {
                if (cancelled) break;
                Verdict outcome=autoTransfer(item,g,batch);
                if (outcome!=item.choice) result.add(outcome);
                report(Phase.SCANNING,++attempted,all);
            }
            AlbumRanking ranking=new AlbumRanking(g.book);
            for (Photo photo:todo) {
                if (cancelled) break;
                try {
                    Verdict v=files.classify(model,photo);
                    store.save(photo,v,g.revision);
                    if (badRefs==0) store.saveScores(photo,ranking,v.scores);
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
            int moved=result.moved();
            String summary=(cancelled?"중단  ·  ":"")+examined+"장 분석"+(moved>0?"  ·  "+moved+"장 이동":"")+
                    (failed>0?"  ·  "+failed+"장 읽기 실패":"")+(badRefs>0?"  ·  예시 "+badRefs+"장 건너뜀":"");
            Log.i("LocalGallery","Processed "+examined+", moved "+moved+", errors "+failed+", reused "+files.hits()+", ms "+(SystemClock.elapsedRealtime()-begin));
            boolean stopped=cancelled;
            main.post(()->{
                if (!stopped && !rechecking) {
                    if (!g.existingPass) prefs.edit().putLong("lastCheck",System.currentTimeMillis()).apply();
                    SortNotice.publish(context,prefs,result);
                }
                complete(summary,false);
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
            for (Transfer.Item item:batch) {
                try {
                    Photo after=Transfer.apply(context,chosen,excluded,item,move,store,Rules.Pass.MANUAL,when);
                    if (move) store.moved(item,after,rev);
                    else store.save(item.source,item.choice.finished(),rev);
                    ok++;
                } catch (Exception e) {
                    failed++;
                    if (error.isEmpty()) error=problem(e);
                    Log.w("LocalGallery","Transfer skipped: "+e.getClass().getSimpleName());
                }
                report(Phase.SAVING,ok+failed,batch.size());
            }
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
            for (Move m:moves) {
                try {
                    Photo restored=Transfer.undo(context,m);
                    store.restored(m,restored,rev);
                    ok++;
                } catch (Exception e) { failed++; if (why.isEmpty()) why=problem(e); }
                report(Phase.SAVING,ok+failed,moves.size());
            }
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
        existingPass=rechecking=false;
        afterTransfer=transfer;
        message=listener!=null || transfer ? summary : "";
        phase=Phase.IDLE;
        readAfter=false;
        boolean next=autoAfter && !cancelled;
        autoAfter=false;
        read(next);
    }
    private void failure(Throwable error,String summary) {
        existingPass=rechecking=false;
        Log.e("LocalGallery","Task failed with "+error.getClass().getSimpleName());
        phase=Phase.IDLE;
        readAfter=autoAfter=requested=false;
        message=summary;
        notifyUI(true);
        endJobs(true);
    }
    private void notifyUI(boolean refresh) { if (listener!=null) listener.state(refresh); }
}
