package app.illustsort;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.util.JsonReader;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtProvider;

/** A device-local, opt-in check. NNAPI can choose NPU or GPU. Registration alone
 * is not evidence that any part of a model actually ran on the accelerator. */
final class Acceleration {
    private static final String VERSION=BuildConfig.VERSION_CODE+"|"+Build.FINGERPRINT;
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("acceleration",Context.MODE_PRIVATE);
    }
    private static Set<String> models(Context c) {
        SharedPreferences p=prefs(c);
        return VERSION.equals(p.getString("version",""))?p.getStringSet("models",Collections.emptySet()):Collections.emptySet();
    }
    static boolean enabled(Context c,String model) { return models(c).contains(model); }
    static String status(Context c) {
        int n=models(c).size();
        return n==0?"CPU":n==1?"일부 가속":"가속 켜짐";
    }
    static String report(Context c) {
        SharedPreferences p=prefs(c);
        return VERSION.equals(p.getString("version",""))?p.getString("report",""):"";
    }
    private static void save(Context c,Set<String> active,String result) {
        prefs(c).edit().putString("version",VERSION).putStringSet("models",active)
                .putString("report",result).apply();
    }
    static void disable(Context c) { save(c,Collections.emptySet(),""); }
    static void fallback(Context c,ModelInput spec) {
        Set<String> keep=new HashSet<>(models(c));
        keep.remove(spec.asset);
        save(c,keep,spec.name+" 중 가속 오류가 발생해 해당 모델을 CPU로 전환했어요.");
    }

    static void test(Context context) {
        // If a device driver stops the process during testing, next startup stays on CPU.
        disable(context);
        Set<String> active=new HashSet<>();
        StringBuilder result=new StringBuilder();
        if (!OrtEnvironment.getAvailableProviders().contains(OrtProvider.NNAPI)) {
            save(context,active,"이 환경에서는 NNAPI를 사용할 수 없어 CPU로 정리해요.");
            return;
        }
        for (ModelInput spec:new ModelInput[]{Engine.FIRST,Engine.SECOND}) {
            if (result.length()!=0) result.append("\n\n");
            result.append(spec.name).append("\n");
            try { if (check(context,spec,result)) active.add(spec.asset); }
            catch (Exception | LinkageError failure) { result.append("가속 시험을 완료하지 못해 CPU를 사용해요."); }
        }
        save(context,active,result.toString());
    }

    private static boolean check(Context context,ModelInput spec,StringBuilder result) throws Exception {
        File dir=new File(context.getCacheDir(),"acceleration-probe");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        String prefix=new File(dir,"probe").getAbsolutePath();
        // Compare the same three inputs. Sessions are closed between tests to bound memory.
        long[] base=new long[3],device=new long[3];
        float[][] reference=new float[3][];
        try (Vision cpu=new Vision(context,spec,false,null)) {
            cpu.sample(37);
            for (int i=0;i<base.length;i++) {
                long t=SystemClock.elapsedRealtimeNanos();
                reference[i]=cpu.sample(73+i);
                base[i]=SystemClock.elapsedRealtimeNanos()-t;
            }
        }
        Arrays.sort(base);
        try (Vision hardware=new Vision(context,spec,true,prefix)) {
            hardware.sample(37);
            String path=hardware.finishProfile();
            if (path==null || !path.startsWith(prefix) || !assigned(new File(path))) {
                result.append("가속 실행이 확인되지 않아 CPU를 사용해요.");
                return false;
            }
            for (int i=0;i<device.length;i++) {
                long t=SystemClock.elapsedRealtimeNanos();
                float[] out=hardware.sample(73+i);
                device[i]=SystemClock.elapsedRealtimeNanos()-t;
                if (!InferenceCheck.matches(reference[i],out)) {
                    result.append("계산 결과가 달라 CPU를 사용해요.");
                    return false;
                }
            }
        } finally {
            File[] files=dir.listFiles((parent,name)->name.startsWith("probe") && name.endsWith(".json"));
            if (files!=null) for (File trace:files) if (!trace.delete()) trace.deleteOnExit();
        }
        Arrays.sort(device);
        boolean use=InferenceCheck.faster(base[1],device[1]);
        result.append(String.format(Locale.KOREA,"CPU %.1f ms · NNAPI %.1f ms\n",base[1]/1e6,device[1]/1e6));
        result.append(use?"가속 적용":"시간 차이가 작거나 느려 CPU를 사용해요.");
        return use;
    }
    private static boolean assigned(File trace) throws IOException {
        try (JsonReader reader=new JsonReader(new BufferedReader(new FileReader(trace)))) {
            reader.beginArray();
            while (reader.hasNext()) {
                reader.beginObject();
                while (reader.hasNext()) {
                    if (!reader.nextName().equals("args")) { reader.skipValue(); continue; }
                    reader.beginObject();
                    while (reader.hasNext()) {
                        if (!reader.nextName().equals("provider")) reader.skipValue();
                        else if ("NnapiExecutionProvider".equalsIgnoreCase(reader.nextString())) return true;
                    }
                    reader.endObject();
                }
                reader.endObject();
            }
            reader.endArray();
        }
        return false;
    }

    private Acceleration() {}
}
