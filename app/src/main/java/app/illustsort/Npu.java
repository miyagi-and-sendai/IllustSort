package app.illustsort;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Process;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/** The Hexagon NPU of Snapdragon phones through Qualcomm's QNN driver. Everything else stays on the CPU. */
final class Npu {
    static boolean present(Context c) {
        return Build.VERSION.SDK_INT>=31 && qualcomm(Build.SOC_MANUFACTURER) && new File(libs(c),"libQnnHtp.so").isFile();
    }
    static boolean qualcomm(String maker) { return "QTI".equalsIgnoreCase(maker) || "Qualcomm".equalsIgnoreCase(maker); }
    static String chip() { return Build.VERSION.SDK_INT>=31?Build.SOC_MANUFACTURER+" "+Build.SOC_MODEL:Build.HARDWARE; }
    private static String libs(Context c) { return c.getApplicationInfo().nativeLibraryDir; }

    /** The DSP loads its own half of the driver from this path. It has to be set before the first session. */
    private static synchronized void prepare(Context c,OrtSession.SessionOptions options) throws OrtException {
        try {
            String path=libs(c)+";/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp";
            if (!path.equals(Os.getenv("ADSP_LIBRARY_PATH"))) Os.setenv("ADSP_LIBRARY_PATH",path,true);
        } catch (ErrnoException e) { throw new IllegalStateException(e); }
        options.addQnn(Map.of("backend_path",libs(c)+"/libQnnHtp.so","enable_htp_fp16_precision","1",
                "htp_performance_mode","sustained_high_performance","htp_graph_finalization_optimization_mode","3"));
    }

    interface Options { OrtSession.SessionOptions create() throws OrtException; }
    private static final Map<String,String> marks=new java.util.concurrent.ConcurrentHashMap<>();
    /** Names a graph after all it was built from: the model, the driver, the options above and the system. */
    static String mark(Context c,String asset) {
        return marks.computeIfAbsent(asset,a->{
            String model;
            try (java.util.zip.ZipFile apk=new java.util.zip.ZipFile(c.getPackageCodePath())) {
                java.util.zip.ZipEntry e=apk.getEntry("assets/"+a);
                model=Long.toHexString(e.getCrc())+"-"+e.getSize();
            } catch (java.io.IOException | RuntimeException e) { model="app"+BuildConfig.VERSION_CODE; }
            return mark(model,BuildConfig.QNN,Build.FINGERPRINT);
        });
    }
    static String mark(String model,String driver,String system) {
        return Integer.toHexString((driver+"|fp16-3|"+system).hashCode())+"-"+model;
    }
    private static File dir(Context c) { return new File(c.getNoBackupFilesDir(),"npu"); }
    static File graph(Context c,String asset) { return new File(dir(c),asset+"-"+mark(c,asset)+".ctx"); }
    /** Graphs of other models, drivers or systems are of no use and large. */
    static void tidy(Context c) {
        File[] all=dir(c).listFiles();
        if (all==null) return;
        List<File> keep=BuildConfig.NPU?List.of(graph(c,Engine.FIRST.asset),graph(c,Engine.SECOND.asset)):List.of();
        for (File f:all) if (!keep.contains(f)) f.delete();
    }
    /** Building the graph for the NPU is slow, so the built one is kept until the model, the driver or the system changes. */
    static OrtSession open(Context c,OrtEnvironment env,String asset,ByteBuffer model,Options options) throws OrtException {
        File dir=dir(c), built=graph(c,asset), fresh=new File(dir,asset+".new");
        if (built.isFile()) {
            try (OrtSession.SessionOptions o=options.create()) { prepare(c,o); return env.createSession(built.getPath(),o); }
            catch (OrtException e) { Log.w("LocalGallery","Stored NPU graph refused: "+e.getCode()); built.delete(); }
        }
        File[] old=dir.listFiles((d,name)->name.startsWith(asset));
        if (old!=null) for (File f:old) f.delete();
        // Both models may be built at once, so the other one can create the folder first.
        dir.mkdirs();
        if (dir.isDirectory()) {
            try (OrtSession.SessionOptions o=options.create()) {
                prepare(c,o);
                o.addConfigEntry("ep.context_enable","1");
                o.addConfigEntry("ep.context_embed_mode","1");
                o.addConfigEntry("ep.context_file_path",fresh.getPath());
                OrtSession session=env.createSession(model.duplicate(),o);
                if (fresh.isFile() && !fresh.renameTo(built)) fresh.delete();
                return session;
            } catch (OrtException e) { Log.w("LocalGallery","NPU graph not kept: "+e.getCode()); fresh.delete(); }
        }
        try (OrtSession.SessionOptions o=options.create()) { prepare(c,o); return env.createSession(model.duplicate(),o); }
    }

    // A driver fault ends the process without an exception. The note left here tells the next start.
    private static int open;
    static synchronized void enter(SharedPreferences prefs) {
        if (open++==0) prefs.edit().putInt("running",Process.myPid()).commit();
    }
    static synchronized void leave(SharedPreferences prefs) {
        if (--open==0) prefs.edit().remove("running").apply();
    }
    /** True when the previous process crashed in native code while the NPU was in use. */
    static synchronized boolean crashed(Context c,SharedPreferences prefs) {
        int pid=prefs.getInt("running",0);
        if (pid==0 || open>0) return false;
        prefs.edit().remove("running").apply();
        List<ApplicationExitInfo> ends=c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null,pid,1);
        return !ends.isEmpty() && fault(ends.get(0).getReason(),ends.get(0).getStatus());
    }
    /** Android also ends processes for memory or when the user closes the app. Those say nothing about the driver. */
    static boolean fault(int reason,int status) {
        return reason==ApplicationExitInfo.REASON_CRASH_NATIVE || reason==ApplicationExitInfo.REASON_ANR ||
                reason==ApplicationExitInfo.REASON_SIGNALED && (status==4 || status==6 || status==7 || status==8 || status==11);
    }
    private Npu() {}
}
