package app.illustsort;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.provider.MediaStore;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

final class Gallery {
    static final class Album {
        final String key;
        final Photo cover;
        int count;
        /** Created in the app. The folder appears with its first picture. */
        boolean planned;
        Album(String key) { this.key=key; cover=null; }
        Album(Photo first) { key=first.album(); cover=first; }
    }
    final Map<String,Album> albums=new LinkedHashMap<>();
    final Map<String,Photo> inputs=new LinkedHashMap<>();
    final Examples book=new Examples();
    final Map<String,Photo> examples=book.active;
    final Map<String,Verdict> answers=new LinkedHashMap<>();
    final Map<String,Move> moves=new LinkedHashMap<>();
    final Set<String> previous=new HashSet<>();
    final boolean existingPass;
    int remainingExisting;
    final String revision;
    boolean reset;
    int unavailable;
    Gallery(String rev,boolean existingPass) { revision=rev; this.existingPass=existingPass; }

    // A versioned generation is cheap to read even on a phone with 100,000 photos.
    // Never use this shortcut with partial photo access or across a settings change.
    static String checkpoint(Context context) {
        if (!SortJob.fullRead(context)) return null;
        SharedPreferences prefs=context.getSharedPreferences("library",Context.MODE_PRIVATE);
        StringBuilder mark=new StringBuilder(Engine.REVISION).append('|').append(BuildConfig.VERSION_CODE)
                .append('|').append(prefs.getLong("selectionRevision",0))
                .append('|').append(prefs.getBoolean("includeExisting",false))
                .append('|').append(SortJob.autoMove(context));
        Set<String> volumes=new TreeSet<>(MediaStore.getExternalVolumeNames(context));
        if (volumes.isEmpty()) return null;
        for (String volume:volumes) {
            String version=MediaStore.getVersion(context,volume);
            if (version==null) return null;
            long generation=MediaStore.getGeneration(context,volume);
            if (generation<0 || !version.equals(MediaStore.getVersion(context,volume))) return null;
            mark.append('|').append(volume).append(':').append(version).append(':').append(generation);
        }
        return mark.toString();
    }

    boolean settled(boolean moving) {
        if (unavailable!=0 || answers.size()!=inputs.size()) return false;
        if (moving) for (Map.Entry<String,Verdict> e:answers.entrySet())
            if (!previous.contains(e.getKey()) && !e.getValue().manual && e.getValue().ready()) return false;
        return true;
    }

    static Gallery read(Context context,Store store,Set<String> selected,AlbumExclusions excluded) throws IOException {
        return read(context,store,selected,excluded,false);
    }
    static Gallery read(Context context,Store store,Set<String> selected,AlbumExclusions excluded,boolean existingPass) throws IOException {
        SharedPreferences prefs=context.getSharedPreferences("library",Context.MODE_PRIVATE);
        ContentResolver resolver=context.getContentResolver();
        String rev=Engine.REVISION+"|"+prefs.getLong("selectionRevision",0);
        Gallery result=new Gallery(rev,existingPass);
        rebind(context,store,prefs);
        store.history(result.moves);
        store.readExamples(result.book);
        Set<String> recorded=store.recorded();
        Set<String> references=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        references.addAll(selected);
        for (String volume:new TreeSet<>(MediaStore.getExternalVolumeNames(context))) {
            String version=MediaStore.getVersion(context,volume);
            if (version==null) { result.unavailable++; continue; }
            String versionKey="version."+volume, startKey="start."+volume;
            String saved=prefs.getString(versionKey,null);
            long baseline=prefs.getLong(startKey,-1);
            if (!version.equals(saved) || baseline<0) {
                // A one-time request must not enrol a newly mounted or rebuilt volume.
                if (existingPass) { result.reset=true; return result; }
                baseline=MediaStore.getGeneration(context,volume);
                if (!version.equals(MediaStore.getVersion(context,volume)))
                    throw new IOException("갤러리가 바뀌었어요. 다시 연결해 주세요.");
                if (!prefs.edit().putString(versionKey,version).putLong(startKey,baseline).commit())
                    throw new IOException("갤러리 시작점을 저장할 수 없어요.");
                result.reset |= saved!=null;
            }
            try (Cursor c=resolver.query(MediaStore.Images.Media.getContentUri(volume),
                    Photo.COLUMNS,"is_pending=0 AND is_trashed=0",null,"generation_added DESC, _id DESC")) {
                if (c==null) throw new IOException("갤러리 목록을 불러오지 못했어요.");
                while (c.moveToNext()) {
                    Photo p=new Photo(c,volume,version);
                    if (!p.available) continue;
                    Move move=result.moves.get(p.key);
                    if (move!=null && move.modified==-1) store.reconcile(p,move,rev);
                    if (move!=null && move.matches(p)) move.current=p;
                    String key=p.album();
                    boolean blocked=excluded.excludes(key);
                    Examples.Mark mark=blocked?null:result.book.locate(p,move);
                    if (p.path.regionMatches(true,0,Rules.ROOT,0,Rules.ROOT.length())) continue;
                    Album a=result.albums.computeIfAbsent(key,k->new Album(p));
                    a.count++;
                    if (blocked || (mark!=null && mark.kind==Examples.PICKED)) continue;
                    boolean chosen=references.contains(key);
                    if (chosen && mark==null && (move==null || !move.automatic || !p.path.equals(move.to)))
                        result.book.album(p);
                    boolean older=p.added<=baseline;
                    Rules.Pass pass=older?Rules.Pass.EXISTING:Rules.Pass.NEW;
                    if (!Rules.allowed(pass,chosen,baseline,p.added,version,version,p.path)) continue;
                    boolean seen=recorded.contains(p.key) || move!=null;
                    if (older && !seen) result.remainingExisting++;
                    if (!Rules.include(existingPass,older,seen)) continue;
                    if (older && !existingPass) result.previous.add(p.key);
                    result.inputs.put(p.key,p);
                }
            }
            if (!version.equals(MediaStore.getVersion(context,volume)))
                throw new IOException("갤러리가 갱신 중이에요. 잠시 후 다시 시도해 주세요.");
        }
        for (String key:prefs.getStringSet("planned",java.util.Collections.emptySet()))
            if (selected.contains(key) && !excluded.excludes(key)) result.plan(key);
        Set<String> targets=new java.util.LinkedHashSet<>(result.albums.keySet());
        targets.retainAll(selected);
        result.book.prepare(targets);
        // The existing pass contains no rows with a saved result.
        if (existingPass) return result;
        result.moves.values().removeIf(move->move.modified==-1);
        store.load(result.inputs,result.answers,rev,result.previous);
        // Do not keep a reference to a previously selected destination after a settings change.
        result.answers.replaceAll((key,v)->{
            if (v.ready() && !targets.contains(v.label))
                return new Verdict(Rules.CHECK,"","참고 앨범을 다시 골라 주세요.","");
            if (!v.done && !v.hint.isEmpty() && !targets.contains(v.hint))
                return new Verdict(v.label,"",v.detail,"",v.manual,false);
            return v;
        });
        return result;
    }

    void plan(String key) {
        albums.computeIfAbsent(key,k->{ Album a=new Album(k); a.planned=true; return a; });
    }
    /** Runs once per MediaStore version, before any saved decision is read. */
    private static void rebind(Context context,Store store,SharedPreferences prefs) throws IOException {
        StringBuilder mark=new StringBuilder("s5");
        Map<String,String> versions=new LinkedHashMap<>();
        boolean complete=SortJob.fullRead(context);
        for (String volume:new TreeSet<>(MediaStore.getExternalVolumeNames(context))) {
            String version=MediaStore.getVersion(context,volume);
            if (version==null) { complete=false; continue; }
            versions.put(volume,version);
            mark.append('|').append(volume).append(':').append(version);
        }
        if (complete && mark.toString().equals(prefs.getString("bound",null))) return;
        List<Photo> photos=new ArrayList<>();
        for (Map.Entry<String,String> e:versions.entrySet()) {
            try (Cursor c=context.getContentResolver().query(MediaStore.Images.Media.getContentUri(e.getKey()),
                    Photo.COLUMNS,"is_pending=0 AND is_trashed=0",null,null)) {
                if (c==null) throw new IOException("갤러리 목록을 불러오지 못했어요.");
                while (c.moveToNext()) {
                    Photo p=new Photo(c,e.getKey(),e.getValue());
                    if (p.available) photos.add(p);
                }
            }
            if (!e.getValue().equals(MediaStore.getVersion(context,e.getKey())))
                throw new IOException("갤러리가 갱신 중이에요. 잠시 후 다시 시도해 주세요.");
        }
        store.rebind(photos);
        // With partial access some files are invisible, so try again once they appear.
        if (complete) prefs.edit().putString("bound",mark.toString()).apply();
    }

    boolean undecided(Photo p) {
        Verdict v=answers.get(p.key);
        return v!=null && v.recheckable() && !v.detail.equals(Verdict.UNREADABLE) && p.same(inputs.get(p.key));
    }
    /** Undecided photos the user can ask to compare again after changing the examples. */
    List<Photo> recheckable() {
        List<Photo> out=new ArrayList<>();
        for (Photo p:inputs.values()) {
            Verdict v=answers.get(p.key);
            if (v!=null && v.recheckable()) out.add(p);
        }
        return out;
    }
    List<Album> orderedAlbums() {
        ArrayList<Album> out=new ArrayList<>(albums.values());
        out.sort(Comparator.comparing(a->Rules.title(a.key),String.CASE_INSENSITIVE_ORDER));
        return out;
    }
    List<Photo> pending() {
        List<Photo> out=new ArrayList<>();
        for (Photo p:inputs.values())
            if (!previous.contains(p.key) && !answers.containsKey(p.key)) out.add(p);
        return out;
    }
    static Photo current(Context context,Photo p) {
        String v=MediaStore.getVersion(context,p.volume);
        if (v==null || !v.equals(p.version)) return null;
        try (Cursor c=context.getContentResolver().query(p.uri,Photo.COLUMNS,null,null,null)) {
            return c!=null && c.moveToFirst()?new Photo(c,p.volume,v):null;
        }
    }
    static boolean safeSource(Context ctx,Photo p,Set<String> selected,AlbumExclusions excluded,Rules.Pass pass) {
        if (excluded.excludes(p.album())) return false;
        SharedPreferences prefs=ctx.getSharedPreferences("library",Context.MODE_PRIVATE);
        long cutoff=prefs.getLong("start."+p.volume,-1);
        String album=p.album();
        for (String reference:selected) if (reference.equalsIgnoreCase(album)) return false;
        return Rules.allowed(pass,false,cutoff,p.added,prefs.getString("version."+p.volume,""),p.version,p.path)
                && p.same(current(ctx,p));
    }
}
