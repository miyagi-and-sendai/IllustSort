package app.illustsort;

import android.app.Dialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import static app.illustsort.Ui.*;

/** All edits are to the local example list. No image write permissions or file transfers. */
final class ExamplePanel {
    private final Ui ui;
    private final Thumbs thumbs;
    private final Organizer org;
    private final Gallery gallery;
    private final LinearLayout box;
    private final Dialog dialog;
    private final int width;
    private int page;
    private String label;

    ExamplePanel(Ui ui,Thumbs thumbs,Organizer org) {
        this.ui=ui;this.thumbs=thumbs;this.org=org;gallery=org.gallery;
        width=Math.min(540,ui.width()-24);
        box=ui.col();ui.pad(box,16,14);
        dialog=ui.panel(box);
        dialog.getWindow().setLayout(ui.dp(width),ui.dp(Math.min(740,ui.height()-76)));
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }
    Dialog open() {
        manage();
        dialog.show();
        return dialog;
    }
    private void heading(String name,Runnable back) {
        page++;
        box.removeAllViews();
        LinearLayout row=ui.row();
        if (back!=null) ui.add(row,ui.plain("‹ 이전",v->back.run()),WRAP,46,0,0,0);
        ui.fill(row,ui.line(name,18,INK,true));
        ui.add(row,ui.plain("닫기",v->dialog.dismiss()),WRAP,46,0,0,0);
        ui.put(box,row,0);
    }
    private void manage() {
        heading("분류 예시 관리",null);
        Examples book=gallery.book;
        ui.put(box,ui.text("직접 지정한 사진과 따로 추가한 예시를 다음 분류에 우선 참고해요. 예시에서 빼도 원본과 지정한 앨범은 그대로예요.",14,SUB,false),4);
        List<Photo> list=new ArrayList<>();
        for (String id:book.marks.keySet()) {
            Photo photo=book.personal.get(id);
            if (photo!=null) list.add(photo);
        }
        if (list.isEmpty()) {
            TextView empty=ui.text("아직 직접 알려주신 예시가 없어요.",15,SUB,false);
            empty.setGravity(Gravity.CENTER);ui.fill(box,empty);
        } else {
            photos(list,true);
        }
        ui.add(box,ui.button("예시 추가",true,v->choose(true)),MATCH,48,0,8,0);
    }
    private void choose(boolean target) {
        heading(target?"참고할 앨범":"사진을 고를 앨범",target?this::manage:()->choose(true));
        List<String> keys=new ArrayList<>();
        if (target && !ART) keys.addAll(Arrays.asList(Rules.CATS));
        else for (Gallery.Album album:gallery.orderedAlbums())
            if (!org.excluded.excludes(album.key) && (target?org.chosen.contains(album.key):!album.planned)) keys.add(album.key);
        List<String> shown=new ArrayList<>(keys);
        BaseAdapter adapter=new BaseAdapter() {
            public int getCount() { return shown.size(); }
            public String getItem(int pos) { return shown.get(pos); }
            public long getItemId(int pos) { return pos; }
            public View getView(int pos,View view,ViewGroup parent) {
                LinearLayout cell=(LinearLayout)view;
                if (cell==null) {
                    cell=ui.col();ui.pad(cell,6,12);
                    ui.put(cell,ui.line("",16,INK,true),0);
                    if (!target || ART) ui.put(cell,ui.line("",12,SUB,false),4);
                }
                String key=getItem(pos);
                ((TextView)cell.getChildAt(0)).setText(Rules.title(key));
                if (cell.getChildCount()>1) ((TextView)cell.getChildAt(1)).setText(key);
                return cell;
            }
        };
        if (!target || ART) {
            EditText find=new EditText(ui.a);
            find.setHint("앨범 이름 또는 경로 검색"); find.setHintTextColor(SUB); find.setTextColor(INK);
            find.setTextSize(15); find.setSingleLine(); find.setBackground(ui.bg(PAPER,12)); ui.pad(find,12,6);
            ui.add(box,find,MATCH,44,0,8,0);
            find.addTextChangedListener(new TextWatcher(){
                public void beforeTextChanged(CharSequence s,int i,int n,int a) {}
                public void onTextChanged(CharSequence s,int i,int b,int n) {}
                public void afterTextChanged(Editable s) {
                    shown.clear();
                    String term=s.toString().trim().toLowerCase(Locale.ROOT);
                    for (String key:keys) if (key.toLowerCase(Locale.ROOT).contains(term)) shown.add(key);
                    adapter.notifyDataSetChanged();
                }
            });
        }
        ListView list=new ListView(ui.a);
        list.setAdapter(adapter);
        list.setOnItemClickListener((l,v,i,id)->{
            String key=shown.get(i);
            if (target) { label=key; choose(false); }
            else load(key);
        });
        ui.fill(box,list);
        TextView none=ui.text("선택할 수 있는 앨범이 없어요.",14,SUB,false);
        none.setGravity(Gravity.CENTER);ui.fill(box,none);list.setEmptyView(none);
    }
    private void load(String album) {
        heading(Rules.title(label)+" 예시",()->choose(false));
        TextView note=ui.text("사진을 불러오고 있어요.",14,SUB,false);
        ui.put(box,note,6);
        int token=page;
        org.loadExampleAlbum(album,items->{
            if (!dialog.isShowing() || page!=token) return;
            note.setText(items.isEmpty()?"접근할 수 있는 사진이 없어요.":
                    Rules.title(album)+"에서 골라 주세요. 원본은 옮기지 않아요.");
            if (!items.isEmpty()) photos(items,false);
        });
    }
    private void photos(List<Photo> photos,boolean removing) {
        Set<Photo> chosen=new LinkedHashSet<>();
        int cols=width<370?3:4;
        GridView list=new GridView(ui.a);
        list.setNumColumns(cols);
        list.setHorizontalSpacing(ui.dp(6));
        list.setVerticalSpacing(ui.dp(8));
        list.setAdapter(new BaseAdapter(){
            public int getCount() {return photos.size();}
            public Photo getItem(int pos) {return photos.get(pos);}
            public long getItemId(int pos) {return pos;}
            public View getView(int pos,View view,ViewGroup parent) {
                LinearLayout cell=(LinearLayout)view;
                if (cell==null) {
                    cell=ui.col();ui.pad(cell,3,3);
                    ui.add(cell,ui.image(9),MATCH,(width-32)/cols-12,0,0,0);
                    TextView caption=ui.line("",12,INK,true);
                    caption.setGravity(Gravity.CENTER);ui.put(cell,caption,4);
                }
                Photo photo=getItem(pos);
                boolean picked=chosen.contains(photo);
                String text=removing?Rules.title(gallery.book.label(photo)):photo.name;
                thumbs.show((ImageView)cell.getChildAt(0),photo,false);
                cell.setBackground(ui.bg(picked?ACCENT:PAPER,12));
                TextView caption=(TextView)cell.getChildAt(1);
                caption.setTextColor(picked?WHITE:INK);
                caption.setText(picked?"✓ 선택":text);
                cell.setContentDescription(photo.name+(removing?" "+text:"")+(picked?" 선택 해제":" 선택"));
                return cell;
            }
        });
        ui.add(box,list,MATCH,0,0,10,1);
        String verb=removing?"예시에서 빼기":"예시로 추가";
        Button apply=ui.button(verb,!removing,v->{
            if (org.busy() || gallery!=org.gallery) {
                Toast.makeText(ui.a,"목록이 바뀌었어요. 다시 열어 주세요.",Toast.LENGTH_SHORT).show();
                dialog.dismiss();return;
            }
            dialog.dismiss();
            org.editExamples(new ArrayList<>(chosen),removing?"":label);
        });
        apply.setEnabled(false);apply.setAlpha(.48f);
        list.setOnItemClickListener((l,v,i,id)->{
            Photo p=photos.get(i);
            if (!chosen.add(p)) chosen.remove(p);
            apply.setEnabled(!chosen.isEmpty());apply.setAlpha(chosen.isEmpty()?.48f:1);
            apply.setText(chosen.isEmpty()?verb:count(chosen.size())+"장 "+verb);
            ((BaseAdapter)list.getAdapter()).notifyDataSetChanged();
        });
        ui.add(box,apply,MATCH,46,0,8,0);
    }
}
