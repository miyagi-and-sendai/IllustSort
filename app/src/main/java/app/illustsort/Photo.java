package app.illustsort;

import android.content.ContentUris;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

/** A snapshot, never a raw filesystem path. Generation is scoped to a volume version. */
final class Photo {
    static final String[] COLUMNS={
        MediaStore.Images.Media._ID, MediaStore.MediaColumns.RELATIVE_PATH,
        MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE,
        MediaStore.MediaColumns.GENERATION_ADDED, MediaStore.MediaColumns.GENERATION_MODIFIED,
        MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED,
        MediaStore.MediaColumns.IS_PENDING, MediaStore.MediaColumns.IS_TRASHED,
        MediaStore.MediaColumns.DATE_MODIFIED
    };
    final long id, added, modified, size, date, written;
    final String volume, version, path, name, mime, key;
    final Uri uri;
    final boolean available;
    Photo(Cursor cursor, String volume, String version) {
        this.volume=volume;
        this.version=version;
        id=cursor.getLong(0);
        path=cursor.getString(1);
        name=cursor.getString(2);
        mime=cursor.getString(3);
        added=cursor.getLong(4);
        modified=cursor.getLong(5);
        size=cursor.getLong(6);
        date=cursor.getLong(7);
        written=cursor.getLong(10);
        available=cursor.getInt(8)==0 && cursor.getInt(9)==0 && size>0 &&
                name!=null && mime!=null && mime.startsWith("image/") && Rules.validPath(path);
        uri=ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(volume),id);
        key=volume+"|"+version+"|"+id+"|"+added;
    }
    String album() { return volume+":"+path; }
    // Generations also change when only metadata such as a favorite changes. Use the file's
    // own modification time, which also survives a rebuild of the MediaStore database.
    String fingerprint() { return "t"+written+"|"+size+"|"+path+"|"+name; }
    /** Versions before 0.7.1 stored the generation. Needed only to carry those rows over. */
    String legacyFingerprint() { return modified+"|"+size+"|"+path+"|"+name; }
    boolean same(Photo current) {
        return current!=null && current.available && current.key.equals(key)
                && current.fingerprint().equals(fingerprint());
    }
}
