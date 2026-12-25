package app.illustsort;

import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class SortJobTest {
    @Test public void repeatedImagesDoNotReplaceTheActiveJob() {
        int active=SortJob.WATCH;
        int fired=SortJob.spareWatcher(active,Set.of());
        assertNotEquals(fired,active);
        for (int n=0;n<60;n++) {
            int next=SortJob.spareWatcher(fired,Set.of(active,SortJob.CATCHUP,SortJob.NOW));
            assertTrue(SortJob.watching(next));
            assertNotEquals(active,next);
            assertNotEquals(fired,next);
            fired=next;
        }
    }
    @Test public void scheduledMaintenanceDoesNotUseAnObserverSlot() {
        assertFalse(SortJob.watching(SortJob.CATCHUP));
        assertFalse(SortJob.watching(SortJob.NOW));
        assertTrue(SortJob.watching(SortJob.WATCH));
    }
}
