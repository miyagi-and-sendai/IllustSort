package app.illustsort;

import java.util.Arrays;

/** The small sketch only finds candidates. Compare every cell of a larger preview before grouping. */
final class DuplicateRules {
    static final int SIDE=64, CELL=8, BYTES=3*CELL*CELL;
    static final int BATCH=2000;

    static int compare(boolean safeA,long pixelsA,long bytesA,long timeA,
                       boolean safeB,long pixelsB,long bytesB,long timeB) {
        int c=Long.compare(pixelsB,pixelsA);
        if (c==0) c=Boolean.compare(safeB,safeA);
        if (c==0) c=Long.compare(bytesB,bytesA);
        if (c==0) c=Long.compare(timeA,timeB);
        return c;
    }
    static boolean canSelect(boolean protectedPhoto,int total,int selected) {
        return !protectedPhoto && selected<total-1;
    }
    /** Preselect only byte-identical copies. Similar pictures may be deliberate variants. */
    static boolean recommend(String digest,boolean locked,java.util.Set<String> kept) {
        return digest!=null && !kept.add(digest) && !locked;
    }
    static boolean sameShape(int w,int h,int x,int y) {
        if (Math.min(Math.min(w,h),Math.min(x,y))<=0) return false;
        long a=(long)w*y,b=(long)x*h;
        return Math.abs(a-b)<=.006*Math.max(a,b);
    }
    // Area average after a 2x decode. Direct 64px JPEG decoding can alias fine outlines.
    static int[] downsample(int[] pixels) {
        int[] result=new int[SIDE*SIDE];
        int width=SIDE*2;
        for (int i=0;i<result.length;i++) {
            int base=2*(i/SIDE*width+i%SIDE);
            for (int bit=0;bit<32;bit+=8) {
                int sum=((pixels[base]>>>bit)&255)+((pixels[base+1]>>>bit)&255)+
                        ((pixels[base+width]>>>bit)&255)+((pixels[base+width+1]>>>bit)&255);
                result[i]|=(sum/4)<<bit;
            }
        }
        return result;
    }
    static byte[] sketch(int[] pixels) {
        int[] sums=new int[BYTES];
        for (int i=0;i<pixels.length;i++) {
            int bucket=(i/(SIDE*CELL)*CELL+(i%SIDE)/CELL)*3;
            int color=pixels[i];
            for (int c=0;c<3;c++) sums[bucket+c]+=(color>>(8*c))&255;
        }
        byte[] bytes=new byte[BYTES];
        for (int j=0;j<bytes.length;j++) bytes[j]=(byte)((sums[j]+32)/64);
        return bytes;
    }
    static long pattern(byte[] v) {
        int mean=0;
        for (byte b:v) mean+=b&255;
        long bits=0;
        for (int i=0;i<64;i++) {
            int rgb=(v[3*i]&255)+(v[3*i+1]&255)+(v[3*i+2]&255);
            if (rgb*64>mean) bits|=1L<<i;
        }
        return bits;
    }
    static boolean close(byte[] a,byte[] b) {
        if (a.length!=BYTES || b.length!=BYTES) return false;
        int sum=0;
        for (int i=0;i<BYTES;i++) {
            int d=Math.abs((a[i]&255)-(b[i]&255));
            if (d>23) return false;
            sum+=d;
        }
        return sum<=BYTES*4;
    }
    static boolean equivalent(int[] a,int[] b) {
        if (a.length!=SIDE*SIDE || b.length!=a.length) return false;
        if (Arrays.equals(a,b)) return true;
        int total=0,large=0;
        int[] local=new int[64];
        for (int i=0;i<a.length;i++) {
            if (((a[i]^b[i])&0xff000000)!=0) return false;
            int err=0;
            for (int c=0;c<3;c++) err+=Math.abs(((a[i]>>(c*8))&255)-((b[i]>>(c*8))&255));
            if (err>120 && ++large>28) return false;
            int bucket=i/(SIDE*CELL)*CELL+(i%SIDE)/CELL;
            if ((local[bucket]+=err)>64*3*16) return false;
            total+=err;
        }
        return total<=a.length*3*5;
    }
    private DuplicateRules() {}
}
