package app.illustsort;

/** Where the NPU test is. Only finished steps are counted, because the driver does not tell how far it is. */
final class TestStep {
    enum Part { CPU, BUILD, CHECK }
    private static final String[] NAMES={"그림 모델","캐릭터 모델"};
    /** The CPU and the check of each model, and one step to build whatever is not stored yet. */
    static final int ALL=2*NAMES.length+1;
    final Part part;
    private final int model;
    private final long since;
    private final boolean together;

    private TestStep(Part part,int model,long since,boolean together) {
        this.part=part; this.model=model; this.since=since; this.together=together;
    }
    static TestStep cpu(int model) { return new TestStep(Part.CPU,model,0,false); }
    static TestStep build(int model,boolean together,long now) { return new TestStep(Part.BUILD,model,now,together); }
    static TestStep check(int model) { return new TestStep(Part.CHECK,model,0,false); }

    int done() { return part==Part.CPU?model:part==Part.BUILD?NAMES.length:NAMES.length+1+model; }
    /** Nobody knows how much of this step is left. */
    boolean open() { return part==Part.BUILD; }
    String title() {
        if (together) return "NPU 모델 2개 준비 중";
        return NAMES[model]+(open()?" 준비 중":" 시험 중")+" ("+(model+1)+"/"+NAMES.length+")";
    }
    /** The usual times are those of one recent Snapdragon phone: 55 seconds together, or 44 and 23. */
    String detail(long now) {
        return switch(part) {
            case CPU -> "CPU로 계산하는 중";
            case BUILD -> "NPU용으로 바꾸는 중  ·  "+Math.max(0,now-since)/1000+"초 지남\n보통 "+(together || model==0?"1분":"30초")+
                    "쯤 걸려요. 앱을 열어 두세요.";
            case CHECK -> "NPU 계산을 확인하는 중";
        };
    }
}
