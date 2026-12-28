package app.illustsort;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;
import com.google.android.material.R.attr;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.snackbar.Snackbar;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import static app.illustsort.Ui.*;

/**
 * One pass over the review list as it was when a picture was tapped. Decided pictures stay in
 * it, so the user can go back and change them. Files only move from the grid's own buttons.
 */
final class ReviewSheet {
    interface Host {
        void chooseAlbum(Photo photo,Consumer<String> chosen);
        void view(Photo photo);
        void info(String message);
        /** Shows a message above the bottom bar once the sheet is gone. */
        void offer(String message,Runnable undo);
        /** Whether a late result may still change the grid behind the closed sheet. */
        boolean idle();
        void closed(boolean assigned);
        void changed();
    }
    private static final int UNDO_MS=8000;
    private final Ui ui;
    private final Thumbs thumbs;
    private final Organizer org;
    private final ReviewSelection picks;
    private final Host host;
    private final List<Photo> photos;
    /** What each picture was before this session decided on it. */
    private final Map<String,Organizer.Before> before=new HashMap<>();
    private final Set<String> pickedBefore=new HashSet<>();
    /** The similar pictures that followed a confirmed one, by its key. */
    private final Map<String,List<Photo>> followers=new HashMap<>();
    private final Map<String,Runnable> searches=new LinkedHashMap<>();
    /** Taken back by the user, so never assigned automatically again in this session. */
    private final Set<String> refused=new HashSet<>();
    private boolean assigned;
    private int current;
    private Dialog dialog;
    private ReviewLayout size;
    private ViewPager2 pager;
    private TextView title,position,reason,path,target;
    private Button album,exclude,cancel,primary;
    /** Fixed places beside the first guess, best first. An empty one stays free. */
    private final MaterialButton[] slots=new MaterialButton[NextAlbums.MOST];
    private List<String> suggested;
    private Snackbar bar;
    private Runnable barAgain;
    private final NextAlbums nexts=new NextAlbums();
    private View previous,next,buttons;

    ReviewSheet(Ui ui,Thumbs thumbs,Organizer org,ReviewSelection picks,List<Photo> visible,Photo start,Host host) {
        this.ui=ui; this.thumbs=thumbs; this.org=org; this.picks=picks; this.host=host;
        photos=new ArrayList<>(visible);
        current=Math.max(0,photos.indexOf(start));
    }
    boolean showing() { return dialog!=null && dialog.isShowing(); }
    void close() { if (showing()) dialog.dismiss(); }
    /** Also drops searches that are still running. */
    void cancel() { searches.values().forEach(Runnable::run); searches.clear(); close(); }

    /** Also used to lay the same session out again after a rotation. */
    void show() {
        Dialog old=dialog;
        boolean message=bar!=null && bar.isShownOrQueued();
        size=new ReviewLayout(ui.width(),ui.height(),ui.inset(),ui.a.getResources().getConfiguration().fontScale);
        LinearLayout content=ui.col();
        LinearLayout top=ui.col(); top.setPadding(ui.dp(16),0,ui.dp(16),0);
        LinearLayout head=ui.row();
        title=ui.line("",20,INK,true); title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.fill(head,title);
        position=ui.line("",14,SUB,false); ui.add(head,position,WRAP,WRAP,8,0,0);
        ui.add(head,ui.icon(R.drawable.ic_close,"닫기",v->close()),48,48,4,0,0);
        ui.put(top,head,0);
        // Two lines are kept for every picture, so that the sheet does not jump.
        reason=ui.text("",14,SUB,false); reason.setMinLines(2); ui.put(top,reason,3);
        ui.put(top,pictures(),8);
        path=ui.line("",12,SUB,false); ui.put(top,path,6);
        target=ui.line("",13,ACCENT,true); ui.put(top,target,8);
        ScrollView scroll=new ScrollView(ui.a); scroll.setNestedScrollingEnabled(true); scroll.addView(top);
        ui.add(content,scroll,MATCH,WRAP,0,0,1);
        ui.put(content,actions(),0);
        dialog=ui.panel(content,false);
        Dialog shown=dialog;
        dialog.setOnDismissListener(d->{ if (dialog==shown) { nexts.stop(); host.closed(assigned); } });
        pager.setCurrentItem(current,false);
        bind();
        dialog.show();
        if (old!=null) old.dismiss();
        if (message) barAgain.run();
    }
    /**
     * Outside the scrolling part, and nothing in it moves from picture to picture: repeated taps must land on
     * the same button. The first guess is where a thumb rests with the next albums right above it, the rare
     * choices are below, further apart.
     */
    private View actions() {
        album=ui.plain("",v->pick()); album.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        exclude=ui.plain(ART?"제외":"우리 집 아님",v->decide(Rules.SKIP,false));
        cancel=ui.plain("지정 취소",v->takeBack());
        MaterialButton first=ui.button("",true,null); first.setInsetTop(0); first.setInsetBottom(0); primary=first;
        LinearLayout group=ui.col();
        if (ART) ui.put(group,choices(),0);
        ui.add(group,primary,MATCH,size.primary,0,ART?ReviewLayout.NEAR:0,0);

        boolean low=size.low;
        LinearLayout rare=low?ui.col():ui.row(), end=low?ui.row():rare;
        if (low) { ui.add(rare,album,MATCH,size.rare,0,0,0); end.setGravity(Gravity.END); ui.put(rare,end,8); }
        else ui.add(rare,album,0,size.rare,0,0,1);
        ui.add(end,cancel,WRAP,size.rare,low?0:8,0,0);
        ui.add(end,exclude,WRAP,size.rare,8,0,0);

        LinearLayout all=low?ui.row():ui.col();
        if (low) { ui.add(all,rare,0,WRAP,0,0,1); ui.add(all,group,size.group,WRAP,16,0,0); }
        else { ui.put(all,group,0); ui.put(all,rare,ReviewLayout.APART); }
        LinearLayout frame=ui.col(); frame.setGravity(Gravity.CENTER_HORIZONTAL);
        frame.setPadding(ui.dp(ReviewLayout.SIDE),ui.dp(ReviewLayout.EDGE),ui.dp(ReviewLayout.SIDE),ui.dp(size.bottom));
        ui.add(frame,all,low?MATCH:size.group,WRAP,0,0,0);
        buttons=frame;
        return frame;
    }
    private View choices() {
        LinearLayout row=ui.row(); row.setBaselineAligned(false); // One and two lines side by side would make it taller.
        // Two lines of a long name fit. The height is the same for every picture.
        for (int i=0;i<slots.length;i++) {
            MaterialButton b=ui.button("",false,null);
            b.setSingleLine(false); b.setMaxLines(2); b.setEllipsize(TextUtils.TruncateAt.END);
            b.setInsetTop(0); b.setInsetBottom(0); b.setMinWidth(0); b.setMinimumWidth(0);
            b.setPadding(ui.dp(8),0,ui.dp(8),0);
            b.setVisibility(View.INVISIBLE);
            slots[i]=b; ui.add(row,b,0,size.choices,i==0?0:8,0,1);
        }
        suggested=List.of();
        return row;
    }
    private View pictures() {
        FrameLayout frame=new FrameLayout(ui.a);
        pager=new ViewPager2(ui.a);
        pager.setAdapter(new Pages()); pager.setOffscreenPageLimit(1);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int index) { if (current!=index) { current=index; bind(); } }
        });
        frame.addView(pager,new FrameLayout.LayoutParams(MATCH,ui.dp(size.picture+size.caption)));
        previous=arrow(R.drawable.ic_previous,"이전 그림",Gravity.START,-1);
        next=arrow(R.drawable.ic_next,"다음 그림",Gravity.END,1);
        frame.addView(previous); frame.addView(next);
        return frame;
    }
    private View arrow(int icon,String label,int side,int step) {
        MaterialButton b=new MaterialButton(ui.a,null,attr.materialIconButtonFilledTonalStyle);
        b.setIconResource(icon); b.setIconTint(ColorStateList.valueOf(ON_SOFT)); b.setContentDescription(label);
        b.setOnClickListener(v->go(current+step));
        b.setLayoutParams(new FrameLayout.LayoutParams(ui.dp(48),ui.dp(48),side|Gravity.CENTER_VERTICAL));
        return b;
    }
    private void go(int index) { if (index>=0 && index<photos.size()) pager.setCurrentItem(index,true); }

    private Photo photo() { return photos.get(current); }
    private Verdict verdict(Photo p) { return org.gallery==null?null:org.gallery.answers.get(p.key); }
    private boolean gone(Photo p) { Verdict v=verdict(p); return v==null || v.done; }
    private boolean handled(Photo p) {
        return before.containsKey(p.key) || picks.transfers.contains(p.key) || gone(p);
    }
    /** The gallery was read again, or something else changed the shown picture. */
    void refresh() { if (showing()) bind(); }

    private void bind() {
        Photo p=photo();
        if (ART && !gone(p)) nexts.show(p.key,org.gallery,deliver->org.rankStored(p,deliver),this::suggest);
        suggest();
        Verdict v=verdict(p);
        boolean ok=!gone(p), ready=ok && v.ready(), decided=ok && before.containsKey(p.key);
        position.setText(count(current+1)+" / "+count(photos.size()));
        position.setContentDescription(photos.size()+"장 중 "+(current+1)+"번째");
        previous.setVisibility(current>0?View.VISIBLE:View.INVISIBLE);
        next.setVisibility(current<photos.size()-1?View.VISIBLE:View.INVISIBLE);
        path.setText(p.path+p.name);
        String name=!ok?"":Rules.title(ready || v.hint.isEmpty()?v.label:v.hint);
        boolean guess=ok && !ready && !v.hint.isEmpty() && !v.label.equals(Rules.SKIP);
        title.setText(!ok?"지금은 볼 수 없는 그림이에요":guess?name+" 추정":ok && v.label.equals(Rules.SKIP)?Rules.title(Rules.SKIP):name);
        reason.setText(!ok?"그림이 옮겨졌거나 바뀌었어요.":ready && v.together()?v.detail:
                ready && v.manual?"직접 지정  ·  "+name:
                decided && !ready?"직접 제외했어요. 원본은 그대로예요.":v.detail);
        target.setText("보낼 곳   "+(ready?Rules.destination(ART,v.label):""));
        target.setVisibility(ready?View.VISIBLE:View.INVISIBLE); // Its line stays free.
        album.setText(ready?"앨범 변경":"앨범 직접 지정"); album.setEnabled(ok);
        exclude.setVisibility(ok && !v.label.equals(Rules.SKIP)?View.VISIBLE:View.INVISIBLE);
        cancel.setVisibility(decided?View.VISIBLE:View.GONE);
        // One place for the likely next step. It is never removed, only switched off.
        primary.setEnabled(true);
        if (ready && v.together()) act(name+" 앨범이 맞아요",()->decide(v.label,false));
        else if (decided || !ok) act("다음 그림 확인",this::advance);
        else if (ready) act(picks.transfers.contains(p.key)?"선택 해제":name+" 앨범이 맞아요",this::select);
        else if (guess) act(name+" 앨범이 맞아요",()->decide(v.hint,true));
        else { act("추천할 앨범이 없어요",()->{}); primary.setEnabled(false); }
    }
    private void act(String text,Runnable run) {
        primary.setText(text);
        primary.setOnClickListener(v->{ if (settled()) run.run(); });
    }
    /** A tap while the next picture is still sliding in would decide on one nobody has seen. */
    private boolean settled() { return pager.getScrollState()==ViewPager2.SCROLL_STATE_IDLE; }

    /** The albums after the first guess. A tap is the same as choosing that album in the list. */
    private void suggest() {
        Photo p=photo();
        Verdict v=verdict(p);
        List<String> labels=gone(p)?List.of():nexts.after(p.key,v.hint,v.label);
        if (!ART || labels.equals(suggested)) return;
        suggested=labels;
        long shown=SystemClock.uptimeMillis();
        for (int i=0;i<slots.length;i++) {
            MaterialButton b=slots[i];
            b.setVisibility(i<labels.size()?View.VISIBLE:View.INVISIBLE);
            if (i>=labels.size()) { b.setOnClickListener(null); continue; }
            String label=labels.get(i), name=NextAlbums.name(label,labels,v.hint);
            b.setText(name); b.setContentDescription(name+" 앨범으로 지정");
            b.setOnClickListener(view->{
                // An order that arrives late must not take a tap that was already on its way.
                if (SystemClock.uptimeMillis()-shown<300) return;
                if (settled() && p==photo() && suggested==labels) decide(p,label,false);
            });
        }
    }
    private void pick() {
        if (!settled()) return;
        Photo p=photo();
        host.chooseAlbum(p,label->decide(p,label,false));
    }
    private void select() {
        String key=photo().key;
        picks.toggle(key,true);
        if (picks.transfers.contains(key)) advance(); else bind();
    }
    private void decide(String label,boolean guess) { if (settled()) decide(photo(),label,guess); }
    private void decide(Photo p,String label,boolean guess) {
        if (org.busy()) { host.info("정리가 끝나면 다시 선택해 주세요."); return; }
        boolean picked=picks.transfers.contains(p.key);
        List<Organizer.Before> earlier=org.change(List.of(p),label);
        if (earlier==null) { host.info("사진이나 앨범이 바뀌었어요. 다시 확인해 주세요."); return; }
        stopSearch(p);
        remember(earlier.get(0),picked,label);
        List<Photo> followed=label.equals(earlier.get(0).verdict.label)?null:followers.remove(p.key);
        if (guess) searches.put(p.key,org.similar(p,label,candidates(),found->follow(p,label,found)));
        advance();
        if (followed!=null) offerRelease("지정을 바꿨어요.",followed);
    }
    private void remember(Organizer.Before earlier,boolean picked,String label) {
        String key=earlier.photo.key;
        if (before.putIfAbsent(key,earlier)==null && picked) pickedBefore.add(key);
        picks.assigned(key,label);
        assigned|=!label.equals(Rules.SKIP);
        page(earlier.photo,earlier.verdict);
    }
    private void advance() {
        int index=ReviewSelection.next(current,photos.size(),i->handled(photos.get(i)));
        if (index>=0) { bind(); go(index); return; }
        int left=0;
        for (Photo p:photos) if (!handled(p)) left++;
        int total=picks.transfers.size();
        String message=total==0?"마지막 그림까지 살펴봤어요.":
                "마지막 그림이에요. 지정한 "+count(total)+"장은 아래에서 ‘이동’을 누르면 옮겨요.";
        close();
        host.info(message+(left==0?"":" 넘어간 그림 "+count(left)+"장은 남아 있어요."));
    }

    private void takeBack() {
        if (!settled()) return;
        Photo p=photo();
        if (org.busy()) { host.info("정리가 끝나면 다시 눌러 주세요."); return; }
        stopSearch(p);
        if (!release(List.of(p))) { host.info("이미 옮겼거나 바뀐 그림이에요."); return; }
        List<Photo> followed=followers.remove(p.key);
        if (followed!=null) offerRelease("지정을 취소했어요.",followed);
    }
    /** Back to exactly what the pictures were before this session. */
    private boolean release(List<Photo> chosen) {
        List<Organizer.Before> earlier=new ArrayList<>();
        for (Photo p:chosen) if (before.containsKey(p.key)) earlier.add(before.get(p.key));
        Map<String,Verdict> undone=new HashMap<>();
        for (Organizer.Before b:earlier) undone.put(b.photo.key,verdict(b.photo));
        List<Organizer.Before> back=org.restore(earlier);
        for (Organizer.Before b:back) {
            String key=b.photo.key;
            before.remove(key);
            refused.add(key);
            picks.transfers.remove(key);
            if (pickedBefore.remove(key)) picks.transfers.add(key);
            page(b.photo,undone.get(key));
        }
        if (showing()) bind(); else host.changed();
        return !back.isEmpty();
    }

    private void stopSearch(Photo p) { Runnable search=searches.remove(p.key); if (search!=null) search.run(); }
    private List<Photo> candidates() {
        List<Photo> open=new ArrayList<>();
        for (Photo p:photos) if (!handled(p) && !refused.contains(p.key)) open.add(p);
        return open;
    }
    /** Runs when the search ends, which may be several pictures later or after the sheet closed. */
    private void follow(Photo confirmed,String label,List<Photo> found) {
        searches.remove(confirmed.key);
        if (!showing() && !host.idle()) return;
        List<Photo> open=new ArrayList<>();
        // The picture on the screen is left to the user, whose finger may be on a button.
        for (Photo p:found) if (!handled(p) && !refused.contains(p.key) && !(showing() && p==photo())) open.add(p);
        List<Photo> joined=new ArrayList<>();
        for (Organizer.Before b:org.join(confirmed,label,open)) {
            remember(b,false,label);
            joined.add(b.photo);
        }
        if (joined.isEmpty()) return;
        followers.put(confirmed.key,joined);
        if (!showing()) host.changed();
        offer("비슷한 그림 "+count(joined.size())+"장도 "+Rules.title(label)+" 앨범으로 지정했어요.","되돌리기",()->{
            followers.remove(confirmed.key);
            undo(joined);
        });
    }
    private void offerRelease(String done,List<Photo> followed) {
        // Those the user has confirmed or changed since are no longer part of the batch.
        List<Photo> rest=new ArrayList<>();
        for (Photo p:followed) { Verdict v=verdict(p); if (v!=null && !v.done && v.together()) rest.add(p); }
        if (rest.isEmpty()) return;
        offer(done+" 함께 지정한 "+count(rest.size())+"장은 그대로예요.","함께 취소",()->undo(rest));
    }
    private void undo(List<Photo> batch) {
        List<Photo> rest=new ArrayList<>();
        for (Photo p:batch) { Verdict v=verdict(p); if (v!=null && !v.done && v.together()) rest.add(p); }
        if (org.busy()) host.info("정리가 끝나면 다시 눌러 주세요.");
        else if (!release(rest)) host.info("이미 옮겼거나 바뀐 그림이에요.");
    }
    private void offer(String message,String action,Runnable undo) {
        if (!showing()) { host.offer(message,undo); return; }
        say(message,action,undo);
    }
    /** Above all buttons, over the lower edge of the pictures. A new message replaces the one before. */
    void say(String message,String action,Runnable undo) {
        barAgain=()->{
            bar=Snackbar.make(buttons,message,undo==null?Snackbar.LENGTH_LONG:UNDO_MS).setTextMaxLines(4)
                    .setAnchorView(buttons);
            bar.setAnchorViewLayoutListenerEnabled(true);
            if (undo!=null) bar.setAction(action,v->undo.run());
            bar.show();
        };
        barAgain.run();
    }

    /** The pictures stay on the screen unless the one beside them is another one now. */
    private void page(Photo p,Verdict old) {
        int i=photos.indexOf(p);
        if (i>=0 && showing() && !old.example.equals(verdict(p).example)) pager.getAdapter().notifyItemChanged(i);
    }
    /** The picture this one was compared with, if it is still there. */
    private Photo reference(Verdict v) {
        if (v==null || v.example.isEmpty()) return null;
        Photo ref=org.gallery.examples.get(v.example);
        return ref==null && v.together()?org.gallery.inputs.get(v.example):ref;
    }
    private static final class Page extends RecyclerView.ViewHolder {
        final LinearLayout[] sides=new LinearLayout[2];
        Page(LinearLayout row) { super(row); }
    }
    private final class Pages extends RecyclerView.Adapter<Page> {
        @Override public int getItemCount() { return photos.size(); }
        @Override public Page onCreateViewHolder(ViewGroup parent,int type) {
            LinearLayout row=new LinearLayout(ui.a);
            row.setLayoutParams(new ViewGroup.LayoutParams(MATCH,MATCH));
            Page page=new Page(row);
            for (int i=0;i<2;i++) {
                LinearLayout side=ui.col();
                ImageView image=ui.image(15); image.setScaleType(ImageView.ScaleType.FIT_CENTER); image.setBackground(ui.bg(PAPER,15));
                ui.fill(side,image);
                ui.put(side,ui.line("",13,INK,true),8);
                ui.add(row,side,0,MATCH,i==0?0:10,0,1);
                page.sides[i]=side;
            }
            return page;
        }
        @Override public void onBindViewHolder(Page page,int index) {
            Photo p=photos.get(index);
            Verdict v=verdict(p);
            Photo ref=reference(v);
            show(page.sides[0],p,ref==null?p.name:"분류할 그림");
            page.sides[1].setVisibility(ref==null?View.GONE:View.VISIBLE);
            if (ref!=null) show(page.sides[1],ref,v.together()?"확인한 그림":Rules.title(org.gallery.book.activeLabel(ref))+" 예시");
        }
        private void show(LinearLayout side,Photo p,String caption) {
            ImageView image=(ImageView)side.getChildAt(0);
            thumbs.show(image,p,true);
            image.setOnClickListener(v->host.view(p));
            ((TextView)side.getChildAt(1)).setText(caption);
        }
    }
}
