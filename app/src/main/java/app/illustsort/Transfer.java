package app.illustsort;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.storage.StorageManager;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.Set;

/** All changes go through MediaStore. Only our own uncommitted copies may be deleted. */
final class Transfer {
    static final class Item {
        final Photo source;
        final Verdict choice;
        final String destination, volume;
        Item(Photo source,Verdict choice) {
            if (!choice.ready()) throw new IllegalArgumentException();
            this.source=source;
            this.choice=choice;
            destination=Rules.destination(BuildConfig.ART,choice.label);
            volume=BuildConfig.ART?choice.label.substring(0,choice.label.indexOf(':')):source.volume;
        }
    }

    static Photo apply(Context context,Set<String> chosen,AlbumExclusions excluded,Item item,boolean move,Store journal,Rules.Pass pass,long batch) throws Exception {
        Photo source=item.source;
        if (excluded.blocks(source.album(),item.volume+":"+item.destination))
            throw new IOException("정리 제외 앨범은 건너뛰었어요.");
        boolean automatic=pass!=Rules.Pass.MANUAL;
        ContentResolver resolver=context.getContentResolver();
        if (!Gallery.safeSource(context,source,chosen,excluded,pass))
            throw new IOException("사진이 바뀌어 건너뛰었어요.");
        // The generation may have moved on for a metadata-only change since the scan.
        Photo live=Gallery.current(context,source);
        if (!source.same(live)) throw new IOException("사진이 바뀌어 건너뛰었어요.");
        if (BuildConfig.ART && (!chosen.contains(item.choice.label) || !(exists(resolver,item.volume,item.destination) ||
                Organizer.planned(context).contains(item.choice.label))))
            throw new IOException("참고 앨범을 찾을 수 없어요.");
        if (source.volume.equals(item.volume) && source.path.equalsIgnoreCase(item.destination))
            throw new IOException("이미 대상 앨범에 있어요.");
        Uri collection=MediaStore.Images.Media.getContentUri(item.volume);
        // Never replace a pre-existing item. MediaStore also enforces unique filenames.
        try (Cursor c=resolver.query(collection,new String[]{"_id"},
                "relative_path=? COLLATE NOCASE AND _display_name=? COLLATE NOCASE",
                new String[]{item.destination,source.name},null)) {
            if (c==null || c.moveToFirst()) throw new IOException("대상 앨범의 같은 이름을 확인해 주세요.");
        }
        if (move) {
            if (!source.volume.equals(item.volume)) throw new IOException("다른 저장소에는 복사만 가능해요.");
            ContentValues row=new ContentValues();
            row.put(MediaStore.MediaColumns.RELATIVE_PATH,item.destination);
            if (automatic && !SortJob.autoMove(context)) throw new IOException("자동 이동 설정이 바뀌었어요.");
            journal.prepare(item,automatic,batch);
            int changed=resolver.update(source.uri,row,
                    "generation_modified=? AND generation_added=? AND relative_path=?",
                    new String[]{String.valueOf(live.modified),String.valueOf(live.added),live.path});
            if (changed!=1) throw new IOException("이동할 수 없어 건너뛰었어요.");
            Photo check=Gallery.current(context,source);
            if (check==null || !check.key.equals(source.key) || !item.destination.equals(check.path) || check.size!=source.size || !check.name.equals(source.name))
                throw new IOException("이동 결과를 갤러리에서 확인해 주세요.");
            return check;
        } else {
            return copy(context,collection,source,item.destination,chosen,excluded);
        }
    }

    static Photo undo(Context context,Move record) throws IOException {
        if (record.current==null || !Rules.validPath(record.from) || !Rules.validPath(record.to))
            throw new IOException("이동 전 경로를 확인할 수 없어요.");
        Photo current=Gallery.current(context,record.current);
        if (!record.matches(current)) throw new IOException("그동안 파일이 바뀌었어요.");
        ContentResolver resolver=context.getContentResolver();
        Uri collection=MediaStore.Images.Media.getContentUri(current.volume);
        try (Cursor c=resolver.query(collection,new String[]{"_id"},
                "relative_path=? COLLATE NOCASE AND _display_name=? COLLATE NOCASE",
                new String[]{record.from,record.name},null)) {
            if (c==null || c.moveToFirst()) throw new IOException("원래 앨범에 같은 이름이 있어요.");
        }
        ContentValues change=new ContentValues();
        change.put(MediaStore.MediaColumns.RELATIVE_PATH,record.from);
        int affected=resolver.update(current.uri,change,
                "generation_modified=? AND generation_added=? AND relative_path=?",
                new String[]{String.valueOf(current.modified),String.valueOf(current.added),current.path});
        Photo after=Gallery.current(context,current);
        if (affected!=1 || after==null || !after.key.equals(record.key) || !record.from.equals(after.path)
                || record.size!=after.size || !record.name.equals(after.name)) throw new IOException("원래 앨범으로 돌아가지 못했어요.");
        return after;
    }

    /**
     * MediaStore renames below the shared storage mount, which can keep the folder's old
     * modification time cached. A file manager that compares it goes on showing the old list.
     * Only the folder's time may change here, and a failure never affects the transfer.
     */
    static void refresh(Context context,Collection<String> albums) {
        StorageManager storage=context.getSystemService(StorageManager.class);
        for (String album:albums) try {
            String volume=album.substring(0,album.indexOf(':'));
            File root=storage.getStorageVolume(MediaStore.Images.Media.getContentUri(volume)).getDirectory();
            if (root==null) continue;
            File folder=new File(root,Rules.folder(album));
            // Refused without all-files access or for a folder of another owner. Listing it
            // also expires the cached time.
            if (!folder.setLastModified(System.currentTimeMillis())) folder.list();
        } catch (RuntimeException e) {
            Log.w("LocalGallery","Folder not refreshed: "+e.getClass().getSimpleName());
        }
    }

    private static boolean exists(ContentResolver resolver,String volume,String path) {
        try (Cursor c=resolver.query(MediaStore.Images.Media.getContentUri(volume),new String[]{"_id"},
                "relative_path=? AND is_pending=0 AND is_trashed=0",new String[]{path},null)) {
            return c!=null && c.moveToFirst();
        }
    }

    private static Photo copy(Context context,Uri images,Photo photo,String dest,Set<String> chosen,AlbumExclusions excluded) throws Exception {
        ContentResolver resolver=context.getContentResolver();
        ContentValues values=new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME,photo.name);
        values.put(MediaStore.MediaColumns.MIME_TYPE,photo.mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,dest);
        values.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri temp=resolver.insert(images,values);
        if (temp==null) throw new IOException("복사할 공간을 확인해 주세요.");
        boolean published=false;
        try {
            MessageDigest original=MessageDigest.getInstance("SHA-256");
            byte[] bytes=new byte[128*1024];
            long total=0;
            try (InputStream in=resolver.openInputStream(photo.uri);
                 OutputStream out=resolver.openOutputStream(temp,"w")) {
                if (in==null || out==null) throw new IOException("파일을 열지 못했어요.");
                int n;
                while ((n=in.read(bytes))!=-1) {
                    out.write(bytes,0,n); original.update(bytes,0,n); total+=n;
                }
            }
            MessageDigest copied=MessageDigest.getInstance("SHA-256");
            try (InputStream input=resolver.openInputStream(temp)) {
                if (input==null) throw new IOException("복사본을 읽지 못했어요.");
                int n;
                while ((n=input.read(bytes))!=-1) copied.update(bytes,0,n);
            }
            if (total<=0 || total!=photo.size || !MessageDigest.isEqual(original.digest(),copied.digest()) ||
                    !Gallery.safeSource(context,photo,chosen,excluded,Rules.Pass.MANUAL))
                throw new IOException("복사 중 파일이 바뀌어 중단했어요.");
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING,0);
            if (resolver.update(temp,values,null,null)!=1) throw new IOException("복사본을 저장하지 못했어요.");
            published=true;
        } finally {
            if (!published) resolver.delete(temp,null,null);
        }
        try (Cursor c=resolver.query(temp,Photo.COLUMNS,null,null,null)) {
            String volume=MediaStore.getVolumeName(images);
            return c!=null && c.moveToFirst()?new Photo(c,volume,MediaStore.getVersion(context,volume)):null;
        } catch (RuntimeException unavailable) { return null; } // The copy itself is complete.
    }
    private Transfer() {}
}
