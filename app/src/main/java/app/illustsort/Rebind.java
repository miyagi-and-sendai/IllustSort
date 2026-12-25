package app.illustsort;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Finds the current MediaStore row for a saved record. Anything uncertain stays unmatched. */
final class Rebind {
    private final Map<String,Photo> keys=new HashMap<>(),stamps=new HashMap<>(),
            places=new HashMap<>(),rows=new HashMap<>();

    Rebind(List<Photo> photos) {
        for (Photo p:photos) {
            keys.put(p.key,p);
            stamps.put(p.volume+"|"+p.fingerprint(),p);
            places.put(p.volume+"|"+p.path+"|"+p.name,p);
            rows.put(p.volume+"|"+p.id+"|"+p.added,p);
        }
    }
    // Key: volume|database version|row id|generation added
    private static String volume(String key) { return key.substring(0,Math.max(0,key.indexOf('|'))); }
    private Photo sameRow(String key) {
        String[] parts=key.split("\\|",-1);
        return parts.length==4?rows.get(parts[0]+"|"+parts[2]+"|"+parts[3]):null;
    }
    Photo row(String key) { return keys.get(key); }

    Photo find(String key,String stamp) {
        if (stamp==null) return null;
        Photo p=keys.get(key);
        if (p!=null && (stamp.equals(p.fingerprint()) || stamp.equals(p.legacyFingerprint()))) return p;
        // Path, name, size and file time together identify an unchanged file on one volume.
        p=stamps.get(volume(key)+"|"+stamp);
        if (p!=null) return p;
        p=sameRow(key);
        return p!=null && stamp.equals(p.legacyFingerprint())?p:null;
    }
    Photo moved(Move m) {
        String volume=volume(m.key);
        Photo p=places.get(volume+"|"+m.to+"|"+m.name);
        if (m.modified==-1) {
            // Interrupted between the write and its confirmation: the file is at either end.
            if (p==null || p.size!=m.size) p=places.get(volume+"|"+m.from+"|"+m.name);
            return p!=null && p.size==m.size?p:null;
        }
        if (p==null || p.size!=m.size) return null;
        if (m.stamp!=null) return m.stamp.equals(p.fingerprint())?p:null;
        return p==sameRow(m.key) && p.modified==m.modified?p:null;
    }
}
