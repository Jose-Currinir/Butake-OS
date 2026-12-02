package cl.butake.tv.inicio;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.widget.ScrollView;

final class GridScroller extends ScrollView {
    private ValueAnimator scrolling;

    GridScroller(Context context) { super(context); }

    @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rectangle) { return 0; }

    void align(int offset, boolean fast) {
        if (scrolling != null) scrolling.cancel();
        if (!Motion.enabled()) { scrollTo(0, offset); return; }
        scrolling = ValueAnimator.ofInt(getScrollY(), offset);
        scrolling.setDuration(fast ? 105 : 320);
        scrolling.setInterpolator(Motion.EASE_OUT);
        scrolling.addUpdateListener(animation -> scrollTo(0, (int) animation.getAnimatedValue()));
        scrolling.start();
    }
}
