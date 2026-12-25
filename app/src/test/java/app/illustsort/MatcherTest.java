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
}
