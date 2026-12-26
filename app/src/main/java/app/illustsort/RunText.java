package app.illustsort;

/** Wording and pace of the progress. It never names a file or an album. */
final class RunText {
    static final long INTERVAL=1_000;

    static String title(Organizer.Phase phase,boolean rechecking,boolean existing) {
        return switch(phase) {
            case LEARNING -> "새 예시 분석 중";
            case SCANNING -> rechecking?"다시 분류하는 중":existing?"기존 그림 정리 중":"새 그림 찾는 중";
            case TESTING -> "가속 시험 중";
            case SAVING -> "앨범에 정리하는 중";
            default -> "갤러리 확인 중";
        };
    }
    static final String HOT="폰이 뜨거워서 쉬는 중";
    static String resting(int step,int total) { return (total<=0?"":amount(step,total)+"  ·  ")+"식으면 이어서 해요"; }
    static String amount(int step,int total) {
        return total<=0?"잠시만 기다려 주세요":Ui.count(Math.min(step,total))+" / "+Ui.count(total)+"장";
    }
    /** A new title shows at once. Counts wait, because Android drops updates that come too fast. */
    static boolean due(boolean sameTitle,long sinceLast) { return !sameTitle || sinceLast>=INTERVAL; }

    /** Android ended the run at its time limit. */
    static String limit(boolean existing,boolean rechecking) {
        String again=again(existing,rechecking);
        return "안드로이드의 백그라운드 시간 제한에 닿아 멈췄어요. 지금까지의 결과는 저장했어요. "+
                (again.isEmpty()?"앱을 열거나 다음 정기 정리 때 이어서 해요.":again);
    }
    /** The process ended before a one-time run did. */
    static String broken(boolean existing) {
        return (existing?"기존 그림 정리가":"다시 분류가")+" 도중에 끝났어요. 지금까지의 결과는 저장했어요. "+again(existing,!existing);
    }
    /** Only the user starts these runs, so nothing continues them later. */
    private static String again(boolean existing,boolean rechecking) {
        return existing?"‘기존 그림 정리’를 다시 누르면 남은 그림부터 이어서 해요.":
                rechecking?"‘확인 필요 다시 분류’를 다시 눌러 주세요.":"";
    }
    private RunText() {}
    /** Pictures that went through the models, examples included. */
    static String speed(int pictures,long millis) {
        return String.format(java.util.Locale.KOREA,"새로 읽은 그림 %,d장, 장당 %.2f초",pictures,millis/1000./pictures);
    }
}
