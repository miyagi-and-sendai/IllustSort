package app.illustsort;

/** Model metadata and exact lookup tables for the original 8-bit RGB transform. */
final class ModelInput {
    final String name, title, asset, output;
    final int side, background;
    final boolean fit, detector;
    private final float[][] table=new float[3][256];
    /** On the CPU the 8-bit weights are widened in every run instead of once, which saves hundreds of megabytes. */
    final boolean lean;
    ModelInput(String name,String asset,boolean lean,int side,String output,int background,boolean fit,float[] mean,float[] sd) {
        this.name=name; title=asset.startsWith("wd")?"WD":"CCIP"; this.asset=asset; this.lean=lean; this.side=side; this.output=output;
        this.background=background;this.fit=fit;detector=mean==null;
        if (!detector) for (int channel=0;channel<3;channel++) {
            for (int i=0;i<256;i++) table[channel][i]=(i/255f-mean[channel])/sd[channel];
        }
    }
    void pack(int[] pixels,float[] data) {
        int n=pixels.length;
        if (detector) {
            for (int i=0;i<n;i++) {
                int p=pixels[i];
                data[i]=p&255; data[i+n]=(p>>>8)&255; data[i+2*n]=(p>>>16)&255;
            }
        } else {
            float[] red=table[0],green=table[1],blue=table[2];
            for (int i=0;i<n;i++) {
                int p=pixels[i];
                data[i]=red[(p>>>16)&255];data[i+n]=green[(p>>>8)&255];data[i+2*n]=blue[p&255];
            }
        }
    }
}
