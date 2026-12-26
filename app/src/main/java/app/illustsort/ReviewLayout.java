package app.illustsort;

/**
 * The sizes of the review screen in dp, worked out from the window alone: its size, the system bar below it and
 * the text size. Everything changes gradually between window sizes, so split screens and other phones fit too.
 */
final class ReviewLayout {
    /** Android's window size classes: a compact height ends at 480dp, a compact width at 600dp. */
    static final int LOW=480, WIDE=600;
    /** The sheet's own limit, the side margins, the drag handle and the space around the buttons. */
    static final int SHEET=640, SIDE=16, HANDLE=48, EDGE=12;
    /** Between the first guess and the buttons above it, and to the rare ones below it. */
    static final int NEAR=8, APART=12;
    /** Korean text needs about 1.45 times its size per line. */
    private static final float LINE=1.45f;
    /** The picture never gives way to the lift below this share of the window. */
    private static final float KEEP=.29f;

    /** The rare choices stand beside the group, so that a low window keeps its picture. */
    final boolean low;
    final int choices,primary,rare,picture,caption,group,bottom;
    /** What the scrolling part can show at once, and what it needs above the picture and in all. */
    final int visible,above,content;

    ReviewLayout(int width,int height,int inset,float font) {
        low=height<LOW && width>=WIDE;
        choices=Math.round(Math.max(48,42*font));
        primary=Math.round(Math.max(52,24+20*font));
        rare=Math.round(Math.max(48,24+20*font));
        caption=Math.round(30*font);
        float wide=limit((width-LOW)/(float)(WIDE-LOW),0,1); // Two hands hold a wide window at its sides.
        group=Math.min(Math.min(width,SHEET)-2*SIDE,400+(low?0:Math.round(limit((width-WIDE)/4f,0,40))));

        above=Math.round(Math.max(48,20*LINE*font)+3+28*LINE*font+2+8);
        int below=Math.round(6+12*LINE*font+8+13*LINE*font);
        int buttons=low?EDGE+Math.max(choices+NEAR+primary,2*rare+NEAR)+EDGE:EDGE+choices+NEAR+primary+APART+rare+EDGE;
        int free=Ui.tallest(height)-HANDLE-buttons-inset;
        if (low) {
            bottom=EDGE;
            picture=Math.round(limit(height*.34f,116,300));
        } else {
            // Where a thumb rests: about 15% up a phone, a little higher on a wide window.
            float reach=Math.min(height*(.155f+.04f*wide),140+40*wide);
            float room=free-above-caption-below;
            float lift=limit(reach-(inset+EDGE+rare+APART+primary/2f),0,Math.max(0,room-height*KEEP));
            bottom=EDGE+(int)lift;
            free-=(int)lift; room-=(int)lift;
            // With large text the lines below the picture scroll before the picture gets too small.
            float least=Math.min(height*KEEP,free-above);
            picture=(int)Math.max(116,Math.min(Math.max(room,least),height*.4f));
        }
        visible=free;
        content=above+picture+caption+below;
    }
    /** From the lower window edge to the middle of the first guess. */
    int reach(int inset) { return inset+bottom+(low?0:rare+APART)+primary/2; }
    private static float limit(float value,float least,float most) { return Math.max(least,Math.min(value,most)); }
}
