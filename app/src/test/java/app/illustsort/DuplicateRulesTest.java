package app.illustsort;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class DuplicateRulesTest {
    @Test public void preserveBestAndAtLeastOne() {
        assertTrue(DuplicateRules.compare(false,2400,200,4,false,1600,400,2)<0);
        assertTrue(DuplicateRules.compare(true,2400,200,4,false,2400,400,2)<0);
        assertTrue(DuplicateRules.compare(false,100,200,2,false,100,200,3)<0);
        assertFalse(DuplicateRules.canSelect(true,3,0));
        assertFalse(DuplicateRules.canSelect(false,1,0));
        assertFalse(DuplicateRules.canSelect(false,3,2));
        assertTrue(DuplicateRules.canSelect(false,3,1));
    }
    @Test public void sameAspectRequired() {
        assertTrue(DuplicateRules.sameShape(1200,1600,600,800));
        assertFalse(DuplicateRules.sameShape(1200,1600,1600,1200));
        assertFalse(DuplicateRules.sameShape(0,1600,600,800));
    }
    @Test public void downsampleRespectsChannelsAndAlpha() {
        int[] p=new int[128*128]; Arrays.fill(p,0xff123456);
        p[0]=0xff000000;p[1]=0xffff0000;p[128]=0xff00ff00;p[129]=0xff0000ff;
        int[] out=DuplicateRules.downsample(p);
        assertEquals(4096,out.length); assertEquals(0xff3f3f3f,out[0]);
        assertEquals(0xff123456,out[1]);assertEquals(0xff123456,out[4095]);
    }
    @Test public void smallCompressionChangesPassLocalEditsFail() {
        int[] a=new int[4096],b=new int[4096];
        Arrays.fill(a,0xff123456); Arrays.fill(b,0xff133355);
        assertTrue(DuplicateRules.close(DuplicateRules.sketch(a),DuplicateRules.sketch(b)));
        assertTrue(DuplicateRules.equivalent(a,b));
        for (int y=0;y<8;y++) Arrays.fill(b,64*y,64*y+8,0xffeeeeee);
        assertFalse(DuplicateRules.equivalent(a,b));
    }
    @Test public void avoidTransparentAndColorMismatches() {
        int[] a=new int[4096],b=new int[4096];
        Arrays.fill(a,0xffffffff); Arrays.fill(b,0x00ffffff);
        assertFalse(DuplicateRules.equivalent(a,b));
        Arrays.fill(b,0xff22bf54);
        assertFalse(DuplicateRules.close(DuplicateRules.sketch(a),DuplicateRules.sketch(b)));
        assertFalse(DuplicateRules.equivalent(a,b));
    }
}
