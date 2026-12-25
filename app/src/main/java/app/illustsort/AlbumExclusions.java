package app.illustsort;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/** Compare a complete MediaStore volume + relative folder, never just its display name. */
final class AlbumExclusions {
    final Set<String> keys;
    AlbumExclusions(Set<String> albums) {
        Set<String> copy=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        copy.addAll(albums);
        keys=Collections.unmodifiableSet(copy);
    }
    boolean excludes(String album) { return keys.contains(album); }
    boolean blocks(String source,String destination) {
        return excludes(source) || excludes(destination);
    }
}
