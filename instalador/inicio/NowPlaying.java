package cl.butake.tv.inicio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Reproduciendo ahora: se construye una vez y se actualiza en su lugar, sin perder el foco. */
final class NowPlaying extends LinearLayout {
    interface Actions {
        void command(int key);
        void scan(int key);
        void openPlayer();
        void focused(NowPlaying player);
    }

    final View art, previous, playPause, next;
    private final ImageView cover;
    private final TextView title, artist;
    private final Glyph toggle;
    private final Progress progress;
    private Bitmap shownCover;

    NowPlaying(Context context, boolean hero, Actions actions) {
        super(context);
        setOrientation(VERTICAL);
        setClipChildren(false);
        setClipToPadding(false);
        if (hero) addView(Theme.text(context, "Reproduciendo ahora", Theme.LABEL, Theme.TEXT_SECONDARY, true));

        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        cover = new ImageView(context);
        cover.setBackground(Theme.round(context, Theme.GLASS_FILL, Theme.CARD));
        cover.setClipToOutline(true);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setContentDescription("Abrir reproductor");
        cover.setFocusable(true);
        cover.setClickable(true);
        cover.setDefaultFocusHighlightEnabled(false);
        cover.setOnHoverListener((hovered, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !hovered.isFocused()) hovered.requestFocusFromTouch();
            return false;
        });
        cover.setOnClickListener(view -> actions.openPlayer());
        cover.setOnFocusChangeListener((view, focused) -> {
            if (focused) actions.focused(this);
            view.animate()
            .scaleX(focused ? 1.06f : 1).scaleY(focused ? 1.06f : 1)
            .translationZ(focused ? Theme.dp(context, 16) : 0)
            .setDuration(Motion.duration(focused ? 260 : 180))
            .setInterpolator(focused ? Motion.SPRING : Motion.EASE_OUT);
        });
        cover.setId(generateViewId());
        art = cover;
        int size = Theme.dp(context, hero ? 168 : 60);
        row.addView(cover, new LayoutParams(size, size));

        LinearLayout details = new LinearLayout(context);
        details.setOrientation(VERTICAL);
        details.setClipChildren(false);
        details.setPadding(Theme.dp(context, hero ? 28 : 16), 0, 0, 0);
        title = Theme.text(context, "", hero ? 32 : 16, Theme.TEXT_PRIMARY, true);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        details.addView(title);
        artist = Theme.text(context, "", Theme.BODY, Theme.TEXT_SECONDARY, false);
        artist.setSingleLine();
        artist.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams artistParams = new LayoutParams(-1, -2);
        artistParams.topMargin = Theme.dp(context, 4);
        details.addView(artist, artistParams);

        LinearLayout controls = new LinearLayout(context);
        controls.setClipChildren(false);
        int width = Theme.dp(context, hero ? 64 : 46), height = Theme.dp(context, hero ? 46 : 34);
        previous = control(context, "media-previous", "Anterior", KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_REWIND, actions);
        toggle = new Glyph(context, "media-pause");
        playPause = control(context, toggle, "Pausar", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0, actions);
        next = control(context, "media-next", "Siguiente", KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, actions);
        View[] buttons = {previous, playPause, next};
        for (int i = 0; i < buttons.length; i++) {
            LayoutParams params = new LayoutParams(width, height);
            if (i > 0) params.setMarginStart(Theme.dp(context, 10));
            controls.addView(buttons[i], params);
        }
        LayoutParams controlParams = new LayoutParams(-2, -2);
        controlParams.topMargin = Theme.dp(context, hero ? 18 : 8);
        details.addView(controls, controlParams);
        row.addView(details, new LayoutParams(0, -2, 1));
        LayoutParams rowParams = new LayoutParams(-1, -2);
        rowParams.topMargin = Theme.dp(context, hero ? 10 : 0);
        addView(row, rowParams);

        progress = new Progress(context);
        LayoutParams progressParams = new LayoutParams(-1, Theme.dp(context, hero ? 4 : 3));
        progressParams.topMargin = Theme.dp(context, hero ? 20 : 10);
        addView(progress, progressParams);

        linkHorizontal(cover, previous, playPause, next);
    }

    private static void linkHorizontal(View... views) {
        for (int i = 0; i < views.length; i++) {
            views[i].setNextFocusLeftId(views[Math.max(0, i - 1)].getId());
            views[i].setNextFocusRightId(views[Math.min(views.length - 1, i + 1)].getId());
        }
    }

    void setVertical(int up, int down) {
        for (View view : new View[]{art, previous, playPause, next}) {
            view.setNextFocusUpId(up);
            view.setNextFocusDownId(down);
        }
    }

    private View control(Context context, String symbol, String label, int key, int hold, Actions actions) {
        return control(context, new Glyph(context, symbol), label, key, hold, actions);
    }

    private View control(Context context, Glyph glyph, String label, int key, int hold, Actions actions) {
        LinearLayout button = new LinearLayout(context);
        button.setGravity(Gravity.CENTER);
        button.setId(generateViewId());
        button.setFocusable(true);
        button.setClickable(true);
        button.setDefaultFocusHighlightEnabled(false);
        button.setOnHoverListener((hovered, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !hovered.isFocused()) hovered.requestFocusFromTouch();
            return false;
        });
        button.setContentDescription(label);
        int icon = Theme.dp(context, 22);
        button.addView(glyph, new LayoutParams(icon, icon));
        button.setBackground(Theme.round(context, Theme.GLASS_FILL, Theme.PILL));
        button.setOnFocusChangeListener((view, focused) -> {
            if (focused) actions.focused(this);
            button.setBackground(Theme.round(context, focused ? Theme.GLASS_FILL_FOCUSED : Theme.GLASS_FILL, Theme.PILL));
            glyph.invalidate();
            button.animate().cancel();
            button.animate().scaleX(focused ? 1.1f : 1).scaleY(focused ? 1.1f : 1)
                .translationZ(focused ? Theme.dp(context, 10) : 0)
                .setDuration(Motion.duration(focused ? 240 : 160))
                .setInterpolator(focused ? Motion.SPRING : Motion.EASE_OUT);
        });
        button.setOnClickListener(view -> {
            Motion.press(button, button.isFocused() ? 1.1f : 1);
            actions.command(key);
        });
        if (hold != 0) button.setOnLongClickListener(view -> {
            actions.scan(hold);
            return true;
        });
        return button;
    }

    void bind(MediaController controller) {
        MediaMetadata metadata = controller.getMetadata();
        CharSequence name = metadata == null ? null : metadata.getDescription().getTitle();
        CharSequence subtitle = metadata == null ? null : metadata.getDescription().getSubtitle();
        title.setText(name == null || name.length() == 0 ? "Sin título" : name);
        artist.setText(subtitle == null ? "" : subtitle);
        artist.setVisibility(subtitle == null || subtitle.length() == 0 ? GONE : VISIBLE);
        Bitmap image = Media.artwork(controller);
        if (image != shownCover) {
            shownCover = image;
            cover.setImageBitmap(image);
            if (image != null && Motion.enabled() && isShown()) {
                cover.setAlpha(0f);
                cover.setTranslationX(Theme.dp(getContext(), 12));
                cover.animate().alpha(1).translationX(0).setDuration(350).setInterpolator(Motion.EASE_IN_OUT);
            }
        }
        boolean playing = Media.playing(controller);
        toggle.setSymbol(playing ? "media-pause" : "media-play");
        playPause.setContentDescription(playing ? "Pausar" : "Reproducir");
        long duration = metadata == null ? 0 : metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        progress.bind(controller, duration);
    }

    /** Barra fina de progreso que se interpola sola mientras está visible. */
    private static final class Progress extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private MediaController controller;
        private long duration;
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                invalidate();
                if (isAttachedToWindow() && isShown() && Media.playing(controller)) postDelayed(this, 500);
            }
        };

        Progress(Context context) {
            super(context);
            track.setColor(0x33ffffff);
            fill.setColor(Theme.TEXT_PRIMARY);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void bind(MediaController value, long total) {
            controller = value;
            duration = total;
            setVisibility(total > 0 ? VISIBLE : INVISIBLE);
            removeCallbacks(tick);
            post(tick);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            post(tick);
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(tick);
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            float radius = getHeight() / 2f;
            canvas.drawRoundRect(0, 0, getWidth(), getHeight(), radius, radius, track);
            PlaybackState state = controller == null ? null : controller.getPlaybackState();
            if (state == null || duration <= 0) return;
            long position = state.getPosition();
            if (state.getState() == PlaybackState.STATE_PLAYING) {
                position += (long) ((SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime())
                    * state.getPlaybackSpeed());
            }
            float fraction = Math.max(0, Math.min(1, position / (float) duration));
            if (fraction > 0) canvas.drawRoundRect(0, 0, Math.max(getHeight(), getWidth() * fraction),
                getHeight(), radius, radius, fill);
        }
    }
}
