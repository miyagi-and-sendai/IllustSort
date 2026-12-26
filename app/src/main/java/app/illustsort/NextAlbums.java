package app.illustsort;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/** The matcher's next choices for the picture on the screen. An order for another one is never used. */
final class NextAlbums {
    static final int MOST=3;
    private String key="";
    private Object source;
    private int turn;
    private Map<String,Double> scores=Map.of();
    private Runnable stop=()->{};

    /** Asks once per picture and gallery. The search takes the receiver and returns what stops it. */
    void show(String key,Object source,Function<Consumer<Map<String,Double>>,Runnable> search,Runnable changed) {
        if (key.equals(this.key) && source==this.source) return;
        stop();
        this.key=key; this.source=source; scores=Map.of();
        int asked=turn;
        stop=search.apply(found->{
            if (asked!=turn) return;
            scores=Map.copyOf(found);
            changed.run();
        });
    }
    void stop() { turn++; stop.run(); stop=()->{}; }

    /** Best first, without the albums the screen already shows. */
    List<String> after(String key,String hint,String label) {
        if (!key.equals(this.key)) return List.of();
        List<String> out=new ArrayList<>();
        scores.forEach((album,score)->{
            if (Double.isFinite(score) && !album.equals(hint) && !album.equals(label)) out.add(album);
        });
        out.sort(AlbumRanking.descending(scores));
        return List.copyOf(out.subList(0,Math.min(MOST,out.size())));
    }
    /** The folder when another album on the screen has the same name. */
    static String name(String album,List<String> shown,String hint) {
        String title=Rules.title(album);
        boolean twice=!hint.isEmpty() && title.equals(Rules.title(hint));
        for (String other:shown) twice|=!other.equals(album) && title.equals(Rules.title(other));
        return twice?Rules.folder(album):title;
    }
}
