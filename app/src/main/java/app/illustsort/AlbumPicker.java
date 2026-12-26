package app.illustsort;

import android.app.Dialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.TreeSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import static app.illustsort.Ui.*;

final class AlbumPicker {
    private final Ui ui;
    private final Thumbs thumbs;
    private final List<Gallery.Album> source, shown=new ArrayList<>();
    private final Set<String> chosen;
    private final Organizer org;
    private final Consumer<String> destination;
    private Dialog dialog;
    private Button apply;
    private Button all;
    private EditText find;
    private ListView list;
    private String volume=android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY;
    private final Set<String> created=new java.util.HashSet<>();
    private final boolean setup,excluding;
    AlbumPicker(Ui ui, Thumbs thumbs, Organizer org, Consumer<String> destination,boolean excluding) {
        this.ui=ui;
        this.thumbs=thumbs;
        this.org=org;
        this.destination=destination;
        setup=destination==null;
        this.excluding=excluding;
        chosen=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        chosen.addAll(excluding?org.excluded.keys:org.chosen);
        source=org.gallery.orderedAlbums();
        if (excluding) {
            Set<String> references=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            if (ART) references.addAll(org.chosen);
            source.removeIf(a->references.contains(a.key));
            addUnavailable();
            source.sort((a,b)->Boolean.compare(chosen.contains(b.key),chosen.contains(a.key)));
        } else {
            if (ART) source.removeIf(a->org.excluded.excludes(a.key));
            if (!setup) source.removeIf(a->!chosen.contains(a.key));
            else {
                addUnavailable();
                source.sort((a,b)->Boolean.compare(a.cover!=null,b.cover!=null));
            }
        }
        shown.addAll(source);
    }

    /** Keep a renamed, emptied or unmounted album in the list, so that it can be unchecked. */
    private void addUnavailable() {
        Set<String> missing=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        missing.addAll(chosen);
        for (Gallery.Album album:source) {
            // Follow a folder whose name changed only in upper or lower case.
            if (missing.remove(album.key)) { chosen.remove(album.key); chosen.add(album.key); }
        }
        for (String key:missing) source.add(new Gallery.Album(key));
    }
    private Runnable cancelRanking=()->{};
    private androidx.appcompat.app.AlertDialog prompt;
    void close() {
        cancelRanking.run();
        if (prompt!=null) prompt.dismiss();
    }
    Dialog open(List<Photo> photos) {
        LinearLayout box=ui.col();
        LinearLayout head=ui.col(); ui.pad(head,16,0);
        LinearLayout title=ui.row();
        String heading=excluding?"정리 제외 앨범":setup?(ART?"참고 앨범":"사진 가져오기"):"보낼 앨범";
        TextView order=ui.line(photos.isEmpty()?"이름순":"고른 그림 "+count(photos.size())+"장  ·  이름순",14,SUB,false);
        LinearLayout names=ui.col(); ui.put(names,ui.line(heading,22,INK,false),0);
        if (!setup) ui.put(names,order,6);
        ui.fill(title,names);
        all=ui.plain("전체 선택",v->{
            if (allChosen()) for (Gallery.Album a:shown) chosen.remove(a.key);
            else for (Gallery.Album a:shown) chosen.add(a.key);
            update();
        });
        if (setup) title.addView(all);
        title.addView(ui.icon(R.drawable.ic_close,"닫기",v->dialog.dismiss()));
        ui.put(head,title,0);
        if (setup) {
            String help;
            if (excluding) help=ART?"고른 앨범은 새 그림과 기존 그림 정리에서 빼요. 참고 앨범의 원본은 이미 보호돼요.":
                    "고른 앨범은 사진 위치에 포함해도 정리하지 않아요. 체크를 풀면 다시 포함돼요.";
            else help=ART?"직접 나눠 둔 작품·캐릭터 앨범을 골라 주세요. 정리 제외 앨범은 표시하지 않아요.":
                    "선택을 비우면 전체 사진을 살펴봐요. 정리 제외 앨범은 건너뛰어요.";
            TextView note=ui.text(help,14,SUB,false);
            note.setLineSpacing(ui.dp(3),1); ui.put(head,note,4);
        }
        // A move stays on one volume, so a new album belongs next to the pictures.
        if (!photos.isEmpty()) volume=photos.get(0).volume;
        find=ui.search(head,12);
        ui.put(box,head,0);
        if (ART && !excluding) {
            LinearLayout add=ui.row(); ui.pad(add,16,8); ui.tappable(add);
            ImageView plus=ui.art(R.drawable.ic_add); plus.setScaleType(ImageView.ScaleType.CENTER);
            plus.setImageTintList(android.content.res.ColorStateList.valueOf(ON_HERO)); plus.setBackground(ui.bg(HERO,8));
            ui.add(add,plus,56,56,0,0,0);
            ui.add(add,ui.line("새 앨범",16,INK,false),0,WRAP,16,0,1);
            add.setOnClickListener(v->create());
            ui.put(box,add,8);
        }
        list=new ListView(ui.a);
        list.setAdapter(adapter); list.setDivider(null); list.setFastScrollEnabled(source.size()>40);
        list.setOnItemClickListener((parent,v,index,id)->{
            String album=(String)v.getTag();
            if (setup) {
                if (!chosen.add(album)) chosen.remove(album);
                update();
            } else { dialog.dismiss(); destination.accept(album); }
        });
        list.setNestedScrollingEnabled(true);
        ui.add(box,list,MATCH,0,0,ART && !excluding?0:8,1);
        TextView empty=ui.text("표시할 앨범이 없어요.",15,SUB,false); empty.setGravity(Gravity.CENTER);
        ui.add(box,empty,MATCH,0,0,0,1); list.setEmptyView(empty);
        if (setup) {
            apply=ui.button("",true,v->{
                dialog.dismiss();
                if (excluding) org.exclude(chosen);
                else { created.retainAll(chosen); org.choose(chosen,created); }
            });
            LinearLayout actions=ui.col(); ui.pad(actions,16,8);
            ui.put(actions,apply,0); ui.put(box,actions,0);
        }
        find.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {}
            @Override public void afterTextChanged(Editable s) {
                String query=s.toString().trim().toLowerCase(Locale.ROOT);
                shown.clear();
                for (Gallery.Album a:source)
                    if (Rules.folder(a.key).toLowerCase(Locale.ROOT).contains(query)) shown.add(a);
                update();
            }
        });
        dialog=ui.panel(box,true);
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        update();
        dialog.show();
        if (!setup && source.size()>1 && !photos.isEmpty()) {
            String picked="고른 그림 "+count(photos.size())+"장  ·  ";
            order.setText(picked+"비교 중");
            // Always leave search and selection available while scoring older files.
            cancelRanking=org.rankAlbums(photos,scores->{
                if (!dialog.isShowing()) return;
                if (scores.isEmpty()) { order.setText(picked+"이름순"); return; }
                java.util.Comparator<String> ranked=AlbumRanking.descending(scores);
                source.sort((a,b)->ranked.compare(a.key,b.key));
                shown.sort((a,b)->ranked.compare(a.key,b.key));
                order.setText(picked+"유사도순");
                update();
                list.setSelection(0);
            });
        }
        return dialog;
    }
    /** The folder itself is created by MediaStore together with its first picture. */
    private void create() {
        LinearLayout form=ui.col(); ui.pad(form,24,8);
        TextInputLayout nameBox=new TextInputLayout(ui.a,null,com.google.android.material.R.attr.textInputOutlinedStyle);
        nameBox.setHint("앨범 이름");
        TextInputEditText name=new TextInputEditText(nameBox.getContext()); name.setSingleLine();
        nameBox.addView(name,new LinearLayout.LayoutParams(MATCH,WRAP));
        name.setText(find.getText().toString().trim()); name.setSelection(name.length());
        ui.put(form,nameBox,4);
        List<String> parents=Rules.newAlbumParents(volume,chosen);
        TextInputLayout placeBox=new TextInputLayout(ui.a,null,
                com.google.android.material.R.attr.textInputOutlinedExposedDropdownMenuStyle);
        placeBox.setHint("만들 위치");
        MaterialAutoCompleteTextView place=new MaterialAutoCompleteTextView(placeBox.getContext());
        place.setInputType(android.text.InputType.TYPE_NULL);
        place.setAdapter(new ArrayAdapter<>(ui.a,android.R.layout.simple_list_item_1,parents));
        place.setText(parents.get(0),false);
        placeBox.addView(place,new LinearLayout.LayoutParams(MATCH,WRAP));
        ui.put(form,placeBox,12);
        ui.put(form,ui.text(setup?"그림을 처음 옮기거나 복사할 때 폴더가 생겨요. 예시를 추가하거나 직접 지정한 그림을 보고 분류해요.":
                "고른 그림을 이 앨범으로 지정해요. 그다음 ‘이동’이나 ‘복사’를 누르면 폴더가 생겨요.",13,SUB,false),8);
        prompt=new MaterialAlertDialogBuilder(ui.a).setTitle("새 앨범")
                .setView(form).setNegativeButton("취소",null).setPositiveButton("만들기",null).create();
        prompt.show();
        // Keep the typed name on the screen when it needs a correction.
        prompt.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->{
            if (!dialog.isShowing()) { prompt.dismiss(); return; }
            nameBox.setError(null);
            String key=Rules.newAlbum(volume,place.getText().toString(),name.getText().toString());
            if (key==null) { nameBox.setError("이름을 확인해 주세요. / \\ : * ? \" < > | 와 앞뒤 마침표는 쓸 수 없어요."); return; }
            if (org.excluded.excludes(key)) { nameBox.setError("정리 제외 앨범에 있는 이름이에요."); return; }
            String same=existing(key);
            if (same!=null && !setup && !chosen.contains(same)) {
                nameBox.setError("이미 있는 앨범이에요. 설정의 ‘참고 앨범 변경’에서 먼저 골라 주세요."); return;
            }
            if (setup) {
                if (same==null) {
                    Gallery.Album album=new Gallery.Album(key); album.planned=true;
                    source.add(0,album); created.add(key);
                }
                chosen.add(same==null?key:same);
                prompt.dismiss(); find.setText(Rules.title(key));
                return;
            }
            if (same==null && !org.addAlbum(key)) { nameBox.setError("지금은 만들 수 없어요. 정리가 끝난 뒤 다시 눌러 주세요."); return; }
            prompt.dismiss(); dialog.dismiss();
            destination.accept(same==null?key:same);
        });
    }
    /** Shared storage does not distinguish upper and lower case. */
    private String existing(String key) {
        for (Gallery.Album a:source) if (a.key.equalsIgnoreCase(key)) return a.key;
        for (String known:org.gallery.albums.keySet()) if (known.equalsIgnoreCase(key)) return known;
        return null;
    }
    private boolean allChosen() {
        if (shown.isEmpty()) return false;
        for (Gallery.Album a:shown) if (!chosen.contains(a.key)) return false;
        return true;
    }
    private void update() {
        if (setup) {
            all.setText(allChosen()?"선택 해제":"전체 선택");
            all.setEnabled(!shown.isEmpty());
            if (excluding) apply.setText(chosen.isEmpty()?"제외 모두 해제":count(chosen.size())+"개 앨범 제외");
            else apply.setText(chosen.isEmpty()?(ART?"참고 앨범 비우기":"전체 사진 사용"):count(chosen.size())+"개 앨범 사용");
            apply.setEnabled(excluding?!org.excluded.keys.equals(chosen):!ART || !chosen.isEmpty() || !org.chosen.isEmpty());
        }
        adapter.notifyDataSetChanged();
    }
    /** Only the visible rows change, so the list stays where it is. */
    void refreshExamples() {
        if (list==null || excluding) return;
        for (int i=0;i<list.getChildCount();i++) {
            View row=list.getChildAt(i);
            if (row instanceof LinearLayout line && line.getTag() instanceof String album) examples(line,album);
        }
    }
    private void examples(LinearLayout row,String album) {
        TextView text=(TextView)((LinearLayout)row.getChildAt(1)).getChildAt(2);
        String now=excluding?"":org.examplesOf(album);
        if (!now.contentEquals(text.getText())) text.setText(now);
        text.setVisibility(now.isEmpty()?View.GONE:View.VISIBLE);
    }
    private final BaseAdapter adapter=new BaseAdapter() {
        public int getCount(){return shown.size();}
        public Object getItem(int i){return shown.get(i);}
        public long getItemId(int i){return i;}
        public View getView(int i,View reuse,ViewGroup parent) {
            Gallery.Album a=shown.get(i);
            LinearLayout row=(LinearLayout)reuse;
            if (row==null) {
                row=ui.row(); ui.pad(row,16,8);
                ui.add(row,ui.image(8),56,56,0,0,0);
                LinearLayout labels=ui.col();
                ui.put(labels,ui.line("",16,INK,false),0);
                ui.put(labels,ui.line("",14,SUB,false),4);
                ui.put(labels,ui.line("",14,SUB,false),2);
                ui.add(row,labels,0,WRAP,16,0,1);
                if (setup) {
                    MaterialCheckBox check=new MaterialCheckBox(ui.a); check.setFocusable(false); check.setClickable(false);
                    check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    ui.add(row,check,48,48,4,0,0);
                }
            }
            row.setTag(a.key);
            ImageView cover=(ImageView)row.getChildAt(0);
            if (a.cover!=null) thumbs.show(cover,a.cover,false);
            else { cover.setTag(null);cover.setImageDrawable(null);cover.setContentDescription(null); }
            LinearLayout labels=(LinearLayout)row.getChildAt(1);
            String name=Rules.title(a.key);
            String hint=a.key.startsWith("external_primary:")?Rules.folder(a.key):a.key;
            if (a.cover==null) hint=(a.planned?"아직 그림이 없는 새 앨범  ·  ":"현재 접근할 수 없음  ·  ")+hint;
            if (!ART && !excluding && org.excluded.excludes(a.key)) name+="  ·  정리 제외";
            if (a.cover!=null) hint=String.format(Locale.KOREA,"%,d장  ·  %s",a.count,hint);
            ((TextView)labels.getChildAt(0)).setText(name);
            ((TextView)labels.getChildAt(1)).setText(hint);
            examples(row,a.key);
            if (setup) ((MaterialCheckBox)row.getChildAt(2)).setChecked(chosen.contains(a.key));
            row.setContentDescription(Rules.folder(a.key)+", "+a.count+"장"+(setup&&chosen.contains(a.key)?", 선택됨":"")+
                    (excluding || org.examplesOf(a.key).isEmpty()?"":", "+org.examplesOf(a.key)));
            return row;
        }
    };
}
