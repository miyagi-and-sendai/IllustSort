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
    @Test public void matchDifferentSceneSameCharacter() {
        Verdict answer=model().find(unknown,b,.04f);
        assertEquals("B",answer.label);
        assertEquals("B1",answer.example);
    }
    @Test public void nearIdenticalDrawingCanMatchWork() {
        assertEquals("A",model().find(a,unknown,.04f).label);
    }
    @Test public void ambiguityRequiresReview() {
        Matcher m=model();
        m.add("C",new Matcher.Example("C1",a,a));
        assertEquals("",m.find(a,a,.05f).label);
    }
    @Test public void relatedWorkNeedsTwoDistinctExamples() {
        Matcher m=new Matcher();
        float[] x=Rules.normalize(new float[]{.90f,.43f,0});
        float[] y=Rules.normalize(new float[]{.88f,-.47f,0});
        m.add("Work",new Matcher.Example("poster",x,b));
        m.add("Other",new Matcher.Example("other",b,b));
        assertEquals("",m.find(a,unknown,.035f).label);
        m.add("Work",new Matcher.Example("copy",x,b));
        assertEquals("",m.find(a,unknown,.035f).label);
        m.add("Work",new Matcher.Example("scene",y,b));
        assertEquals("Work",m.find(a,unknown,.035f).label);
        m.add("Other",new Matcher.Example("ambiguous",y,b));
        assertEquals("",m.find(a,unknown,.035f).label);
    }
    @Test public void rejectUnrelatedAndPhoto() {
        assertEquals("",model().find(unknown,unknown,.02f).label);
        assertEquals("",model().find(a,a,-.011f).label);
        assertTrue(Matcher.artMargin(b,new float[][]{a,b})<0);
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
        assertEquals("A",m.find(new float[]{0,0,1},a,.04f).label);
        m.lead=Matcher.CAREFUL;
        Verdict v=m.find(new float[]{0,0,1},a,.04f);
        assertEquals(Rules.CHECK,v.label);
        assertEquals("A",v.hint);
        assertTrue(v.recheckable());
    }
}
