package app.illustsort;

/** Track distance from a turn, so a few pixels of jitter do not bring back the controls. */
final class HeaderMotion {
    private final int threshold;
    private long turn=-1;
    private boolean returned;

    HeaderMotion(int threshold) { this.threshold=threshold; }
    void reset() { turn=-1; returned=false; }
    boolean returned() { return returned; }

    int update(long scroll,int height,boolean pinned) {
        if (pinned || scroll<=0) {
            reset();
            return 0;
        }
        if (turn<0) turn=scroll;
        if (returned ? scroll-turn>=threshold : turn-scroll>=threshold) {
            returned=!returned;
            turn=scroll;
        }
        turn=returned?Math.min(turn,scroll):Math.max(turn,scroll);
        return returned?0:(int)Math.min(height,scroll);
    }
}
