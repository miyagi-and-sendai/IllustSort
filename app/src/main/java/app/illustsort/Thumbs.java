package app.illustsort;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Bound thumbnail work when the user scrolls rapidly. No thumbnail cache on disk. */
final class Thumbs {
    private final Context app;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor workers=new ThreadPoolExecutor(2,2,10,TimeUnit.SECONDS,
            new LinkedBlockingDeque<>(48),new ThreadPoolExecutor.DiscardOldestPolicy());
    private final LruCache<String,Bitmap> cache=new LruCache<>(24*1024*1024) {
        @Override protected int sizeOf(String id,Bitmap img) { return img.getAllocationByteCount(); }
    };
    Thumbs(Context context) {app=context.getApplicationContext();}
    void show(ImageView image,Photo p,boolean large) {
        String tag=p.key+"|"+p.modified+"|"+large;
        image.setTag(tag);
        Bitmap cached=cache.get(tag);
        image.setImageBitmap(cached);
        image.setContentDescription(p.name);
        if (cached!=null) return;
        WeakReference<ImageView> reference=new WeakReference<>(image);
        workers.execute(()->{
            try {
                Bitmap bmp;
                if (large) bmp=Vision.decode(app,p.uri,1280);
                else {
                    try { bmp=app.getContentResolver().loadThumbnail(p.uri,new Size(384,384),null); }
                    catch (IOException e) { bmp=Vision.decode(app,p.uri,384); }
                }
                Bitmap finalBitmap=bmp;
                main.post(()->{
                    ImageView v=reference.get();
                    if (!workers.isShutdown() && v!=null && tag.equals(v.getTag())) {
                        if (!large) cache.put(tag,finalBitmap);
                        v.setImageBitmap(finalBitmap);
                    }
                });
            } catch (Exception | OutOfMemoryError ignored) {
                main.post(()->{
                    ImageView v=reference.get();
                    if (v!=null && tag.equals(v.getTag())) v.setContentDescription("미리보기 없음");
                });
            }
        });
    }
    void clear() { cache.evictAll(); workers.getQueue().clear(); }
    void close() { workers.shutdownNow(); clear(); }
}
