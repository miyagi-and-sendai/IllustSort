package app.illustsort;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class NewAlbumTest {
    private static final String V="external_primary";
    @Test public void nameBecomesAFolderBelowTheParent() {
        assertEquals(V+":Pictures/작품/새 분류/",Rules.newAlbum(V,"Pictures/작품/","  새 분류 "));
        assertEquals("Pictures/작품/새 분류/",Rules.destination(true,Rules.newAlbum(V,"Pictures/작품/","새 분류")));
        assertEquals(V+":DCIM/가/",Rules.newAlbum(V,"DCIM/","\u1100\u1161"));
    }
    @Test public void unsafeNamesAndPlacesAreRejected() {
        for (String bad:new String[]{""," ",".hidden","..","a/b","a\\b","a:b","a?","a*","\"a","a|b","<a>","a.","a\nb","가".repeat(80)})
            assertNull(bad,Rules.newAlbum(V,"Pictures/",bad));
        for (String parent:new String[]{"Download/","/Pictures/","Pictures","Pictures/../","pictures/catsort/"})
            assertNull(parent,Rules.newAlbum(V,parent,"새 분류"));
        assertNull(Rules.newAlbum(V,"Pictures/","CatSort"));
    }
    @Test public void mostUsedParentOnTheSameVolumeComesFirst() {
        assertEquals(List.of("Pictures/작품/","DCIM/","Pictures/"),Rules.newAlbumParents(V,List.of(
                V+":Pictures/작품/A/",V+":Pictures/작품/B/",V+":DCIM/C/",V+":Download/D/","sdcard:Pictures/다른/E/")));
        assertEquals(List.of("Pictures/"),Rules.newAlbumParents(V,List.of()));
    }
}
