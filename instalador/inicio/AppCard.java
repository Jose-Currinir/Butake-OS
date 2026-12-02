package cl.butake.tv.inicio;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class AppCard extends LinearLayout {
    private final Equalizer equalizer;
    private final FrameLayout art;
    private final ImageView image;
    private final LinearLayout labels;
    private final int width;
    AppCard(Context context, String title, Drawable icon, Drawable banner, View glyph,
            int width, boolean phone, Runnable launch, java.util.function.Consumer<View> focus,
            java.util.function.BooleanSupplier fastNavigation) {
        super(context);
        setOrientation(VERTICAL);
        setFocusableInTouchMode(true);
        setClickable(true);
        setDefaultFocusHighlightEnabled(false);
        setContentDescription(title);
        setClipChildren(false);
        setClipToPadding(false);
        setOnClickListener(view -> launch.run());

        this.width = width;
        art = new FrameLayout(context);
        int color = phone && icon != null ? iconColor(icon) : 0xff2a2d33;
        art.setBackground(Theme.gradient(context, color, 0xff1a1c20, Theme.CARD));
        art.setClipToOutline(true);
        art.setOutlineSpotShadowColor(Theme.SHADOW);
        addView(art, new LayoutParams(width, width * 9 / 16));

        View content = glyph;
        if (content == null) {
            ImageView picture = new ImageView(context);
            picture.setImageDrawable(banner == null ? icon : banner);
            picture.setScaleType(banner == null ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
            content = picture;
            image = picture;
        } else {
            image = null;
        }
        int iconSize = Theme.dp(context, phone ? 56 : 44);
        art.addView(content, new FrameLayout.LayoutParams(banner == null ? iconSize : -1,
            banner == null ? iconSize : -1, Gravity.CENTER));
        Shine shine = new Shine(context);
        art.addView(shine, new FrameLayout.LayoutParams(-1, -1));
        equalizer = new Equalizer(context);
        FrameLayout.LayoutParams audio = new FrameLayout.LayoutParams(Theme.dp(context, 27),
            Theme.dp(context, 24), Gravity.RIGHT | Gravity.BOTTOM);
        audio.setMargins(0, 0, Theme.dp(context, 8), Theme.dp(context, 8));
        art.addView(equalizer, audio);
        TextView label = Theme.text(context, title, Theme.LABEL, Theme.TEXT_PRIMARY, true);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        // Etiqueta (y detalle opcional) solo bajo la tarjeta enfocada, como tvOS.
        labels = new LinearLayout(context);
        labels.setOrientation(VERTICAL);
        labels.setAlpha(0f);
        labels.setTranslationY(Theme.dp(context, 6));
        labels.setPadding(0, Theme.dp(context, 10), 0, 0);
        labels.addView(label, new LayoutParams(width, -2));
        addView(labels, new LayoutParams(width, -2));
        LinearLayout labelBox = labels;

        setOnFocusChangeListener((view, focused) -> {
            art.animate().cancel();
            labelBox.animate().cancel();
            if (focused) focus.accept(this);
            boolean fast = fastNavigation.getAsBoolean();
            float scale = focused ? 1.12f : 1;
            art.animate().scaleX(scale).scaleY(scale).translationZ(focused ? Theme.dp(context, 24) : 0)
                .setDuration(Motion.duration(fast ? 105 : focused ? 260 : 180))
                .setInterpolator(focused ? Motion.SPRING : Motion.EASE_OUT).withLayer();
            labelBox.animate().alpha(focused ? 1 : 0).translationY(focused ? 0 : Theme.dp(context, 6))
                .setDuration(Motion.duration(180)).withLayer();
            setTranslationZ(focused ? Theme.dp(context, 24) : 0);
            shine.play(focused && !fast);
            if (!focused) resetTilt(art);
        });
        setOnHoverListener((view, event) -> {
            if (event.getAction() == MotionEvent.ACTION_HOVER_EXIT) resetTilt(art);
            if (event.getAction() == MotionEvent.ACTION_HOVER_MOVE && Motion.enabled() && art.getHeight() > 0) {
                if (!hasFocus()) requestFocusFromTouch();
                art.setRotationY(art.getRotationY() * .8f + (event.getX() / width - .5f) * 2);
                art.setRotationX(art.getRotationX() * .8f + (.5f - event.getY() / art.getHeight()) * 2);
            }
            return false;
        });
    }

    void setPlaying(boolean active) { equalizer.setPlaying(active); }

    /** Segunda línea bajo la etiqueta (app de origen en las tarjetas de contenido). */
    void setDetail(CharSequence detail) {
        TextView line = Theme.text(getContext(), detail, Theme.DETAIL, Theme.TEXT_SECONDARY, false);
        line.setGravity(android.view.Gravity.CENTER);
        line.setSingleLine();
        line.setEllipsize(TextUtils.TruncateAt.END);
        line.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        line.setPadding(0, Theme.dp(getContext(), 2), 0, 0);
        labels.addView(line, new LayoutParams(width, -2));
    }

    /** Cambia el contenido por una imagen a sangre (póster cargado en segundo plano), con fundido. */
    void setArtwork(Bitmap bitmap, boolean animate) {
        if (image == null || bitmap == null) return;
        image.setImageBitmap(bitmap);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) image.getLayoutParams();
        if (params.width != -1) {
            params.width = -1;
            params.height = -1;
            image.setLayoutParams(params);
        }
        if (animate && Motion.enabled()) {
            image.setAlpha(0f);
            image.animate().alpha(1).setDuration(220).setInterpolator(Motion.EASE_OUT);
        }
    }

    private static void resetTilt(View view) {
        view.setRotationX(0);
        view.setRotationY(0);
    }

    private static int iconColor(Drawable drawable) {
        Drawable copy = drawable.getConstantState() == null ? drawable : drawable.getConstantState().newDrawable();
        android.graphics.Rect bounds = new android.graphics.Rect(copy.getBounds());
        Bitmap bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        copy.setBounds(0, 0, 8, 8);
        copy.draw(new Canvas(bitmap));
        copy.setBounds(bounds);
        int red = 0, green = 0, blue = 0, count = 0;
        for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
            int pixel = bitmap.getPixel(x, y);
            if (android.graphics.Color.alpha(pixel) < 128) continue;
            red += (pixel >> 16) & 255; green += (pixel >> 8) & 255; blue += pixel & 255; count++;
        }
        bitmap.recycle();
        if (count == 0) return 0xff2a2d33;
        return android.graphics.Color.rgb(red * 35 / (count * 100), green * 35 / (count * 100), blue * 35 / (count * 100));
    }

    private static final class Shine extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Matrix matrix = new android.graphics.Matrix();
        private final LinearGradient gradient;
        private ValueAnimator sweep;
        private float fraction;
        Shine(Context context) {
            super(context);
            gradient = new LinearGradient(0, 0, Theme.dp(context, 90), Theme.dp(context, 35),
                new int[]{0x00ffffff, 0x2effffff, 0x00ffffff}, null, Shader.TileMode.CLAMP);
            paint.setShader(gradient);
            setVisibility(INVISIBLE);
        }
        void play(boolean focused) {
            if (sweep != null) sweep.cancel();
            setVisibility(INVISIBLE);
            if (!focused || !Motion.enabled()) return;
            sweep = ValueAnimator.ofFloat(0, 1);
            sweep.setStartDelay(80);
            sweep.setDuration(650);
            sweep.setInterpolator(Motion.EASE_IN_OUT);
            sweep.addUpdateListener(value -> {
                fraction = (Float) value.getAnimatedValue();
                setVisibility(VISIBLE);
                invalidate();
            });
            sweep.start();
        }
        @Override protected void onDraw(Canvas canvas) {
            matrix.setTranslate((getWidth() + Theme.dp(getContext(), 230)) * fraction - Theme.dp(getContext(), 160), 0);
            gradient.setLocalMatrix(matrix);
            canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        }
    }
}
