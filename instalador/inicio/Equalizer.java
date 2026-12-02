package cl.butake.tv.inicio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

final class Equalizer extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean playing;

    Equalizer(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(GONE);
        paint.setColor(Theme.TEXT_PRIMARY);
    }

    void setPlaying(boolean active) {
        if (playing == active) return;
        playing = active;
        setVisibility(active ? VISIBLE : GONE);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (!playing) return;
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), getHeight() / 3f,
            getHeight() / 3f, backgroundPaint());
        float width = getWidth() / 9f;
        long time = Motion.enabled() ? SystemClock.uptimeMillis() : 0;
        for (int i = 0; i < 3; i++) {
            float left = width * (2 + i * 2);
            float height = getHeight() * (.35f + .19f * (float) Math.sin(time / 160.0 + i * 1.7));
            canvas.drawRoundRect(left, getHeight() * .78f - height, left + width, getHeight() * .78f,
                width / 2, width / 2, paint);
        }
        if (Motion.enabled() && isShown() && hasWindowFocus()) postInvalidateDelayed(80);
    }

    private final Paint glass = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Paint backgroundPaint() {
        glass.setColor(Theme.SCRIM);
        return glass;
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && playing) invalidate();
    }
}
