package app.illustsort;

import org.junit.Test;
import static org.junit.Assert.*;

public class RunTest {
    @Test public void shortAndEmptyRunsShowNoNotification() {
        assertFalse(RunHold.worth(0,60_000,true));
        assertFalse(RunHold.worth(0,60_000,false));
        assertFalse(RunHold.worth(RunHold.MANY-1,0,false));
        assertFalse(RunHold.worth(RunHold.FEW-1,RunHold.SLOW,false));
    }
    @Test public void longSlowAndLeftRunsAreHeld() {
        assertTrue(RunHold.worth(RunHold.MANY,0,false));
        assertTrue(RunHold.worth(RunHold.FEW,RunHold.SLOW,false));
        assertTrue(RunHold.worth(1,0,true));
    }
    @Test public void oneStartIsPairedWithOneStop() {
        RunHold hold=new RunHold();
        assertFalse(hold.release());
        assertTrue(hold.request());
        assertFalse(hold.request());
        assertTrue(hold.up());
        assertFalse(hold.request());
        assertTrue(hold.held());
        assertTrue(hold.release());
        hold.down();
        assertFalse(hold.held());
        assertTrue(hold.request());
    }
    @Test public void runThatEndsBeforeTheServiceIsUpDoesNotStopItEarly() {
        RunHold hold=new RunHold();
        assertTrue(hold.request());
        assertFalse(hold.release());
        assertFalse(hold.up());
        hold.down();
        assertFalse(hold.held());
    }
    @Test public void nextRunReusesAServiceThatIsStillStarting() {
        RunHold hold=new RunHold();
        assertTrue(hold.request());
        assertFalse(hold.release());
        assertFalse(hold.request());
        assertTrue(hold.up());
    }
    @Test public void refusedStartCanBeTriedAgainLater() {
        RunHold hold=new RunHold();
        assertTrue(hold.request());
        hold.down();
        assertFalse(hold.held());
        assertTrue(hold.request());
    }

    @Test public void progressNamesThePhaseAndTheAmount() {
        assertEquals("새 예시 분석 중",RunText.title(Organizer.Phase.LEARNING,false,true));
        assertEquals("새 그림 찾는 중",RunText.title(Organizer.Phase.SCANNING,false,false));
        assertEquals("기존 그림 정리 중",RunText.title(Organizer.Phase.SCANNING,false,true));
        assertEquals("다시 분류하는 중",RunText.title(Organizer.Phase.SCANNING,true,false));
        assertEquals("갤러리 확인 중",RunText.title(Organizer.Phase.READING,false,true));
        assertEquals("12 / 3,400장",RunText.amount(12,3400));
        assertEquals("10 / 10장",RunText.amount(11,10));
        assertEquals("잠시만 기다려 주세요",RunText.amount(0,0));
    }
    @Test public void countsAreThrottledButANewPhaseIsNot() {
        assertFalse(RunText.due(true,RunText.INTERVAL-1));
        assertTrue(RunText.due(true,RunText.INTERVAL));
        assertTrue(RunText.due(false,0));
    }
    @Test public void onlyOneTimeRunsAskToBeStartedAgain() {
        assertTrue(RunText.limit(false,false).contains("이어서 해요"));
        assertFalse(RunText.limit(false,false).contains("눌러"));
        assertTrue(RunText.limit(true,false).contains("‘기존 그림 정리’를 다시"));
        assertTrue(RunText.limit(false,true).contains("‘확인 필요 다시 분류’를 다시"));
        assertTrue(RunText.broken(true).contains("‘기존 그림 정리’를 다시"));
        assertTrue(RunText.broken(false).contains("‘확인 필요 다시 분류’를 다시"));
    }
    @Test public void batteryGuideAppearsOnceAndOnlyWhenUseful() {
        assertTrue(Battery.offer(false,false));
        assertFalse(Battery.offer(false,true));
        assertFalse(Battery.offer(true,false));
    }
    @Test public void onlySevereHeatInTheBackgroundStopsWork() {
        assertEquals(Cooling.Step.GO,Cooling.next(2,false,false));
        assertEquals(Cooling.Step.GO,Cooling.next(4,true,true));
        assertEquals(Cooling.Step.WAIT,Cooling.next(3,false,true));
        assertEquals(Cooling.Step.LATER,Cooling.next(3,false,false));
        assertEquals("12 / 3,400장  ·  식으면 이어서 해요",RunText.resting(12,3400));
        assertEquals("식으면 이어서 해요",RunText.resting(0,0));
    }
    @Test(timeout=5_000) public void aRestEndsWhenCoolAndWhenWoken() throws Exception {
        Cooling cooling=new Cooling();
        int[] looks=new int[1];
        cooling.await(()->looks[0]<3,()->looks[0]++,1);
        assertEquals(3,looks[0]);
        cooling.await(()->false,()->looks[0]++,60_000);
        assertEquals(3,looks[0]);
        java.util.concurrent.atomic.AtomicBoolean stopped=new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.CountDownLatch waiting=new java.util.concurrent.CountDownLatch(1);
        Thread run=new Thread(()->cooling.await(()->!stopped.get(),waiting::countDown,60_000));
        run.start();
        waiting.await();
        stopped.set(true);
        cooling.wake();
        run.join();
    }
    @Test public void theNpuTestCountsOnlyFinishedSteps() {
        TestStep[] steps={TestStep.cpu(0),TestStep.cpu(1),TestStep.build(0,true,1_000),TestStep.check(0),TestStep.check(1)};
        assertEquals(TestStep.ALL,steps.length);
        for (int i=0;i<steps.length;i++) {
            assertEquals(i,steps[i].done());
            assertEquals(i==2,steps[i].open());
        }
        assertEquals("NPU 모델 2개 준비 중",steps[2].title());
        assertTrue(steps[2].detail(43_900).contains("42초 지남"));
        assertTrue(steps[2].detail(0).contains(" 0초 지남"));
        assertEquals("캐릭터 모델 준비 중 (2/2)",TestStep.build(1,false,0).title());
        assertEquals("캐릭터 모델 시험 중 (2/2)",steps[4].title());
    }
    @Test public void bothModelsAreBuiltAtOnceOnlyWithEnoughMemory() {
        assertTrue(Acceleration.together(2,3_400_000_000L,false));
        assertFalse(Acceleration.together(2,2_900_000_000L,false));
        assertFalse(Acceleration.together(1,8_000_000_000L,false));
        assertFalse(Acceleration.together(2,8_000_000_000L,true));
    }
}
