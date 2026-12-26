package app.illustsort;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

/**
 * Keeps the process and the CPU running for a run that began on screen, and shows its progress.
 * Organizer does all the work and decides when this starts and stops. Everything here is on the main thread.
 */
public final class ProgressService extends Service {
    private static final String CHANNEL="progress";
    private static final String STOP="app.illustsort.STOP_RUN", HIDE="app.illustsort.HIDE_PROGRESS";
    private static final int ID=122;
    /** Renewed while pictures are finished. A stuck run lets the phone sleep after this. */
    private static final long AWAKE=10*60_000L, RENEW=60_000L;
    private Organizer org;
    private PowerManager.WakeLock awake;
    private boolean up, hidden;
    private String title="";
    private long shownAt, renewedAt;

    /** False when Android does not allow it now. The run continues without the service. */
    static boolean start(Context context) {
        try {
            context.startForegroundService(new Intent(context,ProgressService.class));
            return true;
        } catch (IllegalStateException | SecurityException e) {
            Log.w("LocalGallery","Progress service not started: "+e.getClass().getSimpleName());
            return false;
        }
    }
    @Override public void onCreate() {
        super.onCreate();
        org=Organizer.get(this);
        NotificationChannel channel=new NotificationChannel(CHANNEL,"정리 진행 상황",NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("정리하는 동안 몇 장을 살펴봤는지 보여드려요.");
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }
    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        String action=intent==null?null:intent.getAction();
        if (STOP.equals(action) || HIDE.equals(action)) {
            if (HIDE.equals(action)) hidden=true;
            else org.stopRun();
            if (up) update(); else stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (up) return START_NOT_STICKY;
        boolean needed=org.holding(this);
        try {
            startForeground(ID,notification(),ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } catch (RuntimeException e) {
            // Android 15 refuses here when today's background time is used up.
            Log.w("LocalGallery","Progress service refused: "+e.getClass().getSimpleName());
            org.refused(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        up=true;
        if (!needed) { finish(); return START_NOT_STICKY; }
        awake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"illustsort:run");
        awake.setReferenceCounted(false);
        stayAwake();
        return START_NOT_STICKY;
    }
    private void stayAwake() {
        awake.acquire(AWAKE);
        renewedAt=SystemClock.elapsedRealtime();
    }

    /** Called for every reported step. */
    void update() {
        if (!up) return;
        long now=SystemClock.elapsedRealtime();
        if (awake!=null && now-renewedAt>=RENEW) stayAwake();
        // Posting again would bring back a notification the user swiped away.
        if (hidden || !RunText.due(title.equals(title()),now-shownAt)) return;
        try { getSystemService(NotificationManager.class).notify(ID,notification()); }
        catch (RuntimeException e) { Log.w("LocalGallery","Progress not shown: "+e.getClass().getSimpleName()); }
    }
    private String title() {
        return org.stopping()?"멈추는 중":org.resting()?RunText.HOT:RunText.title(org.phase,org.rechecking(),org.sortingExisting());
    }
    private PendingIntent command(String action,int request) {
        return PendingIntent.getService(this,request,new Intent(this,ProgressService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private Notification notification() {
        title=title();
        shownAt=SystemClock.elapsedRealtime();
        Notification.Builder note=new Notification.Builder(this,CHANNEL)
                .setSmallIcon(R.drawable.ic_notice)
                .setColor(SortNotice.COLOR)
                .setContentTitle(title)
                .setContentText(org.resting()?RunText.resting(org.step,org.total):RunText.amount(org.step,org.total))
                .setProgress(org.total,Math.min(org.step,org.total),org.total<=0)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
                .setContentIntent(SortNotice.openApp(this,ID))
                .setDeleteIntent(command(HIDE,2));
        if (!org.stopping()) note.addAction(new Notification.Action.Builder(null,"멈추기",command(STOP,1)).build());
        if (Build.VERSION.SDK_INT>=31) note.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return note.build();
    }

    /** Safe to call on every end path, more than once. */
    void finish() {
        release();
        if (up) {
            up=false;
            stopForeground(STOP_FOREGROUND_REMOVE);
            // An update posted just before this must not stay behind.
            getSystemService(NotificationManager.class).cancel(ID);
        }
        org.unheld(this);
        stopSelf();
    }
    private void release() {
        if (awake!=null && awake.isHeld()) awake.release();
        awake=null;
    }
    /** Android 15 and later allow this kind of service six hours a day in the background. */
    @Override public void onTimeout(int startId,int type) {
        Log.i("LocalGallery","Progress service reached its time limit");
        org.limitReached();
        finish();
    }
    @Override public void onDestroy() {
        release();
        up=false;
        org.unheld(this);
        super.onDestroy();
    }
}
