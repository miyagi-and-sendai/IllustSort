package app.illustsort;

import static org.junit.Assert.*;
import org.junit.Test;

public class ReviewLayoutTest {
    /** Gesture navigation and the three buttons, in dp. */
    private static final int[] INSETS={0,16,24,48};
    private static final float[] FONTS={1,1.08f,1.3f,2};
    /**
     * Full windows in dp. Most are the published pixels at the
     * density assumed to be the default: Fold7 420dpi, S base 480dpi, Plus and Ultra 450dpi at 1080 pixels across
     * and, for the largest, also 420dpi.
     */
    private static final Object[][] PHONES={
        {"Wide foldable folded",475,751},{"Wide foldable unfolded",704,933},{"Fold7 folded",411,960},{"Fold7 unfolded",750,832},
        {"S23-S26",360,780},{"S23+ S24-S26+ Ultra",384,832},{"S23 Ultra",384,823},{"Ultra 420dpi",411,891}};

    private static void fits(String name,int w,int h,int inset,float font) {
        ReviewLayout l=new ReviewLayout(w,h,inset,font);
        String at=name+" "+w+"x"+h+" inset "+inset+" font "+font;
        assertTrue(at,l.choices>=48 && l.primary>=48 && l.rare>=48);
        assertTrue(at,l.group<=Math.min(w,ReviewLayout.SHEET)-2*ReviewLayout.SIDE);
        assertTrue(at,(l.group-2*8)/3>=48);
        assertTrue(at,l.picture>=116 && l.bottom>=ReviewLayout.EDGE);
        // Handle, scrolling part, buttons and system bar are stacked and stay in the sheet.
        int buttons=l.low?ReviewLayout.EDGE+Math.max(l.choices+ReviewLayout.NEAR+l.primary,2*l.rare+8)+l.bottom
                :ReviewLayout.EDGE+l.choices+ReviewLayout.NEAR+l.primary+ReviewLayout.APART+l.rare+l.bottom;
        assertEquals(at,Ui.tallest(h),ReviewLayout.HANDLE+l.visible+buttons+inset);
        assertTrue(at,l.visible>0);
    }
    @Test public void everythingFitsOnEveryPhone() {
        for (Object[] p:PHONES) for (int inset:INSETS) for (float font:FONTS) {
            int w=(int)p[1], h=(int)p[2];
            fits((String)p[0],w,h,inset,font);
            fits(p[0]+" landscape",h,w,inset,font);
        }
    }
    @Test public void firstGuessIsWithinReachAndPictureStaysLarge() {
        for (Object[] p:PHONES) for (int inset:INSETS) for (float font:FONTS) {
            int w=(int)p[1], h=(int)p[2];
            ReviewLayout l=new ReviewLayout(w,h,inset,font);
            String at=p[0]+" inset "+inset+" font "+font+": "+l.reach(inset)+", "+l.picture;
            // Three buttons or large text push it up on their own.
            int most=(w>=600?180:140)+(inset>24?12:0)+(font>1.3f?24:0);
            assertTrue(at,l.reach(inset)>=98 && l.reach(inset)<=most);
            if (inset>=16) assertTrue(at,l.reach(inset)>=110);
            // The whole picture shows without scrolling, and at usual text sizes so do the lines below it.
            assertTrue(at,l.above+l.picture<=l.visible);
            assertTrue(at,l.picture>=h*(font>1.3f?.24f:.28f) && l.picture<=h*.4f+1);
            if (font<1.1f && inset<=24) assertTrue(at,l.content<=l.visible+1);
            // Not more than 5% of the window below the size before the lift.
            if (font<1.1f && inset<=24) assertTrue(at,l.picture>=Math.min(h*.34f,300)-h*.05f);
        }
    }
    @Test public void unfoldedIsHigherAndWider() {
        ReviewLayout folded=new ReviewLayout(475,751,24,1), open=new ReviewLayout(704,933,24,1);
        assertTrue(open.reach(24)>folded.reach(24)+30);
        assertTrue(open.group>folded.group && open.picture>folded.picture);
    }
    @Test public void lowLandscapeKeepsItsLayout() {
        ReviewLayout l=new ReviewLayout(751,475,24,1);
        assertTrue(l.low);
        assertEquals(24+12+26,l.reach(24));
        assertEquals(162,l.picture);
        assertEquals(400,l.group);
        assertFalse(new ReviewLayout(599,475,24,1).low);
        assertFalse(new ReviewLayout(751,480,24,1).low);
    }
    @Test public void splitScreenFits() {
        for (int[] s:new int[][]{{360,382},{475,368},{704,459},{352,933},{344,751},{411,472},{320,600},{560,520}})
            for (int inset:INSETS) for (float font:FONTS) if (font<2) fits("split",s[0],s[1],inset,font);
    }
    /** No size in between makes a button jump, except where the layout itself changes. */
    @Test public void changesGradually() {
        for (int w=320;w<900;w++) {
            ReviewLayout a=new ReviewLayout(w,900,24,1), b=new ReviewLayout(w+1,900,24,1);
            assertTrue("w"+w,Math.abs(a.reach(24)-b.reach(24))<=2 && Math.abs(a.picture-b.picture)<=2 && Math.abs(a.group-b.group)<=1);
        }
        for (int h=525;h<1100;h++) {
            ReviewLayout a=new ReviewLayout(400,h,24,1), b=new ReviewLayout(400,h+1,24,1);
            assertTrue("h"+h,Math.abs(a.reach(24)-b.reach(24))<=2 && Math.abs(a.picture-b.picture)<=2);
        }
    }
}
