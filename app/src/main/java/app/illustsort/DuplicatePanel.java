package app.illustsort;

import android.app.Dialog;
import android.app.PendingIntent;
import android.graphics.Color;
import android.net.Uri;
import android.provider.MediaStore;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import static app.illustsort.Ui.*;

/** Review is explicit, separate from classification, and never part of a scheduled job. */
final class DuplicatePanel {
    static final int TRASH=19;
    private final Ui ui;
    private final Thumbs thumbs;
    private final Organizer org;
    private final LinearLayout box;
    private final Dialog dialog;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final List<Row> rows=new ArrayList<>();
    private DuplicateScan.Result result;
    private DuplicateScan scan;
    private TextView title,subtitle;
    private Button submit,reset;
    private boolean visual,checking,requested;
    private int selected;

    DuplicatePanel(Ui ui,Thumbs thumbs,Organizer org) {
        this.ui=ui;this.thumbs=thumbs;this.org=org;
        box=ui.col();ui.pad(box,14,12);
        dialog=ui.panel(box);
        android.view.WindowMetrics metrics=ui.a.getWindowManager().getCurrentWindowMetrics();
        android.graphics.Insets insets=metrics.getWindowInsets().getInsets(
                android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout());
        int height=metrics.getBounds().height()-insets.top-insets.bottom-ui.dp(18);
        int width=metrics.getBounds().width()-insets.left-insets.right-ui.dp(16);
        dialog.getWindow().setLayout(Math.min(ui.dp(560),width),Math.min(ui.dp(810),height));
    }
    Dialog open(Runnable released) {
        dialog.show();
        dialog.setOnDismissListener(d->{
            worker.shutdownNow();
            released.run();
        });
        header("중복 이미지 정리");
        android.widget.ScrollView scroll=new android.widget.ScrollView(ui.a);
        LinearLayout guide=ui.col();
        scroll.addView(guide);
        ui.put(guide,ui.text("같은 파일은 남길 것을 골라 드려요",18,INK,true),16);
        ui.put(guide,ui.text("갤러리에서 같은 파일과 크기·화질만 다른 그림을 찾아요. 크기·화질만 다른 그림은 표정이나 글자가 다를 수 있어 직접 골라 주세요.",15,SUB,false),10);
        ui.put(guide,ui.text("참고 앨범, 분류 예시, 즐겨찾기는 비교만 해요. 정리 제외 앨범과 CatSort 폴더는 검사하지 않아요.",15,SUB,false),14);
        ui.put(guide,ui.text("사진을 눌러 크게 보고 선택을 바꿀 수 있어요. 휴지통으로 보낼 때까지 원본은 그대로예요.",15,SUB,false),14);
        ui.fill(box,scroll);
        ui.add(box,ui.button("크기·화질 차이까지 찾기",true,v->start(true)),MATCH,50,0,10,0);
        ui.add(box,ui.plain("같은 파일만 빠르게 찾기",v->start(false)),MATCH,46,0,4,0);
        return dialog;
    }
    private void header(String text) {
        box.removeAllViews();
        LinearLayout row=ui.row();
        title=ui.line(text,18,INK,true);
        ui.fill(row,title);
        ui.add(row,ui.plain("닫기",v->dialog.dismiss()),WRAP,46,0,0,0);
        ui.put(box,row,0);
        subtitle=ui.text("",13,SUB,false);
        ui.put(box,subtitle,2);
    }
    private void start(boolean compareVisual) {
        if (org.busy() || org.gallery==null) { info("정리가 끝난 뒤 다시 열어 주세요.");return; }
        visual=compareVisual;
        rows.clear();result=null;
        scan=new DuplicateScan(ui.a,org);
        header("중복 찾는 중");
        subtitle.setText("갤러리 목록을 확인하고 있어요. 닫으면 멈춥니다.");
        ProgressBar bar=new ProgressBar(ui.a,null,android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        ui.add(box,bar,MATCH,12,0,26,0);
        ui.put(box,ui.text(visual?"같은 파일과 크기·화질이 다른 그림을 비교해요.":"파일 크기가 같은 그림끼리 내용을 비교해요.",14,SUB,false),16);
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        worker.execute(()->{
            try {
                DuplicateScan.Result found=scan.scan(visual,(done,all)->post(()->{
                    bar.setIndeterminate(false);bar.setMax(Math.max(1,all));bar.setProgress(done);
                    subtitle.setText(ui.a.getString(R.string.duplicate_progress,count(done),count(all)));
                }));
                post(()->{ result=found; review(); });
            } catch (CancellationException ignored) {
            } catch (Exception | OutOfMemoryError e) {
                post(()->failure("검사를 마치지 못했어요. 사진 권한과 사용 가능한 공간을 확인해 주세요."));
            }
        });
    }
    private void post(Runnable work) {
        ui.a.runOnUiThread(()->{
            if (dialog.isShowing() && !ui.a.isFinishing() && !ui.a.isDestroyed()) work.run();
        });
    }
    private void info(String msg) { Toast.makeText(ui.a,msg,Toast.LENGTH_SHORT).show(); }
    private void failure(String msg) {
        dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        header("중복 이미지 정리");subtitle.setText(msg);
        ui.add(box,ui.button("다시 찾기",true,v->start(visual)),MATCH,48,0,16,0);
        if (visual) ui.add(box,ui.plain("같은 파일만 찾기",v->start(false)),MATCH,48,0,6,0);
    }
    private static final class Row {
        final DuplicateScan.Group group;
        final DuplicateScan.Item item;
        final int number;
        Row(DuplicateScan.Group g,DuplicateScan.Item it,int n) { group=g;item=it;number=n; }
    }
    private void review() {
        checking=false;
        dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        header("중복 이미지 정리");
        rows.clear();
        int id=0, near=0;
        for (DuplicateScan.Group group:result.groups) {
            rows.add(new Row(group,null,++id));
            for (DuplicateScan.Item it:group.items) rows.add(new Row(group,it,id));
            if (group.similar) near++;
        }
        String skipped=result.failed>0?"  ·  읽기 실패 "+count(result.failed)+"장":"";
        if (rows.isEmpty()) {
            subtitle.setText(ui.a.getString(R.string.duplicate_checked,count(result.checked),skipped));
            TextView empty=ui.text("정리할 중복 이미지가 없어요.",17,INK,true);
            empty.setGravity(Gravity.CENTER);
            ui.fill(box,empty);
            if (!visual) ui.add(box,ui.button("크기·화질 차이까지 찾기",true,v->start(true)),MATCH,48,0,10,0);
            return;
        }
        subtitle.setText(ui.a.getString(R.string.duplicate_summary,count(id-near),count(near),skipped,
                near>0?"\n비슷한 그림은 미리 선택하지 않아요. 사진을 눌러 확인하고 골라 주세요.":""));
        ListView list=new ListView(ui.a);list.setDivider(null);
        list.setAdapter(adapter);
        list.setOnItemClickListener((l,v,index,key)->toggle(rows.get(index)));
        ui.add(box,list,MATCH,0,0,8,1);
        LinearLayout bottom=ui.row();
        reset=ui.plain("선택 해제",v->{
            boolean cleared=selected>0;
            for (DuplicateScan.Group group:result.groups) {
                if (!cleared) group.recommend(); else group.selected.clear();
            }
            update();
            if (!cleared && selected==0)
                info("같은 파일이 없어요. 비슷한 그림은 직접 골라 주세요.");
        });
        ui.add(bottom,reset,WRAP,48,0,0,0);
        submit=ui.button("휴지통",true,v->validate());
        ui.pad(submit,5,6);
        ui.add(bottom,submit,0,48,6,0,1);
        ui.put(box,bottom,8);
        update();
    }
    private void toggle(Row row) {
        if (checking || row.item==null) return;
        if (row.item.locked()) {info(row.item.protection+" 사진은 보호돼요.");return;}
        if (!row.group.toggle(row.item)) { info("남기고 싶은 다른 사진의 선택을 먼저 풀어 주세요.");return; }
        update();
    }
    private void update() {
        selected=0;long bytes=0;
        for (DuplicateScan.Group g:result.groups) {
            for (DuplicateScan.Item it:g.selected) {selected++;bytes+=it.photo.size;}
        }
        title.setText(ui.a.getString(R.string.duplicate_selected,count(selected),Formatter.formatShortFileSize(ui.a,bytes)));
        reset.setText(selected==0?"추천 선택":"선택 해제");
        submit.setEnabled(selected>0 && !checking);submit.setAlpha(submit.isEnabled()?1f:.55f);
        submit.setText(checking?"원본 확인 중":selected>DuplicateRules.BATCH?"먼저 2,000장 휴지통":
                count(selected)+"장 휴지통으로");
        reset.setEnabled(!checking);
        adapter.notifyDataSetChanged();
    }
    private final BaseAdapter adapter=new BaseAdapter() {
        public int getCount() { return rows.size(); }
        public Row getItem(int index) { return rows.get(index); }
        public long getItemId(int index) { return index; }
        public int getViewTypeCount() {return 2;}
        public int getItemViewType(int i) {return getItem(i).item==null?0:1;}
        public boolean areAllItemsEnabled() {return false;}
        public boolean isEnabled(int i) {return getItem(i).item!=null;}
        public View getView(int index,View reuse,ViewGroup parent) {
            Row row=getItem(index);
            if (row.item==null) {
                TextView label=(TextView)reuse;
                if (label==null) {label=ui.line("",14,ACCENT,true);ui.pad(label,5,10);}
                label.setText(ui.a.getString(R.string.duplicate_group,count(row.number),row.group.similar?"크기·화질 차이":"동일 파일",count(row.group.items.size())));
                return label;
            }
            LinearLayout entry=(LinearLayout)reuse;
            if (entry==null) {
                entry=ui.row();ui.pad(entry,5,6);
                ImageView thumb=ui.image(10);thumb.setFocusable(false);
                ui.add(entry,thumb,64,64,0,0,0);
                LinearLayout copy=ui.col();
                ui.put(copy,ui.line("",14,INK,true),0);
                ui.put(copy,ui.line("",12,SUB,false),4);
                ui.put(copy,ui.line("",12,SUB,false),4);
                ui.add(entry,copy,0,WRAP,8,0,1);
                TextView mark=ui.line("",12,INK,true);
                mark.setGravity(Gravity.CENTER);
                ui.add(entry,mark,65,42,3,0,0);
            }
            DuplicateScan.Item it=row.item;
            Photo p=it.photo;
            boolean picked=row.group.selected.contains(it);
            ImageView thumb=(ImageView)entry.getChildAt(0);
            thumbs.show(thumb,p,false);
            thumb.setOnClickListener(v->preview(p));
            LinearLayout copy=(LinearLayout)entry.getChildAt(1);
            ((TextView)copy.getChildAt(0)).setText(p.name);
            String size=Formatter.formatShortFileSize(ui.a,p.size);
            ((TextView)copy.getChildAt(1)).setText(it.width>0?
                    ui.a.getString(R.string.duplicate_size,it.width,it.height,size):size);
            ((TextView)copy.getChildAt(2)).setText(p.path);
            TextView mark=(TextView)entry.getChildAt(2);
            mark.setText(it.locked()?it.protection:picked?"✓ 휴지통":"남김");
            mark.setTextColor(picked?WHITE:ACCENT);
            mark.setBackground(ui.bg(picked?ACCENT:SOFT,12));
            return entry;
        }
    };
    private void preview(Photo p) {
        Dialog viewer=new Dialog(ui.a,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        FrameLayout content=new FrameLayout(ui.a);
        ImageView full=ui.image(0);
        full.setBackgroundColor(Color.BLACK);
        full.setScaleType(ImageView.ScaleType.FIT_CENTER);
        thumbs.show(full,p,true); full.setOnClickListener(v->viewer.dismiss());
        content.addView(full,new FrameLayout.LayoutParams(MATCH,MATCH));
        Button close=ui.button("닫기",true,v->viewer.dismiss());
        FrameLayout.LayoutParams pos=new FrameLayout.LayoutParams(WRAP,ui.dp(46),Gravity.END|Gravity.TOP);
        pos.setMargins(0,ui.dp(40),ui.dp(15),0);content.addView(close,pos);
        viewer.setContentView(content);viewer.show();
    }
    private void validate() {
        if (checking || selected<=0) return;
        if (org.busy()) {info("다른 정리가 끝나면 다시 눌러 주세요.");return;}
        checking=true;update();
        worker.execute(()->{
            try {
                DuplicateScan.Checked checked=scan.validate(result.groups);
                List<Uri> uris=checked.uris;
                post(()->{
                    checked.skipped.forEach((item,group)->group.selected.remove(item));
                    if (!checked.skipped.isEmpty()) info("바뀌었거나 확인할 수 없는 "+count(checked.skipped.size())+"장은 선택에서 뺐어요.");
                    if (uris.isEmpty()) { checking=false;update();return; }
                    try {
                        if (org.busy()) throw new IllegalStateException();
                        PendingIntent intent=MediaStore.createTrashRequest(ui.a.getContentResolver(),uris,true);
                        requested=true;
                        ui.a.startIntentSenderForResult(intent.getIntentSender(),TRASH,null,0,0,0);
                    } catch (Exception e) {
                        requested=false;checking=false;update();info("휴지통 요청을 열 수 없어요. 권한을 확인해 주세요.");
                    }
                });
            } catch (CancellationException ignored) {
            } catch (Exception | OutOfMemoryError e) {
                post(()->failure("사본을 확인하지 못했어요. 휴지통으로 보낸 사진은 없어요."));
            }
        });
    }
    void finished(boolean success) {
        if (!requested || !dialog.isShowing()) return;
        requested=false;checking=false;
        if (!success) {update();info("휴지통 이동을 취소했어요.");return;}
        info("선택한 사본을 휴지통으로 보냈어요.");
        if (selected>DuplicateRules.BATCH && !org.busy()) start(visual);
        else dialog.dismiss();
    }
}
