package app.illustsort;

import android.Manifest;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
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
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.R.attr;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.badge.BadgeDrawable;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.navigation.NavigationBarView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.snackbar.Snackbar;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static app.illustsort.Ui.*;

public final class MainActivity extends AppCompatActivity implements Organizer.Listener {
    private static final int HOME=R.id.tab_home, REVIEW=R.id.tab_review, HISTORY=R.id.tab_history;
    private static final int ASK=11, WRITE=12, UNDO=13, NOTIFY=14;
    private static final String CANDIDATES="*";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ReviewSelection picks=new ReviewSelection();
    private final Set<String> selected=picks.transfers;
    private final OnBackPressedCallback back=new OnBackPressedCallback(false) {
        @Override public void handleOnBackPressed() { if (picks.grouping()) cancelSelection(); else showTab(HOME); }
    };
    private final List<Photo> visible=new ArrayList<>();
    private final Map<String,Integer> counts=new HashMap<>();
    private final List<Transfer.Item> awaiting=new ArrayList<>();
    private List<Move> undoing;
    private final Photos adapter=new Photos();
    private final Runnable refresh=this::onMediaChanged;
    private void onMediaChanged() {
        if (active && grant() && !permissionOpen && awaiting.isEmpty() && !modalOpen()) {
            org.read(org.live() && !org.calm());
        }
    }
    private final ContentObserver observer=new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) {
            main.removeCallbacks(refresh);
            main.postDelayed(refresh,1200);
        }
    };
    private LinearLayout root,body,actions,transferBar;
    private View groupBar;
    private BottomNavigationView nav;
    private AppBarLayout top;
    private MaterialToolbar reviewBar;
    private Button primary,runNow;
    private LinearProgressIndicator progress;
    private TextView summaryMain,summarySub,selectionCount;
    private Ui ui;
    private Thumbs thumbs;
    private Organizer org;
    private RecyclerView grid;
    private Dialog modal;
    /** The review pass. An album list or a full-screen picture opens above it as the modal. */
    private ReviewSheet review;
    private DuplicatePanel duplicatePanel;
    private String filter=CANDIDATES;
    private boolean active,observing,permissionOpen,everAsked,compact,dashboard;
    private int tab=HOME,bottomInset,previousPosition,previousOffset;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ui=new Ui(this);
        thumbs=new Thumbs(this);
        org=Organizer.get(this);
        everAsked=org.prefs.getBoolean("asked",false);
        EdgeToEdge.enable(this);
        getWindow().setNavigationBarContrastEnforced(false);
        root=ui.col();
        root.setBackgroundColor(PAPER);
        root.setOnApplyWindowInsetsListener((v,i)->{
            Insets bar=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(bar.left,bar.top,bar.right,v.getPaddingBottom());
            bottomInset=bar.bottom; fitBottom();
            return i;
        });
        body=ui.col();
        ui.fill(root,body);
        nav=new BottomNavigationView(this);
        nav.getMenu().add(0,HOME,0,"홈").setIcon(R.drawable.nav_home);
        nav.getMenu().add(0,REVIEW,1,"검토").setIcon(R.drawable.nav_review);
        nav.getMenu().add(0,HISTORY,2,"이동 기록").setIcon(R.drawable.ic_history);
        nav.setLabelVisibilityMode(NavigationBarView.LABEL_VISIBILITY_LABELED);
        nav.setVisibility(View.GONE);
        nav.setOnItemSelectedListener(item->{ showTab(item.getItemId()); return true; });
        ui.put(root,nav,0);
        setContentView(root);
        getOnBackPressedDispatcher().addCallback(this,back);
        if (org.moving()) filter=Rules.CHECK;
        if (saved!=null) { filter=saved.getString("filter",CANDIDATES); tab=saved.getInt("tab",HOME); }
        if (nav.getMenu().findItem(tab)==null) tab=HOME; // Saved by another version.
        if (saved==null) handleNotice(getIntent());
        draw();
    }

    private void handleNotice(Intent intent) {
        if (intent==null || !SortNotice.ACTION.equals(intent.getAction())) return;
        String target=intent.getStringExtra(SortNotice.TARGET);
        picks.group.clear();
        tab=BatchSummary.HISTORY.equals(target)?HISTORY:REVIEW;
        filter=BatchSummary.CANDIDATES.equals(target)?CANDIDATES:Rules.CHECK;
        previousPosition=0;
        grid=null;
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (SortNotice.ACTION.equals(intent.getAction())) {
            closeModals();
            handleNotice(intent);
            if (active && grant() && !org.busy()) org.read(false);
        }
    }
    @Override protected void onResume() {
        super.onResume();
        askForNotices();
    }
    /**
     * Settings can open in a pop-up or split window, where this screen stays visible and onStart does not run again.
     * Without this it would keep asking for access that was just granted.
     */
    @Override public void onTopResumedActivityChanged(boolean top) {
        super.onTopResumedActivityChanged(top);
        if (top && active && grant() && !permissionOpen && org.gallery==null && !org.busy()) reconnect();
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
        main.post(()->{
            askForNotices();
            // The Android prompt comes first. Its answer opens the guide.
            if (!permissionOpen) batteryGuide("batteryFirst");
        });
    }
    /** Shown over a run that already started, so the answer never holds it up. */
    private void batteryGuide(String occasion) {
        if (!active || isFinishing() || modalOpen()
                || !Battery.offer(Battery.exempt(this),org.prefs.getBoolean(occasion,false))) return;
        org.prefs.edit().putBoolean(occasion,true).apply();
        modal=new MaterialAlertDialogBuilder(this).setTitle("화면을 꺼도 계속 정리할까요?")
                .setMessage("처음 분석하거나 그림이 많으면 오래 걸릴 수 있어요. 배터리 최적화를 끄면 화면을 끄거나 다른 앱을 쓰는 동안에도 이어서 할 수 있어요.\n\n"+
                        "그동안 배터리를 더 써요. 정리가 끝나면 ‘설정 → 배터리 최적화’에서 다시 켤 수 있어요.\n\n"+
                        "휴대폰의 절전 설정에 따라 멈출 수도 있어요. 지금까지의 결과는 저장돼요.")
                .setNegativeButton("나중에",null)
                .setPositiveButton("배터리 최적화 끄기",(d,i)->batterySettings()).show();
    }
    private void modelNotice() {
        if (!org.prefs.getBoolean("modelNotice",false) || modalOpen()) return;
        boolean stopped=org.prefs.getBoolean("moveStopped",false);
        modal=new MaterialAlertDialogBuilder(this).setTitle("새 모델로 바뀌었어요")
                .setMessage("참고 앨범의 예시와 새 그림을 새 모델로 다시 읽어요. 그림이 많으면 오래 걸릴 수 있어요. 직접 지정한 내용과 이동 기록은 그대로예요."+
                        (stopped?"\n\n자동 이동은 꺼 두었어요. 추천 결과를 본 뒤 ‘설정 → 자동 이동 설정’에서 다시 켜 주세요.":""))
                .setPositiveButton("확인",(d,i)->org.prefs.edit().remove("modelNotice").remove("moveStopped").apply()).show();
    }
    private void batterySettings() {
        if (!Battery.open(this)) info("휴대폰 설정의 배터리 메뉴에서 바꿔 주세요.");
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
        if (modal!=null && modal.isShowing()) modal.dismiss();
        draw();
        if (review!=null && review.showing()) review.show();
    }
    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b); b.putString("filter",filter); b.putInt("tab",tab);
    }
    @Override protected void onStart() {
        super.onStart();
        active=true;
        org.attach(this);
        modelNotice();
        if (!permissionOpen && awaiting.isEmpty() && undoing==null) reconnect();
    }
    @Override protected void onStop() {
        active=false;
        main.removeCallbacks(refresh);
        if (observing) { getContentResolver().unregisterContentObserver(observer); observing=false; }
        org.detach(this);
        super.onStop();
    }
    @Override protected void onDestroy() {
        closeModals();
        thumbs.close();
        super.onDestroy();
    }
    private AlbumPicker albumPicker;
    private boolean modalOpen() { return modal!=null && modal.isShowing() || review!=null && review.showing(); }
    private void closeModals() {
        if (modal!=null && modal.isShowing()) modal.dismiss();
        if (review!=null) review.cancel();
    }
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
            if (org.started()) batteryGuide("batteryFirst");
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
            closeModals();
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
        if (!org.busy()) org.read(SortJob.due(this) && !org.calm());
        else state(true);
    }

    @Override public boolean free() {
        return active && !modalOpen() && picks.current().isEmpty() && picks.transfers.isEmpty() && awaiting.isEmpty() && undoing==null;
    }
    @Override public void state(boolean rebuild) {
        if (!active || isFinishing() || isDestroyed()) return;
        if (org.phase==Organizer.Phase.SCANNING || org.phase==Organizer.Phase.LEARNING
                || org.phase==Organizer.Phase.SAVING || org.phase==Organizer.Phase.TESTING)
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (rebuild || !dashboard) {
            if (org.afterTransfer) { picks.clear(); org.afterTransfer=false; }
            if (!org.message.isEmpty()) {
                info(org.message); org.message="";
            }
            draw();
            if (review!=null) review.refresh();
            if (org.showAcceleration && !org.busy() && !modalOpen()) {
                org.showAcceleration=false;
                accelerationDialog();
            }
        } else updateProgress();
        if (albumPicker!=null) albumPicker.refreshExamples();
    }

    private void draw() {
        if (grid!=null && grid.getChildCount()>0) {
            View first=grid.getChildAt(0);
            previousPosition=Math.max(0,grid.getChildAdapterPosition(first));
            previousOffset=first.getTop()-grid.getPaddingTop();
        }
        body.removeAllViews(); body.setGravity(Gravity.NO_GRAVITY);
        grid=null; top=null; reviewBar=null; actions=null; transferBar=null; groupBar=null; selectionCount=null;
        progress=null; summaryMain=null; summarySub=null; primary=null; runNow=null;
        compact=ui.height()<525;
        dashboard=grant() && org.gallery!=null && org.configured() && org.started();
        if (dashboard) {
            collect();
            if (tab==REVIEW) results(); else if (tab==HISTORY) history(); else home();
            if (actions==null) updateNavigation(true);
            updateBack();
            return;
        }
        updateNavigation(false);
        updateBack();
        body.addView(brand());
        if (!grant()) { welcome(false); return; }
        if (org.gallery==null) {
            LinearLayout body=ui.col(); body.setGravity(Gravity.CENTER); ui.fill(this.body,body);
            if (org.busy()) {
                ui.add(body,new ProgressBar(this),48,48,0,0,0);
                ui.add(body,ui.text("갤러리를 불러오고 있어요",15,SUB,false),WRAP,WRAP,0,18,0);
            } else {
                ui.add(body,ui.text("갤러리를 열지 못했어요",18,INK,true),WRAP,WRAP,0,0,0);
                if (org.problem!=null) {
                    TextView code=ui.text("오류 코드\n"+org.problem,13,SUB,false);
                    code.setGravity(Gravity.CENTER); code.setTextIsSelectable(true);
                    ui.add(body,code,WRAP,WRAP,0,12,0);
                }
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
        LinearLayout box=ui.col(); box.setBackground(ui.bg(CARD,20));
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
        if (denied) {
            TextView state=ui.text("권한 상태  ·  사진 "+yes(allowed(readPermission()))+"  ·  일부 사진 "+yes(partial())+
                    "  ·  모든 파일 "+yes(android.os.Environment.isExternalStorageManager()),12,SUB,false);
            state.setGravity(Gravity.CENTER); ui.put(page,state,10);
        }
        ui.add(center,page,Math.min(430,ui.width()-40),WRAP,0,0,0);
        scroll.addView(center, new ScrollView.LayoutParams(MATCH,WRAP));
        ui.fill(body,scroll);
    }
    private static String yes(boolean on) { return on?"허용":"없음"; }
    private void benefit(LinearLayout box,String number,String text,int margin) {
        LinearLayout item=ui.row();
        TextView num=ui.text(number,13,ON_SOFT,true); num.setGravity(Gravity.CENTER); num.setBackground(ui.bg(SOFT,13));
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

    private MaterialToolbar toolbar(String title) {
        MaterialToolbar bar=new MaterialToolbar(this);
        bar.setTitle(title);
        return bar;
    }
    private void action(MaterialToolbar bar,int icon,String title,Runnable run) {
        bar.getMenu().add(title).setIcon(icon).setOnMenuItemClickListener(item->{run.run();return true;})
                .setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM);
    }
    private MaterialToolbar brand() {
        MaterialToolbar bar=toolbar(getString(R.string.app_name));
        LayerDrawable logo=new LayerDrawable(new Drawable[]{AppCompatResources.getDrawable(this,R.drawable.icon)});
        logo.setLayerSize(0,ui.dp(32),ui.dp(32)); logo.setLayerInsetEnd(0,ui.dp(12));
        bar.setLogo(logo);
        if (grant()) action(bar,R.drawable.ic_settings,partial()?"설정, 사진 일부만 허용됨":"설정",this::preferences);
        return bar;
    }

    private void showTab(int next) {
        if (tab==next) return;
        picks.group.clear();
        tab=next;
        draw();
    }
    private void showResults(String key) {
        filter=key; previousPosition=0; previousOffset=0; grid=null;
        if (tab==REVIEW) draw(); else showTab(REVIEW);
    }
    private void updateNavigation(boolean visible) {
        nav.setVisibility(visible?View.VISIBLE:View.GONE);
        int review=visible?n(Rules.CHECK):0;
        if (review>0) {
            BadgeDrawable badge=nav.getOrCreateBadge(REVIEW);
            badge.setMaxCharacterCount(4); badge.setNumber(review);
        } else nav.removeBadge(REVIEW);
        nav.getMenu().findItem(tab).setChecked(true);
        fitBottom();
    }
    /** The navigation bar pads itself. Without it, the last view has to clear the system bar. */
    private void fitBottom() {
        // Whatever sits at the bottom also colours the area behind the system navigation.
        int inset=nav.getVisibility()==View.VISIBLE?0:bottomInset;
        boolean bar=actions!=null && actions.getVisibility()==View.VISIBLE;
        if (actions!=null) ui.pad(actions,16,8);
        if (bar) actions.setPadding(actions.getPaddingLeft(),actions.getPaddingTop(),actions.getPaddingRight(),
                actions.getPaddingBottom()+inset);
        root.setPadding(root.getPaddingLeft(),root.getPaddingTop(),root.getPaddingRight(),bar?0:inset);
    }

    private void home() {
        body.addView(brand());
        ScrollView scroll=new ScrollView(this); scroll.setVerticalScrollBarEnabled(false);
        LinearLayout center=ui.col(); center.setGravity(Gravity.CENTER_HORIZONTAL); ui.pad(center,ui.margin(),8);
        LinearLayout page=ui.col();
        ui.add(center,page,Math.min(640,ui.width()-2*ui.margin()),WRAP,0,0,0);

        MaterialCardView status=new MaterialCardView(this,null,attr.materialCardViewFilledStyle);
        status.setCardBackgroundColor(HERO);
        LinearLayout copy=ui.col(); copy.setPadding(ui.dp(16),ui.dp(20),ui.dp(16),ui.dp(8));
        summaryMain=ui.text("",24,ON_HERO,false); summarySub=ui.text("",14,ON_HERO,false);
        ui.put(copy,summaryMain,0); ui.put(copy,summarySub,8);
        progress=new LinearProgressIndicator(this); ui.put(copy,progress,16);
        LinearLayout buttons=ui.row(); buttons.setGravity(Gravity.END);
        primary=ui.plain("일시 정지",v->{
            if (org.oneTime()) org.stopOneTime();
            else if (org.busy()) org.pause();
            else if (org.paused()) org.resume();
            else if (!org.moving()) requestAutomatic(org.oldPhotos());
            else org.pause();
        });
        ui.add(buttons,primary,WRAP,48,0,0,0);
        runNow=ui.button("지금 정리",true,v->checkNow());
        ui.add(buttons,runNow,WRAP,48,8,0,0);
        ui.put(copy,buttons,16);
        status.addView(copy); ui.put(page,status,0);

        MaterialCardView card=new MaterialCardView(this,null,attr.materialCardViewFilledStyle);
        card.setCardBackgroundColor(CARD);
        LinearLayout items=ui.col(); ui.pad(items,0,8);
        int review=n(Rules.CHECK),ready=n(CANDIDATES);
        ui.put(items,ui.item(R.drawable.ic_review,"확인 필요",review==0?"확인할 그림이 없어요":count(review)+"장의 앨범을 골라 주세요",
                v->showResults(Rules.CHECK)),0);
        if (ready>0 || !org.moving())
            ui.put(items,ui.item(R.drawable.ic_suggested,org.moving()?"추천·직접 지정":"추천",
                    ready==0?"아직 추천한 그림이 없어요":count(ready)+"장을 옮기거나 복사할 수 있어요",v->showResults(CANDIDATES)),0);
        ui.put(items,ui.item(R.drawable.ic_schedule,"정리 주기",
                Cadence.label(org.frequency())+"  ·  "+(SortNotice.permitted(this)?"알림 켜짐":"알림 꺼짐"),v->scheduleSettings()),0);
        String target=org.chosen.isEmpty()?"전체 사진":org.chosen.size()==1?
                Rules.title(org.chosen.iterator().next()):count(org.chosen.size())+"개 앨범";
        ui.put(items,ui.item(R.drawable.ic_albums,ART?"참고 앨범":"사진 위치",target,v->pick(null)),0);
        int old=org.gallery.remainingExisting;
        ui.put(items,ui.item(R.drawable.ic_existing,"기존 그림 정리",
                old==0?"새로 검사할 기존 그림이 없어요":"연결 전부터 있던 그림 "+count(old)+"장",v->existingDialog()),0);
        card.addView(items); ui.put(page,card,16);
        scroll.addView(center,new ScrollView.LayoutParams(MATCH,WRAP));
        ui.fill(body,scroll);
        updateProgress();
    }

    private void history() {
        body.addView(toolbar(org.gallery.moves.isEmpty()?"이동 기록":"이동 기록 "+count(org.gallery.moves.size())));
        LinearLayout page=ui.col();
        ui.fill(body,page);
        new HistoryPanel(ui,thumbs,org.gallery,this::undo).show(page);
    }

    private void results() {
        CoordinatorLayout frame=new CoordinatorLayout(this);
        top=new AppBarLayout(this);
        top.setBackgroundColor(PAPER); top.setLiftOnScrollColor(ColorStateList.valueOf(PAPER));
        reviewBar=toolbar("검토");
        top.addView(reviewBar,new AppBarLayout.LayoutParams(MATCH,WRAP));
        progress=new LinearProgressIndicator(this);
        top.addView(progress,new AppBarLayout.LayoutParams(MATCH,WRAP));
        if (!org.gallery.answers.isEmpty()) top.addView(chips(),new AppBarLayout.LayoutParams(MATCH,WRAP));
        frame.addView(top,new CoordinatorLayout.LayoutParams(MATCH,WRAP));
        CoordinatorLayout.LayoutParams below=new CoordinatorLayout.LayoutParams(MATCH,MATCH);
        below.setBehavior(new AppBarLayout.ScrollingViewBehavior());
        if (visible.isEmpty()) frame.addView(emptyState(),below);
        else {
            grid=new RecyclerView(this);
            GridLayoutManager rows=new GridLayoutManager(this,ui.columns());
            grid.setLayoutManager(rows); grid.setAdapter(adapter); grid.setItemAnimator(null);
            grid.setClipToPadding(false); ui.pad(grid,ui.margin()-6,2);
            frame.addView(grid,below);
            if (previousPosition>0 || previousOffset!=0)
                rows.scrollToPositionWithOffset(Math.min(previousPosition,visible.size()-1),previousOffset);
        }
        ui.fill(body,frame);

        actions=ui.col(); actions.setBackgroundColor(ui.color(attr.colorSurfaceContainerHigh)); ui.pad(actions,16,8);
        transferBar=ui.row();
        selectionCount=ui.line("",16,INK,false);
        ui.add(transferBar,ui.icon(R.drawable.ic_close,"선택 모두 해제",v->cancelSelection()),48,48,0,0,0);
        ui.add(transferBar,selectionCount,0,WRAP,4,0,1);
        ui.add(transferBar,ui.button("복사",false,v->confirm(false)),WRAP,48,8,0,0);
        ui.add(transferBar,ui.button("이동",true,v->confirm(true)),WRAP,48,8,0,0);
        ui.put(actions,transferBar,0);
        MaterialButton assign=ui.button("앨범 지정",true,v->pick(this::assignGroup,false,selectedGroup()));
        assign.setIconResource(R.drawable.ic_folder); assign.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        groupBar=assign;
        ui.put(actions,assign,0);
        ui.put(body,actions,0);
        updateProgress();
    }

    private void updateProgress() {
        if (!dashboard || org.gallery==null) return;
        boolean busy=org.busy();
        if (progress!=null) {
            progress.setVisibility(busy?View.VISIBLE:View.GONE);
            if (busy) {
                if (progress.isIndeterminate()!=(org.total==0)) {
                    // The indicator only accepts a mode change while hidden.
                    progress.setVisibility(View.INVISIBLE);
                    progress.setIndeterminate(org.total==0);
                    progress.setVisibility(View.VISIBLE);
                }
                progress.setMax(Math.max(1,org.total)); progress.setProgressCompat(org.step,false);
            }
        }
        if (summaryMain!=null) updateStatus(busy);
        if (actions!=null) selection();
    }
    private String phase() {
        if (org.phase==Organizer.Phase.TESTING && org.test!=null) return org.test.title();
        return RunText.title(org.phase,org.rechecking(),org.sortingExisting());
    }
    private void updateStatus(boolean busy) {
        if (busy) {
            boolean canStop=org.oneTime() || org.phase==Organizer.Phase.LEARNING || org.phase==Organizer.Phase.SCANNING;
            summaryMain.setText(phase());
            summarySub.setText(org.phase==Organizer.Phase.TESTING && org.test!=null?
                    org.test.detail(android.os.SystemClock.elapsedRealtime()):RunText.amount(org.step,org.total));
            primary.setText(org.oneTime()?"멈추기":canStop?"일시 정지":"처리 중");
            primary.setEnabled(canStop); runNow.setVisibility(View.GONE);
        } else {
            int left=org.gallery.inputs.size()-org.gallery.answers.size();
            String headline=org.paused()?"자동 정리 일시 정지":org.moving()?"자동 이동 켜짐":"자동 분류 켜짐";
            if (ART && org.gallery.examples.isEmpty()) headline="참고 앨범 확인";
            summaryMain.setText(headline);
            String examples=org.examplesText();
            summarySub.setText((org.moving()?"이동 "+count(org.gallery.moves.size())+"장":"추천 "+count(n(CANDIDATES))+"장")+
                    "  ·  검토 "+count(n(Rules.CHECK))+"장"+(left>0?"  ·  대기 "+count(left)+"장":"")+
                    (examples.isEmpty()?"":"\n"+examples));
            primary.setText(org.paused()?"다시 시작":org.moving()?"일시 정지":"이동 설정");
            primary.setEnabled(true); runNow.setVisibility(org.paused()?View.GONE:View.VISIBLE);
        }
    }
    private View chips() {
        HorizontalScrollView scroller=new HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false); scroller.setClipToPadding(false);
        ui.pad(scroller,ui.margin(),0);
        ChipGroup bar=new ChipGroup(this); bar.setSingleLine(true); bar.setSingleSelection(true); bar.setSelectionRequired(true);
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
        return scroller;
    }
    private void chip(ChipGroup bar,String title,String key) {
        Chip chip=new Chip(this);
        chip.setId(View.generateViewId()); chip.setSaveEnabled(false);
        chip.setText(title+" "+count(n(key))); chip.setMaxWidth(ui.dp(210));
        bar.addView(chip);
        chip.setChecked(filter.equals(key));
        chip.setOnClickListener(v->{ if (!filter.equals(key)) { picks.group.clear(); showResults(key); } });
        if (filter.equals(key)) chip.post(()->{
            if (bar.getParent() instanceof HorizontalScrollView scroll)
                scroll.scrollTo(Math.max(0,chip.getRight()-scroll.getWidth()+ui.dp(2*ui.margin())),0);
        });
    }

    private View emptyState() {
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true);
        LinearLayout empty=ui.col(); ui.pad(empty,ui.margin(),16); empty.setGravity(Gravity.CENTER);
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
            detail="정해진 주기에 맞춰 한 번에 정리해요.\n바로 확인하려면 홈에서 ‘지금 정리’를 누르세요.";
        } else if (org.moving() && filter.equals(Rules.CHECK)) {
            title=org.gallery.moves.isEmpty()?(ART?"새 그림을 기다리고 있어요":"새 사진을 기다리고 있어요"):"확인할 사진이 없어요";
            detail=ART?"평소에는 새 그림만 정리해요.\n예전 그림은 홈에서 ‘기존 그림 정리’를 눌러 주세요.":
                    "사진에서 세 아이를 자동으로 찾아요.\n옮긴 사진은 이동 기록에서 볼 수 있어요.";
        } else if (initial) {
            title="자동 분류를 준비했어요"; detail="새 사진을 자동으로 분류하고 추천해요.\n자동 이동은 홈에서 켤 수 있어요.";
        } else if (filter.equals(CANDIDATES) && n(Rules.CHECK)>0) {
            title="확인이 필요한 사진이 있어요"; detail="‘확인 필요’에서 앨범을 직접 골라 주세요.";
        } else {
            title="이 목록은 비어 있어요"; detail="새 사진이 들어오면 다시 확인해 주세요.";
        }
        TextView note=ui.text(detail,14,SUB,false);note.setGravity(Gravity.CENTER); note.setLineSpacing(ui.dp(4),1f);
        ui.add(empty,ui.text(title,18,INK,true),WRAP,WRAP,0,compact?0:10,0);
        ui.put(empty,note,9);
        scroll.addView(empty,new ScrollView.LayoutParams(MATCH,WRAP));
        return scroll;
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
        if (actions==null) { updateBack(); return; }
        adapter.notifyDataSetChanged();
        selection();
    }

    /** Back leaves a selection first, then returns to the home tab. */
    private void updateBack() { back.setEnabled(dashboard && (picks.grouping() || tab!=HOME)); }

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
        boolean busy=org.busy(), group=picks.grouping() && !busy;
        int total=picks.current().size();
        reviewBar.getMenu().clear();
        reviewBar.setTitle(group?count(total)+"장 선택":"검토");
        if (group) {
            reviewBar.setNavigationIcon(R.drawable.ic_close);
            reviewBar.setNavigationContentDescription("선택 취소");
            reviewBar.setNavigationOnClickListener(v->cancelSelection());
        } else reviewBar.setNavigationIcon(null);
        if (group || !busy && !visible.isEmpty() && !ReviewSelection.reviewTab(filter))
            action(reviewBar,R.drawable.ic_select_all,allSelected()?"모두 해제":"모두 선택",this::toggleAll);
        actions.setVisibility(!busy && total>0?View.VISIBLE:View.GONE);
        groupBar.setVisibility(group?View.VISIBLE:View.GONE);
        transferBar.setVisibility(group?View.GONE:View.VISIBLE);
        selectionCount.setText(getString(R.string.selected_count,count(total)));
        // The header scrolls away with the photos, except while it shows progress or a selection.
        boolean fixed=busy || group || grid==null;
        for (int i=0;i<top.getChildCount();i++) {
            AppBarLayout.LayoutParams p=(AppBarLayout.LayoutParams)top.getChildAt(i).getLayoutParams();
            p.setScrollFlags(fixed?0:AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL|AppBarLayout.LayoutParams.SCROLL_FLAG_ENTER_ALWAYS);
            top.getChildAt(i).setLayoutParams(p);
        }
        if (fixed) top.setExpanded(true,false);
        updateNavigation(!group);
        updateBack();
    }

    private static final class Cell extends RecyclerView.ViewHolder {
        final ImageView image; final TextView title,reason; final MaterialCheckBox tick; final MaterialCardView card;
        Cell(View frame,MaterialCardView card,ImageView image,MaterialCheckBox tick,TextView title,TextView reason) {
            super(frame); this.card=card; this.image=image; this.tick=tick; this.title=title; this.reason=reason;
        }
    }
    private final class Photos extends RecyclerView.Adapter<Cell> {
        @Override public int getItemCount() {return visible.size();}
        @Override public Cell onCreateViewHolder(ViewGroup parent,int type) {
            FrameLayout frame=new FrameLayout(MainActivity.this); ui.pad(frame,6,6);
            frame.setLayoutParams(new RecyclerView.LayoutParams(MATCH,WRAP));
            MaterialCardView card=new MaterialCardView(MainActivity.this,null,attr.materialCardViewOutlinedStyle);
            card.setCheckable(true); card.setCheckedIcon(null);
            LinearLayout box=ui.col();
            ImageView image=ui.image(0);
            int size=(ui.width()-2*ui.margin()-(ui.columns()-1)*12)/ui.columns();
            ui.add(box,image,MATCH,Math.max(102,Math.min(216,size*4/5)),0,0,0);
            LinearLayout caption=ui.col(); ui.pad(caption,12,12);
            TextView title=ui.line("",14,INK,true),reason=ui.line("",12,SUB,false);
            ui.put(caption,title,0); ui.put(caption,reason,4);
            ui.put(box,caption,0);
            card.addView(box);
            // A tap opens the photo, so selecting needs its own control.
            MaterialCheckBox tick=new MaterialCheckBox(MainActivity.this);
            tick.setBackground(ui.bg(PAPER,20)); tick.setMinWidth(0); tick.setMinHeight(0); tick.setMinimumWidth(0); tick.setMinimumHeight(0);
            tick.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams corner=new FrameLayout.LayoutParams(ui.dp(40),ui.dp(40),Gravity.TOP|Gravity.END);
            corner.setMargins(0,ui.dp(6),ui.dp(6),0);
            card.addView(tick,corner);
            frame.addView(card,new FrameLayout.LayoutParams(MATCH,WRAP));
            return new Cell(frame,card,image,tick,title,reason);
        }
        @Override public void onBindViewHolder(Cell cell,int position) {
            Photo p=visible.get(position);
            Verdict v=org.gallery.answers.get(p.key);
            if (v==null) return;
            boolean picked=picks.current().contains(p.key);
            thumbs.show(cell.image,p,false);
            cell.tick.setVisibility(v.ready() || picks.grouping()?View.VISIBLE:View.GONE);
            cell.tick.setChecked(picked);
            cell.tick.setContentDescription(p.name+(picked?" 선택 해제":" 선택"));
            cell.tick.setOnClickListener(view->toggle(p));
            cell.card.setChecked(picked);
            cell.card.setOnClickListener(view->{ if (picks.grouping()) toggle(p); else detail(p); });
            cell.card.setOnLongClickListener(view->{ toggle(p); return true; });
            boolean guess=!v.manual && v.label.isEmpty() && !v.hint.isEmpty();
            cell.title.setText(guess?Rules.title(v.hint)+" 추정":Rules.title(v.label));
            cell.reason.setText(v.manual?(v.label.isEmpty()?v.detail:v.together()?"비슷해서 함께 지정":"직접 지정"):ART && v.ready()?"비교한 예시 보기":v.detail);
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
        albumPicker=picker;
        modal=picker.open(photos);
        modal.setOnDismissListener(d->{
            picker.close();
            if (albumPicker==picker) albumPicker=null;
            if (active && !org.busy() && onChoice==null && !org.configured()) draw();
        });
    }

    private void detail(Photo p) {
        if (org.busy() || org.gallery==null || org.gallery.answers.get(p.key)==null) return;
        if (review!=null) review.cancel();
        review=new ReviewSheet(ui,thumbs,org,picks,visible,p,new ReviewSheet.Host() {
            @Override public void chooseAlbum(Photo photo,java.util.function.Consumer<String> chosen) {
                if (ART) { pick(chosen,false,java.util.Collections.singletonList(photo)); return; }
                modal=new MaterialAlertDialogBuilder(MainActivity.this).setTitle("누구의 사진인가요?")
                        .setItems(Rules.CATS,(d,i)->chosen.accept(Rules.CATS[i]))
                        .setNegativeButton("닫기",null).show();
            }
            @Override public void view(Photo photo) { viewer(photo); }
            @Override public void info(String message) { MainActivity.this.info(message); }
            @Override public void offer(String message,Runnable undo) { MainActivity.this.info(message,undo); }
            @Override public boolean idle() { return active && !modalOpen() && !picks.grouping(); }
            @Override public void closed(boolean assigned) {
                // Assigned from one album's list, so the pictures are in the shared list now.
                if (assigned && !ReviewSelection.reviewTab(filter) && !filter.equals(CANDIDATES)) {
                    filter=CANDIDATES; previousPosition=0; grid=null;
                }
                changed();
            }
            @Override public void changed() { if (active && !isFinishing() && !isDestroyed()) draw(); }
        });
        review.show();
    }
    private void viewer(Photo p) {
        Dialog viewer=new Dialog(this,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        FrameLayout overlay=new FrameLayout(this);
        ImageView full=ui.image(0); full.setScaleType(ImageView.ScaleType.FIT_CENTER);
        full.setBackgroundColor(Color.BLACK); full.setOnClickListener(x->viewer.dismiss());
        thumbs.show(full,p,true); overlay.addView(full,new FrameLayout.LayoutParams(MATCH,MATCH));
        Button back=ui.button("닫기",false,x->viewer.dismiss());
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(WRAP,ui.dp(46),Gravity.TOP|Gravity.END);
        lp.setMargins(0,ui.dp(38),ui.dp(16),0); overlay.addView(back,lp);
        viewer.setContentView(overlay); viewer.show();
        modal=viewer;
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
        if (org.change(photos,label)==null) { info("사진이나 앨범이 바뀌었어요. 다시 확인해 주세요."); return; }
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
        modal=new MaterialAlertDialogBuilder(this)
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
        LinearLayout settings=ui.col(); settings.setBackground(ui.bg(CARD,19)); ui.pad(settings,15,12);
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
        modal=new MaterialAlertDialogBuilder(this).setTitle("확실한 사진만 자동으로 이동")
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

    private void undo(List<Move> moves) {
        if (moves.isEmpty()) return;
        if (org.busy()) { info("정리가 끝나면 되돌릴 수 있어요."); return; }
        Move first=moves.get(0);
        String detail=moves.size()==1?first.name+"\n"+first.from+"\n\n":"각 사진의 원래 앨범으로 옮겨요.\n\n";
        modal=new MaterialAlertDialogBuilder(this).setTitle(count(moves.size())+"장 되돌릴까요?")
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
            pick(null);
            info("열 수 없는 참고 앨범이 있어요. 맨 위에 표시된 앨범의 체크를 풀거나 새 앨범을 골라 주세요."); return;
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
        MaterialAlertDialogBuilder builder=new MaterialAlertDialogBuilder(this).setTitle("기존 그림 정리")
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
        main.post(()->batteryGuide("batteryExisting"));
    }

    private void recheckDialog() {
        if (org.busy() || org.gallery==null) { info("지금 진행 중인 정리가 끝나면 다시 눌러 주세요."); return; }
        Gallery g=org.gallery;
        int amount=g.recheckable().size();
        if (amount==0) { info("다시 분류할 그림이 없어요."); return; }
        modal=new MaterialAlertDialogBuilder(this).setTitle("확인 필요 다시 분류")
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
        MaterialAlertDialogBuilder builder=new MaterialAlertDialogBuilder(this).setTitle("자동 정리 주기")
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
        if (org.phase==Organizer.Phase.TESTING) { info(phase()+"  ·  진행 상황은 첫 화면에서 볼 수 있어요."); return; }
        if (org.busy()) { info("정리가 끝난 뒤 가속을 시험할 수 있어요."); return; }
        String report=Acceleration.report(this);
        String note="사진을 사용하지 않고 모델 두 개를 시험해요. CPU와 계산 결과가 비슷하고 5% 이상 빠른 모델만 NPU로 계산해요."+
                "\n\n스냅드래곤 휴대폰에서만 쓸 수 있어요. 처음 시험은 1분쯤 걸리고, 휴대폰에 따라 더 걸릴 수 있어요. 한 번 하면 모델이나 NPU 드라이버, 휴대폰 시스템이 바뀔 때만 다시 하면 돼요. 오류가 나면 CPU로 돌아와요.";
        MaterialAlertDialogBuilder builder=new MaterialAlertDialogBuilder(this)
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
        String battery="배터리 최적화  ·  "+(Battery.exempt(this)?"꺼짐":"켜짐");
        ArrayList<String> options=new ArrayList<>();
        options.add(select);
        String exclude=exclusionTitle();
        options.add(exclude);
        if (org.started() && org.gallery!=null) options.add("중복 이미지 정리");
        if (org.started() && org.gallery!=null) options.add("분류 예시 관리");
        options.add(frequency);
        String acceleration="NPU 가속  ·  "+Acceleration.status(this);
        if (BuildConfig.NPU && org.started()) options.add(acceleration);
        if (org.started()) {
            options.add("기존 그림 정리");
            options.add("확인 필요 다시 분류");
            options.add(notices);
            options.add(org.paused()?"자동 정리 다시 시작":"자동 정리 일시 정지");
            options.add(org.moving()?"자동 이동 끄기":"자동 이동 설정");
            if (!ART) options.add(org.oldPhotos()?"새 사진만 정리":"기존 사진도 정리");
            if (!org.paused()) options.add("지금 정리");
        }
        if (org.started()) options.add(battery);
        // A run in progress has no average yet, but its stages can be looked at.
        String stages=Stages.empty()?org.prefs.getString("stages",""):Stages.text();
        String speed=stages.isEmpty()?org.prefs.getString("speed",""):"단계별 처리 시간";
        if (!speed.isEmpty()) options.add(speed);
        options.add(permissions); options.add("사용 방법과 개인정보"); options.add("라이선스");
        modal=new MaterialAlertDialogBuilder(this).setTitle(getString(R.string.app_name)+" 설정")
                .setItems(options.toArray(new String[0]),(d,i)->{
                    String option=options.get(i);
                    if (option.equals("자동 정리 일시 정지")) { org.pause(); return; }
                    if (option.equals(permissions)) { if (partial()) ask(); else settings(); return; }
                    if (option.equals(battery)) { batterySettings(); return; }
                    if (option.equals(speed)) {
                        modal=new MaterialAlertDialogBuilder(this).setTitle(speed)
                                .setMessage(stages.isEmpty()?"마지막 정리에서 "+speed:Npu.chip()+(BuildConfig.NPU?" · NPU "+Acceleration.status(this):"")+"\n"+stages)
                                .setNegativeButton("닫기",null).show();
                        return;
                    }
                    if (option.equals(notices)) { noticeSettings(); return; }
                    if (option.equals(acceleration)) { accelerationDialog(); return; }
                    if (option.equals(frequency)) { scheduleSettings(); return; }
                    if (option.equals("확인 필요 다시 분류")) { recheckDialog(); return; }
                    if (option.equals("기존 그림 정리")) { existingDialog(); return; }
                    if (option.equals("사용 방법과 개인정보")) { about(); return; }
                    if (option.equals("라이선스")) { licenses(); return; }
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
                        modal=new MaterialAlertDialogBuilder(this).setTitle("기존 사진도 포함할까요?")
                                .setMessage("선택한 앨범에서 이미 저장되어 있던 사진도 살펴봐요."+
                                        (org.moving()?" 확실한 사진은 바로 이동합니다.":""))
                                .setNegativeButton("취소",null).setPositiveButton("포함",(dd,index)->org.activate(org.moving(),true)).show();
                    } else if (option.equals("새 사진만 정리")) org.activate(org.moving(),false);
                    else checkNow();
                }).setNegativeButton("닫기",null).show();
    }
    private void about() {
        String note=ART?"작품·캐릭터별로 나눠둔 앨범마다 최근 그림과 이전 그림을 최대 128장씩 참고해요. 자동 정리는 연결 후 추가된 그림만 살펴봐요. ‘기존 그림 정리’를 누르면 연결 전의 미분류 이미지도 한 번에 검사해요. 참고 앨범의 원본은 그대로 둬요.\n\nCCIP · WD ViT Tagger v3":
                "선택하신 위치에서 첫째, 둘째, 셋째와 함께 찍힌 사진을 구분해요. Pictures/CatSort 아래 이름별로 정리해요. ‘기존 사진도 정리’를 켜면 연결 전 사진도 포함해요.\n\nYOLOX Nano · DINOv2 Small";
        modal=new MaterialAlertDialogBuilder(this).setTitle("이 기기에서만 분석해요")
                .setMessage(note+" · ONNX Runtime\n\n사진과 분석 기록을 외부로 보내지 않아요. 기기에 없는 클라우드 사진은 볼 수 없어요.\n\n"+
                        "기본은 하루 4번이에요. 정리 주기를 바꾸거나 ‘지금 정리’를 누를 수 있어요. 절전이나 백그라운드 제한으로 늦어질 수 있어요. 새 결과가 있을 때만 알림을 보내요.\n\n"+
                        "자동 이동에는 모든 파일에 대한 접근이 필요해요. 이 권한을 끄면 분류만 계속해요.\n\n"+
                        "‘확인 필요’와 ‘제외’에서 한 장을 길게 누른 뒤 다른 사진을 눌러 함께 지정할 수 있어요. ‘정리 제외 앨범’은 자동·수동 검사 모두에서 빼요. 기기에서 파일이 바뀌면 되돌리기를 제한합니다. 복사할 때는 시스템이 위치 정보를 생략할 수 있어요.")
                .setPositiveButton("닫기",null).show();
    }
    /** The notices that must travel with the APK, including the limits on how the CCIP model may be used. */
    private void licenses() {
        ArrayList<String> titles=new ArrayList<>(List.of("모델과 라이브러리 안내","OpenRAIL-M (CCIP)","Apache License 2.0","ONNX Runtime"));
        ArrayList<String> files=new ArrayList<>(List.of("NOTICE","OpenRAIL-M","Apache-2.0","onnxruntime"));
        if (BuildConfig.NPU) {
            titles.addAll(List.of("ONNX Runtime QNN","Qualcomm QNN 고지"));
            files.addAll(List.of("onnxruntime-qnn","qualcomm/NOTICE"));
        }
        modal=new MaterialAlertDialogBuilder(this).setTitle("라이선스")
                .setItems(titles.toArray(new String[0]),(d,i)->license(titles.get(i),files.get(i))).setNegativeButton("닫기",null).show();
    }
    private void license(String title,String file) {
        ArrayList<String> lines=new ArrayList<>();
        try {
            read(file,lines);
            if (BuildConfig.NPU && file.equals("NOTICE")) read("qualcomm/ABOUT",lines);
        } catch (IOException e) { info("라이선스를 열지 못했어요."); return; }
        // A list draws only the visible lines. The longest notice has thousands.
        ListView list=new ListView(this); list.setDivider(null); list.setSelector(android.R.color.transparent);
        list.setAdapter(new ArrayAdapter<String>(this,0,lines) {
            @Override public View getView(int position,View old,ViewGroup parent) {
                TextView line=old==null?ui.text("",14,SUB,false):(TextView)old;
                ui.pad(line,24,2); line.setText(getItem(position)); return line;
            }
        });
        modal=new MaterialAlertDialogBuilder(this).setTitle(title).setView(list)
                .setNegativeButton("뒤로",(d,i)->licenses()).setPositiveButton("닫기",null).show();
    }
    private void read(String file,List<String> lines) throws IOException {
        try (BufferedReader in=new BufferedReader(new InputStreamReader(
                getAssets().open("licenses/"+file+".txt"),StandardCharsets.UTF_8))) {
            for (String line; (line=in.readLine())!=null;) lines.add(line);
        }
    }
    private void info(String message) { info(message,null); }
    private void info(String message,Runnable undo) {
        // A snackbar would sit behind an open sheet or dialog.
        root.post(()->{
            if (isFinishing() || isDestroyed()) return;
            if (review!=null && review.showing() && (modal==null || !modal.isShowing())) { review.say(message,"되돌리기",undo); return; }
            if (modalOpen()) { Toast.makeText(this,message,Toast.LENGTH_LONG).show(); return; }
            Snackbar bar=Snackbar.make(root,message,Snackbar.LENGTH_LONG).setTextMaxLines(5);
            if (actions!=null && actions.getVisibility()==View.VISIBLE) bar.setAnchorView(actions);
            else if (nav.getVisibility()==View.VISIBLE) bar.setAnchorView(nav);
            if (undo!=null) bar.setAction("되돌리기",v->undo.run()).setDuration(8000);
            bar.show();
        });
    }
}
