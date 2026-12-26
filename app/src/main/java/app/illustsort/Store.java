package app.illustsort;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.Map;
import java.util.HashSet;
import java.util.Set;

/** Only predictions, review choices and derived example vectors live here. */
final class Store extends SQLiteOpenHelper {
    Store(Context context) { super(context,"gallery.db",null,5); }
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE results(id TEXT PRIMARY KEY, stamp TEXT, rev TEXT, label TEXT, hint TEXT,"+
                " detail TEXT, example TEXT, manual INTEGER, done INTEGER)");
        createHistory(db);
        createFeedback(db);
        createRankings(db);
        db.execSQL("CREATE TABLE features(id TEXT PRIMARY KEY, stamp TEXT, rev TEXT, embedding BLOB)");
    }
    public void onUpgrade(SQLiteDatabase db,int old,int now) {
        if (old<2) createHistory(db);
        else if (old<5) db.execSQL("ALTER TABLE moves ADD COLUMN stamp TEXT");
        if (old<4) createRankings(db);
        if (old<3) {
            createFeedback(db);
            db.execSQL("INSERT INTO feedback SELECT id,stamp,label,0 FROM results "+
                    "WHERE manual=1 AND label NOT IN ('','-') ORDER BY rowid");
        }
    }
    private void createRankings(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE rankings(id TEXT PRIMARY KEY,stamp TEXT,rev TEXT,scores BLOB)");
    }
    Map<String,Float> scores(Photo p,AlbumRanking ranking) {
        try (Cursor c=getReadableDatabase().query("rankings",new String[]{"scores"},
                "id=? AND stamp=? AND rev=?",new String[]{p.key,p.fingerprint(),AlbumRanking.FORMAT},null,null,null)) {
            return c.moveToFirst()?ranking.unpack(c.getBlob(0)):java.util.Collections.emptyMap();
        }
    }
    void saveScores(Photo p,AlbumRanking ranking,Map<String,Float> scores) {
        if (scores.isEmpty()) return;
        ContentValues row=identity(p,AlbumRanking.FORMAT);
        row.put("scores",ranking.pack(scores));
        getWritableDatabase().replaceOrThrow("rankings",null,row);
    }
    private void createFeedback(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE feedback(id TEXT PRIMARY KEY, stamp TEXT, label TEXT, kind INTEGER)");
    }
    private void createHistory(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE moves(id TEXT PRIMARY KEY, original TEXT, target TEXT, name TEXT, "+
                   "size INTEGER, moved INTEGER, modified INTEGER, auto INTEGER, restored INTEGER, stamp TEXT)");
    }
    void history(Map<String,Move> moves) {
        try (Cursor c=getReadableDatabase().rawQuery("SELECT id,original,target,name,size,moved,modified,auto,stamp "+
                "FROM moves WHERE restored IN (0,-1) ORDER BY moved DESC, rowid DESC",null)) {
            while (c.moveToNext()) {
                Move m=new Move(c);
                moves.put(m.key,m);
            }
        }
    }
    // A write-ahead record survives process death between MediaStore.update and SQLite commit.
    void prepare(Transfer.Item item,boolean automatic,long batch) {
        ContentValues row=new ContentValues();
        row.put("id",item.source.key); row.put("original",item.source.path); row.put("target",item.destination);
        row.put("name",item.source.name); row.put("size",item.source.size); row.put("moved",batch);
        row.put("modified",-1); row.put("auto",automatic); row.put("restored",-1);
        getWritableDatabase().replaceOrThrow("moves",null,row);
    }
    void moved(Transfer.Item item,Photo after,String rev) {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL("UPDATE moves SET modified=?,stamp=?,restored=0 WHERE id=? AND restored=-1",
                    new Object[]{after.modified,after.fingerprint(),after.key});
            save(after,item.choice.finished(),rev);
            if (item.choice.manual) {
                db.execSQL("UPDATE feedback SET stamp=? WHERE id=? AND stamp=?",
                        new Object[]{after.fingerprint(),after.key,item.source.fingerprint()});
                db.execSQL("UPDATE features SET stamp=? WHERE id=? AND stamp=?",
                        new Object[]{after.fingerprint(),after.key,item.source.fingerprint()});
            } else db.delete("features","id=?",new String[]{after.key}); // Never an example.
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    void reconcile(Photo p,Move pending,String rev) {
        SQLiteDatabase db=getWritableDatabase();
        if (pending.to.equals(p.path) && pending.size==p.size && pending.name.equals(p.name)) {
            pending.modified=p.modified;
            pending.stamp=p.fingerprint();
            db.execSQL("UPDATE moves SET modified=?,stamp=?,restored=0 WHERE id=? AND restored=-1",
                    new Object[]{p.modified,p.fingerprint(),p.key});
            save(p,Verdict.skip("이동을 마쳤어요.").finished(),rev);
        } else {
            db.delete("moves","id=? AND restored=-1",new String[]{p.key});
        }
    }
    void restored(Move move,Photo restored,String rev) {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL("UPDATE moves SET restored=1 WHERE id=?",new Object[]{move.key});
            db.delete("feedback","id=?",new String[]{move.key});
            db.delete("features","id=?",new String[]{move.key});
            save(restored,Verdict.skip("이동을 되돌려 자동 정리에서 제외했어요.").change(Rules.SKIP),rev);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    Set<String> recorded() {
        Set<String> ids=new HashSet<>();
        try (Cursor rows=getReadableDatabase().rawQuery("SELECT id FROM results",null)) {
            while (rows.moveToNext()) ids.add(rows.getString(0));
        }
        return ids;
    }
    void load(Map<String,Photo> visible, Map<String,Verdict> out, String rev,Set<String> previous) {
        try (Cursor c=getReadableDatabase().rawQuery("SELECT id,stamp,rev,label,hint,detail,example,manual,done FROM results",null)) {
            while (c.moveToNext()) {
                String id=c.getString(0);
                Photo p=visible.get(id);
                if (p==null) continue;
                boolean manual=c.getInt(7)!=0, done=c.getInt(8)!=0;
                if (!done && !p.fingerprint().equals(c.getString(1))) {
                    // A file that was still incomplete may be readable now.
                    if (!manual && Verdict.UNREADABLE.equals(c.getString(5)) && !previous.contains(id)) continue;
                    // An edit or external move must never turn an opt-out back into an automatic move.
                    out.put(id,Verdict.skip("검사 이후 변경된 사진은 건너뛰었어요.").change(Rules.SKIP));
                    continue;
                }
                // Keep older review results visible. A change to the reference albums
                // must never enrol those originals in an automatic follow-up pass.
                if (!done && !manual && !previous.contains(id) &&
                        !c.getString(2).startsWith(Engine.REVISION+"|")) continue;
                out.put(id,new Verdict(c.getString(3),c.getString(4),c.getString(5),c.getString(6),manual,done));
            }
        }
    }
    /**
     * MediaStore ids are only valid for one database version. Carry every saved decision,
     * example and undo record over to the row that now holds the same unchanged file.
     * Also converts the generation-based stamps written before 0.7.1.
     */
    void rebind(java.util.List<Photo> photos) {
        Rebind now=new Rebind(photos);
        Map<String,String> renamed=new java.util.HashMap<>();
        Map<String,Photo> relocated=new java.util.HashMap<>();
        boolean changed=false;
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            try (Cursor c=db.rawQuery("SELECT id,original,target,name,size,moved,modified,auto,stamp "+
                    "FROM moves WHERE restored IN (0,-1)",null)) {
                while (c.moveToNext()) {
                    Move m=new Move(c);
                    Photo p=now.moved(m);
                    if (p==null) continue;
                    if (!m.automatic) relocated.put(m.key,p);
                    String stamp=m.modified==-1?null:p.fingerprint();
                    if (m.key.equals(p.key) && java.util.Objects.equals(stamp,m.stamp)) continue;
                    ContentValues row=new ContentValues();
                    row.put("id",p.key); row.put("stamp",stamp);
                    // The generation is meaningless in another database version.
                    if (m.modified!=-1) row.put("modified",p.modified);
                    changed=true;
                    update(db,"moves",m.key,p.key,row,renamed);
                }
            }
            for (String table:new String[]{"results","feedback","features"}) {
                String extra=table.equals("results")?"done":table.equals("feedback")?"kind IN (0,-2)":"0";
                try (Cursor c=db.rawQuery("SELECT id,stamp,"+extra+" FROM "+table,null)) {
                    while (c.moveToNext()) {
                        String id=c.getString(0),stamp=c.getString(1);
                        Photo p=now.find(id,stamp);
                        // A completed move was stored under the fingerprint of its old location.
                        if (p==null && c.getInt(2)!=0) {
                            p=relocated.get(id);
                            if (p==null && table.equals("results")) p=now.row(id);
                        }
                        if (p==null || (id.equals(p.key) && p.fingerprint().equals(stamp))) continue;
                        ContentValues row=new ContentValues();
                        row.put("id",p.key); row.put("stamp",p.fingerprint());
                        changed=true;
                        update(db,table,id,p.key,row,renamed);
                    }
                }
            }
            if (!renamed.isEmpty()) try (Cursor c=db.rawQuery("SELECT id,example FROM results WHERE example<>''",null)) {
                while (c.moveToNext()) {
                    String next=renamed.get(c.getString(1));
                    if (next!=null) db.execSQL("UPDATE results SET example=? WHERE id=?",new Object[]{next,c.getString(0)});
                }
            }
            // Scores are signed with every example's identity, so none of them match any more.
            if (changed) db.delete("rankings",null,null);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    private static void update(SQLiteDatabase db,String table,String old,String next,ContentValues row,Map<String,String> renamed) {
        // A newer decision already saved for the current row always wins.
        db.updateWithOnConflict(table,row,"id=?",new String[]{old},SQLiteDatabase.CONFLICT_IGNORE);
        if (!old.equals(next)) renamed.put(old,next);
    }
    void saveChoices(Map<Photo,Verdict> choices,String rev) {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            choices.forEach((photo,choice)->{
                save(photo,choice,rev);
                mark(db,photo,choice.label,Examples.kind(choice));
            });
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    /** Puts back the decision, the example mark and the vector from before a choice. */
    void restoreChoices(java.util.List<Organizer.Before> earlier,String rev) {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            for (Organizer.Before b:earlier) {
                save(b.photo,b.verdict,rev);
                if (b.mark==null) db.delete("feedback","id=?",new String[]{b.photo.key});
                else {
                    ContentValues row=new ContentValues();
                    row.put("id",b.photo.key);row.put("stamp",b.mark.stamp);
                    row.put("label",b.mark.label);row.put("kind",b.mark.kind);
                    db.replaceOrThrow("feedback",null,row);
                }
                if (b.vector!=null) feature(b.photo,b.vector);
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
    /** A copy lands in a reference album, where it would otherwise count as an example. */
    void copied(Photo copy,Verdict choice) {
        if (choice.together()) mark(getWritableDatabase(),copy,choice.label,Examples.TOGETHER);
    }
    void save(Photo p,Verdict result,String rev) {
        ContentValues row=identity(p,rev);
        row.put("label",result.label);
        row.put("hint",result.hint);
        row.put("detail",result.detail);
        row.put("example",result.example);
        row.put("manual",result.manual);
        row.put("done",result.done);
        getWritableDatabase().replaceOrThrow("results",null,row);
    }
    private ContentValues identity(Photo p,String rev) {
        ContentValues values=new ContentValues();
        values.put("id",p.key);
        values.put("stamp",p.fingerprint());
        values.put("rev",rev);
        return values;
    }
    boolean hasFeature(Photo p) {
        try (Cursor c=getReadableDatabase().query("features",new String[]{"1"},"id=? AND stamp=? AND rev=? AND length(embedding)="+
                Engine.FEATURE_BYTES,new String[]{p.key,p.fingerprint(),Engine.REVISION},null,null,null)) {
            return c.moveToFirst();
        }
    }
    byte[] feature(Photo p) {
        try (Cursor c=getReadableDatabase().query("features",new String[]{"embedding"},
                "id=? AND stamp=? AND rev=?",new String[]{p.key,p.fingerprint(),Engine.REVISION},null,null,null)) {
            return c.moveToFirst()?c.getBlob(0):null;
        }
    }
    void feature(Photo p,byte[] data) {
        ContentValues row=identity(p,Engine.REVISION);
        row.put("embedding",data);
        getWritableDatabase().replaceOrThrow("features",null,row);
    }
    void readExamples(Examples examples) {
        SQLiteDatabase db=getReadableDatabase();
        try (Cursor c=db.rawQuery("SELECT id,stamp,label,kind FROM feedback ORDER BY rowid DESC",null)) {
            while (c.moveToNext()) examples.marks.put(c.getString(0),
                    new Examples.Mark(c.getString(1),c.getString(2),c.getInt(3)));
        }
        try (Cursor c=db.rawQuery("SELECT id,stamp FROM features WHERE rev=? AND length(embedding)=CAST(? AS INTEGER)",
                new String[]{Engine.REVISION,Integer.toString(Engine.FEATURE_BYTES)})) {
            while (c.moveToNext()) examples.cache.put(c.getString(0),c.getString(1));
        }
    }
    private void mark(SQLiteDatabase db,Photo p,String label,int kind) {
        ContentValues row=new ContentValues();
        row.put("id",p.key);row.put("stamp",p.fingerprint());row.put("label",label);row.put("kind",kind);
        db.replaceOrThrow("feedback",null,row);
        if (kind==Examples.OMIT) db.delete("features","id=?",new String[]{p.key});
    }
    void markExamples(java.util.List<Photo> photos,String label) {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            for (Photo p:photos) mark(db,p,label,label.isEmpty()?Examples.OMIT:Examples.PICKED);
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
    }
}
