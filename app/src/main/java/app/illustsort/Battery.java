package app.illustsort;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

/** Android's battery optimisation for this app. The user decides, and every run works either way. */
final class Battery {
    static boolean exempt(Context context) {
        return context.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(context.getPackageName());
    }
    /** Once per occasion, and never when there is nothing left to change. */
    static boolean offer(boolean exempt,boolean seen) { return !exempt && !seen; }

    /** Asks to turn it off. When it already is, opens the list where it can be turned on again. */
    // Google Play restricts this request. The app is only distributed as an APK on GitHub.
    @SuppressLint("BatteryLife")
    static boolean open(Activity screen) {
        Uri app=Uri.fromParts("package",screen.getPackageName(),null);
        Intent list=new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        Intent details=new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,app);
        Intent[] ways=exempt(screen)?new Intent[]{list,details}:
                new Intent[]{new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,app),list,details};
        for (Intent way:ways) {
            try { screen.startActivity(way); return true; }
            catch (ActivityNotFoundException | SecurityException e) {
                Log.w("LocalGallery","Battery settings screen unavailable: "+e.getClass().getSimpleName());
            }
        }
        return false;
    }
    private Battery() {}
}
