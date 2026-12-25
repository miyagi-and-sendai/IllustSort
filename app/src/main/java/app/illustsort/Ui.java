package app.illustsort;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class Ui {
    static final int MATCH=ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP=ViewGroup.LayoutParams.WRAP_CONTENT;
    static final boolean ART=BuildConfig.ART;
    static final int PAPER=ART?0xfff8f6fb:0xfff5f7f3;
    static final int INK=ART?0xff282234:0xff172e25;
    static final int SUB=ART?0xff685f74:0xff53695f;
    static final int ACCENT=ART?0xff604296:0xff146149;
    static final int SOFT=ART?0xffece4fa:0xffdeeee5;
    static final int LINE=ART?0xffe2dce9:0xffdce5df;
    static final int WHITE=Color.WHITE;
    static final int WARM=0xff995024;
    final Activity a;
    Ui(Activity activity) { a=activity; }
    int dp(float n) { return Math.round(n*a.getResources().getDisplayMetrics().density); }
    int width() {return a.getResources().getConfiguration().screenWidthDp;}
    int height() {return a.getResources().getConfiguration().screenHeightDp;}
    int margin() { return width()>620?32:20; }
    int columns() { return Math.max(2,Math.min(7,(width()-2*margin()+12)/158)); }
    static String count(int n) { return String.format(java.util.Locale.KOREA,"%,d",n); }
    void pad(View v,int x,int y) { v.setPadding(dp(x),dp(y),dp(x),dp(y)); }
    GradientDrawable bg(int color,int radius) {
        GradientDrawable gd=new GradientDrawable();
        gd.setColor(color); gd.setCornerRadius(dp(radius)); return gd;
    }
    void touch(View v,int color,int r) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22000000),bg(color,r),bg(WHITE,r)));
    }
    LinearLayout col() {
        LinearLayout l=new LinearLayout(a); l.setOrientation(LinearLayout.VERTICAL); return l;
    }
    LinearLayout row() {
        LinearLayout l=new LinearLayout(a); l.setGravity(Gravity.CENTER_VERTICAL); return l;
    }
    TextView text(String s,float size,int color,boolean bold) {
        TextView v=new TextView(a); v.setText(s); v.setTextSize(size); v.setTextColor(color);
        v.setIncludeFontPadding(false);
        v.setLineSpacing(dp(2),1f);
        v.setTypeface(Typeface.create(Typeface.SANS_SERIF,bold?700:400,false));
        return v;
    }
    TextView line(String s,float size,int color,boolean bold) {
        TextView v=text(s,size,color,bold); v.setSingleLine(); v.setEllipsize(TextUtils.TruncateAt.END); return v;
    }
    Button button(String title,boolean primary,View.OnClickListener click) {
        Button b=new Button(a);
        b.setAllCaps(false); b.setText(title); b.setSingleLine(); b.setEllipsize(TextUtils.TruncateAt.END);
        b.setTextSize(14); b.setLetterSpacing(0); b.setTextColor(primary?WHITE:ACCENT);
        b.setTypeface(Typeface.create(Typeface.SANS_SERIF,650,false));
        b.setStateListAnimator(null); b.setElevation(0);
        b.setMinHeight(0); b.setMinimumHeight(dp(44)); b.setMinWidth(0); b.setMinimumWidth(dp(48));
        b.setGravity(Gravity.CENTER); pad(b,15,8); touch(b,primary?ACCENT:SOFT,15); b.setOnClickListener(click);
        return b;
    }
    Button plain(String title,View.OnClickListener click) {
        Button b=button(title,false,click); touch(b,Color.TRANSPARENT,12); pad(b,9,6); return b;
    }
    ImageView art(int resource) {
        ImageView image=new ImageView(a);
        image.setImageResource(resource); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }
    ImageView image(int radius) {
        ImageView v=new ImageView(a); v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackground(bg(SOFT,radius)); v.setClipToOutline(true); return v;
    }
    void add(LinearLayout parent,View child,int w,int h,int left,int top,float weight) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(w>0?dp(w):w,h>0?dp(h):h,weight);
        p.setMargins(dp(left),dp(top),0,0); parent.addView(child,p);
    }
    void put(LinearLayout parent,View child,int top) { add(parent,child,MATCH,WRAP,0,top,0); }
    void fill(LinearLayout parent,View child) {
        if (parent.getOrientation()==LinearLayout.HORIZONTAL) add(parent,child,0,WRAP,0,0,1);
        else add(parent,child,MATCH,0,0,0,1);
    }
    void gap(LinearLayout parent,int top) { add(parent,new View(a),1,top,0,0,0); }
    Dialog panel(LinearLayout content) {
        Dialog d=new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(content);
        Window w=d.getWindow(); w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setDimAmount(.42f);
        content.setBackground(bg(WHITE,26));
        content.setClipToOutline(true);
        w.setLayout(dp(Math.min(510,width()-28)),WRAP);
        return d;
    }
}
