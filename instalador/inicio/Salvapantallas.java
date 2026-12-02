package cl.butake.tv.inicio;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Salvapantallas de Butake OS: un marco de fotos con la galería del perfil en uso (o el Valle de la Luna si no hay
 * fotos), con un acercamiento lento y fundido entre fotos cada 40 segundos, y la hora y la fecha abajo a la izquierda.
 * Cualquier tecla del mando lo cierra.
 */
public class Salvapantallas extends DreamService {
    private static final long CAMBIO_MS = 40_000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<File> photos = new ArrayList<>();
    private ImageView front, back;
    private TextView time, date;
    private int index;

    @Override public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        setScreenBright(true);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xff000000);
        back = image();
        front = image();
        root.addView(back, new FrameLayout.LayoutParams(-1, -1));
        root.addView(front, new FrameLayout.LayoutParams(-1, -1));
        // Degradado abajo para que la hora se lea sobre cualquier foto.
        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
            new int[]{0x99000000, 0x33000000, 0x00000000}));
        root.addView(shade, new FrameLayout.LayoutParams(-1, Theme.dp(this, 260), Gravity.BOTTOM));
        LinearLayout clock = new LinearLayout(this);
        clock.setOrientation(LinearLayout.VERTICAL);
        time = Theme.text(this, "", 64, 0xffffffff, true);
        time.setShadowLayer(Theme.dp(this, 10), 0, Theme.dp(this, 2), 0x99000000);
        date = Theme.text(this, "", 20, 0xd9ffffff, false);
        date.setShadowLayer(Theme.dp(this, 8), 0, Theme.dp(this, 2), 0x99000000);
        clock.addView(time);
        clock.addView(date);
        FrameLayout.LayoutParams clockParams = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        clockParams.setMargins(Theme.dp(this, Theme.SAFE_X), 0, 0, Theme.dp(this, 40));
        root.addView(clock, clockParams);
        setContentView(root);
        loadPhotos();
    }

    private ImageView image() {
        ImageView view = new ImageView(this);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return view;
    }

    /** Fotos de la galería del perfil en uso, empezando por la que está de fondo. */
    private void loadPhotos() {
        SharedPreferences appearance = getSharedPreferences("appearance", MODE_PRIVATE);
        String owner = new Profiles(appearance).current();
        Gallery gallery = new Gallery(getFilesDir(), appearance, owner);
        List<String> ids = gallery.ids();
        int start = Math.max(0, ids.indexOf(gallery.current()));
        for (int i = 0; i < ids.size(); i++) {
            File crop = gallery.crop(ids.get((start + i) % ids.size()));
            if (crop.isFile()) photos.add(crop);
        }
    }

    @Override public void onDreamingStarted() {
        super.onDreamingStarted();
        tick.run();
        show(front, 0);
        handler.postDelayed(next, CAMBIO_MS);
    }

    @Override public void onDreamingStopped() {
        handler.removeCallbacksAndMessages(null);
        super.onDreamingStopped();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Date now = new Date();
            boolean h24 = DateFormat.is24HourFormat(Salvapantallas.this);
            time.setText(DateFormat.format(h24 ? "HH:mm" : "h:mm", now));
            String day = DateFormat.format(DateFormat.getBestDateTimePattern(new Locale("es", "CL"), "EEEEdMMMM"), now).toString();
            date.setText(day.isEmpty() ? day : Character.toUpperCase(day.charAt(0)) + day.substring(1));
            handler.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000);
        }
    };

    private final Runnable next = new Runnable() {
        @Override public void run() {
            if (photos.size() > 1) {
                index = (index + 1) % photos.size();
                ImageView incoming = back;
                back = front;
                front = incoming;
                front.bringToFront();
                show(front, index);
                front.setAlpha(0f);
                front.animate().alpha(1f).setDuration(1800);
            }
            handler.postDelayed(this, CAMBIO_MS);
        }
    };

    /** Muestra la foto i con un acercamiento lento (Ken Burns) durante el tiempo que está en pantalla. */
    private void show(ImageView view, int i) {
        Bitmap bitmap = null;
        if (!photos.isEmpty()) bitmap = BitmapFactory.decodeFile(photos.get(i).getPath());
        if (bitmap == null) bitmap = BitmapFactory.decodeResource(getResources(), R.drawable.atacama);
        view.setImageBitmap(bitmap);
        view.animate().cancel();
        view.setScaleX(1f);
        view.setScaleY(1f);
        view.setTranslationX(0f);
        float drift = (i % 2 == 0 ? 1 : -1) * getResources().getDisplayMetrics().widthPixels * .02f;
        view.animate().scaleX(1.08f).scaleY(1.08f).translationX(drift).setDuration(CAMBIO_MS + 2000)
            .setInterpolator(Motion.EASE_IN_OUT);
    }
}
