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

/**
 * Similarity scores are for ordering the picker only. Unknown scores sort last.
 * A score depends on one album's examples, so a change there leaves the others valid.
 */
final class AlbumRanking {
    static final String FORMAT=Engine.REVISION+"|albums";
    private final Map<String,Long> signatures=new LinkedHashMap<>();

    AlbumRanking(Examples book) { this(book,Collections.emptySet()); }
    /** Grown albums use their waiting examples too. */
    AlbumRanking(Examples book,java.util.Set<String> grown) {
        Map<String,List<String>> members=new java.util.TreeMap<>();
        for (Photo p:book.active.values()) add(members,book.activeLabel(p),p);
        for (String label:grown) for (Photo p:book.waiting.getOrDefault(label,List.of())) add(members,label,p);
        members.forEach((label,photos)->{
            Collections.sort(photos);
            try {
                MessageDigest digest=MessageDigest.getInstance("SHA-256");
                update(digest,label);
                for (String photo:photos) update(digest,photo);
                signatures.put(label,ByteBuffer.wrap(digest.digest()).getLong());
            } catch (java.security.NoSuchAlgorithmException e) { throw new AssertionError(e); }
        });
    }
    private static void add(Map<String,List<String>> members,String label,Photo p) {
        members.computeIfAbsent(label,k->new ArrayList<>()).add(p.key+'\0'+p.fingerprint());
    }
    private static void update(MessageDigest digest,String value) {
        digest.update(value.getBytes(StandardCharsets.UTF_8)); digest.update((byte)0);
    }
    java.util.Set<String> labels() { return signatures.keySet(); }
    String signature() { return signatures.toString(); }
    byte[] pack(Map<String,Float> scores) {
        ByteBuffer bytes=ByteBuffer.allocate(scores.size()*12);
        scores.forEach((label,score)->{
            Long signature=signatures.get(label);
            if (signature!=null && Float.isFinite(score)) bytes.putLong(signature).putFloat(score);
        });
        return java.util.Arrays.copyOf(bytes.array(),bytes.position());
    }
    /** Returns only the albums whose examples have not changed since. */
    Map<String,Float> unpack(byte[] raw) {
        Map<Long,Float> saved=new java.util.HashMap<>();
        for (ByteBuffer b=ByteBuffer.wrap(raw);b.remaining()>=12;) saved.put(b.getLong(),b.getFloat());
        Map<String,Float> result=new LinkedHashMap<>();
        signatures.forEach((label,signature)->{
            Float score=saved.get(signature);
            if (score!=null) result.put(label,score);
        });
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
