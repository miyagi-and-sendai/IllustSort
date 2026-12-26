package app.illustsort;

/**
 * Decides when a run gets the progress service, and pairs every start with one stop.
 * Android crashes the app if a service is stopped between its start request and its first
 * notification, so a run that ends in that gap is only marked here and the service stops itself.
 */
final class RunHold {
    /** From this many pictures on, the notification appears at once. */
    static final int MANY=20;
    /** A smaller run gets it once it proves slow and is not about to end. */
    static final int FEW=5;
    static final long SLOW=5_000;
    private enum State { OFF, STARTING, ON }
    private State state=State.OFF;
    private boolean wanted;

    static boolean worth(int left,long elapsed,boolean leaving) {
        return left>0 && (leaving || left>=MANY || left>=FEW && elapsed>=SLOW);
    }
    /** True when the service has to be started now. */
    boolean request() {
        wanted=true;
        if (state!=State.OFF) return false;
        state=State.STARTING;
        return true;
    }
    /** The service shows its notification. False when the run ended meanwhile. */
    boolean up() { state=State.ON; return wanted; }
    /** True when a running service has to be stopped now. */
    boolean release() { wanted=false; return state==State.ON; }
    /** The service stopped or could not start. */
    void down() { state=State.OFF; wanted=false; }
    boolean held() { return wanted; }
}
