package app.illustsort;

import org.junit.Test;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class BatchTest {
    @Test public void fourBatchesADayWithoutContinuousWatchByDefault() {
        assertEquals(4,Cadence.DEFAULT);
        assertEquals(TimeUnit.HOURS.toMillis(6),Cadence.interval(Cadence.DEFAULT));
        assertEquals(TimeUnit.HOURS.toMillis(8),Cadence.interval(3));
        assertEquals(TimeUnit.HOURS.toMillis(12),Cadence.interval(2));
        assertEquals(4,Cadence.valid(-1));
        assertEquals(4,Cadence.valid(900));
        assertEquals(0,Cadence.valid(0));
    }
    @Test public void repeatedOpensDoNotStartExtraBatches() {
        long last=123456789L;
        assertFalse(Cadence.due(4,last,last+1));
        assertFalse(Cadence.due(4,last,last+Cadence.interval(4)-1));
        assertTrue(Cadence.due(4,last,last+Cadence.interval(4)));
        assertTrue(Cadence.due(4,last,1));
        assertTrue(Cadence.due(0,last,last+1));
        assertTrue(Cadence.due(3,0,5000));
    }
    @Test public void ignoredImagesNeverGenerateANotification() {
        BatchSummary summary=new BatchSummary();
        assertTrue(summary.empty());
        summary.add(Verdict.skip("photo"));
        summary.add(Verdict.skip("excluded").finished());
        assertTrue(summary.empty());
        assertTrue(summary.description().isEmpty());
    }
    @Test public void notificationOnlyUsesCountsAndLinksToTheUsefulTab() {
        BatchSummary summary=new BatchSummary();
        Verdict match=new Verdict("private","private","secret","example");
        summary.add(match.finished());
        assertEquals(BatchSummary.HISTORY,summary.destination());
        assertEquals("1장 이동",summary.description());
        summary.add(match);
        assertEquals(BatchSummary.CANDIDATES,summary.destination());
        summary.add(new Verdict("","private","check","file"));
        assertEquals(BatchSummary.REVIEW,summary.destination());
        assertEquals("1장 이동  ·  1장 추천  ·  1장 확인 필요",summary.description());
    }
}
