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
            ModelInput spec=new ModelInput("","",16,"",0,false,means[model],sds[model]);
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
        ModelInput spec=new ModelInput("","",2,"",0,true,null,null);
        float[] data=new float[6];
        spec.pack(new int[]{0xffaabbcc,0xff112233},data);
        assertArrayEquals(new float[]{204,51,187,34,170,17},data,0f);
        spec.pack(new int[]{0,0},data);
        assertArrayEquals(new float[6],data,0f);
    }
    @Test public void unsafeAcceleratorOutputIsRejected() {
        float[] v={.5f,30f};
        assertTrue(InferenceCheck.matches(v,new float[]{.5001f,30.001f}));
        assertFalse(InferenceCheck.matches(v,new float[]{.5f,32f}));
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
}
