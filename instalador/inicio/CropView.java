package cl.butake.tv.inicio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.KeyEvent;
import android.view.View;

/**
 * Encuadre del fondo con el mando: muestra la foto completa y un marco 16:9 (la TV).
 * Flechas: mover el marco. Los botones de abajo acercan, alejan y guardan.
 * El marco se guarda en fracciones de la foto (x, y, w, h), igual que el encuadre hecho en el teléfono.
 */
final class CropView extends View {
    private final Bitmap photo;
    /** Marco en píxeles de la foto, siempre 16:9 y dentro de ella. */
    final RectF frame = new RectF();
    private final RectF shown = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path shade = new Path();

    CropView(Context context, Bitmap photo, RectF fraction) {
        super(context);
        this.photo = photo;
        setFocusable(true);
        setDefaultFocusHighlightEnabled(false);
        float w = photo.getWidth(), h = photo.getHeight();
        float frameW = Math.min(w, h * 16f / 9f);
        if (fraction != null && fraction.width() > 0) frameW = Math.max(w * .15f, Math.min(frameW, fraction.width() * w));
        float frameH = frameW * 9f / 16f;
        float left = fraction == null ? (w - frameW) / 2f : fraction.left * w;
        float top = fraction == null ? (h - frameH) / 2f : fraction.top * h;
        frame.set(left, top, left + frameW, top + frameH);
        keepInside();
    }

    RectF fraction() {
        float w = photo.getWidth(), h = photo.getHeight();
        return new RectF(frame.left / w, frame.top / h, frame.right / w, frame.bottom / h);
    }

    /** factor < 1 acerca (marco más chico), > 1 aleja. */
    void zoom(float factor) {
        float w = photo.getWidth(), h = photo.getHeight();
        float maxW = Math.min(w, h * 16f / 9f);
        float newW = Math.max(w * .15f, Math.min(maxW, frame.width() * factor));
        float cx = frame.centerX(), cy = frame.centerY();
        frame.set(cx - newW / 2f, cy - newW * 9f / 32f, cx + newW / 2f, cy + newW * 9f / 32f);
        keepInside();
        invalidate();
    }

    void move(float dx, float dy) {
        frame.offset(dx * frame.width(), dy * frame.height());
        keepInside();
        invalidate();
    }

    private void keepInside() {
        float w = photo.getWidth(), h = photo.getHeight();
        if (frame.left < 0) frame.offset(-frame.left, 0);
        if (frame.top < 0) frame.offset(0, -frame.top);
        if (frame.right > w) frame.offset(w - frame.right, 0);
        if (frame.bottom > h) frame.offset(0, h - frame.bottom);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT: move(-.06f, 0); return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT: move(.06f, 0); return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (frame.top <= 0.5f) return super.onKeyDown(keyCode, event);
                move(0, -.06f); return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                // Abajo del todo: el foco baja a los botones (Acercar, Alejar, Guardar).
                if (frame.bottom >= photo.getHeight() - 0.5f) return super.onKeyDown(keyCode, event);
                move(0, .06f); return true;
            default: return super.onKeyDown(keyCode, event);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        float viewW = getWidth(), viewH = getHeight();
        float scale = Math.min(viewW / photo.getWidth(), viewH / photo.getHeight());
        float drawW = photo.getWidth() * scale, drawH = photo.getHeight() * scale;
        shown.set((viewW - drawW) / 2f, (viewH - drawH) / 2f, (viewW + drawW) / 2f, (viewH + drawH) / 2f);
        canvas.drawBitmap(photo, null, shown, paint);
        RectF box = new RectF(shown.left + frame.left * scale, shown.top + frame.top * scale,
            shown.left + frame.right * scale, shown.top + frame.bottom * scale);
        // Fuera del marco, oscurecido: se ve qué parte queda en la TV.
        shade.reset();
        shade.setFillType(Path.FillType.EVEN_ODD);
        shade.addRect(shown, Path.Direction.CW);
        shade.addRect(box, Path.Direction.CW);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xa6000000);
        canvas.drawPath(shade, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(isFocused() ? Theme.dp(getContext(), 3) : Theme.dp(getContext(), 2));
        paint.setColor(isFocused() ? 0xffffffff : 0xb3ffffff);
        canvas.drawRect(box, paint);
        // Tercios, como una cámara.
        paint.setStrokeWidth(1);
        paint.setColor(0x47ffffff);
        for (int i = 1; i < 3; i++) {
            float x = box.left + box.width() * i / 3f, y = box.top + box.height() * i / 3f;
            canvas.drawLine(x, box.top, x, box.bottom, paint);
            canvas.drawLine(box.left, y, box.right, y, paint);
        }
    }

    @Override protected void onFocusChanged(boolean focused, int direction, android.graphics.Rect previous) {
        super.onFocusChanged(focused, direction, previous);
        invalidate();
    }
}
