package app.illustsort;
import org.junit.Test;
import static org.junit.Assert.*;

public class MatcherTest {
    final float[] a={1,0,0}, b={0,1,0}, unknown={0,0,1};
    private Matcher model() {
        Matcher m=new Matcher();
        m.add("A",new Matcher.Example("A1",a,a));
        m.add("B",new Matcher.Example("B1",b,b));
        return m;
    }
    /** Above every limit for an illustration. */
    private static final float DRAWING=2;
    @Test public void bothCuesDecideTogether() {
        Verdict answer=model().find(b,b,DRAWING);
        assertEquals("B",answer.label);
        assertEquals("B1",answer.example);
        assertEquals("A",model().find(a,unknown,DRAWING).label);
        // The same character in an unfamiliar scene is not close enough to decide alone.
        assertFalse(model().find(unknown,b,DRAWING).ready());
    }
    @Test public void ambiguityRequiresReview() {
        Matcher m=model();
        m.add("C",new Matcher.Example("C1",a,a));
        assertEquals("",m.find(a,a,DRAWING).label);
    }
    @Test public void rejectUnrelatedAndPhoto() {
        assertEquals("",model().find(unknown,unknown,DRAWING).label);
        assertEquals("",model().find(a,a,Matcher.ART-.001f).label);
        assertEquals("",model().find(unknown,unknown,DRAWING).hint);
        assertEquals(1.5f,Matcher.artMargin(a,new float[]{2,-1,0,-.5f}),1e-6);
        assertEquals(-1.5f,Matcher.artMargin(b,new float[]{2,-1,0,-.5f}),1e-6);
    }
    private static float[] turn(double degrees,int axis) {
        float[] v=new float[4];
        v[axis]=(float)Math.cos(Math.toRadians(degrees)); v[3]=(float)Math.sin(Math.toRadians(degrees));
        return v;
    }
    @Test public void consistentAlbumsNeedNoMoreExamples() {
        Matcher m=new Matcher();
        for (int album=0;album<2;album++) for (int i=0;i<4;i++)
            m.add("AB".substring(album,album+1),new Matcher.Example(album+"-"+i,turn(i*15,album),turn(i*5,album)));
        assertEquals(java.util.Set.of(),m.weak());
    }
    @Test public void mixedAlbumsAndNearCopiesNeedMoreExamples() {
        Matcher m=new Matcher();
        for (int i=0;i<3;i++) m.add("A",new Matcher.Example("a"+i,turn(i*15,0),turn(i*5,0)));
        m.add("Copies",new Matcher.Example("c0",turn(0,1),turn(0,1)));
        m.add("Copies",new Matcher.Example("c1",turn(1,1),turn(1,1)));
        assertEquals(java.util.Set.of("Copies"),m.weak());
        // This picture belongs to A by its label but looks like B, so both have to be read further.
        m.add("B",new Matcher.Example("b0",turn(0,2),turn(0,2)));
        m.add("B",new Matcher.Example("b1",turn(15,2),turn(5,2)));
        m.add("A",new Matcher.Example("odd",turn(30,2),turn(3,2)));
        assertTrue(m.weak().containsAll(java.util.Set.of("A","B")));
    }
    @Test public void partlyReadAlbumsNeedAWiderLead() {
        Matcher m=new Matcher();
        float[] near=Rules.normalize(new float[]{1,.05f,0}), other=Rules.normalize(new float[]{.88f,.475f,0});
        m.add("A",new Matcher.Example("a",near,near));
        m.add("B",new Matcher.Example("b",other,other));
        assertEquals("A",m.find(a,a,DRAWING).label);
        m.lead=Matcher.CAREFUL;
        Verdict v=m.find(a,a,DRAWING);
        assertEquals(Rules.CHECK,v.label);
        assertEquals("A",v.hint);
        assertTrue(v.recheckable());
    }
    private static float[] at(double cosine) { return new float[]{(float)cosine,(float)Math.sqrt(1-cosine*cosine),0}; }
    @Test public void similarPictureFollowsTheConfirmedOne() {
        Matcher others=new Matcher();
        Matcher.Example sure=new Matcher.Example("sure",a,a);
        // As close as an automatic match has to be, both cues together.
        assertTrue(others.joins(sure,at(.61),at(.61),DRAWING));
        assertFalse(others.joins(sure,at(.59),at(.59),DRAWING));
        assertTrue(others.joins(sure,at(.93),unknown,DRAWING));
        assertFalse(others.joins(sure,unknown,a,DRAWING));
        assertFalse(others.joins(sure,a,a,Matcher.ART-.001f));
    }
    @Test public void similarPictureStaysWhenAnotherAlbumIsNearlyAsClose() {
        Matcher.Example sure=new Matcher.Example("sure",a,a);
        float[] picture=at(.8);
        Matcher near=new Matcher(), far=new Matcher();
        // A single close example of another album is enough to stop it.
        near.add("B",new Matcher.Example("b1",unknown,unknown));
        near.add("B",new Matcher.Example("b2",at(.3),at(.3)));
        assertFalse(near.joins(sure,picture,picture,DRAWING));
        far.add("B",new Matcher.Example("b1",b,b));
        assertTrue(far.joins(sure,picture,picture,DRAWING));
        far.lead=.25f;
        assertFalse(far.joins(sure,picture,picture,DRAWING));
    }
}
