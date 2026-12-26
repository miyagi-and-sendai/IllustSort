package app.illustsort;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.R.attr;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDragHandleView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

final class Ui {
    static final int MATCH=ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP=ViewGroup.LayoutParams.WRAP_CONTENT;
    static final boolean ART=BuildConfig.ART;
    /** Material 3 colour roles. Read again whenever the activity restarts for light or dark mode. */
    static int PAPER,CARD,INK,SUB,ACCENT,ON_ACCENT,SOFT,ON_SOFT,HERO,ON_HERO;
    final Activity a;
    Ui(Activity activity) {
        a=activity;
        PAPER=color(attr.colorSurface); CARD=color(attr.colorSurfaceContainerLow);
        INK=color(attr.colorOnSurface); SUB=color(attr.colorOnSurfaceVariant);
        ACCENT=color(androidx.appcompat.R.attr.colorPrimary); ON_ACCENT=color(attr.colorOnPrimary);
        SOFT=color(attr.colorSecondaryContainer); ON_SOFT=color(attr.colorOnSecondaryContainer);
        HERO=color(attr.colorPrimaryContainer); ON_HERO=color(attr.colorOnPrimaryContainer);
    }
    int color(int role) { return MaterialColors.getColor(a,role,Color.MAGENTA); }
    int dp(float n) { return Math.round(n*a.getResources().getDisplayMetrics().density); }
    int width() {return a.getResources().getConfiguration().screenWidthDp;}
    int height() {return a.getResources().getConfiguration().screenHeightDp;}
    /** The most a bottom sheet takes of a window, in dp. */
    static int tallest(int height) { return Math.max(280,height-(height<525?0:48)); }
    /** The system bar below the window in dp. It is already right while the window is changing. */
    int inset() {
        int bottom=a.getWindowManager().getCurrentWindowMetrics().getWindowInsets().getInsets(WindowInsets.Type.systemBars()).bottom;
        return Math.round(bottom/a.getResources().getDisplayMetrics().density);
    }
    int margin() { return width()>620?24:16; }
    int columns() { return Math.max(2,Math.min(7,(width()-2*margin()+12)/158)); }
    static String count(int n) { return String.format(java.util.Locale.KOREA,"%,d",n); }
    void pad(View v,int x,int y) { v.setPadding(dp(x),dp(y),dp(x),dp(y)); }
    GradientDrawable bg(int color,int radius) {
        GradientDrawable gd=new GradientDrawable();
        gd.setColor(color); gd.setCornerRadius(dp(radius)); return gd;
    }
    /** The platform's own pressed and focused feedback for a custom row. */
    void tappable(View v) {
        TypedValue value=new TypedValue();
        a.getTheme().resolveAttribute(android.R.attr.selectableItemBackground,value,true);
        v.setBackgroundResource(value.resourceId);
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
        v.setTypeface(Typeface.create(Typeface.SANS_SERIF,bold?500:400,false));
        return v;
    }
    TextView line(String s,float size,int color,boolean bold) {
        TextView v=text(s,size,color,bold); v.setSingleLine(); v.setEllipsize(TextUtils.TruncateAt.END); return v;
    }
    private MaterialButton button(String title,int style,View.OnClickListener click) {
        MaterialButton b=new MaterialButton(a,null,style);
        b.setText(title); b.setSingleLine(); b.setEllipsize(TextUtils.TruncateAt.END); b.setOnClickListener(click);
        return b;
    }
    MaterialButton button(String title,boolean primary,View.OnClickListener click) {
        return button(title,primary?attr.materialButtonStyle:attr.materialButtonTonalStyle,click);
    }
    MaterialButton plain(String title,View.OnClickListener click) { return button(title,androidx.appcompat.R.attr.borderlessButtonStyle,click); }
    MaterialButton icon(int resource,String label,View.OnClickListener click) {
        MaterialButton b=button("",attr.materialIconButtonStyle,click);
        b.setIconResource(resource); b.setIconTint(ColorStateList.valueOf(SUB)); b.setContentDescription(label); return b;
    }
    ImageView art(int resource) {
        ImageView image=new ImageView(a);
        image.setImageResource(resource); image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }
    ImageView image(int radius) {
        ImageView v=new ImageView(a); v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackground(bg(color(attr.colorSurfaceContainerHighest),radius)); v.setClipToOutline(true); return v;
    }
    /** A list item: icon, headline, supporting text and an arrow. */
    LinearLayout item(int icon,String title,String detail,View.OnClickListener click) {
        LinearLayout row=row(); row.setMinimumHeight(dp(72)); pad(row,16,8); tappable(row);
        add(row,art(icon),24,24,0,0,0);
        LinearLayout copy=col();
        put(copy,line(title,16,INK,false),0); put(copy,text(detail,14,SUB,false),4);
        add(row,copy,0,WRAP,16,0,1);
        add(row,art(R.drawable.ic_next),24,24,16,0,0);
        row.setOnClickListener(click);
        return row;
    }
    /** Search field with the standard clear button. The caller listens to the returned text. */
    EditText search(LinearLayout parent,int top) {
        TextInputLayout box=new TextInputLayout(a,null,attr.textInputOutlinedStyle);
        box.setHintEnabled(false);
        box.setBoxCornerRadii(dp(28),dp(28),dp(28),dp(28));
        box.setBoxStrokeWidth(0);
        box.setBoxBackgroundColor(color(attr.colorSurfaceContainerHigh));
        box.setStartIconDrawable(R.drawable.ic_search);
        box.setEndIconMode(TextInputLayout.END_ICON_CLEAR_TEXT);
        TextInputEditText field=new TextInputEditText(box.getContext());
        field.setHint("앨범 이름 또는 경로 검색"); field.setSingleLine(); field.setTextSize(16);
        box.addView(field,new LinearLayout.LayoutParams(MATCH,WRAP));
        put(parent,box,top);
        return field;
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
    /** A modal bottom sheet. A tall one keeps its height while its contents change. */
    Dialog panel(LinearLayout content,boolean tall) {
        BottomSheetDialog d=new BottomSheetDialog(a);
        LinearLayout sheet=col();
        content.setPadding(content.getPaddingLeft(),0,content.getPaddingRight(),content.getPaddingBottom());
        put(sheet,new BottomSheetDragHandleView(a),0);
        if (tall) fill(sheet,content); else put(sheet,content,0);
        d.setContentView(sheet,new ViewGroup.LayoutParams(MATCH,tall?MATCH:WRAP));
        BottomSheetBehavior<FrameLayout> motion=d.getBehavior();
        if (tall) {
            View frame=(View)sheet.getParent();
            ViewGroup.LayoutParams size=frame.getLayoutParams(); size.height=MATCH; frame.setLayoutParams(size);
        }
        motion.setMaxHeight(dp(tallest(height())));
        motion.setSkipCollapsed(true);
        motion.setState(BottomSheetBehavior.STATE_EXPANDED);
        return d;
    }
}
