package app.illustsort;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

final class SortNotice {
    static final String CHANNEL="sorted";
    static final String ACTION="app.illustsort.SHOW_RESULT";
    static final String TARGET="result_tab";
    static final int COLOR=BuildConfig.ART?0xff60419c:0xff19634c;
    private static final int ID=121, INTERRUPTED=123;

    static void channel(Context context) {
        NotificationChannel channel=new NotificationChannel(CHANNEL,"정리 결과",NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("정리를 마치면 옮긴 수와 확인할 수를 알려드려요.");
        channel.setShowBadge(true);
        context.getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }
    static boolean permitted(Context context) {
        if (Build.VERSION.SDK_INT>=33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            return false;
        NotificationManager manager=context.getSystemService(NotificationManager.class);
        NotificationChannel channel=manager.getNotificationChannel(CHANNEL);
        return manager.areNotificationsEnabled() &&
                (channel==null || channel.getImportance()!=NotificationManager.IMPORTANCE_NONE);
    }
    static void publish(Context context,SharedPreferences prefs,BatchSummary result) {
        if (result.empty()) return;
        prefs.edit().putString("lastSummary",result.description())
                .putString("lastDestination",result.destination())
                .putLong("summaryTime",System.currentTimeMillis()).putBoolean("unsent",true).apply();
        deliver(context,prefs);
    }
    // The first pass can finish while the user is answering the Android notification prompt.
    static void deliver(Context context,SharedPreferences prefs) {
        if (!prefs.getBoolean("unsent",false) || !permitted(context)) return;
        long age=System.currentTimeMillis()-prefs.getLong("summaryTime",0);
        if (age<0 || age>15*60_000L) {
            prefs.edit().remove("unsent").apply();
            return;
        }
        if (Build.VERSION.SDK_INT>=33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return;
        try {
            channel(context);
            String message=prefs.getString("lastSummary","");
            Intent intent=new Intent(context,MainActivity.class).setAction(ACTION)
                    .putExtra(TARGET,prefs.getString("lastDestination",BatchSummary.REVIEW))
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent open=PendingIntent.getActivity(context,ID,intent,
                    PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            Notification notification=new Notification.Builder(context,CHANNEL)
                    .setSmallIcon(R.drawable.ic_notice)
                    .setColor(COLOR)
                    .setContentTitle(BuildConfig.ART?"그림 정리를 마쳤어요":"사진 정리를 마쳤어요")
                    .setContentText(message)
                    .setStyle(new Notification.BigTextStyle().bigText(message))
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setOnlyAlertOnce(true).setAutoCancel(true).setContentIntent(open).build();
            context.getSystemService(NotificationManager.class).notify(ID,notification);
            prefs.edit().remove("unsent").apply();
        } catch (RuntimeException e) {
            // A channel can be disabled or permission revoked between the check and the call.
            Log.w("LocalGallery","Summary notification unavailable: "+e.getClass().getSimpleName());
        }
    }
    static PendingIntent openApp(Context context,int request) {
        return PendingIntent.getActivity(context,request,new Intent(context,MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }
    /** A run ended early while nobody was looking. Says whether the user has to start it again. */
    static void interrupted(Context context,String message) {
        if (!permitted(context)) return;
        try {
            channel(context);
            context.getSystemService(NotificationManager.class).notify(INTERRUPTED,new Notification.Builder(context,CHANNEL)
                    .setSmallIcon(R.drawable.ic_notice).setColor(COLOR)
                    .setContentTitle("그림 정리를 멈췄어요").setContentText(message)
                    .setStyle(new Notification.BigTextStyle().bigText(message))
                    .setCategory(Notification.CATEGORY_STATUS).setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setAutoCancel(true).setContentIntent(openApp(context,INTERRUPTED)).build());
        } catch (RuntimeException e) {
            Log.w("LocalGallery","Interruption notice unavailable: "+e.getClass().getSimpleName());
        }
    }
    static void clearInterrupted(Context context) {
        context.getSystemService(NotificationManager.class).cancel(INTERRUPTED);
    }
    private SortNotice() {}
}
