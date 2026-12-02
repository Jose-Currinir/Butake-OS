package cl.butake.tv.inicio;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/** Control deslizante para el mando: izquierda y derecha cambian el valor; también se puede arrastrar. */
final class Slider extends LinearLayout {
    private final IntSupplier read;
    private final IntConsumer write;
    private final int max, step;
    private final Track track;
    private final TextView percent;
    private final Glyph icon;
    private final String symbol, mutedSymbol;
    private int value;

    Slider(Context context, String symbol, String mutedSymbol, String label, int max, int step,
           IntSupplier read, IntConsumer write) {
        super(context);
        this.read = read;
        this.write = write;
        this.max = Math.max(1, max);
        this.step = Math.max(1, step);
        this.symbol = symbol;
        this.mutedSymbol = mutedSymbol;
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(Theme.dp(context, 14), 0, Theme.dp(context, 16), 0);
        setMinimumHeight(Theme.dp(context, 56));
        setFocusable(true);
        setClickable(true);
        setDefaultFocusHighlightEnabled(false);
        this.setOnHoverListener((hovered, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !hovered.isFocused()) hovered.requestFocusFromTouch();
            return false;
        });
        setContentDescription(label);
        icon = new Glyph(context, symbol);
        addView(icon, new LayoutParams(Theme.dp(context, 24), Theme.dp(context, 24)));
        track = new Track(context);
        LayoutParams trackParams = new LayoutParams(0, Theme.dp(context, 8), 1);
        trackParams.setMarginStart(Theme.dp(context, 14));
        trackParams.setMarginEnd(Theme.dp(context, 14));
        addView(track, trackParams);
        percent = Theme.text(context, "", Theme.LABEL, Theme.TEXT_PRIMARY, true);
        percent.setGravity(Gravity.END);
        addView(percent, new LayoutParams(Theme.dp(context, 46), -2));
        style(false);
        setOnFocusChangeListener((view, focused) -> style(focused));
        setOnKeyListener((view, key, event) -> {
            if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                int direction = key == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
                set(value + direction * step * (event.getRepeatCount() > 3 ? 2 : 1), true);
            }
            return true;
        });
        setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE) return false;
            float x = event.getX() - track.getLeft();
            set(Math.round(max * Math.max(0, Math.min(1, x / Math.max(1, track.getWidth())))), action == MotionEvent.ACTION_DOWN);
            return true;
        });
        refresh();
    }

    /** Variante para media columna: sin porcentaje y más baja; el porcentaje queda en la descripción accesible. */
    void setCompact() {
        percent.setVisibility(GONE);
        setMinimumHeight(Theme.dp(getContext(), 50));
        setPadding(Theme.dp(getContext(), 14), 0, Theme.dp(getContext(), 4), 0);
    }

    /** Vuelve a leer el valor del sistema (por ejemplo, después de usar las teclas de volumen). */
    void refresh() {
        value = Math.max(0, Math.min(max, read.getAsInt()));
        track.animateTo(value / (float) max, false);
        label();
    }

    private void set(int next, boolean animate) {
        next = Math.max(0, Math.min(max, next));
        if (next == value) {
            if (animate) Motion.press(this, isFocused() ? 1.03f : 1);
            return;
        }
        value = next;
        write.accept(value);
        track.animateTo(value / (float) max, animate);
        label();
    }

    private void label() {
        int shown = Math.round(value * 100f / max);
        percent.setText(shown + " %");
        if (mutedSymbol != null) icon.setSymbol(value == 0 ? mutedSymbol : symbol);
        setStateDescription(shown + " por ciento");
    }

    private void style(boolean focused) {
        setBackground(Theme.round(getContext(), focused ? Theme.GLASS_FILL_FOCUSED : Theme.GLASS_FILL, Theme.CARD));
        percent.setTextColor(focused ? Theme.DARK_TEXT : Theme.TEXT_PRIMARY);
        track.focused = focused;
        track.invalidate();
        icon.invalidate();
        animate().cancel();
        animate().scaleX(focused ? 1.03f : 1).scaleY(focused ? 1.03f : 1)
            .setDuration(Motion.duration(200)).setInterpolator(Motion.SPRING);
    }

    private static final class Track extends View {
        private final Paint back = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator animator;
        private float fraction;
        boolean focused;

        Track(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void animateTo(float target, boolean animate) {
            if (animator != null) animator.cancel();
            if (!animate || !Motion.enabled()) {
                fraction = target;
                invalidate();
                return;
            }
            animator = ValueAnimator.ofFloat(fraction, target);
            animator.setDuration(180);
            animator.setInterpolator(Motion.SPRING);
            animator.addUpdateListener(update -> {
                fraction = (Float) update.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        @Override protected void onDraw(Canvas canvas) {
            float radius = getHeight() / 2f;
            back.setColor(focused ? 0x33000000 : 0x40ffffff);
            fill.setColor(focused ? Theme.DARK_TEXT : Theme.TEXT_PRIMARY);
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), radius, radius, back);
            float end = Math.max(getHeight(), getWidth() * Math.max(0, Math.min(1, fraction)));
            canvas.drawRoundRect(0, 0, end, getHeight(), radius, radius, fill);
        }
    }
}
