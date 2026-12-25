package app.illustsort;

/** Only consider a faster non-CPU graph after checking every output for each test input. */
final class InferenceCheck {
    static boolean matches(float[] cpu,float[] candidate) {
        if (cpu.length==0 || candidate.length!=cpu.length) return false;
        for (int i=0;i<cpu.length;i++) {
            if (!Float.isFinite(cpu[i]) || !Float.isFinite(candidate[i])) return false;
            if (Math.abs(cpu[i]-candidate[i])>.001f+.001f*Math.abs(cpu[i])) return false;
        }
        return true;
    }
    static boolean faster(long cpu,long device) {
        return device>0 && cpu>0 && device<=cpu*.95;
    }
    private InferenceCheck() {}
}
