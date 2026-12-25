package app.illustsort;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.LruCache;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;

/** Read-only scan. Only the system confirmation in DuplicatePanel can trash anything. */
final class DuplicateScan {
    interface Progress { void update(int done,int all); }
    static final class Item {
        final Photo photo;
        final int width,height;
        final String protection;
        byte[] sketch;
        long pattern;
        String digest;
        Item(Photo p,int w,int h,String reason) {photo=p;width=w;height=h;protection=reason;}
        boolean locked() { return !protection.isEmpty(); }
        long pixels() { return (long)width*height; }
    }
    static final class Group {
        final List<Item> items=new ArrayList<>();
        final Set<Item> selected=new LinkedHashSet<>();
        boolean similar;
        Group(Item anchor) { items.add(anchor); }
        Item first() {return items.get(0);}
        void recommend() {
            selected.clear();
            Set<String> kept=new HashSet<>();
            for (Item it:items) if (DuplicateRules.recommend(it.digest,it.locked(),kept)) selected.add(it);
        }
        boolean toggle(Item item) {
            if (selected.remove(item)) return true;
            if (!DuplicateRules.canSelect(item.locked(),items.size(),selected.size())) return false;
            selected.add(item);return true;
        }
    }
    static final class Result {
        final List<Group> groups=new ArrayList<>();
        int checked,failed;
    }
    private final Context context;
    private final AlbumExclusions excluded;
    private final Set<String> references=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private final Set<String> examples;
    private static final String[] FIELDS=Arrays.copyOf(Photo.COLUMNS,Photo.COLUMNS.length+3);
    private static final int WIDTH=Photo.COLUMNS.length,HEIGHT=WIDTH+1,FAVORITE=WIDTH+2;
    static {
        FIELDS[WIDTH]="width";FIELDS[HEIGHT]="height";FIELDS[FAVORITE]="is_favorite";
    }
    private final LruCache<String,int[]> previews=new LruCache<>(36);
    private final byte[] buffer=new byte[65536];
    private final Set<String> noVisual=new HashSet<>();
    private final MessageDigest sha;
    DuplicateScan(Context app,Organizer org) {
        context=app.getApplicationContext();excluded=org.excluded;
        references.addAll(org.chosen);
        examples=new HashSet<>(org.gallery.book.personal.keySet());
        try { sha=MessageDigest.getInstance("SHA-256"); }
        catch (java.security.NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    private static void check() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }
    private Item item(Cursor c,String volume,String version) {
        Photo p=new Photo(c,volume,version);
        if (!p.available || p.path.regionMatches(true,0,Rules.ROOT,0,Rules.ROOT.length()) ||
                excluded.excludes(p.album())) return null;
        String reason=references.contains(p.album())?"참고 앨범":examples.contains(p.key)?"분류 예시":
                c.getInt(FAVORITE)!=0?"즐겨찾기":"";
        return new Item(p,c.getInt(WIDTH),c.getInt(HEIGHT),reason);
    }
    private List<Item> images() throws IOException {
        List<Item> files=new ArrayList<>();
        for (String volume:MediaStore.getExternalVolumeNames(context)) {
            String version=MediaStore.getVersion(context,volume);
            if (version==null) continue;
            try(Cursor c=context.getContentResolver().query(MediaStore.Images.Media.getContentUri(volume),
                    FIELDS,"is_trashed=0 AND is_pending=0",null,"_id ASC")) {
                if (c==null) throw new IOException();
                while (c.moveToNext()) {
                    check();
                    Item it=item(c,volume,version);
                    if (it!=null) files.add(it);
                }
            }
            if (!version.equals(MediaStore.getVersion(context,volume))) throw new IOException();
        }
        files.sort((a,b)->DuplicateRules.compare(a.locked(),a.pixels(),a.photo.size,a.photo.date,
                b.locked(),b.pixels(),b.photo.size,b.photo.date));
        return files;
    }
    private String digest(Photo p) throws IOException {
        sha.reset();
        long size=0;
        try (InputStream input=context.getContentResolver().openInputStream(p.uri)) {
            if (input==null) throw new IOException();
            int n;
            while ((n=input.read(buffer))!=-1) { check();sha.update(buffer,0,n);size+=n; }
        }
        if (size!=p.size) throw new IOException();
        return Base64.encodeToString(sha.digest(),Base64.NO_WRAP);
    }
    private int[] preview(Item it) throws IOException {
        Photo p=it.photo;
        int[] cached=previews.get(p.key);
        if (cached!=null) return cached;
        int side=DuplicateRules.SIDE*2;
        Bitmap bmp=ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.getContentResolver(),p.uri),
                (decoder,info,source)->{
                    if (info.isAnimated()) noVisual.add(p.key);
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    decoder.setTargetSize(side,side);
                    decoder.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB));
                });
        try {
            if (noVisual.contains(p.key)) return null;
            int[] pixels=new int[side*side];
            bmp.getPixels(pixels,0,side,0,0,side,side);
            int[] result=DuplicateRules.downsample(pixels);
            previews.put(p.key,result);return result;
        } finally {bmp.recycle();}
    }
    private boolean compare(Item a,Item b) throws IOException {
        if (!DuplicateRules.sameShape(a.width,a.height,b.width,b.height)) return false;
        int[] x=preview(a),y=preview(b);
        return x!=null && y!=null && DuplicateRules.equivalent(x,y);
    }
    private void signatures(SQLiteDatabase db,Item it,boolean hash,boolean visual) throws IOException {
        Photo p=it.photo;
        try (Cursor c=db.rawQuery("SELECT digest,sketch FROM copies WHERE id=? AND stamp=?",
                new String[]{p.key,p.fingerprint()})) {
            if (c.moveToFirst()) {
                it.digest=c.getString(0);
                if (!c.isNull(1)) it.sketch=c.getBlob(1);
            }
        }
        boolean changed=false;
        if (hash && it.digest==null) { it.digest=digest(p);changed=true; }
        if (visual && it.sketch==null) {
            try {
                int[] sample=preview(it);
                it.sketch=sample==null?new byte[0]:DuplicateRules.sketch(sample);changed=true;
            } catch (IOException | SecurityException | IllegalArgumentException unreadable) {
                if (it.digest==null) throw unreadable;
            }
        }
        if (it.sketch!=null && it.sketch.length==DuplicateRules.BYTES) it.pattern=DuplicateRules.pattern(it.sketch);
        else it.sketch=null;
        if (changed) {
            ContentValues row=new ContentValues();
            row.put("id",p.key);row.put("stamp",p.fingerprint());
            row.put("digest",it.digest);row.put("sketch",it.sketch);
            db.replaceOrThrow("copies",null,row);
        }
    }
    // At most seven changed bits guarantees one intact 8-bit band. Confirm using RGB
    // values and a fresh 64x64 decode. Never merge A with C solely because B matched.
    private static int band(long pattern,int n) {return (n<<8)|(int)((pattern>>>(n*8))&255);}
    private Group near(Item it,Map<Integer,List<Group>> index) throws IOException {
        Set<Group> seen=new HashSet<>();
        for (int k=0;k<8;k++) {
            List<Group> bucket=index.get(band(it.pattern,k));
            if (bucket==null) continue;
            for (Group group:bucket) {
                Item other=group.first();
                if (Long.bitCount(it.pattern^other.pattern)>7 || !seen.add(group)) continue;
                if (DuplicateRules.close(it.sketch,other.sketch) && compare(it,other)) return group;
            }
        }
        return null;
    }
    Result scan(boolean visual,Progress progress) throws IOException {
        List<Item> files=images();
        Result result=new Result();
        Map<Long,Integer> sizes=new HashMap<>();
        for (Item it:files) sizes.merge(it.photo.size,1,Integer::sum);
        List<Group> groups=new ArrayList<>();
        Map<String,Group> exact=new HashMap<>();
        Map<Integer,List<Group>> index=new HashMap<>();
        long last=0;
        try (SQLiteDatabase db=SQLiteDatabase.openOrCreateDatabase(
                new File(context.getCacheDir(),"copy-index-v2.db"),null)) {
            db.execSQL("CREATE TABLE IF NOT EXISTS copies(id TEXT PRIMARY KEY,stamp TEXT,digest TEXT,sketch BLOB)");
            db.beginTransaction();
            try {
                for (Item it:files) {
                    check();
                    if (SystemClock.elapsedRealtime()-last>200) {
                        progress.update(result.checked,files.size());last=SystemClock.elapsedRealtime();
                    }
                    if (++result.checked%128==0) {
                        db.setTransactionSuccessful();db.endTransaction();db.beginTransaction();
                    }
                    boolean hash=sizes.get(it.photo.size)>1;
                    boolean thumb=visual && Math.min(it.width,it.height)>=64 &&
                            (it.photo.mime.equals("image/jpeg") || it.photo.mime.equals("image/png") ||
                            it.photo.mime.equals("image/webp") || it.photo.mime.equals("image/heic") ||
                            it.photo.mime.equals("image/avif") || it.photo.mime.equals("image/heif"));
                    if (!hash && !thumb) continue;
                    try {
                        signatures(db,it,hash,thumb);
                        Group group=it.digest==null?null:exact.get(it.digest);
                        if (group==null && thumb && it.sketch!=null) {
                            group=near(it,index);
                            if (group!=null) group.similar=true;
                        }
                        if (group==null) {
                            group=new Group(it);groups.add(group);
                            if (thumb && it.sketch!=null) for (int k=0;k<8;k++)
                                index.computeIfAbsent(band(it.pattern,k),ignore->new ArrayList<>()).add(group);
                        } else {
                            group.items.add(it);
                            it.sketch=null;
                        }
                        if (it.digest!=null) exact.put(it.digest,group);
                    } catch (IOException | SecurityException | IllegalArgumentException e) { result.failed++; }
                }
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
        }
        for (Group g:groups) {
            if (g.items.size()<2) continue;
            boolean eligible=false;
            for (Item it:g.items) if (!it.locked()) eligible=true;
            if (eligible) {g.recommend(); result.groups.add(g);}
        }
        result.groups.sort(Comparator.comparing(g->g.similar));
        previews.evictAll();
        return result;
    }

    private void verify(Item it,boolean trash) throws IOException {
        Photo p=it.photo;
        if (!p.version.equals(MediaStore.getVersion(context,p.volume))) throw new IOException();
        try (Cursor c=context.getContentResolver().query(p.uri,FIELDS,null,null,null)) {
            if (c==null || !c.moveToFirst()) throw new IOException();
            Item now=item(c,p.volume,p.version);
            if (now==null || !p.same(now.photo) || (trash && now.locked())) throw new IOException();
        }
    }
    static final class Checked {
        final List<android.net.Uri> uris=new ArrayList<>();
        /** Changed or unreadable since the scan. Deselect these, keep every other choice. */
        final Map<Item,Group> skipped=new java.util.LinkedHashMap<>();
    }
    Checked validate(List<Group> groups) {
        previews.evictAll();
        Checked request=new Checked();
        for (Group g:groups) {
            if (g.selected.isEmpty()) continue;
            List<Item> kept=new ArrayList<>();
            for (Item it:g.items) if (!g.selected.contains(it) && unchanged(it,false)) kept.add(it);
            Map<Item,String> fresh=new HashMap<>();
            for (Item it:g.selected) {
                check();
                if (!g.items.contains(it) || !unchanged(it,true) || !survives(g,it,kept,fresh)) {
                    request.skipped.put(it,g);
                    continue;
                }
                request.uris.add(it.photo.uri);
                if (request.uris.size()==DuplicateRules.BATCH) return request;
            }
        }
        return request;
    }
    private boolean unchanged(Item it,boolean trash) {
        try { verify(it,trash); return true; }
        catch (IOException | SecurityException | IllegalArgumentException e) { return false; }
    }
    /** At least one picture that stays must still be readable and belong to the same set. */
    private boolean survives(Group g,Item it,List<Item> kept,Map<Item,String> fresh) {
        for (Item other:kept) if (it.digest!=null && it.digest.equals(other.digest)) {
            String a=contents(it,fresh),b=contents(other,fresh);
            if (a!=null && a.equals(b)) return true;
        }
        if (!g.similar) return false;
        for (Item other:kept) if (looksLike(it,other)) return true;
        // Similarity is not transitive. The set was formed around its first picture, so B may
        // stay while A and C go, even if B and C differ slightly more than the limit.
        Item anchor=g.first();
        if (it==anchor || !looksLike(it,anchor)) return false;
        for (Item other:kept) if (looksLike(anchor,other)) return true;
        return false;
    }
    private String contents(Item it,Map<Item,String> fresh) {
        if (!fresh.containsKey(it)) {
            String value=null;
            try { value=digest(it.photo); }
            catch (IOException | SecurityException | IllegalArgumentException unreadable) { /* Not a match. */ }
            fresh.put(it,value);
        }
        return fresh.get(it);
    }
    private boolean looksLike(Item a,Item b) {
        try { return compare(a,b); }
        catch (IOException | SecurityException | IllegalArgumentException unreadable) { return false; }
    }
}
