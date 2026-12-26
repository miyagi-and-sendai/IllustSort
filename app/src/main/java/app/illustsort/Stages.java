package app.illustsort;

import java.util.Locale;

/** Where the time of a run goes, for one screenshot from the settings. Never holds a file name. */
final class Stages {
    enum Part {
        TOTAL("한 장 전체"), WAIT("해독을 기다린 시간"), DECODE("그림 해독(미리 함)"), FIRST("WD 계산"), SECOND("CCIP 계산"), SAVE("기록 저장");
        final String title;
        Part(String title) { this.title=title; }
    }
    private static final long[] nanos=new long[Part.values().length];
    private static final int[] count=new int[nanos.length];
    private static final java.util.Map<String,String> opened=new java.util.LinkedHashMap<>();
    private static int examples, shown;
    private static String now="";

    static synchronized void reset() {
        java.util.Arrays.fill(nanos,0); java.util.Arrays.fill(count,0);
        opened.clear(); examples=shown=0; now="";
    }
    static synchronized void add(Part part,long from) { nanos[part.ordinal()]+=System.nanoTime()-from; count[part.ordinal()]++; }
    static synchronized void done(long from,boolean example,boolean screen) {
        add(Part.TOTAL,from);
        if (example) examples++;
        if (screen) shown++;
    }
    /** The last way a model was opened, with the time it took. */
    static synchronized void opened(String model,String how,long from) {
        opened.put(model,String.format(Locale.KOREA,"%s 열기 %.1f초 · %s",model,(System.nanoTime()-from)/1e9,how));
    }
    static synchronized void now(String state) { now=state; }
    static synchronized boolean empty() { return count[Part.TOTAL.ordinal()]==0; }
    static synchronized String text() {
        int all=count[Part.TOTAL.ordinal()];
        if (all==0) return "";
        StringBuilder out=new StringBuilder(String.format(Locale.KOREA,"새로 읽은 그림 %,d장 (예시 %,d장)\n화면에 띄운 동안 %,d장",all,examples,shown));
        for (Part p:Part.values()) {
            int n=count[p.ordinal()];
            if (n==0) continue;
            // Several records can be written for one picture.
            if (p==Part.SAVE) n=all;
            out.append(String.format(Locale.KOREA,"\n%s  %,.0f ms (%,d장)",p.title,nanos[p.ordinal()]/1e6/n,n));
        }
        for (String line:opened.values()) out.append('\n').append(line);
        return now.isEmpty()?out.toString():out.append("\n마지막 상태 · ").append(now).toString();
    }
    private Stages() {}
}
