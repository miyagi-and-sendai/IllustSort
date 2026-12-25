package app.illustsort;

import android.Manifest;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Android schedules the batches. Only the optional live mode registers observers. */
public final class SortJob extends JobService {
    static final int WATCH=171, NOW=173, CATCHUP=174;
    private static final int[] WATCHERS={WATCH,172,175};
    private final Map<Integer,JobParameters> running=new HashMap<>();

    static boolean fullRead(Context context) {
        return context.checkSelfPermission(Build.VERSION.SDK_INT>=33?Manifest.permission.READ_MEDIA_IMAGES:
                Manifest.permission.READ_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED;
    }
    static boolean canRead(Context context) {
        return fullRead(context) || (Build.VERSION.SDK_INT>=34 &&
                context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)==PackageManager.PERMISSION_GRANTED);
    }
    static boolean enabled(Context context) {
        SharedPreferences p=context.getSharedPreferences("library",MODE_PRIVATE);
        return p.getBoolean("started",false) && !p.getBoolean("paused",false)
                && (!BuildConfig.ART || !p.getStringSet("chosen",Collections.emptySet()).isEmpty()) && canRead(context);
    }
    static boolean autoMove(Context context) {
        return context.getSharedPreferences("library",MODE_PRIVATE).getBoolean("move",false)
                && Environment.isExternalStorageManager() && fullRead(context) && enabled(context);
    }
    static int frequency(Context context) {
        return Cadence.valid(context.getSharedPreferences("library",MODE_PRIVATE)
                .getInt("frequency",Cadence.DEFAULT));
    }
    static boolean due(Context context) {
        return enabled(context) && Cadence.due(frequency(context),context
                .getSharedPreferences("library",MODE_PRIVATE).getLong("lastCheck",0),System.currentTimeMillis());
    }
    private static JobScheduler scheduler(Context c) { return c.getSystemService(JobScheduler.class); }
    /** A job saved by a version with another class name can no longer run. */
    private static JobInfo pending(Context c,int id) {
        JobInfo info=scheduler(c).getPendingJob(id);
        if (info==null || SortJob.class.getName().equals(info.getService().getClassName())) return info;
        scheduler(c).cancel(id);
        return null;
    }
    private static JobInfo.Builder job(Context c,int id) {
        return new JobInfo.Builder(id,new ComponentName(c,SortJob.class));
    }
    private static void queue(Context c,JobInfo info) {
        try {
            if (scheduler(c).schedule(info)!=JobScheduler.RESULT_SUCCESS)
                Log.w("LocalGallery","Cannot register system job "+info.getId());
        } catch (IllegalStateException | SecurityException e) {
            Log.w("LocalGallery","System job not available: "+e.getClass().getSimpleName());
        }
    }
    private static void watch(Context context,int id) {
        int nested=JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS;
        queue(context,job(context,id)
                .addTriggerContentUri(new JobInfo.TriggerContentUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,nested))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),nested))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(Uri.parse("content://media/"),0))
                .setTriggerContentUpdateDelay(4_000)
                .setRequiresBatteryNotLow(true)
                .setTriggerContentMaxDelay(30_000).build());
    }
    // One trigger can be doing inference while the next one fires. Never replace
    // either of those jobs when registering the next one-shot content observer.
    static int spareWatcher(int fired,Set<Integer> running) {
        for (int id:WATCHERS) if (id!=fired && !running.contains(id)) return id;
        throw new IllegalStateException("No free gallery observer");
    }
    static boolean watching(int id) {
        for (int candidate:WATCHERS) if (id==candidate) return true;
        return false;
    }
    static void arm(Context context) {
        JobScheduler s=scheduler(context);
        if (!enabled(context)) {
            for (int id:WATCHERS) s.cancel(id);
            s.cancel(NOW);
            s.cancel(CATCHUP);
            return;
        }
        int frequency=frequency(context);
        boolean registered=false;
        for (int id:WATCHERS) if (pending(context,id)!=null) {
            if (frequency!=0) s.cancel(id);
            else registered=true;
        }
        if (frequency==0 && !registered) watch(context,WATCH);
        long interval=Cadence.interval(frequency);
        JobInfo periodic=pending(context,CATCHUP);
        if (periodic==null || periodic.getIntervalMillis()!=interval)
            queue(context,job(context,CATCHUP).setPeriodic(interval,30*60_000L)
                    .setRequiresBatteryNotLow(true).setPersisted(true).build());
    }
    static void kick(Context context,long delay) {
        if (enabled(context) && pending(context,NOW)==null)
            queue(context,job(context,NOW).setMinimumLatency(delay).setRequiresBatteryNotLow(true).build());
    }

    @Override public boolean onStartJob(JobParameters params) {
        if (!enabled(this)) return false;
        int id=params.getJobId();
        if (watching(id)) {
            if (frequency(this)!=0) return false;
            watch(this,spareWatcher(id,running.keySet()));
            for (int active:running.keySet()) if (watching(active)) {
                Organizer.get(this).mediaChanged();
                return false;
            }
            // Do the work in this scheduled execution. A follow-up job with a
            // minimum latency may be batched for a long time on a sleeping phone.
        } else arm(this);
        running.put(id,params);
        Organizer.get(this).background(id,retry->{
            if (running.remove(id,params)) jobFinished(params,retry && id==NOW);
        });
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) {
        int id=params.getJobId();
        running.remove(id);
        Organizer.get(this).drop(id);
        if (enabled(this) && id!=NOW) kick(this,12_000);
        return id==NOW && enabled(this);
    }
}
