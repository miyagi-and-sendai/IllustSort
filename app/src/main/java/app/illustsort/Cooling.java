package app.illustsort;

import java.util.function.BooleanSupplier;

/** Lets work that nobody is watching rest while the phone is very hot. */
final class Cooling {
    enum Step { GO, WAIT, LATER }
    /** PowerManager.THERMAL_STATUS_SEVERE. */
    static final int SEVERE=3;
    /** How often a waiting run looks again, and when a job tries again. */
    static final long LOOK=20_000, RETRY=5*60_000L;

    /**
     * A run the user began keeps its place and its notification, because no job may begin it again.
     * A scheduled one ends with what it has, and the job comes back later.
     */
    static Step next(int thermal,boolean onScreen,boolean mine) {
        return onScreen || thermal<SEVERE?Step.GO:mine?Step.WAIT:Step.LATER;
    }
    /** Sleeps while it is still too hot. Each look runs first, so that a job can be set to wake the phone. */
    synchronized void await(BooleanSupplier still,Runnable look,long pause) {
        while (still.getAsBoolean()) {
            look.run();
            try { wait(pause); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }
    /** After anything that may end the rest: the app was opened, the run was stopped, a job began. */
    synchronized void wake() { notifyAll(); }
}
