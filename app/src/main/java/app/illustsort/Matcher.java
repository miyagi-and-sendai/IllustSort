package app.illustsort;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Each category is an existing album. Its name is never interpreted as a prompt. */
final class Matcher {
    static final int N=768;
    /** Lead over the second album. An album read only in part may hide a closer match. */
    static final float LEAD=.070f, CAREFUL=.130f;
    /** Closeness an automatic answer needs, and the least for a guess. */
    static final float NEAR=.602f, GUESS=.52f;
    /** ArtMargin below zero is a photo or a screenshot. Between zero and this, nothing is decided alone. */
    static final float ART=1.641f;
    /** Scene vectors this close belong to copies of one picture. */
    static final float TWIN=.97f;
    float lead=LEAD;
    static final class Example {
        final String key;
        final float[] scene, character;
        Example(String id, float[] scene, float[] character) {
            key=id;
            this.scene=scene;
            this.character=character;
        }
    }

    private final Map<String,List<Example>> albums=new LinkedHashMap<>();

    void add(String album, Example e) {
        albums.computeIfAbsent(album,k->new ArrayList<>()).add(e);
    }

    /** Linear classifier on the scene vector. The last weight is the bias. */
    static float artMargin(float[] scene,float[] weights) {
        float sum=weights[scene.length];
        for (int i=0;i<scene.length;i++) sum+=scene[i]*weights[i];
        return sum;
    }

    /** Both cues spread about equally over unrelated pictures with these weights. */
    private static float pair(float character,float scene) { return .34f*character+.66f*scene; }
    /**
     * Whether a picture can follow the one the user just confirmed into its album. The albums here
     * are the other ones. The confirmed picture has to be clearly closer than any of their examples.
     */
    boolean joins(Example confirmed,float[] scene,float[] character,float margin) {
        float s=Rules.dot(scene,confirmed.scene), c=Rules.dot(character,confirmed.character);
        if (margin<ART || pair(c,s)<NEAR) return false;
        float rival=-2;
        for (List<Example> album:albums.values()) for (Example ref:album)
            rival=Math.max(rival,pair(Rules.dot(character,ref.character),Rules.dot(scene,ref.scene)));
        return pair(c,s)-rival>=lead;
    }

    Verdict find(float[] scene,float[] character,float margin) {
        return find(scene,character,margin,null,null);
    }
    Verdict find(float[] scene,float[] character,float margin,Map<String,Float> scores,String excludedKey) {
        return find(scene,character,margin,scores,excludedKey,2);
    }
    /**
     * Leave each example out in turn and see whether the others still find its album.
     * Returns the albums that need more examples. Near copies would only prove themselves.
     */
    java.util.Set<String> weak() {
        java.util.Set<String> result=new java.util.HashSet<>();
        for (Map.Entry<String,List<Example>> entry:albums.entrySet()) {
            List<Example> tried=Rules.sample(entry.getValue(),Examples.FIRST);
            int found=0;
            for (Example e:tried) {
                Verdict v=find(e.scene,e.character,ART,null,e.key,TWIN);
                if (v.label.equals(entry.getKey())) found++;
                else if (v.ready()) { result.add(entry.getKey()); result.add(v.label); }
            }
            if (found*5<tried.size()*4) result.add(entry.getKey());
        }
        return result;
    }
    Verdict find(float[] scene,float[] character,float margin,Map<String,Float> scores,String excludedKey,float twin) {
        if (albums.isEmpty()) throw new IllegalStateException("참고할 그림을 읽을 수 없어요.");
        float first=-2, runnerUp=-2, closest=-2, matchedCharacter=-1;
        String label="", example="";
        for (Map.Entry<String,List<Example>> entry:albums.entrySet()) {
            float best=-2, next=-2, cc=-1;
            String id="";
            for (Example ref:entry.getValue()) {
                if (ref.key.equals(excludedKey)) continue;
                float s=Rules.dot(scene,ref.scene);
                if (s>=twin) continue;
                float c=Rules.dot(character,ref.character), pair=pair(c,s);
                if (pair>best) {
                    next=best; best=pair; cc=c; id=ref.key;
                } else next=Math.max(next,pair);
            }
            if (best==-2) continue;
            float score = next>-2 ? .92f*best+.08f*next : best;
            if (scores!=null) scores.put(entry.getKey(),score);
            if (score>first) {
                runnerUp=first; first=score; closest=best; matchedCharacter=cc;
                label=entry.getKey(); example=id;
            } else runnerUp=Math.max(runnerUp,score);
        }
        boolean ambiguous=first-runnerUp<lead;
        boolean strong=margin>=ART && !ambiguous && closest>=NEAR;
        String reason;
        if (ambiguous && first-runnerUp>=LEAD) reason="예시를 더 읽은 뒤 다시 확인할게요.";
        else if (ambiguous) reason="두 앨범의 그림이 비슷해요.";
        else if (strong) reason=matchedCharacter>=.66f ? "캐릭터의 생김새가 비슷해요." : "그림의 특징이 비슷해요.";
        else reason="닮은 예시가 충분하지 않아요.";
        // Suppress even the hint if there is no evidence for it.
        boolean weak=closest<GUESS;
        return new Verdict(strong?label:Rules.CHECK,weak?"":label,reason,weak?"":example);
    }
}
