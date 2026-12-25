package app.illustsort;

import android.content.Context;
import android.graphics.Bitmap;
import java.io.DataInputStream;
import java.nio.ByteBuffer;

final class Engine implements AutoCloseable {
    static final int EDGE=768;
    static final String REVISION = "siglip2-ccip24-w8-v2";
    private static final float[] HALF={.5f,.5f,.5f};
    private static final float[] MEAN={.48145466f,.4578275f,.40821073f};
    private static final float[] STD={.26862954f,.26130258f,.27577711f};
    static final ModelInput FIRST=new ModelInput("그림 판별","siglip.onnx",224,"pooler_output",0xffffffff,false,HALF,HALF);
    static final ModelInput SECOND=new ModelInput("캐릭터 비교","ccip.onnx",384,"output",0xffffffff,false,MEAN,STD);
    private final Context context;
    private final float[][] prompts=new float[16][];
    private final Matcher matcher=new Matcher();
    private Vision visual, ccip;
    Engine(Context context) throws Exception {
        this.context=context;
        try (DataInputStream in=Vision.binary(context,"prompts.bin")) {
            for (int i=0;i<prompts.length;i++) prompts[i]=Vision.read(in,Matcher.N);
        }
    }
    private float[] scene(Bitmap image) throws Exception {
        if (visual==null) visual=new Vision(context,FIRST);
        return Rules.normalize(visual.run(image));
    }
    private float[] character(Bitmap image) throws Exception {
        if (ccip==null) ccip=new Vision(context,SECOND);
        return Rules.normalize(ccip.run(image));
    }
    static final int FEATURE_BYTES=8*Matcher.N;
    boolean reference(Photo p,String label,Store db) throws Exception {
        byte[] cached=db.feature(p);
        float[] s, c;
        boolean reuse=cached!=null && cached.length==FEATURE_BYTES;
        if (reuse) {
            s=new float[Matcher.N]; c=new float[Matcher.N];
            ByteBuffer.wrap(cached).asFloatBuffer().get(s).get(c);
        } else {
            Bitmap image=Vision.decode(context,p.uri,768);
            try { s=scene(image); c=character(image); }
            finally { image.recycle(); }
            ByteBuffer out=ByteBuffer.allocate(8*Matcher.N);
            out.asFloatBuffer().put(s).put(c);
            db.feature(p,out.array());
        }
        matcher.add(label,new Matcher.Example(p.key,s,c));
        return !reuse;
    }
    Verdict classify(Bitmap image) throws Exception {
        float[] s=scene(image);
        float margin=Matcher.artMargin(s,prompts);
        if (margin<-.012f) return Verdict.skip("사진이나 화면 캡처로 보여요.");
        java.util.Map<String,Float> scores=new java.util.LinkedHashMap<>();
        Verdict result=matcher.find(s,character(image),margin,scores,null);
        result.scores=scores;
        return result;
    }
    java.util.Map<String,Float> rank(Photo p) throws Exception {
        Bitmap image=Vision.decode(context,p.uri,EDGE);
        try {
            java.util.Map<String,Float> scores=new java.util.LinkedHashMap<>();
            matcher.find(scene(image),character(image),0,scores,p.key);
            return scores;
        } finally { image.recycle(); }
    }
    @Override public void close() throws Exception {
        try { if (visual!=null) visual.close(); } finally { if (ccip!=null) ccip.close(); }
    }
}
