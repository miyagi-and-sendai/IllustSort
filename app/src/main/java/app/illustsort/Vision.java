package app.illustsort;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.channels.FileChannel;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

/** Single inference worker. A reusable direct tensor stays alive for its entire session. */
final class Vision implements AutoCloseable {
    private final Context context;
    private final ModelInput spec;
    private final OrtEnvironment env;
    private final ByteBuffer model;
    private final Pace pace=new Pace();
    private OrtSession session;
    private boolean accelerated;
    private final boolean benchmarking;
    private final OnnxTensor tensor;
    private final FloatBuffer direct;
    private OnnxTensor outputTensor;
    private FloatBuffer outputBuffer;
    private Map<String,OnnxTensor> pinned;
    private float[] detections;
    private final Map<String,OnnxTensor> inputs;
    private final Set<String> outputs;
    private final int[] pixels;
    private final float[] values;
    private final Bitmap square;
    private final Canvas canvas;
    private final Rect destination=new Rect();
    private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);

    Vision(Context context,ModelInput spec) throws IOException,OrtException {
        this(context,spec,Acceleration.enabled(context,spec.asset));
    }
    Vision(Context context,ModelInput spec,boolean accelerated) throws IOException,OrtException {
        this(context,spec,accelerated,null);
    }
    /** With a profile this is a test: it never changes to the CPU on its own. An empty name records nothing. */
    Vision(Context context,ModelInput spec,boolean accelerated,String profile) throws IOException,OrtException {
        this.context=context;
        this.spec=spec;
        this.accelerated=accelerated;
        benchmarking=profile!=null;
        int side=spec.side;
        env=OrtEnvironment.getEnvironment();
        env.setTelemetry(false);
        model=map(spec.asset);
        if (guarded()) Npu.enter(Acceleration.prefs(context));
        try { session=open(accelerated,profile); }
        catch (OrtException | RuntimeException | LinkageError error) {
            if (!accelerated || benchmarking) { unguard(); throw error; }
            toCpu();
        }
        try {
            pixels=new int[side*side];
            values=new float[pixels.length*3];
            square=Bitmap.createBitmap(side,side,Bitmap.Config.ARGB_8888);
            canvas=new Canvas(square);
            direct=ByteBuffer.allocateDirect(values.length*Float.BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer();
            tensor=OnnxTensor.createTensor(env,direct,new long[]{1,3,side,side});
            inputs=Collections.singletonMap(session.getInputNames().iterator().next(),tensor);
            outputs=Collections.singleton(spec.output);
        } catch (OrtException | RuntimeException | Error e) {
            session.close();
            unguard();
            throw e;
        }
    }
    private ByteBuffer map(String asset) throws IOException {
        try (AssetFileDescriptor fd=context.getAssets().openFd(asset);
             FileInputStream file=fd.createInputStream()) {
            return file.getChannel().map(FileChannel.MapMode.READ_ONLY,fd.getStartOffset(),fd.getLength());
        }
    }
    // The test writes its own note before it starts.
    private boolean guarded() { return accelerated && !benchmarking; }
    private void unguard() { if (guarded()) Npu.leave(Acceleration.prefs(context)); }

    private int wanted() {
        PowerManager power=context.getSystemService(PowerManager.class);
        boolean constrained=power!=null && (power.isPowerSaveMode() ||
                power.getCurrentThermalStatus()>=PowerManager.THERMAL_STATUS_MODERATE);
        return Pace.wanted(constrained,Runtime.getRuntime().availableProcessors());
    }
    /** Heat, power saving and the cores this process may use now. */
    static String state(Context context) {
        PowerManager power=context.getSystemService(PowerManager.class);
        String cores="";
        try (java.io.BufferedReader in=new java.io.BufferedReader(new java.io.FileReader("/proc/thread-self/status"))) {
            for (String line;(line=in.readLine())!=null;) if (line.startsWith("Cpus_allowed_list:")) cores=" · 쓸 수 있는 코어 "+line.substring(18).trim();
        } catch (IOException | RuntimeException unavailable) { /* Only information. */ }
        return "발열 단계 "+(power==null?"?":power.getCurrentThermalStatus())+(power!=null && power.isPowerSaveMode()?" · 절전":"")+cores;
    }
    private OrtSession open(boolean hardware,String profile) throws OrtException {
        long from=System.nanoTime();
        int threads=pace.start(wanted(),SystemClock.elapsedRealtime());
        OrtSession made=hardware?Npu.open(context,env,spec.asset,model,()->options(threads,profile)):cpu(threads,profile);
        if (!benchmarking) Stages.opened(spec.title,(hardware?"NPU":"CPU "+threads+"스레드")+" · "+state(context),from);
        return made;
    }
    private OrtSession cpu(int threads,String profile) throws OrtException {
        try (OrtSession.SessionOptions opts=options(threads,profile)) {
            if (spec.lean) opts.addConfigEntry("optimization.disable_specified_optimizers","ConstantFolding");
            return env.createSession(model.duplicate(),opts);
        }
    }
    static OrtSession.SessionOptions options(int threads,String profile) throws OrtException {
        OrtSession.SessionOptions opts=new OrtSession.SessionOptions();
        try {
            opts.setIntraOpNumThreads(threads);
            opts.setInterOpNumThreads(1);
            opts.addConfigEntry("session.intra_op.allow_spinning","0");
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            if (profile!=null && !profile.isEmpty()) opts.enableProfiling(profile);
            return opts;
        } catch (OrtException | RuntimeException | Error e) { opts.close(); throw e; }
    }

    private void toCpu() throws OrtException {
        unguard();
        accelerated=false;
        Acceleration.fallback(context,spec);
        session=open(false,null);
    }
    /** A session keeps the threads it was opened with, so a short warm spell would slow a whole run. */
    private void adapt() throws OrtException {
        long now=SystemClock.elapsedRealtime();
        if (accelerated || benchmarking || !pace.due(now) || !pace.changed(wanted(),now)) return;
        session.close();
        session=open(false,null);
    }

    static Bitmap decode(Context context, Uri uri, int edge) throws IOException {
        ImageDecoder.Source src = ImageDecoder.createSource(context.getContentResolver(), uri);
        return ImageDecoder.decodeBitmap(src, (decoder, info, source) -> {
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            float ratio = Math.min(1f, (float) edge / Math.max(w, h));
            decoder.setTargetSize(Math.max(1,Math.round(w*ratio)), Math.max(1,Math.round(h*ratio)));
            decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB));
        });
    }

    static DataInputStream binary(Context context, String asset) throws IOException {
        return new DataInputStream(new BufferedInputStream(context.getAssets().open(asset), 32768));
    }
    static float[] read(DataInputStream stream, int n) throws IOException {
        float[] a = new float[n];
        for (int i=0;i<n;i++) a[i]=stream.readFloat();
        return a;
    }

    float[] run(Bitmap image) throws OrtException {
        adapt();
        int side=spec.side,w=side,h=side;
        if (spec.fit) {
            float ratio=(float)side/Math.max(image.getWidth(),image.getHeight());
            w=Math.max(1,Math.round(image.getWidth()*ratio));
            h=Math.max(1,Math.round(image.getHeight()*ratio));
        }
        int x=spec.detector?0:(side-w)/2,y=spec.detector?0:(side-h)/2;
        canvas.drawColor(spec.background);
        destination.set(x,y,x+w,y+h);
        canvas.drawBitmap(image,null,destination,paint);
        square.getPixels(pixels,0,side,0,0,side,side);
        return predict();
    }

    // Exercise the same packing and graph on deterministic patterns, without gallery access.
    float[] sample(int seed) throws OrtException {
        for (int i=0;i<pixels.length;i++) {
            seed=1664525*seed+1013904223;
            pixels[i]=0xff000000|(seed>>>8);
        }
        float[] result=predict();
        return result==detections?result.clone():result;
    }
    String finishProfile() throws OrtException { return session.endProfiling(); }

    private float[] predict() throws OrtException {
        spec.pack(pixels,values);
        direct.clear();
        direct.put(values);
        direct.rewind();
        try {
            float[] result=infer();
            if (accelerated) for (float v:result) if (!Float.isFinite(v))
                throw new IllegalStateException("잘못된 가속 결과");
            return result;
        } catch (OrtException | RuntimeException | LinkageError error) {
            if (!accelerated || benchmarking) throw error;
            session.close();
            toCpu();
            return infer();
        }
    }
    private float[] infer() throws OrtException {
        // YOLOX returns over 300,000 floats per crop. The decoder consumes them
        // synchronously, so they need not be copied into two fresh buffers each time.
        if (spec.detector) {
            if (pinned==null) {
                TensorInfo info=(TensorInfo)session.getOutputInfo().get(spec.output).getInfo();
                if (info.getNumElements()>0 && info.getNumElements()<=1_000_000) {
                    detections=new float[(int)info.getNumElements()];
                    outputBuffer=ByteBuffer.allocateDirect(detections.length*Float.BYTES)
                            .order(ByteOrder.nativeOrder()).asFloatBuffer();
                    outputTensor=OnnxTensor.createTensor(env,outputBuffer,info.getShape());
                    pinned=Collections.singletonMap(spec.output,outputTensor);
                } else pinned=Collections.emptyMap();
            }
            if (!pinned.isEmpty()) {
                try (OrtSession.Result ignored=session.run(inputs,pinned)) {
                    outputBuffer.rewind();
                    outputBuffer.get(detections);
                    outputBuffer.rewind();
                    return detections;
                }
            }
        }
        try (OrtSession.Result result=session.run(inputs,outputs)) {
            FloatBuffer buf=((OnnxTensor)result.get(0)).getFloatBuffer();
            float[] data=new float[buf.remaining()];
            buf.get(data);
            return data;
        }
    }
    public void close() throws OrtException {
        if (outputTensor!=null) outputTensor.close();
        tensor.close();
        try { session.close(); } finally { unguard(); square.recycle(); }
    }
}
