package app.illustsort;

import org.junit.Test;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.*;

public class DuplicateSelectionTest {
    private static DuplicateScan.Item item(String digest,String protection) {
        DuplicateScan.Item it=new DuplicateScan.Item(null,100,100,protection);
        it.digest=digest;
        return it;
    }
    @Test public void onlyIdenticalFilesArePreselected() {
        DuplicateScan.Item first=item("a",""),copy=item("a",""),variant=item("b",""),
                variantCopy=item("b",""),unknown=item(null,""),locked=item("a","즐겨찾기");
        DuplicateScan.Group group=new DuplicateScan.Group(first);
        group.items.add(copy);group.items.add(variant);group.items.add(variantCopy);
        group.items.add(unknown);group.items.add(locked);
        group.similar=true;
        group.recommend();
        assertEquals(Set.of(copy,variantCopy),group.selected);
    }
    @Test public void aPictureWithoutADigestIsNeverPreselected() {
        Set<String> kept=new HashSet<>();
        assertFalse(DuplicateRules.recommend(null,false,kept));
        assertFalse(DuplicateRules.recommend(null,false,kept));
    }
    @Test public void unreadableFilesAreSettledButCanBeCheckedAgain() {
        Verdict broken=Verdict.unreadable();
        assertFalse(broken.ready());
        assertTrue(broken.recheckable());
        assertFalse(broken.change(Rules.SKIP).recheckable());
        assertFalse(new Verdict("","","같은 이름","",true,false).recheckable());
        assertFalse(new Verdict("primary:A/","","","").recheckable());
    }
}
