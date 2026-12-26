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
    interface Listener {
        void state(boolean refresh);
        /** Whether the results may change now. False in the middle of a choice. */
        boolean free();
    }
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
    volatile Listener listener;
    Phase phase=Phase.IDLE;
    int step, total;
    private long lastReport;
    private volatile boolean cancelled;
    private boolean readAfter, autoAfter, requested;
    String message="";
    /** Why the gallery could not be read, for a screenshot. Null after a successful read. */
    String problem;
    boolean afterTransfer,showAcceleration;
    private boolean existingPass,rechecking,refining,refined;
    // The rest is only used on the main thread.
    private final RunHold hold=new RunHold();
    private ProgressService service;
    /** The run began on screen, so leaving the app or losing a scheduled job must not end it. */
    private volatile boolean mine;
    private boolean resting;
    /** Null until the NPU test reports its first step. */
    TestStep test;
    private final Runnable tick=this::tick;
    /** The service was refused, or this run is being stopped. Do not ask again. */
    private boolean refused;
    /** Stopped while the gallery was still being read. */
    private boolean skip;
    private long began,calmUntil;
    /** Why a run ended early, kept until the app is opened. */
    private String ended;
    private boolean endedNoted;
    /** Reading more examples while the app is open. */
    private Refill refill;
    private Refill.Step refillStep=Refill.Step.OFF;
    private boolean stepping,compared,refillBroken;
    private final Runnable refillLater=this::advance;
    private Gallery counted;
    private int backlog;
    /** Albums that need more examples, as of the last count. */
    private Set<String> needy;
    /** The examples compared last on screen, so that the same ones are not compared again and again. */
    private String lastCompared="";
    /** Why reading rests now. */
    private String strain="";
    private final Cooling cooling=new Cooling();
    /** The scheduled run ended because of the heat and has to come back. */
    private volatile boolean heated;
    /** Only the worker uses these two. */
    private Refill open;
    private long looked;
    private final Set<String> unreadable=new HashSet<>();

    Organizer(Context context) {
        this.context=context;
        store=new Store(context);
        prefs=context.getSharedPreferences("library",Context.MODE_PRIVATE);
        excluded=new AlbumExclusions(prefs.getStringSet("excludedAlbums",Collections.emptySet()));
        chosen=Collections.unmodifiableSet(new HashSet<>(prefs.getStringSet("chosen",Collections.emptySet())));
        newModel(prefs);
        Npu.tidy(context);
        String kind=prefs.getString("unfinished",null);
        if (kind!=null) {
            ended=RunText.broken(kind.equals("existing"));
            endedNoted=prefs.getBoolean("unfinishedNoted",false);
        }
    }
    /**
     * Another model answers differently, and earlier answers for new pictures are worked out again.
     * Nothing may move because of that until the user has seen the results and turned moving on.
     */
    static void newModel(SharedPreferences prefs) {
        if (Engine.REVISION.equals(prefs.getString("model",null))) return;
        SharedPreferences.Editor edit=prefs.edit().putString("model",Engine.REVISION);
        if (prefs.getBoolean("started",false)) {
            edit.putBoolean("modelNotice",true).putBoolean("moveStopped",prefs.getBoolean("move",false))
                    .putBoolean("move",false).putBoolean("vectors",false).remove("reviewed").remove("weak").remove("lastCheck");
        }
        // A scheduled job may start at once, so this has to be on disk first.
        if (!edit.commit()) throw new IllegalStateException("설정을 저장하지 못했어요.");
    }
    boolean busy() { return phase!=Phase.IDLE; }
    boolean sortingExisting() { return existingPass; }
    boolean rechecking() { return rechecking; }
    /** Started by the user for one run. Stopping it must not pause the schedule. */
    boolean oneTime() { return existingPass || rechecking; }
    void attach(Listener screen) {
        listener=screen;
        compared=false;
        // Reading more examples can wait. The person using the app cannot.
        heated=false;
        if (refining) cancelled=true;
        else if (sorting()) { mine=true; refused=false; hold(total-step,false); }
        if (ended!=null) {
            message=ended; ended=null;
            // A run that is still stopping clears these itself.
            if (!oneTime()) finished();
        }
        cooling.wake();
        SortNotice.clearInterrupted(context);
    }
    void detach(Listener screen) {
        if (listener!=screen) return;
        listener=null;
        dropRefill();
        if (mine && (sorting() || phase==Phase.READING)) hold(Math.max(1,total-step),true);
        if (!busy() && refinable(gallery)) SortJob.kick(context,4_000);
    }
    private boolean sorting() { return phase==Phase.LEARNING || phase==Phase.SCANNING; }
    boolean resting() { return resting; }
    private int thermal() {
        android.os.PowerManager power=context.getSystemService(android.os.PowerManager.class);
        return power==null?0:power.getCurrentThermalStatus();
    }
    /** On the worker before every picture. True when the run has to end here. */
    private boolean halted() {
        long now=SystemClock.elapsedRealtime();
        if (cancelled || listener!=null || now-looked<2_000) return cancelled;
        looked=now;
        switch (Cooling.next(thermal(),false,mine)) {
            case WAIT -> {
                Log.i("LocalGallery","Too hot, waiting");
                rest(true);
                cooling.await(()->!cancelled && Cooling.next(thermal(),listener!=null,true)!=Cooling.Step.GO,
                        ()->main.post(()->SortJob.kick(context,Cooling.RETRY)),Cooling.LOOK);
                rest(false);
            }
            case LATER -> { Log.i("LocalGallery","Too hot, continuing later"); heated=true; cancelled=true; }
            case GO -> {}
        }
        return cancelled;
    }
    private void rest(boolean now) { main.post(()->{ resting=now; notifyUI(false); }); }
    boolean stopping() { return cancelled && (sorting() || phase==Phase.READING); }

    /** Starts the progress service if this much is left to do. Android can refuse. Then the run goes on without it. */
    private void hold(int left,boolean leaving) {
        if (!mine || refused || cancelled || hold.held()
                || !RunHold.worth(left,SystemClock.elapsedRealtime()-began,leaving)) return;
        if (hold.request() && !ProgressService.start(context)) { hold.down(); refused=true; }
    }
    void refused(ProgressService stopped) { unheld(stopped); refused=true; }
    /** False when the run ended before the service was up. */
    boolean holding(ProgressService started) { service=started; return hold.up(); }
    void unheld(ProgressService stopped) {
        if (service!=stopped) return;
        service=null;
        hold.down();
    }
    private void release() {
        mine=refused=false;
        if (hold.release() && service!=null) service.finish();
    }
    private void begin(String oneTime) {
        mine=true;
        began=SystemClock.elapsedRealtime();
        cancelled=false;
        prefs.edit().putString("unfinished",oneTime).remove("unfinishedNoted").apply();
    }
    private void finished() { prefs.edit().remove("unfinished").remove("unfinishedNoted").apply(); }
    private void noteEnded() {
        if (ended==null || endedNoted || listener!=null) return;
        SortNotice.interrupted(context,ended);
        endedNoted=true;
        if (prefs.contains("unfinished")) prefs.edit().putBoolean("unfinishedNoted",true).apply();
    }
    /** From the notification. Ends this run only, and the schedule stays as it is. */
    void stopRun() { stopRun(true); }
    private void stopRun(boolean byUser) {
        if (!sorting() && phase!=Phase.READING) return;
        if (oneTime()) stopOneTime();
        else {
            cancelled=true; autoAfter=false;
            skip=phase==Phase.READING;
            // Opening the app soon after must not start the same pass again.
            if (byUser) prefs.edit().putLong("lastCheck",System.currentTimeMillis()).apply();
        }
        refined=refused=true;
        cooling.wake();
        if (byUser) calmUntil=SystemClock.elapsedRealtime()+60_000;
    }
    /** Pictures moved just before a stop still reach the observers and would start the next pass. */
    boolean calm() { return SystemClock.elapsedRealtime()<calmUntil; }
    void limitReached() {
        if (!sorting() && phase!=Phase.READING || cancelled) return;
        ended=RunText.limit(existingPass,rechecking);
        endedNoted=false;
        stopRun(false);
        noteEnded();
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
        boolean here=listener!=null;
        worker.execute(()->{
            List<Photo> todo=current.recheckable();
            // In front of the user only stored vectors are compared, which takes a moment.
            if (here) todo.removeIf(p->!store.hasFeature(p));
            runModel(current,todo,Collections.emptyList(),false,true,here);
        });
    }

    /** Examples that weak albums still need. Before the first review it is not known which albums those are. */
    int backlog() {
        if (gallery==null) return 0;
        count();
        if (refill!=null && refill.gallery==gallery && refill.left>=0) return refill.left;
        return backlog;
    }
    private void count() {
        if (counted!=gallery) {
            counted=gallery;
            Set<String> weak=needy=reviewed(new AlbumRanking(gallery.book));
            int n=gallery.book.missing;
            for (Map.Entry<String,List<Photo>> e:gallery.book.waiting.entrySet())
                if (weak==null || weak.contains(e.getKey())) n+=e.getValue().size();
            backlog=n;
        }
    }
    /** How many examples of a reference album are in use. Empty for other albums. */
    String examplesOf(String album) {
        if (!BuildConfig.ART || gallery==null || !chosen.contains(album)) return "";
        count();
        boolean reading=refill!=null && refill.gallery==gallery;
        int[] n=reading?refill.progress(album,needy):gallery.book.progress(album,needy);
        return Refill.count(n[0],n[1],refillStep==Refill.Step.READ || phase==Phase.LEARNING);
    }
    String examplesText() {
        if (!BuildConfig.ART || gallery==null || gallery.examples.isEmpty() || !enabled()) return "";
        int left=refillStep==Refill.Step.OFF?backlog():refill==null?-1:refill.left;
        return Refill.text(Acceleration.all(context) && !refillBroken,refillStep,strain,left,gallery.examples.size());
    }
    private String strain() {
        android.os.PowerManager power=context.getSystemService(android.os.PowerManager.class);
        android.os.BatteryManager battery=context.getSystemService(android.os.BatteryManager.class);
        return Refill.strain(power==null?0:power.getCurrentThermalStatus(),power!=null && power.isPowerSaveMode(),
                battery==null?-1:battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY),
                battery!=null && battery.isCharging());
    }
    private void dropRefill() {
        main.removeCallbacks(refillLater);
        refill=null;
        refillStep=Refill.Step.OFF;
        worker.execute(this::closeRefill);
    }
    /** On the worker, before another run opens the models. */
    private void closeRefill() {
        if (open!=null) open.close();
        open=null;
    }
    /** Decides what to do next after every picture, so that nothing the user starts has to wait for more than one. */
    private void advance() {
        main.removeCallbacks(refillLater);
        if (stepping || !BuildConfig.ART) return;
        boolean possible=!refillBroken && gallery!=null && !gallery.examples.isEmpty();
        boolean npu=possible && listener!=null && !busy() && Acceleration.all(context);
        if (refill!=null && (!npu || refill.gallery!=gallery)) dropRefill();
        if (npu && refill==null && backlog()>0) {
            AlbumRanking ranking=new AlbumRanking(gallery.book);
            refill=new Refill(gallery,ranking,needy);
        }
        int left=refill==null?0:refill.left;
        String signature=refill!=null && refill.left==0 && refill.grown?new AlbumRanking(gallery.book).signature():"";
        boolean compare=npu && (!signature.isEmpty() && !signature.equals(lastCompared) || !compared && prefs.getBoolean("compareAgain",false));
        Refill.Step before=refillStep;
        strain=npu?strain():"";
        refillStep=Refill.next(npu,listener!=null,enabled(),busy(),!strain.isEmpty(),left,compare,listener!=null && listener.free());
        switch (refillStep) {
            case READ -> {
                stepping=true;
                Refill current=refill;
                worker.execute(()->read(current));
            }
            case WAIT -> main.postDelayed(refillLater,left==0?Refill.SOON:Refill.REST);
            case COMPARE -> {
                Gallery current=gallery;
                compared=true;
                lastCompared=signature;
                dropRefill();
                refine(current);
                return;
            }
            case OFF -> { if (refill!=null) worker.execute(this::closeRefill); }
        }
        if (refillStep!=before || left>=0) notifyUI(false);
    }
    private void read(Refill current) {
        boolean[] read=new boolean[1];
        boolean broken=false, usable=false;
        try {
            if (open!=current) { closeRefill(); open=current; }
            long from=SystemClock.elapsedRealtime(), whole=System.nanoTime();
            usable=current.step(context,store,unreadable,read,(ranking,weak)->{ review(ranking,weak); main.post(()->{ if (counted==current.gallery) needy=weak; }); });
            if (read[0]) { timed(from); Stages.done(whole,true,true); sample(); }
            if (current.left==0 && this.read>0)
                prefs.edit().putString("speed",RunText.speed(this.read,spent)).putString("stages",Stages.text()).apply();
        } catch (Exception | LinkageError | OutOfMemoryError e) {
            Log.w("LocalGallery","More examples not read: "+Problem.code(e));
            closeRefill();
            broken=true;
        }
        boolean stop=broken, replan=!usable;
        main.post(()->{
            stepping=false;
            // The next background pass reads the rest.
            if (stop) refillBroken=true;
            if (replan && refill==current) dropRefill();
            advance();
        });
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

    private void tested(TestStep at) {
        test=at;
        step=at.done(); total=at.open()?0:TestStep.ALL;
        notifyUI(false);
    }
    /** The seconds of a long step go on although nothing is reported. */
    private void tick() {
        main.removeCallbacks(tick);
        if (phase!=Phase.TESTING) return;
        notifyUI(false);
        main.postDelayed(tick,1_000);
    }
    void testAcceleration() {
        if (busy()) return;
        phase=Phase.TESTING; step=total=0;
        test=null;
        tick();
        worker.execute(()->{
            try { closeRefill(); Acceleration.test(context,at->main.post(()->tested(at))); }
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
                } else { notifyUI(true); advance(); }
            });
        });
    }

    void runNow() {
        if (busy() || !enabled()) return;
        requested=mine=true;
        began=SystemClock.elapsedRealtime();
        cancelled=false;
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
        begin("existing");
        phase=Phase.READING;
        step=total=0;
        hold(confirmedCount,false);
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
                runModel(batch,todo,Collections.emptyList(),move,move,false);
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
        begin("recheck");
        phase=current.book.missing>0?Phase.LEARNING:Phase.SCANNING;
        step=0; total=phase==Phase.LEARNING?current.book.missing:todo.size();
        // A new match must reach the next scheduled pass even if the gallery is unchanged.
        prefs.edit().remove("settled").apply();
        // Comparing again is quick. Only examples that were never analysed take long.
        hold(current.book.missing,false);
        notifyUI(true);
        worker.execute(()->runModel(current,todo,Collections.emptyList(),false,false,false));
    }

    void stopOneTime() {
        if (!oneTime()) return;
        cancelled=true;
        autoAfter=false;
        cooling.wake();
    }

    void activate(boolean move,boolean oldPhotos) {
        if (busy() || !configured()) return;
        prefs.edit().putBoolean("started",true).putBoolean("paused",false)
                .putBoolean("move",move).putBoolean("includeExisting",!BuildConfig.ART && oldPhotos).apply();
        cancelled=false;
        mine=true;
        began=SystemClock.elapsedRealtime();
        SortJob.arm(context);
        if (oldPhotos) SortJob.kick(context,800);
        read(true);
    }
    void pause() {
        prefs.edit().putBoolean("paused",true).apply();
        cancelled=true; autoAfter=false;
        cooling.wake();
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
        noteEnded();
        cooling.wake();
        if (listener==null && !busy() && Cooling.next(thermal(),false,false)!=Cooling.Step.GO) {
            main.post(()->{ finished.accept(true); SortJob.kick(context,Cooling.RETRY); });
            return;
        }
        if (SortJob.watching(id) && calm()) { main.post(()->finished.accept(false)); return; }
        if (mine && busy() && service!=null) {
            // The service already keeps the process running, so the job need not wait for a long run.
            // A resting run may need the phone awake to look at the temperature again.
            if (resting) service.update();
            mediaChanged();
            main.post(()->finished.accept(false));
            return;
        }
        jobs.put(id,finished);
        refined=false;
        if (!busy()) read(true);
        else mediaChanged();
    }
    void drop(int id) {
        jobs.remove(id);
        if (jobs.isEmpty() && listener==null && !mine && phase!=Phase.SAVING) cancelled=true;
        cooling.wake();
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
                    boolean halted=skip;
                    skip=false;
                    if (unchanged) {
                        phase=Phase.IDLE;
                        if (listener!=null || readAfter || autoAfter) {
                            readAfter=autoAfter=false;
                            read(true);
                            return;
                        }
                        prefs.edit().putLong("lastCheck",System.currentTimeMillis()).apply();
                        Log.i("LocalGallery","Unchanged gallery, no image query or inference");
                        release();
                        endJobs(false);
                        return;
                    }
                    gallery=snapshot;
                    problem=null;
                    settlePlans(snapshot);
                    if (snapshot.reset) message="갤러리 정보가 초기화되어 기존 사진을 다시 보호했어요.";
                    phase=Phase.IDLE;
                    boolean run=(analyse || autoAfter) && !halted && enabled() && (!BuildConfig.ART || !snapshot.examples.isEmpty());
                    autoAfter=false;
                    if (readAfter) { readAfter=false; read(run || analyse && !halted); return; }
                    boolean manualCheck=requested && !halted;
                    requested=false;
                    if (run && scan(snapshot)) return;
                    boolean more=refinable(snapshot);
                    if (settled && enabled() && !more) prefs.edit().putString("settled",mark).apply();
                    if (run) prefs.edit().putLong("lastCheck",System.currentTimeMillis()).apply();
                    release();
                    boolean hot=heated;
                    heated=false;
                    if (more && !refined && !hot && listener==null && !jobs.isEmpty()) { refine(snapshot); return; }
                    // The run finished after the user left, so nothing else asks for the remaining examples.
                    if (more && !refined && !cancelled && listener==null && jobs.isEmpty()) SortJob.kick(context,4_000);
                    if (manualCheck) message=run?"새로 정리할 사진이 없어요.":"참고 앨범과 사진 권한을 확인해 주세요.";
                    notifyUI(true);
                    endJobs(hot);
                    if (hot) SortJob.kick(context,Cooling.RETRY);
                    advance();
                });
            } catch (Exception e) {
                main.post(()->{
                    gallery=null;
                    problem=Problem.code(e);
                    failure(e,e instanceof SecurityException || !SortJob.canRead(context)?
                            "갤러리 접근 권한을 확인해 주세요.":"갤러리를 불러오지 못했어요. 화면의 오류 코드를 알려 주세요.");
                });
            }
        });
    }

    /** A picture as it was before a choice, so that the choice can be taken back exactly. */
    static final class Before {
        final Photo photo;
        final Verdict verdict;
        final Examples.Mark mark;
        /** Read and used on the worker only. Excluding a picture deletes its vector. */
        byte[] vector;
        Before(Photo photo,Verdict verdict,Examples.Mark mark) { this.photo=photo; this.verdict=verdict; this.mark=mark; }
    }
    private boolean selectable(String label) {
        return chosen.contains(label) && !excluded.excludes(label) && gallery.albums.containsKey(label);
    }
    /** Returns what the pictures were before, or null when nothing was changed. */
    List<Before> change(List<Photo> photos,String label) {
        if (busy() || gallery==null || photos.isEmpty()) return null;
        if (BuildConfig.ART && !Rules.SKIP.equals(label) &&
                !selectable(label)) return null;
        Map<Photo,Verdict> changes=new java.util.LinkedHashMap<>();
        for (Photo photo:photos) {
            Verdict current=gallery.answers.get(photo.key);
            if (current==null || current.done || excluded.excludes(photo.album())
                    || !photo.same(gallery.inputs.get(photo.key))) return null;
            changes.put(photo,current.change(label));
        }
        return apply(changes);
    }
    private List<Before> apply(Map<Photo,Verdict> changes) {
        String rev=gallery.revision;
        List<Before> earlier=new ArrayList<>();
        changes.forEach((photo,choice)->{
             earlier.add(new Before(photo,gallery.answers.put(photo.key,choice),gallery.book.marks.get(photo.key)));
             mark(photo,new Examples.Mark(photo.fingerprint(),choice.label,Examples.kind(choice)));
         });
        worker.execute(()->{
            try {
                for (Before b:earlier) if (changes.get(b.photo).label.equals(Rules.SKIP)) b.vector=store.feature(b.photo);
                store.saveChoices(changes,rev);
            } catch (RuntimeException e) { unsaved(); }
        });
        return earlier;
    }
    private void mark(Photo photo,Examples.Mark mark) {
        if (mark==null) gallery.book.marks.remove(photo.key); else gallery.book.marks.put(photo.key,mark);
        if (mark!=null && mark.kind>=0) gallery.book.personal.put(photo.key,photo);
        else gallery.book.personal.remove(photo.key);
    }
    private void unsaved() { main.post(()->{message="변경을 저장하지 못했어요.";read(false);}); }

    /** Takes choices back. Pictures that were moved or changed since stay as they are. */
    List<Before> restore(List<Before> earlier) {
        List<Before> back=new ArrayList<>();
        if (busy() || gallery==null) return back;
        for (Before b:earlier) {
            Verdict now=gallery.answers.get(b.photo.key);
            if (now==null || now.done || !b.photo.same(gallery.inputs.get(b.photo.key))) continue;
            gallery.answers.put(b.photo.key,b.verdict);
            mark(b.photo,b.mark);
            back.add(b);
        }
        String rev=gallery.revision;
        if (!back.isEmpty()) worker.execute(()->{
            try { store.restoreChoices(back,rev); } catch (RuntimeException e) { unsaved(); }
        });
        return back;
    }

    /** Pictures the user decided on in the meantime are left out. */
    List<Before> join(Photo confirmed,String label,List<Photo> similar) {
        if (busy() || gallery==null) return List.of();
        Map<Photo,Verdict> changes=new java.util.LinkedHashMap<>();
        for (Photo p:similar) if (gallery.undecided(p)) changes.put(p,gallery.answers.get(p.key).join(label,confirmed.key));
        return changes.isEmpty()?List.of():apply(changes);
    }

    /**
     * Looks for undecided pictures like the one the user just confirmed, without running a model.
     * Delivers nothing if the gallery was read again or the returned action was run first.
     */
    Runnable similar(Photo confirmed,String label,List<Photo> among,Consumer<List<Photo>> deliver) {
        Gallery snapshot=gallery;
        List<Photo> open=new ArrayList<>();
        for (Photo p:among) if (snapshot.undecided(p)) open.add(p);
        if (open.isEmpty()) return ()->{};
        // Examples of the other albums, with the choices made since the gallery was read.
        Map<Photo,String> others=new java.util.LinkedHashMap<>();
        for (Photo p:snapshot.examples.values()) {
            String album=snapshot.book.activeLabel(p);
            if (!album.equals(label) && !snapshot.answers.containsKey(p.key)) others.put(p,album);
        }
        snapshot.answers.forEach((key,v)->{
            Photo p=snapshot.inputs.get(key);
            if (p!=null && v.manual && v.ready() && !v.together() && !v.label.equals(label)) others.put(p,v.label);
        });
        java.util.concurrent.atomic.AtomicBoolean closed=new java.util.concurrent.atomic.AtomicBoolean();
        worker.execute(()->{
            if (closed.get()) return;
            try (Engine engine=new Engine(context)) {
                Set<String> weak=reviewed(new AlbumRanking(snapshot.book)), waiting=snapshot.book.waiting.keySet();
                engine.careful(weak==null?!waiting.isEmpty():!Collections.disjoint(weak,waiting));
                List<Photo> found=engine.similar(confirmed,open,others,store,closed::get);
                main.post(()->{ if (!closed.get() && gallery==snapshot && !found.isEmpty()) deliver.accept(found); });
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                Log.w("LocalGallery","Similar pictures unavailable: "+e.getClass().getSimpleName());
            }
        });
        return ()->closed.set(true);
    }

    Runnable rankAlbums(List<Photo> photos,Consumer<Map<String,Double>> deliver) {
        return rankAlbums(photos,false,deliver);
    }
    /**
     * The same order for the picture on the screen, delivered once and complete. Empty when it needs a model.
     * Albums that the picker would not offer are left out.
     */
    Runnable rankStored(Photo photo,Consumer<Map<String,Double>> deliver) {
        return rankAlbums(List.of(photo),true,scores->{
            Map<String,Double> open=new HashMap<>(scores);
            open.keySet().removeIf(label->!selectable(label));
            deliver.accept(open);
        });
    }
    private Runnable rankAlbums(List<Photo> photos,boolean stored,Consumer<Map<String,Double>> deliver) {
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
                if (stored && !changed.isEmpty()) for (Photo p:photos) if (!store.hasFeature(p)) {
                    main.post(()->{ if (!closed.get() && gallery==snapshot) deliver.accept(Map.of()); });
                    return;
                }
                if (!stored && !changed.isEmpty() && changed.size()<ranking.labels().size()) {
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
        began=SystemClock.elapsedRealtime();
        if (listener!=null || jobs.isEmpty()) mine=true;
        // Until this pass completes it counts as due, so opening the app resumes one that was cut off.
        if (mine) prefs.edit().remove("lastCheck").apply();
        phase=!todo.isEmpty() && current.book.missing>0 ? Phase.LEARNING : Phase.SCANNING;
        total=phase==Phase.LEARNING?current.book.missing:todo.size()+ready.size();
        step=0;
        hold(all(current,todo)+ready.size(),false);
        notifyUI(true);
        worker.execute(()->runModel(current,todo,ready,true,false,false));
        return true;
    }

    private static int all(Gallery g,List<Photo> todo) { return todo.isEmpty()?0:g.book.missing+todo.size(); }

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
                if (halted()) break;
                long from=SystemClock.elapsedRealtime();
                long whole=System.nanoTime();
                try { files.learn(model,e.getKey(),e.getValue(),store); timed(from); Stages.done(whole,true,listener!=null); sample(); }
                catch (IOException | SecurityException | IllegalArgumentException unavailable) { badRefs++; partial.add(e.getValue()); }
                report(Phase.LEARNING,before+ ++done,all);
            }
        }
        Log.i("LocalGallery","References: reused "+(examples.size()-fresh.size())+", analysed "+done+", failed "+badRefs);
        return partial;
    }
    private int badRefs, read;
    private long spent;
    /** The state of the phone now and then, while the settings may be open. */
    private void sample() {
        if (read%10==1) Stages.now(Vision.state(context));
        if (read%50==0) prefs.edit().putString("stages",Stages.text()).apply();
    }
    private void timed(long from) { read++; spent+=SystemClock.elapsedRealtime()-from; }
    /** Pictures reviewed before 0.8.2 have no stored vectors, so their album list would open slowly. */
    private void keepVectors(Gallery g,Engine model,AlbumRanking ranking,Set<String> partial) throws Exception {
        if (prefs.getBoolean("vectors",false)) return;
        for (Photo p:g.inputs.values()) {
            if (halted()) return;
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

    /** With grow, albums that need more examples get them before anything is decided. With brief, missing vectors wait. */
    private void runModel(Gallery g,List<Photo> todo,List<Transfer.Item> ready,boolean allowMove,boolean grow,boolean brief) {
        closeRefill();
        int examined=0, failed=0, attempted=0;
        badRefs=read=0; spent=0;
        Stages.reset();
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
                    if (halted()) break;
                    try {
                        boolean stored=!unread.contains(photo);
                        int copies=files.hits();
                        long from=SystemClock.elapsedRealtime(), whole=System.nanoTime();
                        Verdict v=stored?model.recall(photo,store):files.classify(model,photo,store);
                        boolean analysed=!stored && files.hits()==copies;
                        if (analysed) timed(from);
                        long write=System.nanoTime();
                        if (v==null) throw new IOException("사진이 바뀌었어요.");
                        store.save(photo,v,g.revision);
                        v.scores.keySet().removeAll(partial);
                        store.saveScores(photo,ranking,v.scores);
                        if (analysed) { Stages.add(Stages.Part.SAVE,write); Stages.done(whole,false,listener!=null); sample(); }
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
            if (refining && !brief) keepVectors(g,model,ranking,partial);
            if (!cancelled && !careful && (refining || rechecking)) prefs.edit().remove("compareAgain").apply();
            int moved=result.moved();
            String summary=(cancelled?"중단  ·  ":"")+examined+"장 분석"+(moved>0?"  ·  "+moved+"장 이동":"")+
                    (read>0?"  ·  "+RunText.speed(read,spent):"")+
                    (failed>0?"  ·  "+failed+"장 읽기 실패":"")+(badRefs>0?"  ·  예시 "+badRefs+"장 건너뜀":"");
            if (read>0) prefs.edit().putString("speed",RunText.speed(read,spent)).putString("stages",Stages.text()).apply();
            Log.i("LocalGallery","Processed "+examined+", moved "+moved+", errors "+failed+", reused "+hits+", ms "+(SystemClock.elapsedRealtime()-begin));
            boolean stopped=cancelled;
            main.post(()->{
                // A run compared again on screen shows its result there.
                if (!stopped && !refining && (!rechecking || listener==null)) {
                    if (!g.existingPass && !rechecking) prefs.edit().putLong("lastCheck",System.currentTimeMillis()).apply();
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
                    } else {
                        store.save(item.source,item.choice.finished(),rev);
                        if (after!=null) store.copied(after,item.choice);
                    }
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
        main.post(()->{
            phase=p; step=n; total=max;
            if (listener!=null) hold(max-n,false);
            notifyUI(false);
        });
    }

    private void complete(String summary,boolean transfer) {
        boolean interrupted=cancelled && !refining;
        if (oneTime() && ended==null) finished();
        existingPass=rechecking=refining=false;
        afterTransfer=transfer;
        message=listener!=null || transfer ? summary : "";
        if (listener!=null && ended!=null) { message=ended; ended=null; finished(); }
        phase=Phase.IDLE;
        readAfter=false;
        boolean next=autoAfter && !interrupted;
        autoAfter=false;
        if (!next) release();
        read(next);
    }
    private void failure(Throwable error,String summary) {
        if (oneTime()) finished();
        existingPass=rechecking=refining=false;
        Log.e("LocalGallery","Task failed with "+Problem.code(error));
        phase=Phase.IDLE;
        readAfter=autoAfter=requested=skip=heated=false;
        release();
        message=summary;
        notifyUI(true);
        endJobs(true);
    }
    private void notifyUI(boolean refresh) {
        if (service!=null) service.update();
        if (listener!=null) listener.state(refresh);
    }
}
