package app.illustsort;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ExampleAndHeaderTest {
    @Test public void directExamplesHavePriorityAndDoNotDisplacePins() {
        assertEquals(List.of(3,2,1),Examples.sample(List.of(3),List.of(2),List.of(1,0),3));
        assertEquals(List.of(7),Examples.sample(List.of(7,8),List.of(2),List.of(),1));
        assertEquals(List.of(9,8),Examples.sample(List.of(),List.of(9,8),List.of(1),2));
        assertEquals(128,Examples.limit(40,8192));
        assertEquals(64,Examples.limit(128,8192));
    }
    @Test public void keepCachedImagesWhenReducingNormalSlots() {
        List<Integer> ids=new ArrayList<>();
        for (int i=0;i<1200;i++) ids.add(i);
        List<Integer> cached=Examples.sample(List.of(),List.of(),ids,128);
        List<Integer> next=Examples.sample(List.of(-1),List.of(),ids,128,cached::contains);
        assertEquals(128,next.size());
        assertTrue(cached.containsAll(next.subList(1,128)));
    }
    @Test public void allRemainingSlotCountsAreSafe() {
        List<Integer> ids=new ArrayList<>();
        for (int i=0;i<150;i++) ids.add(i);
        for (int i=1;i<=128;i++)
            assertEquals(i,Examples.sample(List.of(),List.of(),ids,i).size());
    }
    @Test public void firstPassReadsAFewAndKeepsWhatIsAlreadyKnown() {
        List<Integer> ids=new ArrayList<>();
        for (int i=0;i<128;i++) ids.add(i);
        List<Integer> later=Examples.later(ids,6,i->false);
        assertEquals(128-Examples.FIRST,later.size());
        assertFalse(later.contains(5));
        assertTrue(Examples.later(ids,6,i->true).isEmpty());
        assertEquals(128-46,Examples.later(ids,6,i->i>=88).size());
        assertTrue(Examples.later(ids,128,i->false).isEmpty());
        assertTrue(Examples.later(ids.subList(0,16),0,i->false).isEmpty());
        assertEquals(1,Examples.later(ids.subList(0,17),6,i->false).size());
    }
    @Test public void everyReadyCountLeavesAUsableFirstPass() {
        for (int size:new int[]{3,15,16,17,40,128}) for (int ready=0;ready<=17;ready++) {
            List<Integer> ids=new ArrayList<>();
            for (int i=0;i<size;i++) ids.add(i);
            int known=ready;
            List<Integer> later=Examples.later(ids,0,i->i<known);
            assertEquals(size+" pictures, "+ready+" ready",size-Math.min(size,Math.max(Examples.FIRST,ready)),later.size());
            for (int i:later) assertTrue(i>=ready);
        }
    }
    private static Photo photo(long id) {
        return new Photo((android.database.Cursor)java.lang.reflect.Proxy.newProxyInstance(ExampleAndHeaderTest.class.getClassLoader(),
                new Class<?>[]{android.database.Cursor.class},(self,method,args)->switch(method.getName()) {
                    case "getString" -> switch((int)args[0]) { case 1 -> "Pictures/A/"; case 2 -> id+".png"; default -> "image/png"; };
                    case "getLong" -> id;
                    case "getInt" -> 0;
                    default -> throw new UnsupportedOperationException(method.getName());
                }),"v","1");
    }
    @Test public void anInterruptedFirstAnalysisCanAlwaysBeContinued() {
        for (int size:new int[]{3,15,16,17,40,200}) for (int ready=0;ready<=17;ready++) {
            Examples book=new Examples();
            for (int i=0;i<size;i++) {
                Photo p=photo(1000-i);
                book.album(p);
                if (i<ready) book.cache.put(p.key,p.fingerprint());
            }
            book.prepare(java.util.Set.of("v:Pictures/A/"));
            int used=Math.min(size,Math.max(Examples.FIRST,ready));
            assertEquals(size+" pictures, "+ready+" ready",used,book.active.size());
            assertEquals(used-Math.min(size,ready),book.missing);
            assertEquals(Math.min(size,Examples.MAX)-used,book.waiting.getOrDefault("v:Pictures/A/",List.of()).size());
        }
    }
}
