package app.illustsort;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class ExampleAndHeaderTest {
    @Test public void headerTracksScrollAndOnlyReturnsOnReversal() {
        HeaderMotion h=new HeaderMotion(16);
        assertEquals(0,h.update(0,240,false));
        assertEquals(100,h.update(100,240,false));
        assertEquals(240,h.update(500,240,false));
        assertEquals(240,h.update(495,240,false));
        assertEquals(0,h.update(480,240,false));
        assertEquals(0,h.update(488,240,false));
        assertEquals(240,h.update(520,240,false));
        assertEquals(0,h.update(530,240,true));
        assertEquals(0,h.update(0,240,false));
    }
    @Test public void restoringDeepPositionDoesNotRevealControls() {
        HeaderMotion h=new HeaderMotion(16);
        assertEquals(222,h.update(5000000000L,222,false));
        assertEquals(0,h.update(5000000000L,222,true));
        assertEquals(222,h.update(5000000000L,222,false));
    }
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
}
