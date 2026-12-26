package app.illustsort;

import java.util.HashSet;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReviewAndInferenceTest {
    @Test public void reviewTabsStayInPlaceAfterAssignments() {
        assertTrue(ReviewSelection.reviewTab(Rules.CHECK));
        assertTrue(ReviewSelection.reviewTab(Rules.SKIP));
        assertFalse(ReviewSelection.reviewTab("첫째"));
        assertFalse(ReviewSelection.reviewTab("*"));
    }
    @Test public void groupNeverReassignsPreviousChoices() {
        ReviewSelection picks=new ReviewSelection();
        picks.assigned("first","album1");
        picks.toggle("second",false);
        picks.toggle("third",false);
        assertEquals(Set.of("second","third"),picks.current());
        assertEquals(Set.of("first"),picks.transfers);
        picks.assigned("second","album2");
        picks.assigned("third","album2");
        assertFalse(picks.grouping());
        assertEquals(Set.of("first","second","third"),picks.current());
        picks.assigned("first",Rules.SKIP);
        assertEquals(Set.of("second","third"),picks.transfers);
    }
    @Test public void cancellingUnassignedGroupRestoresEarlierSelection() {
        ReviewSelection picks=new ReviewSelection();
        picks.toggle("ready",true);
        picks.toggle("skip",false);
        picks.toggle("skip",false);
        assertFalse(picks.grouping());
        picks.toggle("review",false);
        picks.current().clear();
        assertEquals(Set.of("ready"),picks.current());
        picks.clear();
        assertTrue(picks.current().isEmpty());
    }
    @Test public void reviewAdvancesPastHandledPicturesWithoutWrapping() {
        Set<Integer> handled=new HashSet<>(Set.of(1,2));
        assertEquals(3,ReviewSelection.next(0,5,handled::contains));
        handled.addAll(Set.of(3,4));
        assertEquals(-1,ReviewSelection.next(2,5,handled::contains));
        assertEquals(-1,ReviewSelection.next(4,5,handled::contains));
        assertEquals(-1,ReviewSelection.next(0,1,i->false));
    }
    @Test public void similarAssignmentNeverMovesByItselfOrTeaches() {
        Verdict open=new Verdict(Rules.CHECK,"B","두 앨범의 그림이 비슷해요.","b1");
        Verdict joined=open.join("A","sure");
        assertTrue(joined.manual && joined.ready() && joined.together());
        assertFalse(joined.recheckable());
        assertEquals("sure",joined.example);
        assertEquals(Examples.TOGETHER,Examples.kind(joined));
        assertTrue(joined.finished().together());
        // The user's own choice makes it an ordinary example.
        for (Verdict own:new Verdict[]{joined.change("A"),joined.change("C"),open.change("B")}) {
            assertFalse(own.together());
            assertEquals(Examples.ASSIGNED,Examples.kind(own));
        }
        assertEquals("b1",open.change("B").example);
        assertEquals(Examples.OMIT,Examples.kind(joined.change(Rules.SKIP)));
    }
    @Test public void albumExclusionIsExactScopedAndCaseInsensitive() {
        Set<String> mutable=new HashSet<>();
        mutable.add("external_primary:Pictures/Private/");
        AlbumExclusions blocked=new AlbumExclusions(mutable);
        mutable.clear();
        assertTrue(blocked.excludes("external_primary:pictures/PRIVATE/"));
        assertFalse(blocked.excludes("external_primary:Pictures/Private2/"));
        assertFalse(blocked.excludes("external_primary:DCIM/Private/"));
        assertFalse(blocked.excludes("sdcard:Pictures/Private/"));
        assertFalse(blocked.excludes("external_primary:Pictures/Private/Other/"));
        assertTrue(blocked.blocks("external_primary:Pictures/Private/","primary:Pictures/Allowed/"));
        assertTrue(blocked.blocks("primary:Pictures/Allowed/","external_primary:Pictures/Private/"));
        assertFalse(blocked.blocks("primary:Pictures/Allowed/","primary:Pictures/Test/"));
    }
    @Test public void channelLookupMatchesEveryPreviousFloatBit() {
        int[] pixels=new int[256];
        for (int i=0;i<256;i++) pixels[i]=0xff000000|(i<<16)|((255-i)<<8)|((17*i)&255);
        float[][] means={{.485f,.456f,.406f},{.5f,.5f,.5f},{.48145466f,.4578275f,.40821073f}};
        float[][] sds={{.229f,.224f,.225f},{.5f,.5f,.5f},{.26862954f,.26130258f,.27577711f}};
        for (int model=0;model<3;model++) {
            ModelInput spec=new ModelInput("","",false,16,"",0,false,means[model],sds[model]);
            float[] data=new float[3*256];
            spec.pack(pixels,data);
            for (int c=0;c<3;c++) for (int i=0;i<256;i++) {
                int value=(pixels[i]>>>(16-c*8))&255;
                float reference=(value/255f-means[model][c])/sds[model][c];
                assertEquals(Float.floatToIntBits(reference),Float.floatToIntBits(data[c*256+i]));
            }
        }
    }
    @Test public void detectorInputIsBgrAndCanReuseStorage() {
        ModelInput spec=new ModelInput("","",false,2,"",0,true,null,null);
        float[] data=new float[6];
        spec.pack(new int[]{0xffaabbcc,0xff112233},data);
        assertArrayEquals(new float[]{204,51,187,34,170,17},data,0f);
        spec.pack(new int[]{0,0},data);
        assertArrayEquals(new float[6],data,0f);
    }
    @Test public void unsafeAcceleratorOutputIsRejected() {
        float[] v={.5f,30f};
        assertTrue(InferenceCheck.matches(v,new float[]{.5001f,30.001f}));
        assertFalse(InferenceCheck.matches(v,new float[]{2.5f,30f}));
        assertFalse(InferenceCheck.matches(v,new float[]{Float.NaN,30f}));
        assertFalse(InferenceCheck.matches(v,new float[]{.5f,Float.POSITIVE_INFINITY}));
        assertFalse(InferenceCheck.matches(v,new float[1]));
        assertFalse(InferenceCheck.matches(new float[0],new float[0]));
    }
    @Test public void deviceTimingMustBeValidAndAtLeastFivePercentFaster() {
        assertFalse(InferenceCheck.faster(0,0));
        assertFalse(InferenceCheck.faster(900,0));
        assertFalse(InferenceCheck.faster(100,101));
        assertFalse(InferenceCheck.faster(100,96));
        assertTrue(InferenceCheck.faster(100,95));
        assertTrue(InferenceCheck.faster(100,80));
    }
    @Test public void aRaisedThreadCountHasToLast() {
        Pace pace=new Pace();
        assertEquals(4,Pace.wanted(false,8)); assertEquals(2,Pace.wanted(true,8)); assertEquals(1,Pace.wanted(false,1));
        pace.start(2,0);
        assertFalse(pace.due(Pace.INTERVAL-1)); assertTrue(pace.due(Pace.INTERVAL));
        assertFalse(pace.changed(4,Pace.INTERVAL));
        assertFalse(pace.changed(2,2*Pace.INTERVAL));
        assertFalse(pace.changed(4,3*Pace.INTERVAL));
        assertTrue(pace.changed(4,4*Pace.INTERVAL)); assertEquals(4,pace.threads());
        assertTrue(pace.changed(2,5*Pace.INTERVAL)); assertEquals(2,pace.threads());
    }
    @Test public void onlyDriverFaultsTurnTheNpuOff() {
        assertTrue(Npu.fault(android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,0));
        assertTrue(Npu.fault(android.app.ApplicationExitInfo.REASON_SIGNALED,11));
        assertFalse(Npu.fault(android.app.ApplicationExitInfo.REASON_SIGNALED,9));
        assertFalse(Npu.fault(android.app.ApplicationExitInfo.REASON_LOW_MEMORY,0));
        assertFalse(Npu.fault(android.app.ApplicationExitInfo.REASON_USER_REQUESTED,0));
        assertTrue(Npu.qualcomm("QTI")); assertFalse(Npu.qualcomm("Samsung"));
    }
    @Test public void stagesAreAveragedPerPicture() {
        Stages.reset();
        assertTrue(Stages.empty()); assertEquals("",Stages.text());
        long t=System.nanoTime();
        Stages.add(Stages.Part.SAVE,t-4_000_000L); Stages.add(Stages.Part.SAVE,t-4_000_000L);
        Stages.done(t-3_000_000_000L,true,true); Stages.done(t-1_000_000_000L,false,false);
        String text=Stages.text();
        assertTrue(text,text.contains("2장 (예시 1장)")); assertTrue(text,text.contains("띄운 동안 1장"));
        assertTrue(text,text.contains("한 장 전체  2,0")); assertTrue(text,text.contains("기록 저장  4 ms"));
        Stages.reset();
    }
    @Test public void errorCodeNamesTheCauseWithoutTheMessage() {
        Throwable cause=new IllegalArgumentException("secret.png");
        cause.setStackTrace(new StackTraceElement[]{new StackTraceElement("android.os.Parcel","read","Parcel.java",9),
                new StackTraceElement("app.illustsort.Gallery$Album","x","Gallery.java",42)});
        String code=Problem.code(new java.io.IOException("private/secret.png",cause));
        assertTrue(code,code.startsWith("IOException"));
        assertTrue(code,code.contains("< IllegalArgumentException @Gallery:42 ["));
        assertFalse(code,code.contains("secret"));
    }
    private static Refill.Step refill(boolean npu,boolean screen,boolean busy,boolean strained,int left,boolean compare,boolean free) {
        return Refill.next(npu,screen,true,busy,strained,left,compare,free);
    }
    @Test public void moreExamplesAreReadOnScreenOnlyWithTheNpu() {
        assertEquals(Refill.Step.READ,refill(true,true,false,false,-1,false,false));
        assertEquals(Refill.Step.READ,refill(true,true,false,false,850,false,false));
        assertEquals(Refill.Step.OFF,refill(false,true,false,false,850,true,true));
        assertEquals(Refill.Step.OFF,refill(true,false,false,false,850,true,true));
        assertEquals(Refill.Step.OFF,Refill.next(true,true,false,false,false,850,true,true));
    }
    @Test public void readingYieldsToOtherWorkAndHeat() {
        assertEquals(Refill.Step.OFF,refill(true,true,true,false,850,true,true));
        assertEquals(Refill.Step.WAIT,refill(true,true,false,true,850,true,true));
        assertEquals(Refill.Step.WAIT,refill(true,true,false,true,0,true,true));
        assertEquals("",Refill.strain(2,false,16,false));
        assertNotEquals("",Refill.strain(3,false,80,true));
        assertNotEquals("",Refill.strain(0,true,80,true));
        assertNotEquals("",Refill.strain(0,false,15,false));
        assertEquals("",Refill.strain(0,false,15,true));
        assertEquals("",Refill.strain(0,false,-1,false));
    }
    @Test public void resultsChangeOnlyBetweenChoices() {
        assertEquals(Refill.Step.WAIT,refill(true,true,false,false,0,true,false));
        assertEquals(Refill.Step.COMPARE,refill(true,true,false,false,0,true,true));
        assertEquals(Refill.Step.OFF,refill(true,true,false,false,0,false,true));
        assertTrue(Refill.text(true,Refill.Step.READ,"",850,188).contains("850장 남음"));
        assertTrue(Refill.text(true,Refill.Step.OFF,"",0,1012).contains("모두 읽었어요"));
        assertTrue(Refill.text(false,Refill.Step.OFF,"",850,188).contains("닫아 두면"));
    }
    @Test public void aStoredGraphFollowsModelDriverAndSystemOnly() {
        String mark=Npu.mark("abc-10","1.29.0-2.42.0","phone/1");
        assertEquals(mark,Npu.mark("abc-10","1.29.0-2.42.0","phone/1"));
        assertNotEquals(mark,Npu.mark("abd-10","1.29.0-2.42.0","phone/1"));
        assertNotEquals(mark,Npu.mark("abc-10","1.30.0-2.43.0","phone/1"));
        assertNotEquals(mark,Npu.mark("abc-10","1.29.0-2.42.0","phone/2"));
        assertTrue(Refill.text(true,Refill.Step.WAIT,Refill.strain(3,false,80,true),40,188).startsWith("폰이 뜨거워서"));
    }
}
