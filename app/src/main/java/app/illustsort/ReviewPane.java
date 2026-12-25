package app.illustsort;

import android.view.View;
import android.view.ViewConfiguration;
import android.widget.AbsListView;
import android.widget.FrameLayout;
import android.widget.GridView;

/** The panel uses the grid's leading space and can return over the photos on reverse scroll. */
@android.annotation.SuppressLint("ViewConstructor") // Composed directly from an existing grid and panel, never from XML.
final class ReviewPane extends FrameLayout implements AbsListView.OnScrollListener {
    private final GridView photos;
    private final View panel;
    private final HeaderMotion motion;
    private boolean pinned;
    private int target=-1;

    ReviewPane(GridView photos,View panel) {
        super(photos.getContext());
        this.photos=photos;
        this.panel=panel;
        motion=new HeaderMotion(ViewConfiguration.get(getContext()).getScaledTouchSlop()*2);
        photos.setClipToPadding(false);
        addView(photos,new LayoutParams(Ui.MATCH,Ui.MATCH));
        panel.setBackgroundColor(Ui.PAPER);
        // Do not let a tap between controls activate a photo behind the returning panel.
        panel.setClickable(true);
        panel.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(panel,new LayoutParams(Ui.MATCH,Ui.WRAP));
        photos.setOnScrollListener(this);
    }

    @Override protected void onMeasure(int width,int height) {
        measureChild(panel,width,height);
        int leading=panel.getMeasuredHeight();
        if (photos.getPaddingTop()!=leading) photos.setPadding(0,leading,0,0);
        super.onMeasure(width,height);
    }

    void setPinned(boolean value) {
        if (pinned==value) return;
        pinned=value;
        restored();
    }

    void restored() {
        motion.reset();
        updatePanel(false);
    }

    @Override public void onScrollStateChanged(AbsListView view,int state) {}

    @Override public void onScroll(AbsListView view,int first,int visible,int total) {
        updatePanel(true);
    }

    private void updatePanel(boolean animate) {
        if (photos.getChildCount()==0 || photos.getPaddingTop()==0) return;
        View first=photos.getChildAt(0);
        int row=photos.getFirstVisiblePosition()/Math.max(1,photos.getNumColumns());
        int stride=first.getHeight()+photos.getVerticalSpacing();
        int height=photos.getPaddingTop();
        long scroll=(long)row*stride+height-first.getTop();
        boolean wasShowing=motion.returned();
        int hidden=motion.update(scroll,height,pinned);
        if (target==hidden && animate) return;
        target=hidden;
        if (animate && wasShowing!=motion.returned() && scroll>=height) {
            panel.animate().translationY(-hidden).setDuration(160).start();
        } else {
            panel.animate().cancel();
            panel.setTranslationY(-hidden);
        }
        panel.setImportantForAccessibility(hidden==height ?
                IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
}
