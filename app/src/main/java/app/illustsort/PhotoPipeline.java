package app.illustsort;

import android.content.Context;
import android.graphics.Bitmap;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Decode at most one photo ahead. All inference, decisions and writes stay in order. */
final class PhotoPipeline implements AutoCloseable {
    /** This file itself cannot be decoded, unlike a lost permission or a deleted file. */
    static final class Unreadable extends IOException {
        Unreadable(Throwable cause) { super("사진을 읽을 수 없어요.",cause); }
    }
    static boolean broken(Throwable cause) {
        // SOURCE_EXCEPTION means the read was interrupted, so the next pass may succeed.
        return cause instanceof android.graphics.ImageDecoder.DecodeException e
                ? e.getError()!=android.graphics.ImageDecoder.DecodeException.SOURCE_EXCEPTION
                : cause instanceof IllegalArgumentException;
    }
    private static final class Frame {
        final Bitmap image;
        final ByteBuffer digest;
        Frame(Bitmap image,ByteBuffer digest) { this.image=image; this.digest=digest; }
    }
    private final Context context;
    private final List<Photo> photos;
    private final ExecutorService decoder=Executors.newSingleThreadExecutor();
    private final Set<Long> repeatedSizes=new HashSet<>();
    private final Map<ByteBuffer,Verdict> matches=new LinkedHashMap<ByteBuffer,Verdict>(128,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<ByteBuffer,Verdict> e) { return size()>256; }
    };
    private ByteBuffer scratch;
    private Future<Frame> next;
    private int index, hits;

    PhotoPipeline(Context context,List<Photo> photos) {
        this.context=context;
        this.photos=photos;
        Set<Long> seen=new HashSet<>();
        for (Photo p:photos) if (!seen.add(p.size)) repeatedSizes.add(p.size);
        schedule();
    }
    int hits() { return hits; }
    private void schedule() {
        if (index>=photos.size()) { next=null; return; }
        Photo p=photos.get(index++);
        next=decoder.submit(()->{
            long from=System.nanoTime();
            Bitmap image=Vision.decode(context,p.uri,Engine.EDGE);
            Stages.add(Stages.Part.DECODE,from);
            try { return new Frame(image,repeatedSizes.contains(p.size)?digest(image):null); }
            catch (Exception | Error failure) { image.recycle(); throw failure; }
        });
    }
    // Size only shortlists duplicates. Compare the full decoded model input, including
    // orientation, alpha and dimensions. Never reuse a manual decision or transfer result.
    private ByteBuffer digest(Bitmap image) throws Exception {
        if (image.getConfig()!=Bitmap.Config.ARGB_8888) return null;
        int bytes=image.getByteCount()+12;
        if (scratch==null || scratch.capacity()<bytes) scratch=ByteBuffer.allocate(bytes);
        scratch.clear();
        scratch.putInt(image.getWidth()).putInt(image.getHeight()).putInt(image.hasAlpha()?1:0);
        image.copyPixelsToBuffer(scratch);
        scratch.flip();
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        hash.update(scratch);
        return ByteBuffer.wrap(hash.digest());
    }
    private Frame take(Photo expected) throws Exception {
        if (next==null || photos.get(index-1)!=expected) throw new IllegalStateException("분류 순서가 바뀌었어요.");
        long from=System.nanoTime();
        try { Frame frame=next.get(); Stages.add(Stages.Part.WAIT,from); return frame; }
        catch (ExecutionException e) {
            if (e.getCause() instanceof Error error) throw error;
            if (broken(e.getCause())) throw new Unreadable(e.getCause());
            throw new IOException("사진을 읽을 수 없어요.",e.getCause());
        } finally { schedule(); }
    }
    void learn(Engine model,Photo expected,String label,Store db) throws Exception {
        Bitmap image=take(expected).image;
        try { model.reference(expected,label,db,image); } finally { image.recycle(); }
    }
    Verdict classify(Engine model,Photo expected,Store db) throws Exception {
        Frame frame=take(expected);
        try {
            if (frame.digest==null) return model.classify(frame.image,expected,db);
            Verdict known=matches.get(frame.digest);
            if (known!=null) { hits++; return known; }
            Verdict prediction=model.classify(frame.image,expected,db);
            matches.put(frame.digest,prediction);
            return prediction;
        } finally { frame.image.recycle(); }
    }
    @Override public void close() {
        decoder.shutdown();
        if (next==null) return;
        // Release an already-submitted decode on cancellation or inference failure.
        try { next.get().image.recycle(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        catch (ExecutionException ignored) { /* Failed decodes own no bitmap. */ }
    }
}
