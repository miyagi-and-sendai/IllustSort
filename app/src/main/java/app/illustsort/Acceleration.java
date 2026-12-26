package app.illustsort;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.util.JsonReader;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/** A device-local, opt-in check. The profile of the test shows what really ran on the NPU. */
final class Acceleration {
    /** The result stays valid through app updates that keep the models and the driver. */
    static String version(Context c) {
        return "npu|"+BuildConfig.QNN+"|"+Npu.mark(c,Engine.FIRST.asset)+"|"+Npu.mark(c,Engine.SECOND.asset)+"|"+Build.FINGERPRINT;
    }
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("acceleration",Context.MODE_PRIVATE);
    }
    private static Set<String> models(Context c) {
        if (!BuildConfig.NPU) return Collections.emptySet();
        SharedPreferences p=prefs(c);
        if (!version(c).equals(p.getString("version",""))) return Collections.emptySet();
        if (Npu.crashed(c,p)) save(c,Collections.emptySet(),"NPU를 쓰던 중 앱이 멈춰 CPU로 바꿨어요.");
        return p.getStringSet("models",Collections.emptySet());
    }
    static boolean enabled(Context c,String model) { return models(c).contains(model); }
    /** Every model runs on the NPU. */
    static boolean all(Context c) { return models(c).size()==2; }
    static String status(Context c) {
        int n=models(c).size();
        return n==0?"CPU":n==1?"일부 켜짐":"켜짐";
    }
    static String report(Context c) {
        SharedPreferences p=prefs(c);
        return version(c).equals(p.getString("version",""))?p.getString("report",""):"";
    }
    /** On disk before it returns: a driver fault right after must find it. */
    private static void save(Context c,Set<String> active,String result) {
        prefs(c).edit().putString("version",version(c)).putStringSet("models",active)
                .putString("report",result).commit();
    }
    static void disable(Context c) { save(c,Collections.emptySet(),""); }
    static void fallback(Context c,ModelInput spec) {
        Set<String> keep=new HashSet<>(models(c));
        keep.remove(spec.asset);
        save(c,keep,spec.name+" 중 NPU 오류가 발생해 해당 모델을 CPU로 전환했어요.");
    }

    static void test(Context context,Consumer<TestStep> progress) {
        // If a device driver stops the process during testing, next startup stays on CPU.
        save(context,Collections.emptySet(),"NPU 시험 도중 앱이 멈춰 CPU를 사용해요.");
        Set<String> active=new HashSet<>();
        StringBuilder result=new StringBuilder(Npu.chip());
        if (!Npu.present(context)) {
            save(context,active,result+"\n이 휴대폰에서는 NPU를 지원하지 않아 CPU로 정리해요.");
            return;
        }
        ModelInput[] all={Engine.FIRST,Engine.SECOND};
        // The CPU is timed first, while nothing else runs.
        Object[] exact=new Object[all.length];
        for (int i=0;i<all.length;i++) {
            progress.accept(TestStep.cpu(i));
            try { exact[i]=new Exact(context,all[i]); }
            catch (Exception | LinkageError failure) { exact[i]=failure; }
        }
        build(context,all,progress);
        for (int i=0;i<all.length;i++) {
            ModelInput spec=all[i];
            progress.accept(TestStep.check(i));
            result.append("\n\n").append(spec.name).append("\n");
            try {
                if (exact[i] instanceof Throwable failure) throw new IllegalStateException(failure);
                if (check(context,spec,(Exact)exact[i],result)) active.add(spec.asset);
            } catch (Exception | LinkageError failure) {
                String why=String.valueOf(failure.getMessage());
                result.append("NPU 시험을 완료하지 못해 CPU를 사용해요.\n").append(failure.getClass().getSimpleName())
                        .append(": ").append(why,0,Math.min(160,why.length()));
            }
        }
        save(context,active,result.toString());
    }

    /** Two builds at once took no more memory than the larger one alone, about 2 GB. */
    private static final long ROOM=3_000_000_000L;
    static boolean together(int missing,long free,boolean failedBefore) { return missing>1 && free>=ROOM && !failedBefore; }
    /** Building takes most of a first test. A failure shows again in the check, so it is not reported here. */
    private static void build(Context context,ModelInput[] all,Consumer<TestStep> progress) {
        List<Integer> missing=new ArrayList<>();
        for (int i=0;i<all.length;i++) if (!Npu.graph(context,all[i].asset).isFile()) missing.add(i);
        SharedPreferences prefs=prefs(context);
        ActivityManager.MemoryInfo memory=new ActivityManager.MemoryInfo();
        context.getSystemService(ActivityManager.class).getMemoryInfo(memory);
        if (together(missing.size(),memory.availMem,prefs.getBoolean("together",false))) {
            // If Android ends the app for memory, the next test builds one at a time.
            prefs.edit().putBoolean("together",true).commit();
            progress.accept(TestStep.build(0,true,SystemClock.elapsedRealtime()));
            Thread other=new Thread(()->build(context,all[1]));
            other.start();
            build(context,all[0]);
            boolean interrupted=false;
            while (other.isAlive()) try { other.join(); } catch (InterruptedException e) { interrupted=true; }
            if (interrupted) Thread.currentThread().interrupt();
        } else for (int i:missing) {
            progress.accept(TestStep.build(i,false,SystemClock.elapsedRealtime()));
            build(context,all[i]);
        }
        prefs.edit().remove("together").apply();
    }
    private static void build(Context context,ModelInput spec) {
        long from=SystemClock.elapsedRealtime();
        try (Vision made=new Vision(context,spec,true,"")) {
            Log.i("LocalGallery","NPU graph built, ms "+(SystemClock.elapsedRealtime()-from));
        } catch (Exception | LinkageError e) { Log.w("LocalGallery","NPU graph not built: "+e.getClass().getSimpleName()); }
    }

    private static final int RUNS=3;
    /** The middle time of the runs. Fills outputs when given. */
    private static long measure(Vision model,float[][] outputs) throws Exception {
        long[] times=new long[RUNS];
        for (int i=0;i<RUNS;i++) {
            long t=SystemClock.elapsedRealtimeNanos();
            float[] out=model.sample(73+i);
            times[i]=SystemClock.elapsedRealtimeNanos()-t;
            if (outputs!=null) outputs[i]=out;
        }
        Arrays.sort(times);
        return times[RUNS/2];
    }
    /** What the CPU answers, and how fast. */
    private static final class Exact {
        final float[][] answers=new float[RUNS][];
        final long time;
        Exact(Context context,ModelInput spec) throws Exception {
            try (Vision cpu=new Vision(context,spec,false)) { cpu.sample(37); time=measure(cpu,answers); }
        }
    }
    private static boolean check(Context context,ModelInput spec,Exact exact,StringBuilder result) throws Exception {
        File dir=new File(context.getCacheDir(),"acceleration-probe");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        String prefix=new File(dir,"probe").getAbsolutePath();
        // The same inputs everywhere. Sessions are closed between tests to bound memory.
        float[][] out=new float[RUNS][];
        long base=exact.time, device;
        int[] nodes;
        long opening=SystemClock.elapsedRealtimeNanos();
        try (Vision hardware=new Vision(context,spec,true,prefix)) {
            opening=SystemClock.elapsedRealtimeNanos()-opening;
            hardware.sample(37);
            String path=hardware.finishProfile();
            nodes=path!=null && path.startsWith(prefix)?assigned(new File(path)):new int[2];
            device=measure(hardware,out);
        } finally {
            File[] files=dir.listFiles((parent,name)->name.startsWith("probe") && name.endsWith(".json"));
            if (files!=null) for (File trace:files) if (!trace.delete()) trace.deleteOnExit();
        }
        double least=1;
        for (int i=0;i<RUNS;i++) least=Math.min(least,InferenceCheck.similarity(exact.answers[i],out[i]));
        result.append(String.format(Locale.KOREA,"CPU %.1f ms · NPU %.1f ms\n유사도 %.5f · 여는 시간 %.1f초\nNPU 묶음 %d개 · CPU에 남은 연산 %d개\n",
                base/1e6,device/1e6,least,opening/1e9,nodes[0],nodes[1]));
        boolean ran=nodes[0]>0, same=least>=InferenceCheck.SAME, faster=InferenceCheck.faster(base,device);
        result.append(!ran?"NPU 실행이 확인되지 않아 CPU를 사용해요.":!same?"계산 결과가 달라 CPU를 사용해요.":
                !faster?"시간 차이가 작거나 느려 CPU를 사용해요.":"NPU 적용");
        return ran && same && faster;
    }
    /** Steps of one run on the NPU and on the CPU. The NPU runs everything it takes in one go as a single step. */
    private static int[] assigned(File trace) throws IOException {
        int[] nodes=new int[2];
        try (JsonReader reader=new JsonReader(new BufferedReader(new FileReader(trace)))) {
            reader.beginArray();
            while (reader.hasNext()) {
                String name="", provider="";
                reader.beginObject();
                while (reader.hasNext()) {
                    String key=reader.nextName();
                    if (key.equals("name")) name=reader.nextString();
                    else if (!key.equals("args")) reader.skipValue();
                    else {
                        reader.beginObject();
                        while (reader.hasNext()) if (reader.nextName().equals("provider")) provider=reader.nextString(); else reader.skipValue();
                        reader.endObject();
                    }
                }
                reader.endObject();
                if (name.endsWith("_kernel_time")) nodes[provider.startsWith("QNN")?0:1]++;
            }
            reader.endArray();
        }
        return nodes;
    }

    private Acceleration() {}
}
