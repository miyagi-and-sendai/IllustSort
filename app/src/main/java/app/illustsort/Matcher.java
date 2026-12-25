package app.illustsort;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Each category is an existing album. Its name is never interpreted as a prompt. */
final class Matcher {
    static final int N=768;
    /** Lead over the second album. An album read only in part may hide a closer match. */
    static final float LEAD=.09f, CAREFUL=.15f;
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

    static float artMargin(float[] scene, float[][] bank) {
        float positive=-1, negative=-1;
        for (int i=0;i<bank.length;i++) {
            float score=Rules.dot(scene,bank[i]);
            if (i < bank.length/2) positive=Math.max(positive,score);
            else negative=Math.max(negative,score);
        }
        return positive-negative;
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
                Verdict v=find(e.scene,e.character,1,null,e.key,.98f);
                if (v.label.equals(entry.getKey())) found++;
                else if (v.ready()) { result.add(entry.getKey()); result.add(v.label); }
            }
            if (found*5<tried.size()*4) result.add(entry.getKey());
        }
        return result;
    }
    Verdict find(float[] scene,float[] character,float margin,Map<String,Float> scores,String excludedKey,float twin) {
        if (albums.isEmpty()) throw new IllegalStateException("참고할 그림을 읽을 수 없어요.");
        float first=-2, runnerUp=-2, matchedCharacter=-1, matchedScene=-1;
        String label="", example="";
        float workBest=-2, workSecond=-2, evidence=-2, strongestIdentity=-2;
        String workLabel="", workExample="";
        for (Map.Entry<String,List<Example>> entry:albums.entrySet()) {
            float best=-2, next=-2, cc=-1, ss=-1;
            String id="";
            float nearest=-2, supporting=-2;
            Example sceneRef=null;
            for (Example ref:entry.getValue()) {
                if (ref.key.equals(excludedKey)) continue;
                float s=Rules.dot(scene,ref.scene);
                if (s>=twin) continue;
                float c=Rules.dot(character,ref.character);
                strongestIdentity=Math.max(strongestIdentity,c);
                // Work-level evidence needs two different examples. Reposts of the
                // same picture cannot provide both votes.
                if (s>nearest) {
                    sceneRef=ref;
                    nearest=s;
                }
                // The CCIP metric is (1 - cosine) / 2. Character identity is the main cue.
                // A very close visual match can also identify a work without a single face.
                float pair=Math.max(.78f*c+.22f*s, s*2.1f-1.28f);
                if (pair>best) {
                    next=best; best=pair; cc=c; ss=s; id=ref.key;
                } else next=Math.max(next,pair);
            }
            if (sceneRef==null) continue;
            if (nearest>.84f) {
                for (Example ref:entry.getValue()) {
                    if (ref==sceneRef || ref.key.equals(excludedKey) || Rules.dot(sceneRef.scene,ref.scene)>=.98f) continue;
                    float s=Rules.dot(scene,ref.scene);
                    if (s<twin) supporting=Math.max(supporting,s);
                }
            }
            if (nearest>workBest) {
                workSecond=workBest;
                workBest=nearest;
                workLabel=entry.getKey();
                workExample=sceneRef.key;
                evidence=supporting;
            } else workSecond=Math.max(workSecond,nearest);
            float score = next>-2 ? .92f*best+.08f*next : best;
            if (scores!=null) scores.put(entry.getKey(),score);
            if (score>first) {
                runnerUp=first; first=score; matchedCharacter=cc; matchedScene=ss;
                label=entry.getKey(); example=id;
            } else runnerUp=Math.max(runnerUp,score);
        }
        boolean characterMatch=matchedCharacter>=.66f;
        boolean visualMatch=matchedScene>=.925f;
        boolean ambiguous=first-runnerUp<lead;
        boolean strong=margin>=.005f && !ambiguous && (characterMatch || visualMatch);
        boolean work=margin>=.012f && albums.size()>=2 && workBest>=.89f && evidence>=.85f &&
                workBest-workSecond>=.065f && strongestIdentity<.55f;
        if (work) return new Verdict(workLabel,workLabel,"같은 작품 앨범의 여러 그림과 닮았어요.",workExample);
        String reason;
        if (ambiguous && first-runnerUp>=LEAD) reason="예시를 더 읽은 뒤 다시 확인할게요.";
        else if (ambiguous) reason="두 앨범의 그림이 비슷해요.";
        else if (strong) reason=characterMatch ? "캐릭터의 생김새가 비슷해요." : "그림의 구도와 색감이 비슷해요.";
        else reason="닮은 예시가 충분하지 않아요.";
        // Suppress even the hint if there is no evidence for it.
        boolean weak=matchedCharacter<.35f && matchedScene<.84f;
        return new Verdict(strong?label:Rules.CHECK,weak?"":label,reason,weak?"":example);
    }
}
