package app.illustsort;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.Test;
import static org.junit.Assert.*;

public class RulesTest {
    private static boolean added(long start,long item) {
        return Rules.eligible(true,false,start,item,"v1","v1","Download/");
    }
    @Test public void newMediaOnly() {
        assertFalse(added(350,1));
        assertFalse(added(350,350));
        assertTrue(added(350,351));
        assertFalse(added(-1,351));
        assertTrue(added(1L<<34,(1L<<34)+1));
    }
    @Test public void oneTimeAndPeriodicPassesAreDisjointAtTheOriginalBoundary() {
        long boundary=1L<<34;
        for (long generation:new long[]{0,boundary-1,boundary,boundary+1}) {
            assertEquals(generation<=boundary,Rules.allowed(Rules.Pass.EXISTING,false,
                    boundary,generation,"v","v","Download/"));
            assertEquals(generation>boundary,Rules.allowed(Rules.Pass.NEW,false,
                    boundary,generation,"v","v","Download/"));
            assertTrue(Rules.allowed(Rules.Pass.MANUAL,false,boundary,generation,"v","v","Download/"));
        }
    }
    @Test public void everyWritePathProtectsReferenceAlbumsAndInvalidSources() {
        for (Rules.Pass pass:Rules.Pass.values()) {
            long added=pass==Rules.Pass.NEW?12:9;
            assertFalse(Rules.allowed(pass,true,10,added,"v","v","Pictures/Reference/"));
            assertFalse(Rules.allowed(pass,false,10,added,"v","other","Download/"));
            assertFalse(Rules.allowed(pass,false,10,added,"v",null,"Download/"));
            assertFalse(Rules.allowed(pass,false,-1,added,"v","v","Download/"));
            assertFalse(Rules.allowed(pass,false,10,-1,"v","v","Download/"));
            for (String bad:new String[]{null,"/bad/","Pictures/../","pictures/CATSORT/둘째/"})
                assertFalse(Rules.allowed(pass,false,10,added,"v","v",bad));
        }
    }
    @Test public void existingPassResumesOnlyUnexaminedOlderItems() {
        assertTrue(Rules.include(true,true,false));
        assertFalse(Rules.include(true,true,true));
        assertFalse(Rules.include(true,false,false));
        assertFalse(Rules.include(true,false,true));
        assertFalse(Rules.include(false,true,false));
        assertTrue(Rules.include(false,true,true));
        assertTrue(Rules.include(false,false,false));
        assertTrue(Rules.include(false,false,true));
    }
    @Test public void referenceAlbumIsNeverAnInput() {
        assertFalse(Rules.eligible(true,true,15,55,"v1","v1","Pictures/Sample/"));
    }
    @Test public void differentDatabaseVersionCannotUseOldGeneration() {
        assertFalse(Rules.eligible(true,false,15,55,"v1","v2","Download/"));
    }
    @Test public void catOutputNotScannedAgain() {
        assertFalse(Rules.eligible(false,false,-1,25,"v","v",Rules.ROOT+"첫째/"));
        assertTrue(Rules.eligible(false,false,-1,1,"v","v","DCIM/Camera/"));
    }
    @Test public void artworkPreservesExactPath() {
        assertEquals("Pictures/작품/겨울/",Rules.destination(true,"external_primary:Pictures/작품/겨울/"));
        assertEquals("겨울",Rules.title("primary:Pictures/작품/겨울/"));
        assertEquals("Pictures/CatSort/첫째/",Rules.destination(false,"첫째"));
    }
    @Test public void invalidLabelsCannotBecomeFolders() {
        for (String bad:new String[]{"","-","primary:Pictures/../lost/","primary:/sdcard/","X","primary:Pictures//a/","primary:Pictures/no"}) {
            assertThrows(IllegalArgumentException.class,()->Rules.destination(true,bad));
            assertThrows(IllegalArgumentException.class,()->Rules.destination(false,bad));
        }
    }
    @Test public void samplingIncludesBothEndsAndNeverDuplicates() {
        var photos=IntStream.range(0,5000).boxed().toList();
        for (int max:new int[]{6,16,32}) {
            List<Integer> subset=Rules.sample(photos,max);
            assertEquals(max,subset.size());
            assertEquals(max,subset.stream().distinct().count());
            assertEquals(Integer.valueOf(0),subset.get(0));
            assertEquals(Integer.valueOf(4999),subset.get(max-1));
        }
    }
    @Test public void onlyConfirmedOrRecommendedPhotosCanBeWritten() {
        var uncertain=new Verdict("","셋째","", "");
        assertFalse(uncertain.ready());
        assertTrue(uncertain.change("셋째").ready());
        assertFalse(uncertain.change("셋째").finished().ready());
        assertFalse(Verdict.skip("").ready());
    }
    @Test public void smallSamplesAreValid() {
        java.util.List<Integer> photos=java.util.List.of(9,8,7,6);
        assertEquals(java.util.List.of(),Rules.sample(photos,0));
        assertEquals(java.util.List.of(9),Rules.sample(photos,1));
        assertEquals(java.util.List.of(9,6),Rules.sample(photos,2));
        assertEquals(java.util.List.of(),Rules.sample(java.util.List.of(),0));
    }
}
