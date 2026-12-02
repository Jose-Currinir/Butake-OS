package cl.butake.tv.inicio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Iconos de línea dibujados a mano: nunca se usan caracteres Unicode que Android pueda pintar como emoji. */
final class Glyph extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private String symbol;
    /** También se invierte al pulsar el botón que lo contiene (barra del mouse, donde no hay foco). */
    boolean followPressed;

    Glyph(Context context, String symbol) {
        super(context);
        this.symbol = symbol;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void setSymbol(String value) {
        if (value.equals(symbol)) return;
        symbol = value;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.save();
        canvas.scale(getWidth() / 32f, getHeight() / 32f);
        View parent = getParent() instanceof View ? (View) getParent() : null;
        boolean inverted = parent != null && (parent.isFocused() || parent.isHovered() || followPressed && parent.isPressed());
        paint.setColor(inverted ? Theme.DARK_TEXT : Theme.TEXT_PRIMARY);
        paint.setStrokeWidth(1.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStyle(Paint.Style.STROKE);
        path.reset();
        switch (symbol) {
            case "play":
                path.moveTo(10, 6); path.lineTo(25, 16); path.lineTo(10, 26); path.close();
                canvas.drawPath(path, paint);
                break;
            case "media-play":
                paint.setStyle(Paint.Style.FILL);
                path.moveTo(10, 6.5f); path.lineTo(25, 16); path.lineTo(10, 25.5f); path.close();
                canvas.drawPath(path, paint);
                break;
            case "media-pause":
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(9, 7, 14, 25, 1.5f, 1.5f, paint);
                canvas.drawRoundRect(18, 7, 23, 25, 1.5f, 1.5f, paint);
                break;
            case "media-next":
                paint.setStyle(Paint.Style.FILL);
                path.moveTo(5, 8); path.lineTo(15, 16); path.lineTo(5, 24); path.close();
                path.moveTo(15, 8); path.lineTo(25, 16); path.lineTo(15, 24); path.close();
                canvas.drawPath(path, paint);
                canvas.drawRoundRect(25, 8, 28, 24, 1, 1, paint);
                break;
            case "media-previous":
                paint.setStyle(Paint.Style.FILL);
                path.moveTo(27, 8); path.lineTo(17, 16); path.lineTo(27, 24); path.close();
                path.moveTo(17, 8); path.lineTo(7, 16); path.lineTo(17, 24); path.close();
                canvas.drawPath(path, paint);
                canvas.drawRoundRect(4, 8, 7, 24, 1, 1, paint);
                break;
            case "brightness":
                canvas.drawCircle(16, 16, 5, paint);
                for (int i = 0; i < 8; i++) {
                    double angle = Math.PI / 4 * i;
                    float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
                    canvas.drawLine(16 + cos * 9, 16 + sin * 9, 16 + cos * 12, 16 + sin * 12, paint);
                }
                break;
            case "volume":
            case "volume-off":
                path.moveTo(5, 12); path.lineTo(10, 12); path.lineTo(16, 7); path.lineTo(16, 25);
                path.lineTo(10, 20); path.lineTo(5, 20); path.close();
                canvas.drawPath(path, paint);
                if ("volume".equals(symbol)) {
                    canvas.drawArc(14, 11, 23, 21, -50, 100, false, paint);
                    canvas.drawArc(13, 7, 28, 25, -50, 100, false, paint);
                } else {
                    canvas.drawLine(20, 12, 27, 20, paint);
                    canvas.drawLine(27, 12, 20, 20, paint);
                }
                break;
            case "back":
                path.moveTo(14, 8); path.lineTo(6, 16); path.lineTo(14, 24);
                canvas.drawPath(path, paint);
                canvas.drawLine(6, 16, 26, 16, paint);
                break;
            case "close":
                canvas.drawLine(9, 9, 23, 23, paint);
                canvas.drawLine(23, 9, 9, 23, paint);
                break;
            case "gear":
                canvas.drawCircle(16, 16, 4.2f, paint);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    float c = (float) Math.cos(a), n = (float) Math.sin(a);
                    canvas.drawLine(16 + c * 8, 16 + n * 8, 16 + c * 11.5f, 16 + n * 11.5f, paint);
                }
                canvas.drawCircle(16, 16, 8.5f, paint);
                break;
            case "info":
                canvas.drawCircle(16, 16, 11, paint);
                canvas.drawLine(16, 14.5f, 16, 22, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(16, 10.2f, 1.4f, paint);
                break;
            case "check":
                paint.setStrokeWidth(2.6f);
                path.moveTo(7, 17); path.lineTo(13, 23); path.lineTo(25, 9);
                canvas.drawPath(path, paint);
                break;
            case "search":
                canvas.drawCircle(14, 14, 7.5f, paint);
                canvas.drawLine(19.5f, 19.5f, 26, 26, paint);
                break;
            case "home":
                path.moveTo(5, 15); path.lineTo(16, 6); path.lineTo(27, 15);
                canvas.drawPath(path, paint);
                canvas.drawRoundRect(9, 13, 23, 26, 2, 2, paint);
                break;
            case "switch":
                canvas.drawRoundRect(4, 10, 21, 24, 2, 2, paint);
                canvas.drawRoundRect(23, 10, 28, 24, 2, 2, paint);
                break;
            case "photo":
                canvas.drawRoundRect(4, 6, 28, 25, 2, 2, paint);
                path.moveTo(7, 22); path.lineTo(14, 14); path.lineTo(19, 19); path.lineTo(23, 16); path.lineTo(26, 19);
                canvas.drawPath(path, paint);
                break;
            case "wifi":
                canvas.drawArc(3, 6, 29, 26, 217, 106, false, paint);
                canvas.drawArc(8, 12, 24, 25, 220, 100, false, paint);
                canvas.drawCircle(16, 23, 1, paint);
                break;
            case "bluetooth":
                path.moveTo(9, 9); path.lineTo(23, 22); path.lineTo(16, 28);
                path.lineTo(16, 4); path.lineTo(23, 10); path.lineTo(9, 23);
                canvas.drawPath(path, paint);
                break;
            case "install":
                canvas.drawLine(16, 5, 16, 20, paint);
                canvas.drawLine(11, 15, 16, 20, paint);
                canvas.drawLine(21, 15, 16, 20, paint);
                canvas.drawLine(7, 25, 25, 25, paint);
                break;
            case "remote":
                canvas.drawRoundRect(11, 5, 21, 27, 3, 3, paint);
                canvas.drawCircle(16, 12, 2.3f, paint);
                canvas.drawLine(14, 21, 18, 21, paint);
                break;
            case "phone":
                canvas.drawRoundRect(10, 4, 22, 28, 3, 3, paint);
                canvas.drawLine(14.5f, 24, 17.5f, 24, paint);
                break;
            case "add":
                canvas.drawLine(16, 7, 16, 25, paint);
                canvas.drawLine(7, 16, 25, 16, paint);
                break;
            case "person":
                canvas.drawCircle(16, 11.5f, 5.5f, paint);
                path.moveTo(6.5f, 27); path.cubicTo(7.5f, 20, 11.5f, 18.5f, 16, 18.5f);
                path.cubicTo(20.5f, 18.5f, 24.5f, 20, 25.5f, 27);
                canvas.drawPath(path, paint);
                break;
            case "play-store":
                path.moveTo(10, 6); path.lineTo(25, 16); path.lineTo(10, 26); path.close();
                canvas.drawPath(path, paint);
                break;
            case "video":
                canvas.drawRoundRect(4, 7, 28, 25, 4, 4, paint);
                path.moveTo(13.5f, 11.5f); path.lineTo(20.5f, 16); path.lineTo(13.5f, 20.5f); path.close();
                canvas.drawPath(path, paint);
                break;
            case "system":
                canvas.drawCircle(16, 16, 9.5f, paint);
                canvas.drawLine(16, 11, 16, 17, paint);
                canvas.drawLine(12.5f, 14.5f, 16, 11, paint);
                canvas.drawLine(19.5f, 14.5f, 16, 11, paint);
                canvas.drawLine(12, 21, 20, 21, paint);
                break;
            default:
                canvas.drawLine(6, 10, 26, 10, paint);
                canvas.drawLine(6, 16, 26, 16, paint);
                canvas.drawLine(6, 22, 26, 22, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(11, 10, 3, paint);
                canvas.drawCircle(21, 16, 3, paint);
                canvas.drawCircle(15, 22, 3, paint);
        }
        canvas.restore();
    }
}
