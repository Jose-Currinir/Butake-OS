package cl.butake.tv.inicio;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.widget.HorizontalScrollView;

/**
 * Fila horizontal de contenido. No usa el salto por defecto de HorizontalScrollView: desplaza con animación
 * para que la tarjeta enfocada quede visible y, si hay más a la derecha, siempre asome la siguiente.
 */
final class RowScroller extends HorizontalScrollView {
    private ValueAnimator scrolling;

    RowScroller(Context context) {
        super(context);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setClipChildren(false);
        setClipToPadding(false);
        setFocusable(false);
    }

    @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rectangle) { return 0; }

    void reveal(View card, int gap, boolean fast) {
        if (getChildCount() == 0 || getWidth() == 0) return;
        int step = card.getWidth() + gap;
        int viewport = getWidth();
        int max = Math.max(0, getChildAt(0).getWidth() - viewport);
        int target = scrolling != null && scrolling.isRunning() ? (int) scrolling.getAnimatedValue() : getScrollX();
        if (card.getRight() + step > target + viewport) target = card.getRight() + step - viewport;
        if (card.getLeft() - step < target) target = card.getLeft() - step;
        target = Math.max(0, Math.min(max, target));
        if (target == getScrollX() && (scrolling == null || !scrolling.isRunning())) return;
        if (scrolling != null) scrolling.cancel();
        if (!Motion.enabled()) { scrollTo(target, 0); return; }
        scrolling = ValueAnimator.ofInt(getScrollX(), target);
        scrolling.setDuration(fast ? 105 : 320);
        scrolling.setInterpolator(Motion.EASE_OUT);
        scrolling.addUpdateListener(animation -> scrollTo((int) animation.getAnimatedValue(), 0));
        scrolling.start();
    }
}
