package app.illustsort;

import android.content.SharedPreferences;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

/** What an update from public 0.9.3, which used another model and kept no name for it, leaves in the settings. */
public class UpdateTest {
    /** Settings in memory. Only what the update uses. */
    private static SharedPreferences settings(Map<String,Object> kept) {
        SharedPreferences.Editor[] edit=new SharedPreferences.Editor[1];
        edit[0]=(SharedPreferences.Editor)java.lang.reflect.Proxy.newProxyInstance(UpdateTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class},(p,m,a)->{
                    if (m.getName().equals("commit")) return true;
                    if (m.getName().equals("remove")) kept.remove(a[0]);
                    else if (m.getName().startsWith("put")) kept.put((String)a[0],a[1]);
                    else throw new UnsupportedOperationException(m.getName());
                    return edit[0];
                });
        return (SharedPreferences)java.lang.reflect.Proxy.newProxyInstance(UpdateTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class},(p,m,a)->{
                    if (m.getName().equals("edit")) return edit[0];
                    if (m.getName().equals("contains")) return kept.containsKey(a[0]);
                    if (m.getName().startsWith("get")) return kept.getOrDefault(a[0],a[1]);
                    throw new UnsupportedOperationException(m.getName());
                });
    }
    private static Map<String,Object> used(boolean move) {
        Map<String,Object> kept=new HashMap<>();
        kept.put("started",true); kept.put("move",move); kept.put("vectors",true); kept.put("lastCheck",123L);
        kept.put("reviewed","old"); kept.put("weak",Set.of("album"));
        kept.put("chosen",Set.of("external:DCIM/A/")); kept.put("excludedAlbums",Set.of("external:DCIM/B/"));
        kept.put("frequency",3); kept.put("selectionRevision",7L); kept.put("paused",false);
        return kept;
    }

    @Test public void movingStopsUntilItIsTurnedOnAgain() {
        Map<String,Object> kept=used(true);
        SharedPreferences prefs=settings(kept);
        Organizer.newModel(prefs);
        assertEquals(false,kept.get("move"));
        assertEquals(true,kept.get("modelNotice")); assertEquals(true,kept.get("moveStopped"));
        // Turned on again and read the notice: opening the app once more changes nothing.
        kept.put("move",true); kept.remove("modelNotice"); kept.remove("moveStopped");
        Map<String,Object> after=new HashMap<>(kept);
        Organizer.newModel(prefs);
        assertEquals(after,kept);
    }
    @Test public void picturesAreReadAgainAndTheChoicesStay() {
        Map<String,Object> kept=used(false), before=used(false);
        Organizer.newModel(settings(kept));
        assertEquals(false,kept.get("vectors")); assertEquals(false,kept.get("moveStopped"));
        for (String gone:new String[]{"reviewed","weak","lastCheck"}) assertFalse(gone,kept.containsKey(gone));
        for (String same:new String[]{"started","chosen","excludedAlbums","frequency","selectionRevision","paused"})
            assertEquals(same,before.get(same),kept.get(same));
    }
    @Test public void aNewInstallationSeesNoNotice() {
        Map<String,Object> kept=new HashMap<>();
        Organizer.newModel(settings(kept));
        assertEquals(Map.of("model",Engine.REVISION),kept);
    }
}
