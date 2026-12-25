package app.illustsort;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class AlbumRankingTest {
    @Test public void higherSimilarityPrecedesNameAndUnknownScores() {
        List<String> keys=new ArrayList<>(List.of("A","B","C","D"));
        keys.sort(AlbumRanking.descending(Map.of("B",.4,"C",.8,"D",.4)));
        assertEquals(List.of("C","B","D","A"),keys);
    }
    @Test public void multiplePicturesUseEachMean() {
        AlbumRanking.Aggregate agg=new AlbumRanking.Aggregate();
        agg.add(Map.of("A",.95f,"B",.7f));
        agg.add(Map.of("A",.1f,"B",.7f));
        assertTrue(agg.means().get("B")>agg.means().get("A"));
        assertEquals(.525,agg.means().get("A"),1e-6);
    }
    @Test public void pickerUsesRealScoresWithoutVotingForItself() {
        Matcher model=new Matcher();
        float[] a={1,0},b={0,1};
        model.add("A",new Matcher.Example("a",a,a));
        model.add("B",new Matcher.Example("b",b,b));
        Map<String,Float> scores=new HashMap<>();
        model.find(b,b,0,scores,null);
        assertTrue(scores.get("B")>scores.get("A"));
        scores.clear();
        model.find(b,b,0,scores,"b");
        assertEquals(Set.of("A"),scores.keySet());
    }
}
