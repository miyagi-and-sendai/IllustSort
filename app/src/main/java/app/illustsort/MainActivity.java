package app.illustsort;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static app.illustsort.Ui.*;

public final class MainActivity extends Activity implements Organizer.Listener {
    private static final int ASK=11, WRITE=12, UNDO=13, NOTIFY=14;
    private static final String CANDIDATES="*";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ReviewSelection picks=new ReviewSelection();
    private final Set<String> selected=picks.transfers;
    private Runnable removeGroupBack;
    private final List<Photo> visible=new ArrayList<>();
    private final Map<String,Integer> counts=new HashMap<>();
    private final List<Transfer.Item> awaiting=new ArrayList<>();
    private List<Move> undoing;
    private final Photos adapter=new Photos();
    private final Runnable refresh=this::onMediaChanged;
    private void onMediaChanged() {
        if (active && grant() && !permissionOpen && awaiting.isEmpty() && !modalOpen()) {
            org.read(org.live());
        }
    }
    private final ContentObserver observer=new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) {
            main.removeCallbacks(refresh);
            main.postDelayed(refresh,1200);
        }
    };
    private LinearLayout root,body,summary,actions,transferBar,groupBar;
    private Button primary,selectAll,groupAll,sourceButton,existingButton;
    private ProgressBar progress;
    private TextView summaryMain,summarySub,selectionCount;
    private Ui ui;
    private Thumbs thumbs;
    private Organizer org;
    private GridView grid;
    private ReviewPane reviewPane;
    private Dialog modal;
    private DuplicatePanel duplicatePanel;
    private String filter=CANDIDATES;
    private boolean active,observing,permissionOpen,everAsked,compact,pendingHistory;
    private int previousPosition, previousOffset;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ui=new Ui(this);
        thumbs=new Thumbs(this);
        org=Organizer.get(this);
        everAsked=org.prefs.getBoolean("asked",false);
        getWindow().setDecorFitsSystemWindows(false);
        root=ui.col();
        root.setBackgroundColor(PAPER);
        root.setOnApplyWindowInsetsListener((v,i)->{
            Insets bar=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(bar.left,bar.top,bar.right,bar.bottom);
            return i;
        });
        setContentView(root);
        if (org.moving()) filter=Rules.CHECK;
        if (saved!=null) filter=saved.getString("filter",CANDIDATES);
        if (saved==null) handleNotice(getIntent());
        draw();
    }

    private void handleNotice(Intent intent) {
        if (intent==null || !SortNotice.ACTION.equals(intent.getAction())) return;
        String target=intent.getStringExtra(SortNotice.TARGET);
        picks.group.clear();
        pendingHistory=BatchSummary.HISTORY.equals(target);
        filter=BatchSummary.CANDIDATES.equals(target)?CANDIDATES:Rules.CHECK;
        previousPosition=0;
        grid=null;
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (SortNotice.ACTION.equals(intent.getAction())) {
            if (modalOpen()) modal.dismiss();
            handleNotice(intent);
            if (active && grant() && !org.busy()) org.read(false);
        }
    }
    @Override protected void onResume() {
        super.onResume();
        askForNotices();
    }
    private void askForNotices() {
        if (!active || !org.started() || !grant() || permissionOpen || isFinishing()) return;
        SortNotice.channel(this);
        if (Build.VERSION.SDK_INT>=33 && !allowed(Manifest.permission.POST_NOTIFICATIONS)
                && !org.prefs.getBoolean("askedNotifications",false)) {
            permissionOpen=true;
            org.prefs.edit().putBoolean("askedNotifications",true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY);
        }
    }
    private void begin(boolean move,boolean existing) {
        org.activate(move,existing);
        main.post(this::askForNotices);
    }
    private void noticeSettings() {
        SortNotice.channel(this);
        try {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName()));
        } catch (android.content.ActivityNotFoundException e) { settings(); }
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (modalOpen()) modal.dismiss();
        draw();
    }
    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b); b.putString("filter",filter);
    }
    @Override protected void onStart() {
        super.onStart();
        active=true;
        org.listener=this;
        if (!permissionOpen && awaiting.isEmpty() && undoing==null) reconnect();
    }
    @Override protected void onStop() {
        active=false;
        main.removeCallbacks(refresh);
        if (observing) { getContentResolver().unregisterContentObserver(observer); observing=false; }
        if (org.listener==this) org.listener=null;
        super.onStop();
    }
    @Override protected void onDestroy() {
        if (modalOpen()) modal.dismiss();
        if (removeGroupBack!=null) removeGroupBack.run();
        thumbs.close();
        super.onDestroy();
    }
    private boolean modalOpen() { return modal!=null && modal.isShowing(); }
    private boolean allowed(String permission) {return checkSelfPermission(permission)==PackageManager.PERMISSION_GRANTED;}
    private String readPermission() {return Build.VERSION.SDK_INT>=33?Manifest.permission.READ_MEDIA_IMAGES:Manifest.permission.READ_EXTERNAL_STORAGE;}
    private boolean partial() {
        return Build.VERSION.SDK_INT>=34 && !allowed(readPermission()) && allowed(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED);
    }
    private boolean grant() {return allowed(readPermission()) || partial();}
    private void ask() {
        if (permissionOpen) return;
        if (!grant() && everAsked && !shouldShowRequestPermissionRationale(readPermission())) {
            settings(); return;
        }
        everAsked=true;
        permissionOpen=true;
        org.prefs.edit().putBoolean("asked",true).apply();
        String[] names=Build.VERSION.SDK_INT>=34
                ? new String[]{readPermission(),Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED}
                : new String[]{readPermission()};
        requestPermissions(names,ASK);
    }
    private void settings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package",getPackageName(),null)));
    }
    @Override public void onRequestPermissionsResult(int request,String[] p,int[] results) {
        super.onRequestPermissionsResult(request,p,results);
        if (request==NOTIFY) {
            permissionOpen=false;
            if (SortNotice.permitted(this)) SortNotice.deliver(this,org.prefs);
            else {
                org.prefs.edit().remove("unsent").apply();
                info("알림 없이도 자동 정리는 계속돼요. 설정에서 알림을 켤 수 있어요.");
            }
            if (org.gallery!=null && active) draw();
            return;
        }
        if (request==ASK) {
            permissionOpen=false;
            if (!grant()) info("사진 접근을 허용하면 앨범을 선택할 수 있어요.");
            reconnect();
        }
    }
    private void reconnect() {
        if (!grant()) {
            if (modalOpen()) modal.dismiss();
            picks.clear(); thumbs.clear(); draw(); return;
        }
        if (!observing && active) {
            getContentResolver().registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,true,observer);
            observing=true;
        }
        if (org.prefs.getBoolean("pendingAccess",false) && !org.busy()) {
            org.prefs.edit().remove("pendingAccess").apply();
            if (android.os.Environment.isExternalStorageManager() && SortJob.fullRead(this)) {
                filter=Rules.CHECK;
                begin(true,org.prefs.getBoolean("pendingOld",false));
                return;
            }
            info("자동 이동을 켜려면 모든 파일 접근을 허용해 주세요.");
        }
        if (org.started()) SortJob.arm(this);
        if (!org.busy()) org.read(SortJob.due(this));
        else state(true);
    }

    @Override public void state(boolean rebuild) {
        if (!active || isFinishing() || isDestroyed()) return;
        if (org.phase==Organizer.Phase.SCANNING || org.phase==Organizer.Phase.LEARNING
                || org.phase==Organizer.Phase.SAVING || org.phase==Organizer.Phase.TESTING)
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (rebuild || body==null || summary==null) {
            if (org.afterTransfer) { picks.clear(); org.afterTransfer=false; }
            if (!org.message.isEmpty()) {
                info(org.message); org.message="";
            }
            draw();
            if (org.showAcceleration && !org.busy() && !modalOpen()) {
                org.showAcceleration=false;
                accelerationDialog();
            } else if (pendingHistory && !org.busy() && org.gallery!=null && grant() && org.started()) {
                pendingHistory=false;
                openHistory();
            }
        } else updateProgress();
    }

    private void draw() {
        if (grid!=null && grid.getChildCount()>0) {
            previousPosition=Math.max(0,grid.getFirstVisiblePosition());
            previousOffset=grid.getChildAt(0).getTop()-grid.getPaddingTop();
        } else previousOffset=0;
        root.removeAllViews(); grid=null; reviewPane=null; summary=null; actions=null;
        primary=null; selectAll=null; sourceButton=null; existingButton=null;
        compact=ui.height()<525;
        LinearLayout header=ui.row();
        ui.pad(header,ui.margin(),0);
        ui.add(header,ui.art(R.drawable.icon),34,34,0,0,0);
        ui.add(header,ui.line(getString(R.string.app_name),20,INK,true),0,WRAP,10,0,1);
        if (grant()) {
            if (org.started()) ui.add(header,ui.plain("이동 기록",v->openHistory()),WRAP,44,0,0,0);
            Button prefs=ui.plain(partial()?"일부 허용":"설정",v->preferences());
            ui.add(header,prefs,WRAP,44,0,0,0);
        }
        body=ui.col();
        if (grant() && org.gallery!=null && org.configured() && org.started()) {
            collect();
            ui.fill(root,body);
            dashboard(header);
            return;
        }
        ui.add(root,header,MATCH,compact?48:65,0,0,0);
        ui.fill(root,body);
        if (!grant()) { welcome(false); return; }
        if (org.gallery==null) {
            body.setGravity(Gravity.CENTER);
            if (org.busy()) {
                ui.add(body,new ProgressBar(this),38,38,0,0,0);
                ui.add(body,ui.text("갤러리를 불러오고 있어요",15,SUB,false),WRAP,WRAP,0,18,0);
            } else {
                ui.add(body,ui.text("갤러리를 열지 못했어요",18,INK,true),WRAP,WRAP,0,0,0);
                ui.add(body,ui.button("다시 불러오기",true,v->reconnect()),WRAP,50,0,18,0);
            }
            return;
        }
        if (ART && !org.configured()) { welcome(true); return; }
        setup();
    }

    private void welcome(boolean pick) {
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true); scroll.setVerticalScrollBarEnabled(false);
        LinearLayout center=ui.col(); center.setGravity(Gravity.CENTER);
        ui.pad(center,20,18);
        LinearLayout page=ui.col();
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView hero=ui.art(R.drawable.hero);
        int w=Math.min(358,ui.width()-40);
        ui.add(page,hero,w,Math.round(w*.557f),0,0,0);
        String title=pick?"어느 앨범을 참고할까요?":ART?"새 그림도 내 앨범대로":"첫째, 둘째, 셋째의 사진첩";
        TextView headline=ui.text(title,ui.width()<365?23:26,INK,true);
        headline.setGravity(Gravity.CENTER);
        ui.put(page,headline,20);
        String explanation=pick?
                "직접 정리해 둔 앨범을 선택해 주세요.\n앨범 밖의 그림을 분류할 때 참고해요.":
                ART?"작품이나 캐릭터별로 모아 둔 그림을 보고\n새 그림에 어울리는 앨범을 찾아드려요.":
                        "선택한 앨범에서 세 아이를 찾아드려요.\n함께 찍힌 사진도 따로 모아볼 수 있어요.";
        TextView note=ui.text(explanation,15,SUB,false); note.setGravity(Gravity.CENTER);
        note.setLineSpacing(ui.dp(5),1f); ui.put(page,note,13);
        LinearLayout box=ui.col(); box.setBackground(ui.bg(WHITE,20));
        ui.pad(box,16,16);
        String first=ART?"참고 앨범 안의 원본은 그대로 둬요.":"사진은 이 기기 안에서만 분석해요.";
        String second=ART?"확실한 그림만 자동으로 옮겨요.":"확실한 사진만 자동으로 옮겨요.";
        benefit(box,"1",first,0); benefit(box,"2",second,12);
        ui.put(page,box,28);
        boolean denied=!pick && everAsked && !shouldShowRequestPermissionRationale(readPermission());
        Button next=ui.button(pick?"참고 앨범 선택":denied?"설정에서 사진 권한 허용":"갤러리 연결하기",true,
                v->{if (pick) pick(null); else ask();});
        next.setTextSize(16); ui.add(page,next,MATCH,56,0,22,0);
        TextView foot=ui.text(ART?"인터넷 연결 없이 이 기기에서만 분석해요.":"이동 기록에서 원래 앨범으로 되돌릴 수 있어요.",13,SUB,false);
        foot.setGravity(Gravity.CENTER); ui.put(page,foot,14);
        ui.add(center,page,Math.min(430,ui.width()-40),WRAP,0,0,0);
        scroll.addView(center, new ScrollView.LayoutParams(MATCH,WRAP));
        ui.fill(body,scroll);
    }
    private void benefit(LinearLayout box,String number,String text,int margin) {
        LinearLayout item=ui.row();
        TextView num=ui.text(number,13,ACCENT,true); num.setGravity(Gravity.CENTER); num.setBackground(ui.bg(SOFT,13));
        ui.add(item,num,25,25,0,0,0);
        ui.add(item,ui.text(text,14,INK,false),0,WRAP,10,0,1);
        ui.put(box,item,margin);
    }

    private void collect() {
        counts.clear(); visible.clear();
        Gallery g=org.gallery;
        Set<String> valid=new HashSet<>();
        for (Map.Entry<String,Verdict> e:g.answers.entrySet()) {
            Verdict v=e.getValue();
            if (v.done) continue;
            counts.merge(v.label,1,Integer::sum);
            if (v.ready()) {
                counts.merge(CANDIDATES,1,Integer::sum);
                if (g.inputs.containsKey(e.getKey())) valid.add(e.getKey());
            }
        }
        selected.retainAll(valid);
        picks.group.removeIf(id->{
            Verdict v=g.answers.get(id);
            return v==null || v.done || !filter.equals(v.label) || !ReviewSelection.reviewTab(filter);
        });
        updateGroupBack();
        if (filter.equals(CANDIDATES) && n(CANDIDATES)==0 && org.moving() && !org.sortingExisting())
            filter=Rules.CHECK;
        if (!filter.equals(CANDIDATES) && !filter.equals(Rules.CHECK) && !filter.equals(Rules.SKIP)
                && !counts.containsKey(filter)) filter=CANDIDATES;
        for (Photo photo:g.inputs.values()) {
            Verdict v=g.answers.get(photo.key);
            if (v!=null && !v.done && (filter.equals(CANDIDATES)?v.ready():filter.equals(v.label))) visible.add(photo);
        }
    }
    private int n(String key) { return counts.getOrDefault(key,0); }

    private void dashboard(LinearLayout header) {
        int margin=ui.margin();
        body.setPadding(ui.dp(margin),0,ui.dp(margin),ui.dp(8));
        LinearLayout panel=ui.col();
        ui.pad(header,0,0);
        ui.add(panel,header,MATCH,compact?48:65,0,0,0);
        summary=ui.col(); summary.setBackground(ui.bg(SOFT,21)); ui.pad(summary,16,compact?8:15);
        LinearLayout row=ui.row();
        LinearLayout copy=ui.col();
        summaryMain=ui.line("",compact?17:19,INK,true); summarySub=ui.line("",13,SUB,false);
        ui.put(copy,summaryMain,0); ui.put(copy,summarySub,5);
        ui.fill(row,copy);
        primary=ui.button("일시 정지",true,v->{
            if (org.oneTime()) org.stopOneTime();
            else if (org.busy()) org.pause();
            else if (org.paused()) org.resume();
            else if (!org.moving()) requestAutomatic(org.oldPhotos());
            else org.pause();
        });
        ui.add(row,primary,WRAP,46,8,0,0); ui.put(summary,row,0);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        ui.add(summary,progress,MATCH,7,0,10,0);
        if (!compact) {
            LinearLayout frequency=ui.row();
            String suffix=SortNotice.permitted(this)?"알림 켜짐":"알림 꺼짐";
            Button cycle=ui.plain(Cadence.label(org.frequency())+"  ·  "+suffix+"  ›",v->scheduleSettings());
            cycle.setGravity(Gravity.START|Gravity.CENTER_VERTICAL); cycle.setTextSize(13);
            ui.pad(cycle,0,3);
            ui.add(frequency,cycle,0,42,0,0,1);
            Button run=ui.plain("지금 정리",v->checkNow());
            run.setTextSize(13); ui.pad(run,7,3);
            ui.add(frequency,run,WRAP,42,4,0,0);
            ui.put(summary,frequency,3);
            summary.setPadding(ui.dp(16),ui.dp(15),ui.dp(16),ui.dp(4));
        }
        ui.put(panel,summary,compact?0:6);
        LinearLayout source=ui.row();
        String target=org.chosen.isEmpty()?"전체 사진":org.chosen.size()==1?
                Rules.title(org.chosen.iterator().next()):count(org.chosen.size())+"개 앨범";
        sourceButton=ui.plain((ART?"참고 앨범  ·  ":"사진 위치  ·  ")+target+"  ›",v->pick(null));
        sourceButton.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        ui.add(source,sourceButton,0,44,0,0,1);
        existingButton=ui.button("기존 그림 정리",false,v->existingDialog());
        existingButton.setTextSize(14);
        ui.pad(existingButton,12,4);
        ui.add(source,existingButton,WRAP,42,4,0,0);
        selectAll=ui.plain("모두 선택",v->toggleAll());
        ui.put(panel,source,compact?0:3);
        updateProgress();
        if (!org.gallery.answers.isEmpty()) chips(panel);
        if (visible.isEmpty()) {
            ui.put(body,panel,0);
            emptyState();
        } else {
            ui.gap(panel,compact?6:14);
            grid=new GridView(this);
            grid.setNumColumns(ui.columns());
            grid.setHorizontalSpacing(ui.dp(12)); grid.setVerticalSpacing(ui.dp(14));
            grid.setVerticalScrollBarEnabled(false); grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
            grid.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            grid.setAdapter(adapter);
            grid.setOnItemClickListener((parent,v,i,id)->{
                Photo photo=visible.get(i);
                if (picks.grouping()) toggle(photo); else detail(photo);
            });
            grid.setOnItemLongClickListener((parent,v,i,id)->{toggle(visible.get(i));return true;});
            reviewPane=new ReviewPane(grid,panel);
            reviewPane.setPinned(org.busy());
            ui.fill(body,reviewPane);
            if (previousPosition>0 || previousOffset!=0)
                restoreRow(grid,Math.min(previousPosition,visible.size()-1),previousOffset);
        }
        actions=ui.row();
        selectionCount=ui.line("",15,INK,true);
        selectionCount.setOnClickListener(v->cancelSelection());
        ui.fill(actions,selectionCount);
        transferBar=ui.row();
        ui.add(transferBar,ui.button("복사",false,v->confirm(false)),WRAP,48,0,0,0);
        ui.add(transferBar,ui.button("이동",true,v->confirm(true)),WRAP,48,8,0,0);
        ui.add(actions,transferBar,WRAP,48,6,0,0);
        groupBar=ui.row();
        groupAll=ui.plain("모두 선택",v->toggleAll());
        ui.pad(groupAll,7,5);
        ui.add(groupBar,groupAll,WRAP,48,0,0,0);
        ui.add(groupBar,ui.button("앨범 지정",true,v->pick(this::assignGroup,false,selectedGroup())),WRAP,48,6,0,0);
        ui.add(actions,groupBar,WRAP,48,6,0,0);
        ui.put(body,actions,10);
        selection();
    }

    // GridView can realign the chosen row when the bottom selection bar appears.
    // Compensate with the measured row stride before the first frame is displayed.
    private void restoreRow(GridView list,int position,int offset) {
        list.setSelection(position);
        list.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                list.getViewTreeObserver().removeOnPreDrawListener(this);
                if (list!=grid || list.getChildCount()==0) return true;
                int columns=Math.max(1,list.getNumColumns());
                int top=list.getChildAt(0).getTop();
                int rowHeight=list.getChildCount()>columns
                        ?list.getChildAt(columns).getTop()-top
                        :list.getChildAt(0).getHeight()+list.getVerticalSpacing();
                // GridView clamps scrollListBy to one padded viewport per call. A collapsed
                // header and a new action bar can make that shorter than the saved offset.
                int previous=Integer.MAX_VALUE;
                for (int i=0;i<12 && list.getChildCount()>0;i++) {
                    int rows=position/columns-list.getFirstVisiblePosition()/columns;
                    int shift=rows*rowHeight+list.getChildAt(0).getTop()-list.getPaddingTop()-offset;
                    if (shift==0 || Math.abs(shift)>=previous) break;
                    previous=Math.abs(shift);
                    list.scrollListBy(shift);
                }
                reviewPane.restored();
                return true;
            }
        });
    }

    private void updateProgress() {
        if (summary==null || org.gallery==null) return;
        boolean busy=org.busy();
        if (reviewPane!=null) reviewPane.setPinned(busy);
        progress.setVisibility(busy?View.VISIBLE:View.GONE);
        sourceButton.setEnabled(!busy); sourceButton.setAlpha(busy?.55f:1);
        existingButton.setEnabled(!busy); existingButton.setAlpha(busy?.55f:1);
        if (busy) {
            boolean canStop=org.oneTime() || org.phase==Organizer.Phase.LEARNING || org.phase==Organizer.Phase.SCANNING;
            String phase=switch(org.phase) {
                case LEARNING -> "새 예시 분석 중";
                case SCANNING -> org.rechecking()?"다시 분류하는 중":org.sortingExisting()?"기존 그림 정리 중":"새 그림 찾는 중";
                case TESTING -> "가속 시험 중";
                case SAVING -> "앨범에 정리하는 중";
                default -> "갤러리 확인 중";
            };
            summaryMain.setText(phase);
            summarySub.setText(org.total==0?"잠시만 기다려 주세요":count(org.step)+" / "+count(org.total)+"장");
            primary.setText(org.oneTime()?"멈추기":canStop?"일시 정지":"처리 중");
            primary.setEnabled(canStop); primary.setAlpha(canStop?1:.6f);
            progress.setIndeterminate(org.total==0);
            progress.setMax(Math.max(1,org.total));progress.setProgress(org.step);
        } else {
            int all=org.gallery.inputs.size(),left=all-org.gallery.answers.size();
            int suggestions=n(CANDIDATES),review=n(Rules.CHECK);
            String headline=org.paused()?"자동 정리 일시 정지":org.moving()?"자동 이동 켜짐":"자동 분류 켜짐";
            if (ART && org.gallery.examples.isEmpty()) headline="참고 앨범 확인";
            summaryMain.setText(headline);
            summarySub.setText(org.paused()?count(left)+"장 대기 중":org.moving()?
                    "이동 "+count(org.gallery.moves.size())+"장  ·  검토 "+count(review)+"장":
                    "추천 "+count(suggestions)+"장  ·  검토 "+count(review)+"장");
            primary.setText(org.paused()?"다시 시작":org.moving()?"일시 정지":"이동 설정");
            primary.setEnabled(true); primary.setAlpha(1f);
        }
        if (actions!=null) selection();
    }
    private void chips(LinearLayout panel) {
        HorizontalScrollView scroller=new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false); scroller.setClipToPadding(false);
        LinearLayout bar=ui.row();
        if (org.moving()) {
            chip(bar,"확인 필요",Rules.CHECK);
            chip(bar,"제외",Rules.SKIP);
            if (n(CANDIDATES)>0) chip(bar,"추천·직접 지정",CANDIDATES);
        } else {
            chip(bar,"추천",CANDIDATES);
            chip(bar,"확인 필요",Rules.CHECK);
            chip(bar,"제외",Rules.SKIP);
        }
        if (ART) {
            for (Gallery.Album a:org.gallery.orderedAlbums()) if (n(a.key)>0) chip(bar,Rules.title(a.key),a.key);
        } else {
            for (String label:Rules.CATS) if (n(label)>0) chip(bar,label,label);
        }
        scroller.addView(bar);
        LinearLayout row=ui.row();
        ui.add(row,scroller,0,44,0,0,1);
        ui.add(row,selectAll,WRAP,44,4,0,0);
        ui.put(panel,row,compact?0:3);
    }
    private void chip(LinearLayout bar,String title,String key) {
        boolean activeChip=filter.equals(key);
        Button chip=ui.button(title+"  "+count(n(key)),activeChip,v->{
            if (!filter.equals(key)) {
                picks.group.clear(); filter=key; previousPosition=0; grid=null; draw();
            }
        });
        chip.setTextSize(13); chip.setMaxWidth(ui.dp(210)); ui.pad(chip,13,5);
        ui.touch(chip,activeChip?ACCENT:WHITE,19);
        ui.add(bar,chip,WRAP,38,bar.getChildCount()==0?0:7,0,0);
        if (activeChip) chip.post(()->{
            if (bar.getParent() instanceof HorizontalScrollView scroll)
                scroll.scrollTo(Math.max(0,chip.getRight()-scroll.getWidth()+ui.dp(6)),0);
        });
    }

    private void emptyState() {
        LinearLayout empty=ui.col(); empty.setGravity(Gravity.CENTER);
        boolean initial=org.gallery.answers.isEmpty();
        if (!compact && ui.height()>=640) ui.add(empty,ui.art(R.drawable.hero),Math.min(252,ui.width()-68),137,0,0,0);
        int waiting=org.gallery.inputs.size()-org.gallery.answers.size();
        String title,detail;
        if (ART && org.gallery.examples.isEmpty()) {
            title="참고할 그림이 없어요"; detail="접근할 수 있는 앨범을 다시 골라 주세요.";
        } else if (org.busy()) {
            title="한 장씩 살펴보고 있어요"; detail="진행 상황은 자동으로 저장돼요.";
        } else if (!selected.isEmpty() && ReviewSelection.reviewTab(filter)) {
            title="이 목록을 모두 살펴봤어요";
            detail="선택한 "+count(selected.size())+"장은 아래에서 한 번에\n이동하거나 복사할 수 있어요.";
        } else if (org.paused()) {
            title="자동 정리를 멈췄어요"; detail="다시 시작하면 대기 중인 사진부터 살펴봐요.";
        } else if (waiting>0 && !org.live() && (initial || filter.equals(Rules.CHECK) || filter.equals(CANDIDATES))) {
            title=count(waiting)+"장이 다음 정리를 기다려요";
            detail="정해진 주기에 맞춰 한 번에 정리해요.\n바로 확인하려면 ‘지금 정리’를 누르세요.";
        } else if (org.moving() && filter.equals(Rules.CHECK)) {
            title=org.gallery.moves.isEmpty()?(ART?"새 그림을 기다리고 있어요":"새 사진을 기다리고 있어요"):"확인할 사진이 없어요";
            detail=ART?"평소에는 새 그림만 정리해요.\n예전 그림은 ‘기존 그림 정리’를 눌러 주세요.":
                    "사진에서 세 아이를 자동으로 찾아요.\n옮긴 사진은 이동 기록에서 볼 수 있어요.";
        } else if (initial) {
            title="자동 분류를 준비했어요"; detail="새 사진을 자동으로 분류하고 추천해요.\n자동 이동은 위에서 켤 수 있어요.";
        } else if (filter.equals(CANDIDATES) && n(Rules.CHECK)>0) {
            title="확인이 필요한 사진이 있어요"; detail="‘확인 필요’에서 앨범을 직접 골라 주세요.";
        } else {
            title="이 목록은 비어 있어요"; detail="새 사진이 들어오면 다시 확인해 주세요.";
        }
        TextView note=ui.text(detail,14,SUB,false);note.setGravity(Gravity.CENTER); note.setLineSpacing(ui.dp(4),1f);
        ui.add(empty,ui.text(title,19,INK,true),WRAP,WRAP,0,compact?0:10,0);
        ui.put(empty,note,9);
        if (!compact) ui.gap(empty,24);
        ui.fill(body,empty);
    }

    private void toggle(Photo photo) {
        if (org.busy() || org.gallery==null) return;
        Verdict v=org.gallery.answers.get(photo.key);
        if (v==null || v.done) return;
        picks.toggle(photo.key,v.ready());
        refreshSelection();
    }

    private void cancelSelection() {
        picks.current().clear();
        refreshSelection();
    }

    private void refreshSelection() {
        if (actions==null) { updateGroupBack(); return; }
        adapter.notifyDataSetChanged();
        selection();
    }

    // Android 11–12 fallback. Android 13+ uses the gesture callback registered below.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Override @SuppressWarnings("deprecation") public void onBackPressed() {
        if (picks.grouping()) cancelSelection();
        else super.onBackPressed();
    }

    private void updateGroupBack() {
        if (picks.grouping() && removeGroupBack==null && Build.VERSION.SDK_INT>=33) {
            android.window.OnBackInvokedCallback back=this::cancelSelection;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,back);
            removeGroupBack=()->getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
        } else if (!picks.grouping() && removeGroupBack!=null) {
            removeGroupBack.run();
            removeGroupBack=null;
        }
    }

    private boolean allSelected() {
        if (visible.isEmpty()) return false;
        for (Photo p:visible) if (!picks.current().contains(p.key)) return false;
        return true;
    }
    private void toggleAll() {
        if (org.busy()) return;
        boolean clear=allSelected();
        Set<String> ids=picks.current();
        for (Photo p:visible) {
            if (clear) ids.remove(p.key);
            else ids.add(p.key);
        }
        refreshSelection();
    }
    private void selection() {
        boolean group=picks.grouping();
        boolean canSelect=!visible.isEmpty() && !ReviewSelection.reviewTab(filter) && !org.busy();
        selectAll.setVisibility(canSelect?View.VISIBLE:View.GONE);
        (group?groupAll:selectAll).setText(allSelected()?"선택 해제":"모두 선택");
        int total=picks.current().size();
        actions.setVisibility(!org.busy() && total>0?View.VISIBLE:View.GONE);
        groupBar.setVisibility(group?View.VISIBLE:View.GONE);
        transferBar.setVisibility(group?View.GONE:View.VISIBLE);
        selectionCount.setText(String.format(java.util.Locale.KOREA,group && ui.width()<362?"×  %,d장":"×  %,d장 선택",total));
        selectionCount.setContentDescription("선택한 "+total+"장 모두 해제");
        selectionCount.setMinHeight(ui.dp(46)); selectionCount.setGravity(Gravity.CENTER_VERTICAL);
        updateGroupBack();
    }

    private final class Photos extends BaseAdapter {
        @Override public int getCount() {return visible.size();}
        @Override public Photo getItem(int position) {return visible.get(position);}
        @Override public long getItemId(int position) {return visible.get(position).id;}
        @Override public View getView(int position,View reuse,ViewGroup parent) {
            LinearLayout cell=(LinearLayout)reuse;
            if (cell==null) {
                cell=ui.col(); cell.setBackground(ui.bg(WHITE,17)); cell.setClipToOutline(true);
                FrameLayout frame=new FrameLayout(MainActivity.this);
                ImageView image=ui.image(0);
                frame.addView(image,new FrameLayout.LayoutParams(MATCH,MATCH));
                Button mark=ui.button("",false,null); mark.setFocusable(false); mark.setTextSize(17);
                ui.pad(mark,0,0); mark.setMinWidth(0); mark.setMinHeight(0);
                FrameLayout.LayoutParams corner=new FrameLayout.LayoutParams(ui.dp(34),ui.dp(34),Gravity.TOP|Gravity.END);
                corner.setMargins(0,ui.dp(8),ui.dp(8),0);
                frame.addView(mark,corner);
                int size=(ui.width()-2*ui.margin()-(ui.columns()-1)*12)/ui.columns();
                ui.add(cell,frame,MATCH,Math.max(102,Math.min(216,size*4/5)),0,0,0);
                LinearLayout caption=ui.col(); ui.pad(caption,11,11);
                ui.put(caption,ui.line("",15,INK,true),0);
                ui.put(caption,ui.line("",12,SUB,false),4);
                ui.put(cell,caption,0);
            }
            Photo p=getItem(position);
            Verdict v=org.gallery.answers.get(p.key);
            boolean picked=picks.current().contains(p.key);
            FrameLayout frame=(FrameLayout)cell.getChildAt(0);
            thumbs.show((ImageView)frame.getChildAt(0),p,false);
            Button tick=(Button)frame.getChildAt(1);
            tick.setVisibility(v.ready() || picks.grouping()?View.VISIBLE:View.GONE);
            tick.setText(picked?"✓":"");
            tick.setTextColor(WHITE);
            android.graphics.drawable.GradientDrawable circle=ui.bg(picked?ACCENT:0x54000000,22);
            circle.setStroke(ui.dp(2),WHITE); tick.setBackground(circle);
            tick.setContentDescription(p.name+(picked?" 선택 해제":" 선택"));
            tick.setOnClickListener(view->toggle(p));
            LinearLayout caption=(LinearLayout)cell.getChildAt(1);
            TextView title=(TextView)caption.getChildAt(0);
            title.setText(Rules.title(v.label)); title.setTextColor(v.ready()?INK:v.label.isEmpty()?WARM:SUB);
            String reason=v.manual?(v.label.isEmpty()?v.detail:"직접 지정"):v.label.isEmpty()&&!v.hint.isEmpty()?Rules.title(v.hint)+" 추정":
                    (ART && v.ready()?"비교한 예시 보기":v.detail);
            ((TextView)caption.getChildAt(1)).setText(reason);
            caption.setBackgroundColor(picked?SOFT:WHITE);
            return cell;
        }
    }

    private void pick(java.util.function.Consumer<String> onChoice) {
        pick(onChoice,false);
    }
    private String exclusionTitle() {
        int total=org.excluded.keys.size();
        return "정리 제외 앨범"+(total==0?"":"  ·  "+count(total)+"개");
    }
    private void pick(java.util.function.Consumer<String> onChoice,boolean excluding) {
        pick(onChoice,excluding,java.util.Collections.emptyList());
    }
    private void pick(java.util.function.Consumer<String> onChoice,boolean excluding,List<Photo> photos) {
        if (org.busy() || org.gallery==null) { info("갤러리를 확인한 뒤 다시 눌러 주세요."); return; }
        if (org.gallery.albums.isEmpty() && !(excluding && !org.excluded.keys.isEmpty())) {
            info("앨범이 보이지 않으면 사진 접근 권한을 확인해 주세요.");
            if (partial()) ask();
            return;
        }
        AlbumPicker picker=new AlbumPicker(ui,thumbs,org,onChoice,excluding);
        modal=picker.open(photos);
        modal.setOnDismissListener(d->{
            picker.close();
            if (active && !org.busy() && onChoice==null && !org.configured()) draw();
        });
    }

    private void detail(Photo p) {
        if (org.busy() || org.gallery==null) return;
        Verdict verdict=org.gallery.answers.get(p.key);
        if (verdict==null) return;
        LinearLayout box=ui.col();
        ui.pad(box,18,18);
        String target=verdict.ready()?Rules.title(verdict.label):verdict.hint.isEmpty()?
                Rules.title(verdict.label):Rules.title(verdict.hint)+" 추정";
        LinearLayout title=ui.row(); ui.fill(title,ui.line(target,20,INK,true));
        ui.add(title,ui.plain("닫기",v->modal.dismiss()),WRAP,44,5,0,0);
        ui.put(box,title,0);
        TextView reason=ui.text(verdict.manual&&verdict.ready()?"직접 지정한 분류예요.":verdict.detail,14,SUB,false);
        ui.put(box,reason,3);
        Photo ref=org.gallery.examples.get(verdict.example);
        LinearLayout pictures=ui.row();
        int h=Math.max(116,Math.min((int)(ui.height()*.34f),ref==null?330:225));
        ui.add(pictures,preview(p,ref==null?p.name:"분류할 그림",h),0,WRAP,0,0,1);
        if (ref!=null)
            ui.add(pictures,preview(ref,Rules.title(org.gallery.book.activeLabel(ref))+" 예시",h),0,WRAP,10,0,1);
        ui.put(box,pictures,15);
        ui.put(box,ui.line(p.path+(ref==null?"":p.name),12,SUB,false),6);
        if (verdict.ready()) {
            String targetPath=Rules.destination(ART,verdict.label);
            ui.put(box,ui.line("보낼 곳   "+targetPath,13,ACCENT,true),10);
        }
        Button classify=ui.button(verdict.ready()?"앨범 변경":"앨범 직접 지정",false,v->{
            modal.dismiss();
            if (ART) pick(label->assign(p,label),false,java.util.Collections.singletonList(p));
            else {
                modal=new AlertDialog.Builder(this).setTitle("누구의 사진인가요?")
                        .setItems(Rules.CATS,(d,i)->assign(p,Rules.CATS[i]))
                        .setNegativeButton("닫기",null).show();
            }
        });
        LinearLayout line=ui.row();
        ui.add(line,classify,0,48,0,0,1);
        if (!verdict.label.equals(Rules.SKIP)) {
            Button ignore=ui.plain(ART?"제외":"우리 집 아님",v->{modal.dismiss(); assign(p,Rules.SKIP);});
            ui.add(line,ignore,WRAP,48,5,0,0);
        }
        ui.put(box,line,15);
        if (verdict.ready()) {
            Button accept=ui.button(selected.contains(p.key)?"선택 해제":"이 사진 선택",true,v->{modal.dismiss();toggle(p);});
            ui.add(box,accept,MATCH,50,0,9,0);
        } else if (!verdict.hint.isEmpty() && !verdict.label.equals(Rules.SKIP)) {
            Button accept=ui.button(Rules.title(verdict.hint)+" 앨범으로 지정",true,v->{modal.dismiss();assign(p,verdict.hint);});
            ui.add(box,accept,MATCH,50,0,9,0);
        }
        LinearLayout content=ui.col();
        ScrollView scroll=new ScrollView(this); scroll.addView(box); ui.put(content,scroll,0);
        modal=ui.panel(content); modal.show();
    }
    private LinearLayout preview(Photo p,String label,int height) {
        LinearLayout layout=ui.col();
        ImageView photo=ui.image(15);
        photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        photo.setBackground(ui.bg(PAPER,15)); thumbs.show(photo,p,true);
        photo.setOnClickListener(v->{
            Dialog viewer=new Dialog(this,android.R.style.Theme_Material_NoActionBar_Fullscreen);
            FrameLayout overlay=new FrameLayout(this);
            ImageView full=ui.image(0); full.setScaleType(ImageView.ScaleType.FIT_CENTER);
            full.setBackgroundColor(Color.BLACK); full.setOnClickListener(x->viewer.dismiss());
            thumbs.show(full,p,true); overlay.addView(full,new FrameLayout.LayoutParams(MATCH,MATCH));
            Button back=ui.button("닫기",false,x->viewer.dismiss());
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(WRAP,ui.dp(46),Gravity.TOP|Gravity.END);
            lp.setMargins(0,ui.dp(38),ui.dp(16),0); overlay.addView(back,lp);
            viewer.setContentView(overlay); viewer.show();
        });
        ui.add(layout,photo,MATCH,height,0,0,0);
        ui.put(layout,ui.line(label,13,INK,true),8); return layout;
    }
    private void assign(Photo photo,String label) {
        assign(java.util.Collections.singletonList(photo),label);
    }
    private List<Photo> selectedGroup() {
        ArrayList<Photo> group=new ArrayList<>();
        for (Photo p:visible) if (picks.group.contains(p.key)) group.add(p);
        return group;
    }
    private void assignGroup(String label) {
        if (org.busy() || org.gallery==null || !picks.grouping()) return;
        List<Photo> group=selectedGroup();
        if (group.size()!=picks.group.size()) { info("선택한 사진을 다시 확인해 주세요."); return; }
        assign(group,label);
    }
    private void assign(List<Photo> photos,String label) {
        if (org.busy()) { info("정리가 끝나면 다시 선택해 주세요."); return; }
        if (!org.change(photos,label)) { info("사진이나 앨범이 바뀌었어요. 다시 확인해 주세요."); return; }
        boolean review=ReviewSelection.reviewTab(filter);
        for (Photo p:photos) picks.assigned(p.key,label);
        // Keep the same review grid, including the last item. Moves remain explicit.
        if (!review && !Rules.SKIP.equals(label)) { filter=CANDIDATES; previousPosition=0; grid=null; }
        draw();
        if (!review) info(label.equals(Rules.SKIP)?"제외 목록에 넣었어요. 원본은 그대로예요.":
                Rules.title(label)+" 앨범을 지정했어요. 아래에서 이동을 눌러 주세요.");
    }
    private void confirm(boolean move) {
        if (org.busy() || picks.grouping() || selected.isEmpty() || !awaiting.isEmpty() || !grant()) return;
        ArrayList<Transfer.Item> batch=new ArrayList<>();
        java.util.LinkedHashMap<String,Integer> targets=new java.util.LinkedHashMap<>();
        for (String key:selected) {
            Verdict v=org.gallery.answers.get(key);
            Photo p=org.gallery.inputs.get(key);
            if (p==null || v==null || !v.ready()) continue;
            Transfer.Item item=new Transfer.Item(p,v);
            batch.add(item);
            targets.merge(item.destination,1,Integer::sum);
            if (move && batch.size()==2000) break;
        }
        if (batch.isEmpty()) return;
        StringBuilder description=new StringBuilder(move?
                "원본이 아래 앨범으로 이동해요. 기존 위치에서는 사라집니다.":"원본은 그대로 두고 아래 앨범에 복사해요.");
        if (selected.size()>batch.size()) description.append("\n시스템 승인 한도에 맞춰 먼저 2,000장을 옮겨요.");
        description.append("\n\n");
        targets.forEach((k,n)->description.append(k).append("   ").append(count(n)).append("장\n"));
        description.append("\n같은 이름이 있거나 파일이 바뀌었으면 건너뜁니다.");
        modal=new AlertDialog.Builder(this)
                .setTitle(count(batch.size())+"장 "+(move?"이동":"복사")+"할까요?")
                .setMessage(description).setNegativeButton("취소",null)
                .setPositiveButton(move?"이동":"복사",(d,i)->{
                    if (!grant() || org.busy()) return;
                    if (!move || android.os.Environment.isExternalStorageManager()) { org.save(batch,move); return; }
                    List<Uri> uris=new ArrayList<>();
                    for (Transfer.Item it:batch) uris.add(it.source.uri);
                    try {
                        PendingIntent intent=MediaStore.createWriteRequest(getContentResolver(),uris);
                        awaiting.addAll(batch);
                        startIntentSenderForResult(intent.getIntentSender(),WRITE,null,0,0,0);
                    } catch (Exception e) {
                        awaiting.clear(); info("이동 권한을 요청할 수 없어요. 사진 권한을 확인해 주세요.");
                    }
                }).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request==DuplicatePanel.TRASH) {
            if (duplicatePanel!=null) duplicatePanel.finished(result==RESULT_OK);
            if (result==RESULT_OK && grant() && active) org.read(false);
            return;
        }
        if (request==UNDO) {
            List<Move> batch=undoing;
            undoing=null;
            if (result==RESULT_OK && batch!=null && grant()) org.undo(batch);
            else info("되돌리기를 취소했어요.");
            return;
        }
        if (request!=WRITE) return;
        List<Transfer.Item> batch=new ArrayList<>(awaiting);
        awaiting.clear();
        if (result==RESULT_OK && !batch.isEmpty() && grant()) org.save(batch,true);
        else info("이동하지 않았어요.");
    }
    private void setup() {
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true); scroll.setVerticalScrollBarEnabled(false);
        LinearLayout center=ui.col(); center.setGravity(Gravity.CENTER); ui.pad(center,20,18);
        LinearLayout page=ui.col(); page.setGravity(Gravity.CENTER_HORIZONTAL);
        ui.add(page,ui.art(R.drawable.hero),222,124,0,0,0);
        ui.add(page,ui.text("자동 정리 설정",25,INK,true),WRAP,WRAP,0,15,0);
        TextView about=ui.text(ART?"새 그림만 살펴보고 확실한 것만\n직접 정리해 둔 앨범으로 옮겨요.":
                "첫째, 둘째, 셋째와 함께 찍힌 사진을\nPictures/CatSort 아래에 나눠 담아요.",15,SUB,false);
        about.setGravity(Gravity.CENTER); about.setLineSpacing(ui.dp(4),1); ui.put(page,about,12);
        LinearLayout settings=ui.col(); settings.setBackground(ui.bg(WHITE,19)); ui.pad(settings,15,12);
        String scope=org.chosen.isEmpty()?"전체 사진":org.chosen.size()==1?Rules.title(org.chosen.iterator().next()):count(org.chosen.size())+"개 앨범";
        Button choose=ui.plain((ART?"참고 앨범   ":"사진 위치   ")+scope+"   ›",v->pick(null));
        choose.setGravity(Gravity.START|Gravity.CENTER_VERTICAL); ui.put(settings,choose,0);
        if (!ART) {
            android.widget.CheckBox include=new android.widget.CheckBox(this);
            include.setText("기존 사진도 자동 정리에 포함");
            include.setTextSize(14);include.setTextColor(INK);
            include.setChecked(org.prefs.getBoolean("setupOld",false));
            include.setOnCheckedChangeListener((b,checked)->org.prefs.edit().putBoolean("setupOld",checked).apply());
            ui.add(settings,include,MATCH,46,0,1,0);
        } else {
            TextView protect=ui.text("참고 앨범 원본은 그대로 둬요. 연결 전 그림은 ‘기존 그림 정리’로 따로 검사할 수 있어요.",14,SUB,false);
            ui.pad(protect,8,4); ui.put(settings,protect,0);
        }
        Button exclude=ui.plain(exclusionTitle()+"   ›",v->pick(null,true));
        exclude.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);ui.put(settings,exclude,2);
        Button schedule=ui.plain("정리 주기   "+Cadence.label(org.frequency())+"   ›",v->scheduleSettings());
        schedule.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);ui.put(settings,schedule,2);
        TextView notification=ui.text("정리가 끝나면 옮긴 수와 확인할 수를 알림으로 알려드려요.",13,SUB,false);
        ui.pad(notification,8,4); ui.put(settings,notification,1);
        ui.put(page,settings,19);
        TextView notice=ui.text("다른 앱이 저장한 사진을 자동으로 옮기려면 ‘모든 파일에 대한 접근’이 필요해요. 이 권한은 공유 저장소 전체에 적용되며, 이 앱은 갤러리 이미지만 처리해요.",14,SUB,false);
        notice.setLineSpacing(ui.dp(4),1); ui.put(page,notice,18);
        Button enable=ui.button(partial()?"모든 사진 접근 허용":android.os.Environment.isExternalStorageManager()?
                "자동 이동 시작":"자동 이동 권한 설정",true,v->requestAutomatic(org.prefs.getBoolean("setupOld",false)));
        enable.setTextSize(16);
        ui.add(page,enable,MATCH,54,0,20,0);
        Button only=ui.plain("자동 분류만 사용",v->{
            filter=CANDIDATES;
            begin(false,org.prefs.getBoolean("setupOld",false));
        });
        ui.add(page,only,MATCH,48,0,4,0);
        ui.add(center,page,Math.min(430,ui.width()-40),WRAP,0,0,0);
        scroll.addView(center,new ScrollView.LayoutParams(MATCH,WRAP));
        ui.fill(body,scroll);
    }

    private void requestAutomatic(boolean oldPhotos) {
        if (org.busy()) return;
        if (!SortJob.fullRead(this)) { ask(); return; }
        String scope=ART?"처음 연결한 뒤 갤러리에 추가한 그림":oldPhotos?"선택한 범위의 기존 사진과 새 사진":"처음 연결한 뒤 추가한 사진";
        modal=new AlertDialog.Builder(this).setTitle("확실한 사진만 자동으로 이동")
                .setMessage(scope+"을 자동으로 분류해요. 확실한 원본은 앨범으로 옮기고 애매한 것은 검토 목록에 남겨요.\n\n"+
                        "자동 이동을 켜면 앱을 닫아도 작동하며, 이동 기록에서 원래 앨범으로 되돌릴 수 있어요.\n\n"+
                        "‘모든 파일에 대한 접근’은 사진 외의 공유 파일에도 적용됩니다. 이 앱은 갤러리 이미지만 다루고 외부로 전송하지 않아요.")
                .setNegativeButton("취소",null)
                .setPositiveButton(android.os.Environment.isExternalStorageManager()?"시작":"권한 설정",(dialog,which)->{
                    if (android.os.Environment.isExternalStorageManager()) {
                        filter=Rules.CHECK;
                        begin(true,oldPhotos);
                        return;
                    }
                    org.prefs.edit().putBoolean("pendingAccess",true).putBoolean("pendingOld",oldPhotos).apply();
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:"+getPackageName())));
                    } catch (android.content.ActivityNotFoundException e) {
                        try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                        catch (android.content.ActivityNotFoundException missing) {
                            org.prefs.edit().remove("pendingAccess").apply();
                            info("설정에서 모든 파일 접근을 허용해 주세요.");
                        }
                    }
                }).show();
    }

    private void openHistory() {
        if (org.gallery==null || org.busy()) { info("정리가 끝나면 기록을 열 수 있어요."); return; }
        modal=new HistoryPanel(ui,thumbs,org.gallery,this::undo).open();
    }
    private void undo(List<Move> moves) {
        if (moves.isEmpty() || org.busy()) return;
        Move first=moves.get(0);
        String detail=moves.size()==1?first.name+"\n"+first.from+"\n\n":"각 사진의 원래 앨범으로 옮겨요.\n\n";
        modal=new AlertDialog.Builder(this).setTitle(count(moves.size())+"장 되돌릴까요?")
                .setMessage(detail+"되돌린 사진은 다음 자동 정리에서 제외해요. 파일이 바뀌었거나 같은 이름이 있으면 건너뜁니다.")
                .setNegativeButton("취소",null).setPositiveButton("되돌리기",(d,i)->{
                    if (android.os.Environment.isExternalStorageManager()) org.undo(moves);
                    else {
                        List<Uri> list=new ArrayList<>();
                        for (Move move:moves) if (move.current!=null) list.add(move.current.uri);
                        if (list.size()>2000) { info("한 번에 2,000장까지 승인할 수 있어요.");return; }
                        try {
                            PendingIntent intent=MediaStore.createWriteRequest(getContentResolver(),list);
                            undoing=new ArrayList<>(moves);
                            startIntentSenderForResult(intent.getIntentSender(),UNDO,null,0,0,0);
                        } catch (Exception e) { undoing=null; info("이동 권한을 확인해 주세요."); }
                    }
                }).show();
    }

    private void existingDialog() {
        if (org.busy() || org.gallery==null) { info("지금 진행 중인 정리가 끝나면 다시 눌러 주세요."); return; }
        Gallery g=org.gallery;
        if (org.configured() && !g.albums.keySet().containsAll(org.chosen)) {
            info("열 수 없는 참고 앨범이 있어요. 맨 위에 표시된 앨범의 체크를 풀거나 새 앨범을 골라 주세요.");
            pick(null); return;
        }
        if (!org.configured() || g.examples.isEmpty()) {
            info("참고 앨범과 사진 접근 권한을 먼저 확인해 주세요."); return;
        }
        if (g.remainingExisting==0) {
            info("참고 앨범 밖에 새로 검사할 기존 이미지가 없어요."); return;
        }
        boolean move=org.moving();
        String message="처음 연결하기 전부터 있던 이미지 "+count(g.remainingExisting)+"장을 살펴봐요. "+
                "참고 앨범 "+count(org.chosen.size())+"개 안의 원본과 이미 검사한 그림은 그대로 둡니다.\n\n"+
                (move?"‘분류 후 이동’을 고르면 확실한 그림만 해당 앨범으로 옮겨요. ‘분류만’은 원본 위치를 유지해요.":
                        "원본 위치를 유지하고 결과를 추천 목록에 표시해요.")+
                "\n\n애매한 그림은 ‘확인 필요’에 남아요. 정기 검사에서는 계속 새 그림만 확인해요.";
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle("기존 그림 정리")
                .setMessage(message).setNegativeButton("취소",null)
                .setPositiveButton(move?"분류 후 이동":"분류 시작",(d,i)->startExisting(g,move));
        if (move) builder.setNeutralButton("분류만",(d,i)->startExisting(g,false));
        modal=builder.show();
    }

    private void startExisting(Gallery snapshot,boolean move) {
        if (org.busy() || snapshot!=org.gallery || !grant()) {
            info("갤러리가 바뀌었어요. 다시 확인해 주세요."); return;
        }
        filter=move?Rules.CHECK:CANDIDATES;
        previousPosition=0; grid=null;
        org.sortExisting(move);
    }

    private void recheckDialog() {
        if (org.busy() || org.gallery==null) { info("지금 진행 중인 정리가 끝나면 다시 눌러 주세요."); return; }
        Gallery g=org.gallery;
        int amount=g.recheckable().size();
        if (amount==0) { info("다시 분류할 그림이 없어요."); return; }
        modal=new AlertDialog.Builder(this).setTitle("확인 필요 다시 분류")
                .setMessage("‘확인 필요’에 남은 "+count(amount)+"장을 지금의 참고 앨범과 예시로 다시 비교해요. 직접 지정한 그림은 그대로 둬요.\n\n"+
                        "지금은 옮기지 않고 결과만 바꿔요."+(org.moving()?" 새로 확실해진 그림 중 연결 후 추가된 것은 다음 정기 검사에서 옮겨요.":""))
                .setNegativeButton("취소",null).setPositiveButton("다시 분류",(d,i)->{
                    if (org.busy() || g!=org.gallery || !grant()) { info("갤러리가 바뀌었어요. 다시 확인해 주세요."); return; }
                    org.recheck();
                }).show();
    }
    private void checkNow() {
        if (org.busy()) { info("이미 정리하고 있어요."); return; }
        if (org.paused()) { info("‘다시 시작’을 누르면 대기 중인 사진을 정리해요."); return; }
        if (!org.enabled()) { info("앨범과 사진 접근 권한을 확인해 주세요."); return; }
        org.runNow();
    }
    private void scheduleSettings() {
        if (org.busy()) { info("정리가 끝난 뒤 주기를 바꿀 수 있어요."); return; }
        String[] names=new String[Cadence.CHOICES.length];
        int current=0;
        for (int i=0;i<names.length;i++) {
            names[i]=Cadence.choice(Cadence.CHOICES[i]);
            if (org.frequency()==Cadence.CHOICES[i]) current=i;
        }
        AlertDialog.Builder builder=new AlertDialog.Builder(this).setTitle("자동 정리 주기")
                .setSingleChoiceItems(names,current,(dialog,index)->{
                    dialog.dismiss();
                    if (org.busy()) { info("정리가 끝난 뒤 다시 선택해 주세요."); return; }
                    org.frequency(Cadence.CHOICES[index]);
                    info(Cadence.label(org.frequency())+" 정리하도록 설정했어요.");
                }).setNegativeButton("닫기",null);
        if (org.started()) builder.setNeutralButton("알림 설정",(d,i)->noticeSettings());
        modal=builder.show();
    }

    private void accelerationDialog() {
        if (org.busy()) { info("정리가 끝난 뒤 가속을 시험할 수 있어요."); return; }
        String report=Acceleration.report(this);
        String note="사진을 사용하지 않고 모델 두 개를 시험해요. CPU와 계산 결과가 비슷하고 5% 이상 빠른 모델에만 가속을 적용해요."+
                "\n\nNNAPI로 NPU·GPU 가속을 요청해요. 실제로 어느 칩을 썼는지는 구분할 수 없어요. 오류가 나면 CPU로 돌아와요.";
        AlertDialog.Builder builder=new AlertDialog.Builder(this)
                .setTitle("NPU 가속  ·  "+Acceleration.status(this))
                .setMessage(report.isEmpty()?note:report+"\n\n"+note)
                .setNegativeButton("닫기",null)
                .setPositiveButton(report.isEmpty()?"시험 후 적용":"다시 시험",(d,i)->{
                    if (org.busy()) { info("현재 정리가 끝나면 다시 눌러 주세요."); return; }
                    org.testAcceleration();
                });
        if (!Acceleration.status(this).equals("CPU")) builder.setNeutralButton("CPU만 사용",(d,i)->{
            if (!org.busy()) { Acceleration.disable(this); info("CPU로 분류하도록 설정했어요."); }
        });
        modal=builder.show();
    }

    private void preferences() {
        String select=ART?"참고 앨범 변경":"검사할 앨범 변경";
        String permissions=partial()?"접근할 사진 다시 선택":"사진 접근 권한";
        String frequency="정리 주기  ·  "+Cadence.label(org.frequency());
        String notices=SortNotice.permitted(this)?"정리 알림  ·  켜짐":"정리 알림  ·  꺼짐";
        ArrayList<String> options=new ArrayList<>();
        options.add(select);
        String exclude=exclusionTitle();
        options.add(exclude);
        if (org.started() && org.gallery!=null) options.add("중복 이미지 정리");
        if (org.started() && org.gallery!=null) options.add("분류 예시 관리");
        options.add(frequency);
        String acceleration="NPU 가속  ·  "+Acceleration.status(this);
        if (org.started()) options.add(acceleration);
        if (org.started()) {
            options.add("기존 그림 정리");
            options.add("확인 필요 다시 분류");
            options.add(notices);
            options.add(org.paused()?"자동 정리 다시 시작":"자동 정리 일시 정지");
            options.add(org.moving()?"자동 이동 끄기":"자동 이동 설정");
            if (!ART) options.add(org.oldPhotos()?"새 사진만 정리":"기존 사진도 정리");
            if (!org.paused()) options.add("지금 정리");
        }
        options.add(permissions); options.add("사용 방법과 개인정보");
        modal=new AlertDialog.Builder(this).setTitle(getString(R.string.app_name)+" 설정")
                .setItems(options.toArray(new String[0]),(d,i)->{
                    String option=options.get(i);
                    if (option.equals("자동 정리 일시 정지")) { org.pause(); return; }
                    if (option.equals(permissions)) { if (partial()) ask(); else settings(); return; }
                    if (option.equals(notices)) { noticeSettings(); return; }
                    if (option.equals(acceleration)) { accelerationDialog(); return; }
                    if (option.equals(frequency)) { scheduleSettings(); return; }
                    if (option.equals("확인 필요 다시 분류")) { recheckDialog(); return; }
                    if (option.equals("기존 그림 정리")) { existingDialog(); return; }
                    if (option.equals("사용 방법과 개인정보")) { about(); return; }
                    if (org.busy()) { info("처리 중인 작업이 끝나면 변경할 수 있어요."); return; }
                    if (option.equals(select)) pick(null);
                    else if (option.equals(exclude)) pick(null,true);
                    else if (option.equals("중복 이미지 정리")) {
                        if (org.gallery!=null) {
                            duplicatePanel=new DuplicatePanel(ui,thumbs,org);
                            DuplicatePanel panel=duplicatePanel;
                            modal=panel.open(()->{
                                if (duplicatePanel==panel) {duplicatePanel=null;modal=null;}
                            });
                        }
                    }
                    else if (option.equals("분류 예시 관리")) {
                        if (org.gallery!=null) modal=new ExamplePanel(ui,thumbs,org).open();
                    }
                    else if (option.equals("자동 정리 다시 시작")) org.resume();
                    else if (option.equals("자동 이동 설정")) requestAutomatic(org.oldPhotos());
                    else if (option.equals("자동 이동 끄기")) {
                        filter=CANDIDATES;
                        org.prefs.edit().putBoolean("move",false).apply(); org.read(false);
                        info("자동 이동을 껐어요. 모든 파일 접근은 기기 설정에서 해제할 수 있어요.");
                    } else if (option.equals("기존 사진도 정리")) {
                        modal=new AlertDialog.Builder(this).setTitle("기존 사진도 포함할까요?")
                                .setMessage("선택한 앨범에서 이미 저장되어 있던 사진도 살펴봐요."+
                                        (org.moving()?" 확실한 사진은 바로 이동합니다.":""))
                                .setNegativeButton("취소",null).setPositiveButton("포함",(dd,index)->org.activate(org.moving(),true)).show();
                    } else if (option.equals("새 사진만 정리")) org.activate(org.moving(),false);
                    else checkNow();
                }).setNegativeButton("닫기",null).show();
    }
    private void about() {
        String note=ART?"작품·캐릭터별로 나눠둔 앨범마다 최근 그림과 이전 그림을 최대 128장씩 참고해요. 자동 정리는 연결 후 추가된 그림만 살펴봐요. ‘기존 그림 정리’를 누르면 연결 전의 미분류 이미지도 한 번에 검사해요. 참고 앨범의 원본은 그대로 둬요.\n\nCCIP · SigLIP 2":
                "선택하신 위치에서 첫째, 둘째, 셋째와 함께 찍힌 사진을 구분해요. Pictures/CatSort 아래 이름별로 정리해요. ‘기존 사진도 정리’를 켜면 연결 전 사진도 포함해요.\n\nYOLOX Nano · DINOv2 Small";
        modal=new AlertDialog.Builder(this).setTitle("이 기기에서만 분석해요")
                .setMessage(note+" · ONNX Runtime\n\n사진과 분석 기록을 외부로 보내지 않아요. 기기에 없는 클라우드 사진은 볼 수 없어요.\n\n"+
                        "기본은 하루 4번이에요. 정리 주기를 바꾸거나 ‘지금 정리’를 누를 수 있어요. 절전이나 백그라운드 제한으로 늦어질 수 있어요. 새 결과가 있을 때만 알림을 보내요.\n\n"+
                        "자동 이동에는 모든 파일에 대한 접근이 필요해요. 이 권한을 끄면 분류만 계속해요.\n\n"+
                        "‘확인 필요’와 ‘제외’에서 한 장을 길게 누른 뒤 다른 사진을 눌러 함께 지정할 수 있어요. ‘정리 제외 앨범’은 자동·수동 검사 모두에서 빼요. 기기에서 파일이 바뀌면 되돌리기를 제한합니다. 복사할 때는 시스템이 위치 정보를 생략할 수 있어요.")
                .setPositiveButton("닫기",null).show();
    }
    private void info(String message) {Toast.makeText(this,message,Toast.LENGTH_LONG).show();}
}
