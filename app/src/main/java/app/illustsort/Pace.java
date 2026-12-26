package app.illustsort;

/** Threads for the CPU models. Heat and power saving lower the number at once. It rises again only when the state lasts. */
final class Pace {
    static final long INTERVAL=20_000;
    private int threads;
    private long checked;
    private boolean calm;
    static int wanted(boolean constrained,int cores) { return Math.max(1,Math.min(cores,constrained?2:4)); }
    int start(int wanted,long now) { checked=now; calm=false; return threads=wanted; }
    boolean due(long now) { return now-checked>=INTERVAL; }
    /** True when the session has to be opened again with threads(). */
    boolean changed(int wanted,long now) {
        checked=now;
        if (wanted==threads) { calm=false; return false; }
        if (wanted>threads && !calm) { calm=true; return false; }
        calm=false;
        threads=wanted;
        return true;
    }
    int threads() { return threads; }
}
