package app.illustsort;

import java.util.ArrayList;
import java.util.List;

/** Guard rails shared by enumeration, review and the final write. */
final class Rules {
    static final String CHECK = "";
    static final String SKIP = "-";
    static final String ROOT = "Pictures/CatSort/";
    static final String[] CATS = {"첫째", "둘째", "셋째", "함께"};

    enum Pass { NEW, EXISTING, MANUAL }

    /** The old/new boundary never changes when the user requests a one-time pass. */
    static boolean allowed(Pass pass, boolean reference, long baseline, long added,
                           String expectedVersion, String currentVersion, String path) {
        if (reference || baseline<0 || added<0 || currentVersion==null ||
                !currentVersion.equals(expectedVersion) || !validPath(path) ||
                path.regionMatches(true,0,ROOT,0,ROOT.length())) return false;
        return switch (pass) {
            case NEW -> added>baseline;
            case EXISTING -> added<=baseline;
            case MANUAL -> true;
        };
    }

    static boolean include(boolean existingPass,boolean older,boolean recorded) {
        if (existingPass) return older && !recorded;
        return !older || recorded;
    }

    static boolean eligible(boolean art, boolean reference, long baseline, long added,
                            String expectedVersion, String currentVersion, String path) {
        if (path == null || !currentVersion.equals(expectedVersion)) return false;
        if (!art) return !path.startsWith(ROOT);
        return allowed(Pass.NEW,reference,baseline,added,expectedVersion,currentVersion,path);
    }

    static boolean validPath(String path) {
        if (path == null || !path.endsWith("/") || path.startsWith("/") ||
                path.contains("\\") || path.indexOf(0) >= 0 || path.contains("//")) return false;
        for (String part : path.split("/"))
            if (part.equals("..") || part.equals(".") || part.isEmpty()) return false;
        return true;
    }

    static String folder(String key) {
        int separator = key.indexOf(':');
        return separator < 0 ? key : key.substring(separator + 1);
    }

    /** Android accepts new image folders only below these two. */
    static boolean newAlbumParent(String path) {
        return validPath(path) && (path.regionMatches(true,0,"Pictures/",0,9) || path.regionMatches(true,0,"DCIM/",0,5))
                && !path.regionMatches(true,0,ROOT,0,ROOT.length());
    }
    /** Parents of the chosen albums on one volume, most used first. */
    static List<String> newAlbumParents(String volume, java.util.Collection<String> albums) {
        java.util.Map<String,Integer> uses = new java.util.TreeMap<>();
        for (String key : albums) {
            if (!key.startsWith(volume + ":")) continue;
            String path = folder(key);
            int end = path.lastIndexOf('/', path.length() - 2);
            if (end < 0) continue;
            String parent = path.substring(0, end + 1);
            if (newAlbumParent(parent)) uses.merge(parent, 1, Integer::sum);
        }
        uses.putIfAbsent("Pictures/", 0);
        List<String> out = new ArrayList<>(uses.keySet());
        out.sort((a, b) -> uses.get(b) - uses.get(a));
        return out;
    }
    /** Returns null for a name that Android would reject or silently rewrite. */
    static String newAlbum(String volume, String parent, String input) {
        String name = java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFC).strip();
        if (name.isEmpty() || name.startsWith(".") || name.endsWith(".") ||
                name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 200) return null;
        for (int i = 0; i < name.length(); i++)
            if (Character.isISOControl(name.charAt(i)) || "/\\:*?\"<>|".indexOf(name.charAt(i)) >= 0) return null;
        String path = parent + name + "/";
        return volume.isEmpty() || !newAlbumParent(parent) || !newAlbumParent(path) ? null : volume + ":" + path;
    }

    static String title(String key) {
        if (key.equals(CHECK)) return "확인 필요";
        if (key.equals(SKIP)) return "제외";
        String v = folder(key);
        if (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        return v.substring(v.lastIndexOf('/') + 1);
    }

    static String destination(boolean art, String label) {
        if (label.equals(SKIP) || label.equals(CHECK)) throw new IllegalArgumentException();
        if (art) {
            String path = folder(label);
            if (label.indexOf(':') < 1 || !validPath(path)) throw new IllegalArgumentException();
            return path;
        }
        for (String cat : CATS) if (cat.equals(label)) return ROOT + cat + "/";
        throw new IllegalArgumentException();
    }

    /** Keep the most recent submissions plus a sample spanning the album's history. */
    static <T> List<T> sample(List<T> newestFirst, int limit) {
        if (newestFirst.size() <= limit) return new ArrayList<>(newestFirst);
        if (limit < 2) return new ArrayList<>(newestFirst.subList(0, Math.max(0, limit)));
        int latest = Math.min(6, limit / 3);
        List<T> chosen = new ArrayList<>(newestFirst.subList(0, latest));
        for (int i = 0; i < limit - latest; i++) {
            int k = latest + (int) ((long) i * (newestFirst.size() - latest - 1) / (limit - latest - 1));
            chosen.add(newestFirst.get(k));
        }
        return chosen;
    }

    static float dot(float[] a, float[] b) {
        if (a.length != b.length) throw new IllegalArgumentException();
        float v = 0;
        for (int i = 0; i < a.length; ++i) v += a[i] * b[i];
        return v;
    }
    static float[] normalize(float[] vector) {
        double norm = Math.sqrt(dot(vector,vector));
        if (!Double.isFinite(norm) || norm < 1e-10) throw new IllegalArgumentException("잘못된 특징값");
        for (int i = 0; i < vector.length; i++) vector[i] /= norm;
        return vector;
    }

    private Rules() {}
}
