package app.illustsort;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import static app.illustsort.Ui.*;

final class HistoryPanel {
    private final Ui ui;
    private final Thumbs thumbs;
    private final List<Move> moves;
    private final Consumer<List<Move>> restore;
    private final SimpleDateFormat fmt=new SimpleDateFormat("M월 d일  HH:mm",Locale.KOREA);
    HistoryPanel(Ui ui,Thumbs thumbs,Gallery gallery,Consumer<List<Move>> restore) {
        this.ui=ui; this.thumbs=thumbs;
        this.restore=restore;
        moves=new ArrayList<>(gallery.moves.values());
    }
    /** Fills the page and returns its list, or null when nothing has been moved. */
    ListView show(LinearLayout page) {
        if (moves.isEmpty()) {
            LinearLayout empty=ui.col(); empty.setGravity(Gravity.CENTER);
            ui.add(empty,ui.text("아직 옮긴 사진이 없어요",18,INK,true),WRAP,WRAP,0,0,0);
            TextView note=ui.text("자동이나 직접 옮긴 사진이 여기에 남아요.",14,SUB,false);
            note.setGravity(Gravity.CENTER); ui.put(empty,note,9);
            ui.fill(page,empty);
            return null;
        }
        TextView help=ui.text("사진을 누르면 원래 앨범으로 돌려놓을 수 있어요. 이동 후 바뀐 파일은 건드리지 않아요.",14,SUB,false);
        ui.pad(help,ui.margin(),4); ui.put(page,help,0);
        ListView list=new ListView(ui.a);
        list.setAdapter(adapter); list.setDivider(null);
        list.setOnItemClickListener((parent,child,i,id)->{
            Move m=moves.get(i);
            if (m.current!=null) restore.accept(java.util.Collections.singletonList(m));
        });
        ui.add(page,list,MATCH,0,0,8,1);
        List<Move> last=new ArrayList<>();
        for (Move m:moves) if (m.time==moves.get(0).time && m.current!=null) last.add(m);
        if (!last.isEmpty()) {
            LinearLayout foot=ui.col(); ui.pad(foot,ui.margin(),8);
            ui.put(foot,ui.button("최근 이동 "+count(last.size())+"장 되돌리기",false,v->restore.accept(last)),0);
            ui.put(page,foot,0);
        }
        return list;
    }
    private final BaseAdapter adapter=new BaseAdapter() {
        @Override public int getCount() { return moves.size(); }
        @Override public Object getItem(int i) { return moves.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public boolean isEnabled(int i) { return moves.get(i).current!=null; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public View getView(int i,View reuse,ViewGroup parent) {
            LinearLayout row=(LinearLayout)reuse;
            if (row==null) {
                row=ui.row(); ui.pad(row,ui.margin(),8);
                ui.add(row,ui.image(8),56,56,0,0,0);
                LinearLayout lines=ui.col();
                ui.put(lines,ui.line("",16,INK,false),0);
                ui.put(lines,ui.line("",14,SUB,false),4);
                ui.put(lines,ui.line("",12,SUB,false),4);
                ui.add(row,lines,0,WRAP,16,0,1);
            }
            Move m=moves.get(i);
            ImageView photo=(ImageView)row.getChildAt(0);
            if (m.current!=null) thumbs.show(photo,m.current,false);
            else { photo.setImageDrawable(null); photo.setTag(null); photo.setContentDescription(null); }
            LinearLayout lines=(LinearLayout)row.getChildAt(1);
            ((TextView)lines.getChildAt(0)).setText(m.name);
            ((TextView)lines.getChildAt(1)).setText(String.format(Locale.KOREA,"%s  →  %s",Rules.title(m.from),Rules.title(m.to)));
            ((TextView)lines.getChildAt(2)).setText(String.format(Locale.KOREA,"%s   ·   %s",fmt.format(new java.util.Date(m.time)),
                    m.current==null?"파일 변경 또는 접근 불가":m.automatic?"자동 이동":"직접 이동"));
            row.setAlpha(m.current==null?.52f:1);
            return row;
        }
    };
}
