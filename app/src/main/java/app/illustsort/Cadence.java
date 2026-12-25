package app.illustsort;

import java.util.concurrent.TimeUnit;

/** Zero is the optional content-trigger mode. Periodic passes are the default. */
final class Cadence {
    static final int DEFAULT=4;
    static final int[] CHOICES={2,3,4,0};

    static int valid(int n) { return n==0 || n==2 || n==3 || n==4 ? n : DEFAULT; }
    static long interval(int n) {
        int perDay=valid(n);
        // Content observers get a low-frequency safety check, too.
        return TimeUnit.HOURS.toMillis(24L / (perDay==0 ? DEFAULT : perDay));
    }
    static boolean due(int n,long last,long now) {
        return valid(n)==0 || last<=0 || now<last || now-last>=interval(n);
    }
    static String label(int n) {
        return valid(n)==0?"새 사진마다":"하루 "+valid(n)+"번";
    }
    static String choice(int n) {
        return label(n)+(n==0?"  ·  배터리 사용량 증가":"  ·  약 "+(24/valid(n))+"시간 간격");
    }
    private Cadence() {}
}
