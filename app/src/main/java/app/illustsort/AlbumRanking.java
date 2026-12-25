package app.illustsort;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Similarity scores are for ordering the picker only. Unknown scores sort last. */
final class AlbumRanking {
    final List<String> labels;
    final String signature;

    AlbumRanking(Examples book) {
        java.util.Set<String> names=new java.util.TreeSet<>();
        try {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            update(digest,Engine.REVISION);
            for (Photo p:book.active.values()) {
                String label=book.activeLabel(p);
                names.add(label);
                update(digest,label); update(digest,p.key); update(digest,p.fingerprint());
            }
            signature=java.util.Base64.getEncoder().encodeToString(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) { throw new AssertionError(e); }
        labels=new ArrayList<>(names);
    }
    private static void update(MessageDigest digest,String value) {
        digest.update(value.getBytes(StandardCharsets.UTF_8)); digest.update((byte)0);
    }
    byte[] pack(Map<String,Float> scores) {
        ByteBuffer bytes=ByteBuffer.allocate(labels.size()*4);
        for (String key:labels) bytes.putFloat(scores.getOrDefault(key,Float.NaN));
        return bytes.array();
    }
    Map<String,Float> unpack(byte[] raw) {
        if (raw==null || raw.length!=labels.size()*4) return Collections.emptyMap();
        ByteBuffer b=ByteBuffer.wrap(raw);
        Map<String,Float> result=new LinkedHashMap<>();
        for (String key:labels) {
            float v=b.getFloat();
            if (Float.isFinite(v)) result.put(key,v);
        }
        return result;
    }
    static final class Aggregate {
        private final Map<String,Double> sum=new LinkedHashMap<>();
        private final Map<String,Integer> counts=new LinkedHashMap<>();
        void add(Map<String,Float> scores) {
            scores.forEach((k,v)->{
                if (Float.isFinite(v)) {sum.merge(k,(double)v,Double::sum); counts.merge(k,1,Integer::sum);}
            });
        }
        Map<String,Double> means() {
            Map<String,Double> values=new LinkedHashMap<>();
            sum.forEach((key,value)->values.put(key,value/counts.get(key)));
            return values;
        }
    }
    static Comparator<String> descending(Map<String,Double> values) {
        return Comparator.<String>comparingDouble(key->values.getOrDefault(key,Double.NEGATIVE_INFINITY))
                .reversed().thenComparing(Rules::title,String.CASE_INSENSITIVE_ORDER).thenComparing(Comparator.naturalOrder());
    }
}
