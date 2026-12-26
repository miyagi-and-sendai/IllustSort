package app.illustsort;

/** Only consider a faster non-CPU graph after checking the whole output for each test input. */
final class InferenceCheck {
    /**
     * Least cosine between the CPU's vector and the NPU's. Rounding to 16 bits moved it by 0.00015 at most
     * over 10,240 pictures, and the 8-bit CPU model, 0.001 away on average, decided the same.
     */
    static final double SAME=.999;
    /** Cosine of two outputs. -1 when they cannot be compared. */
    static double similarity(float[] cpu,float[] candidate) {
        if (cpu.length==0 || candidate.length!=cpu.length) return -1;
        double ab=0, aa=0, bb=0;
        for (int i=0;i<cpu.length;i++) {
            if (!Float.isFinite(cpu[i]) || !Float.isFinite(candidate[i])) return -1;
            ab+=(double)cpu[i]*candidate[i]; aa+=(double)cpu[i]*cpu[i]; bb+=(double)candidate[i]*candidate[i];
        }
        return aa>0 && bb>0?ab/Math.sqrt(aa*bb):-1;
    }
    static boolean matches(float[] cpu,float[] candidate) { return similarity(cpu,candidate)>=SAME; }
    static boolean faster(long cpu,long device) {
        return device>0 && cpu>0 && device<=cpu*.95;
    }
    private InferenceCheck() {}
}
