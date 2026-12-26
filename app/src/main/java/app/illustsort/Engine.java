package app.illustsort;

import android.content.Context;
import android.graphics.Bitmap;
import java.io.DataInputStream;
import java.nio.ByteBuffer;

final class Engine implements AutoCloseable {
    static final int EDGE=768;
    static final String REVISION = "wdvit3-ccip24-w8-v1";
    private static final float[] HALF={.5f,.5f,.5f};
    private static final float[] MEAN={.48145466f,.4578275f,.40821073f};
    private static final float[] STD={.26862954f,.26130258f,.27577711f};
    static final ModelInput FIRST=new ModelInput("그림 특징 비교","wd.onnx",true,448,"vector",0xffffffff,true,HALF,HALF);
    static final ModelInput SECOND=new ModelInput("캐릭터 비교","ccip.onnx",false,384,"output",0xffffffff,false,MEAN,STD);
    private final Context context;
    private final float[] art;
    private final Matcher matcher=new Matcher();
    private Vision visual, ccip;
    Engine(Context context) throws Exception {
        this.context=context;
        try (DataInputStream in=Vision.binary(context,"art.bin")) { art=Vision.read(in,Matcher.N+1); }
    }
    private float[] scene(Bitmap image) throws Exception {
        if (visual==null) visual=new Vision(context,FIRST);
        long from=System.nanoTime();
        float[] v=Rules.normalize(visual.run(image));
        Stages.add(Stages.Part.FIRST,from);
        return v;
    }
    private float[] character(Bitmap image) throws Exception {
        if (ccip==null) ccip=new Vision(context,SECOND);
        long from=System.nanoTime();
        float[] v=Rules.normalize(ccip.run(image));
        Stages.add(Stages.Part.SECOND,from);
        return v;
    }
    static final int FEATURE_BYTES=8*Matcher.N;
    private static float[][] saved(Photo p,Store db) {
        byte[] raw=db.feature(p);
        if (raw==null || raw.length!=FEATURE_BYTES) return null;
        float[][] pair=new float[2][Matcher.N];
        ByteBuffer.wrap(raw).asFloatBuffer().get(pair[0]).get(pair[1]);
        return pair;
    }
    private static void save(Photo p,float[] scene,float[] character,Store db) {
        ByteBuffer out=ByteBuffer.allocate(FEATURE_BYTES);
        out.asFloatBuffer().put(scene).put(character);
        long from=System.nanoTime();
        db.feature(p,out.array());
        Stages.add(Stages.Part.SAVE,from);
    }
    /** Uses the stored vectors. False when this picture has to be analysed first. */
    boolean reference(Photo p,String label,Store db) {
        float[][] pair=saved(p,db);
        if (pair!=null) matcher.add(label,new Matcher.Example(p.key,pair[0],pair[1]));
        return pair!=null;
    }
    void reference(Photo p,String label,Store db,Bitmap image) throws Exception {
        float[] s=scene(image), c=character(image);
        save(p,s,c,db);
        matcher.add(label,new Matcher.Example(p.key,s,c));
    }
    java.util.Set<String> weak() { return matcher.weak(); }
    void careful(boolean on) { matcher.lead=on?Matcher.CAREFUL:Matcher.LEAD; }

    /** The vectors stay with the picture, so a later comparison needs no model. */
    Verdict classify(Bitmap image,Photo p,Store db) throws Exception {
        float[] s=scene(image);
        float margin=Matcher.artMargin(s,art);
        if (margin<0) return Verdict.skip("사진이나 화면 캡처로 보여요.");
        float[] c=character(image);
        save(p,s,c,db);
        return compare(s,c,margin);
    }
    /** Null when nothing is stored for this picture. */
    Verdict recall(Photo p,Store db) {
        float[][] pair=saved(p,db);
        return pair==null?null:compare(pair[0],pair[1],Matcher.artMargin(pair[0],art));
    }
    private Verdict compare(float[] s,float[] c,float margin) {
        java.util.Map<String,Float> scores=new java.util.LinkedHashMap<>();
        Verdict result=matcher.find(s,c,margin,scores,null);
        result.scores=scores;
        return result;
    }
    /** The open pictures that clearly go with the confirmed one. Uses stored vectors only. */
    java.util.List<Photo> similar(Photo confirmed,java.util.List<Photo> open,java.util.Map<Photo,String> others,
                                  Store db,java.util.function.BooleanSupplier closed) {
        java.util.List<Photo> found=new java.util.ArrayList<>();
        float[][] pair=saved(confirmed,db);
        if (pair==null) return found;
        Matcher.Example sure=new Matcher.Example(confirmed.key,pair[0],pair[1]);
        java.util.Map<Photo,float[][]> near=new java.util.LinkedHashMap<>();
        for (Photo p:open) {
            if (closed.getAsBoolean()) return found;
            float[][] v=saved(p,db);
            // Without the other albums this is only the distance to the confirmed picture.
            if (v!=null && matcher.joins(sure,v[0],v[1],Matcher.artMargin(v[0],art))) near.put(p,v);
        }
        if (near.isEmpty()) return found;
        // An album that is only partly known may hide a closer match.
        for (java.util.Map.Entry<Photo,String> e:others.entrySet()) {
            if (closed.getAsBoolean()) return found;
            if (!reference(e.getKey(),e.getValue(),db)) careful(true);
        }
        near.forEach((p,v)->{ if (matcher.joins(sure,v[0],v[1],Matcher.artMargin(v[0],art))) found.add(p); });
        return found;
    }
    java.util.Map<String,Float> rank(Photo p,Store db) throws Exception {
        float[][] pair=saved(p,db);
        if (pair==null) {
            Bitmap image=Vision.decode(context,p.uri,EDGE);
            try { pair=new float[][]{scene(image),character(image)}; }
            finally { image.recycle(); }
            save(p,pair[0],pair[1],db);
        }
        java.util.Map<String,Float> scores=new java.util.LinkedHashMap<>();
        matcher.find(pair[0],pair[1],0,scores,p.key);
        return scores;
    }
    @Override public void close() throws Exception {
        try { if (visual!=null) visual.close(); } finally { if (ccip!=null) ccip.close(); }
    }
}
