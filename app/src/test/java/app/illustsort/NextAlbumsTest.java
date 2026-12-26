package app.illustsort;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.Test;
import static org.junit.Assert.*;

public class NextAlbumsTest {
    private static final String A="v:Pictures/A/", B="v:Pictures/B/", C="v:Pictures/C/", D="v:Pictures/D/", E="v:Pictures/E/";
    private final Object gallery=new Object();
    private final List<Consumer<Map<String,Double>>> asked=new ArrayList<>();
    private int stopped,changed;
    private void show(NextAlbums next,String key,Object source) {
        next.show(key,source,deliver->{ asked.add(deliver); return ()->stopped++; },()->changed++);
    }
    private NextAlbums ranked(Map<String,Double> scores) {
        NextAlbums next=new NextAlbums();
        next.show("p",gallery,deliver->{ deliver.accept(scores); return ()->{}; },()->{});
        return next;
    }

    @Test public void bestThreeWithoutTheGuessAndTheCurrentAlbum() {
        NextAlbums next=ranked(Map.of(A,.9,B,.5,C,.8,D,.6,E,.7));
        assertEquals(List.of(C,E,D),next.after("p",A,Rules.CHECK));
        assertEquals(List.of(E,D,B),next.after("p",A,C));
        // Without a guess on the screen the best album is a choice too.
        assertEquals(List.of(A,C,E),next.after("p","",Rules.CHECK));
    }
    @Test public void fewerAlbumsGiveFewerChoices() {
        assertEquals(List.of(B),ranked(Map.of(A,.9,B,.5)).after("p",A,Rules.CHECK));
        assertEquals(List.of(),ranked(Map.of(A,.9)).after("p",A,Rules.CHECK));
        assertEquals(List.of(),ranked(Map.of()).after("p",A,Rules.CHECK));
        assertEquals(List.of(B),ranked(Map.of(A,.9,B,.5,C,Double.NaN)).after("p",A,Rules.CHECK));
    }
    @Test public void aLateOrderNeverReachesAnotherPicture() {
        NextAlbums next=new NextAlbums();
        show(next,"p",gallery);
        show(next,"q",gallery);
        assertEquals(1,stopped);
        asked.get(0).accept(Map.of(A,.9,B,.5));
        assertEquals(0,changed);
        assertEquals(List.of(),next.after("p","",Rules.CHECK));
        assertEquals(List.of(),next.after("q","",Rules.CHECK));
        asked.get(1).accept(Map.of(C,.9));
        assertEquals(1,changed);
        assertEquals(List.of(C),next.after("q","",Rules.CHECK));
        assertEquals(List.of(),next.after("p","",Rules.CHECK));
    }
    @Test public void asksAgainOnlyForAnotherPictureOrGallery() {
        NextAlbums next=new NextAlbums();
        show(next,"p",gallery); show(next,"p",gallery);
        assertEquals(1,asked.size());
        show(next,"p",new Object());
        assertEquals(2,asked.size());
        asked.get(0).accept(Map.of(A,.9));
        assertEquals(List.of(),next.after("p","",Rules.CHECK));
        next.stop();
        asked.get(1).accept(Map.of(A,.9));
        assertEquals(0,changed);
    }
    @Test public void albumsWithTheSameNameShowTheirFolder() {
        String other="v:DCIM/A/";
        assertEquals("B",NextAlbums.name(B,List.of(B,C),A));
        assertEquals("DCIM/A/",NextAlbums.name(other,List.of(other,C),A));
        assertEquals("Pictures/A/",NextAlbums.name(A,List.of(A,other),""));
    }
}
