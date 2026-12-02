package cl.butake.remote;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Mandos Butake: vincula Apple TV Remote (HomeKit, mediante el servicio butake-remote) y explica Google TV.
 * Mismo lenguaje visual que Butake Inicio: vidrio, blanco sobre oscuro, foco con resorte. Sin emojis.
 */
public final class RemoteActivity extends Activity {
    private static final int TEXT = 0xffffffff, SECONDARY = 0xb3ffffff, TERTIARY = 0x73ffffff;
    private static final int GLASS = 0x1fffffff, GLASS_FOCUSED = 0xf2ffffff, DARK = 0xff111111;
    private static final int OK = 0xff34c759, WAIT = 0xffffb340, ERROR = 0xffff6b5e;
    private static final long POLL_MILLIS = 5000;
    private static final Interpolator SPRING = t -> {
        if (t == 1f) return 1f;
        double z = .72, w = 12, d = w * Math.sqrt(1 - z * z);
        return (float) (1 - Math.exp(-z * w * t) * (Math.cos(d * t) + z * w / d * Math.sin(d * t)));
    };
    private static final Interpolator EASE_OUT = new PathInterpolator(.2f, .9f, .25f, 1);

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextView appleStatus, appleCode, appleHelp, codeCaption;
    private Dot appleDot;
    private LinearLayout appleSteps;
    private TextView toggle, refresh, back;
    private String lastReply = "";
    private boolean enabled, busy, resumed;
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            if (!busy) query("status", false);
            appleStatus.postDelayed(this, POLL_MILLIS);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{0xff1b1e24, 0xff0e1014, 0xff0a0b0d}));
        LinearLayout page = column();
        page.setClipChildren(false);
        page.setClipToPadding(false);
        page.setPadding(dp(48), dp(30), dp(48), dp(28));
        scroll.addView(page);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setClipChildren(false);
        LinearLayout titles = column();
        TextView title = text("Mandos", 40, TEXT, true);
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        titles.addView(title);
        add(titles, text("Usa tu iPhone o tu Android como mando de Butake TV.", 18, SECONDARY, false), 2);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        back = pill("Volver", this::finish);
        header.addView(back, new LinearLayout.LayoutParams(-2, dp(48)));
        page.addView(header);

        LinearLayout cards = new LinearLayout(this);
        boolean wide = getResources().getConfiguration().screenWidthDp >= 760;
        cards.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        cards.setBaselineAligned(false);
        cards.setClipChildren(false);
        add(page, cards, 26);

        // iPhone · Apple TV Remote
        LinearLayout apple = card("Casa y Siri", "iPhone: encender, apagar y volumen");
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        appleDot = new Dot();
        statusRow.addView(appleDot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        appleStatus = text("Comprobando…", 16, TEXT, true);
        appleStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-2, -2);
        statusParams.setMarginStart(dp(10));
        statusRow.addView(appleStatus, statusParams);
        add(apple, statusRow, 16);
        codeCaption = text("Código de Casa", 14, TERTIARY, true);
        codeCaption.setVisibility(View.GONE);
        add(apple, codeCaption, 16);
        appleCode = text("", 40, TEXT, true);
        appleCode.setTypeface(Typeface.create("monospace", Typeface.BOLD));
        appleCode.setLetterSpacing(.06f);
        appleCode.setVisibility(View.GONE);
        add(apple, appleCode, 2);
        appleHelp = text("", 16, SECONDARY, false);
        add(apple, appleHelp, 10);
        appleSteps = column();
        add(apple, appleSteps, 8);
        LinearLayout actions = new LinearLayout(this);
        actions.setClipChildren(false);
        toggle = pill("Activar Casa", () -> query(enabled ? "disable" : "enable", true));
        refresh = pill("Comprobar", () -> query("status", true));
        actions.addView(toggle, new LinearLayout.LayoutParams(-2, dp(48)));
        LinearLayout.LayoutParams refreshParams = new LinearLayout.LayoutParams(-2, dp(48));
        refreshParams.setMarginStart(dp(10));
        actions.addView(refresh, refreshParams);
        add(apple, actions, 18);

        // Android · Google TV
        LinearLayout google = card("Mando del teléfono", "iPhone y Android · app Google TV · recomendado");
        boolean googleAvailable = hasGoogleRemote();
        LinearLayout googleRow = new LinearLayout(this);
        googleRow.setGravity(Gravity.CENTER_VERTICAL);
        Dot googleDot = new Dot();
        googleDot.color = googleAvailable ? OK : ERROR;
        googleRow.addView(googleDot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        TextView googleStatus = text(googleAvailable ? "Disponible" : "Servicio no disponible", 16, TEXT, true);
        LinearLayout.LayoutParams googleParams = new LinearLayout.LayoutParams(-2, -2);
        googleParams.setMarginStart(dp(10));
        googleRow.addView(googleStatus, googleParams);
        add(google, googleRow, 16);
        if (googleAvailable) {
            LinearLayout steps = column();
            step(steps, 1, "Instala Google TV (App Store o Google Play) y conecta el teléfono a la misma red.");
            step(steps, 2, "Abre Google TV y toca el botón de mando, abajo a la derecha.");
            step(steps, 3, "Elige Butake OS y escribe el código que aparece en esta pantalla.");
            add(google, steps, 14);
        } else {
            add(google, text("El servicio de mando de Google TV no está instalado en este sistema.",
                16, SECONDARY, false), 10);
        }

        // Primero el mando del teléfono (Google TV): es el que sirve en iPhone y Android.
        cards.addView(google, new LinearLayout.LayoutParams(wide ? 0 : -1, -2, wide ? 1 : 0));
        LinearLayout.LayoutParams appleLayout = new LinearLayout.LayoutParams(wide ? 0 : -1, -2, wide ? 1.1f : 0);
        if (wide) appleLayout.setMarginStart(dp(18)); else appleLayout.topMargin = dp(18);
        cards.addView(apple, appleLayout);

        add(page, text("Con cualquier mando: Inicio dos veces cambia de app · Info o Menú abre el Centro de control.",
            14, TERTIARY, false), 22);

        setContentView(scroll);
        enter(apple, 0);
        enter(google, 70);
        back.setNextFocusDownId(toggle.getId());
        toggle.setNextFocusUpId(back.getId());
        refresh.setNextFocusUpId(back.getId());
        toggle.setNextFocusRightId(refresh.getId());
        refresh.setNextFocusLeftId(toggle.getId());
        toggle.requestFocus();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        appleStatus.removeCallbacks(poll);
        query("status", true);
        appleStatus.postDelayed(poll, POLL_MILLIS);
    }

    @Override protected void onPause() {
        resumed = false;
        appleStatus.removeCallbacks(poll);
        super.onPause();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) return;
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller != null) {
            controller.hide(WindowInsets.Type.systemBars());
            controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    private boolean hasGoogleRemote() {
        try {
            return getPackageManager().getApplicationInfo("com.google.android.tv.remote.service", 0).enabled;
        } catch (PackageManager.NameNotFoundException ignored) {
            return false;
        }
    }

    /** Consulta el servicio. Las consultas automáticas no muestran "Comprobando…" para no parpadear. */
    private void query(String command, boolean visible) {
        if (busy) return;
        busy = true;
        if (visible) {
            toggle.setEnabled(false);
            refresh.setEnabled(false);
            if (!"status".equals(command)) appleStatus.setText(command.equals("enable") ? "Activando…" : "Desactivando…");
        }
        worker.execute(() -> {
            String reply = request(command);
            runOnUiThread(() -> {
                busy = false;
                if (!isDestroyed()) render(reply, visible);
            });
        });
    }

    private String request(String command) {
        try (LocalSocket socket = new LocalSocket()) {
            socket.connect(new LocalSocketAddress("butake.remote.setup"));
            socket.setSoTimeout(1800);
            socket.getOutputStream().write((command + "\n").getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII)).readLine();
        } catch (IOException unavailable) {
            return null;
        }
    }

    private void render(String reply, boolean visible) {
        toggle.setEnabled(true);
        refresh.setEnabled(true);
        String key = reply == null ? "" : reply;
        if (!visible && key.equals(lastReply)) return;
        lastReply = key;
        enabled = reply != null && reply.matches("[0-9]{8}");
        boolean off = "off".equals(reply);
        appleDot.color = enabled ? OK : off ? WAIT : ERROR;
        appleDot.invalidate();
        appleStatus.setText(enabled ? "Activo · listo para vincular" : off ? "Desactivado" : "Servicio no disponible");
        boolean codeWasVisible = appleCode.getVisibility() == View.VISIBLE;
        appleCode.setText(enabled ? reply.substring(0, 3) + "-" + reply.substring(3, 5) + "-" + reply.substring(5) : "");
        appleCode.setVisibility(enabled ? View.VISIBLE : View.GONE);
        codeCaption.setVisibility(enabled ? View.VISIBLE : View.GONE);
        if (enabled && !codeWasVisible) enter(appleCode, 0);
        appleSteps.removeAllViews();
        if (enabled) {
            appleHelp.setText("Solo la primera vez:");
            step(appleSteps, 1, "En el iPhone abre Casa, toca + y luego Añadir accesorio.");
            step(appleSteps, 2, "Toca Más opciones, elige Butake TV y escribe este código.");
            step(appleSteps, 3, "Listo: «Oye Siri, apaga Butake TV» o úsalo desde Casa.");
        } else if (off) {
            appleHelp.setText("Actívalo para encender, apagar y cambiar el volumen desde Casa o con Siri. Para usar el teléfono como mando, usa Google TV.");
        } else {
            appleHelp.setText("No se pudo hablar con el servicio de mando. Reinicia la TV si sigue así; esta pantalla vuelve a comprobar sola cada pocos segundos.");
        }
        toggle.setText(enabled ? "Desactivar Casa" : "Activar Casa");
        toggle.setVisibility(enabled || off ? View.VISIBLE : View.GONE);
        if (getCurrentFocus() == null || getCurrentFocus().getVisibility() != View.VISIBLE) {
            (toggle.getVisibility() == View.VISIBLE ? toggle : refresh).requestFocus();
        }
        back.setNextFocusDownId(toggle.getVisibility() == View.VISIBLE ? toggle.getId() : refresh.getId());
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    private void step(LinearLayout parent, int number, String body) {
        LinearLayout row = new LinearLayout(this);
        TextView badge = text(String.valueOf(number), 13, DARK, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(round(0xe6ffffff, 999));
        row.addView(badge, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView text = text(body, 16, SECONDARY, false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginStart(dp(12));
        row.addView(text, params);
        add(parent, row, 8);
    }

    private LinearLayout card(String platform, String service) {
        LinearLayout card = column();
        card.setClipChildren(false);
        card.setClipToPadding(false);
        card.setPadding(dp(26), dp(24), dp(26), dp(24));
        card.setBackground(round(GLASS, 28));
        TextView title = text(platform, 28, TEXT, true);
        if (android.os.Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        card.addView(title);
        add(card, text(service, 16, SECONDARY, false), 2);
        return card;
    }

    private TextView pill(String label, Runnable pressed) {
        TextView button = text(label, 17, TEXT, true);
        button.setId(View.generateViewId());
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(22), 0, dp(22), 0);
        button.setFocusable(true);
        button.setClickable(true);
        button.setDefaultFocusHighlightEnabled(false);
        button.setBackground(round(GLASS, 999));
        button.setOnFocusChangeListener((view, focused) -> {
            button.setBackground(round(focused ? GLASS_FOCUSED : GLASS, 999));
            button.setTextColor(focused ? DARK : TEXT);
            button.animate().cancel();
            button.animate().scaleX(focused ? 1.06f : 1).scaleY(focused ? 1.06f : 1)
                .translationZ(focused ? dp(10) : 0).setDuration(focused ? 240 : 160)
                .setInterpolator(focused ? SPRING : EASE_OUT);
        });
        button.setOnHoverListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER && !view.isFocused()) view.requestFocus();
            return false;
        });
        button.setOnClickListener(view -> {
            float rest = button.isFocused() ? 1.06f : 1;
            button.setScaleX(rest * .94f);
            button.setScaleY(rest * .94f);
            button.animate().scaleX(rest).scaleY(rest).setDuration(160).setInterpolator(SPRING);
            pressed.run();
        });
        return button;
    }

    private void enter(View view, long delay) {
        view.setAlpha(0f);
        view.setTranslationY(dp(16));
        view.animate().alpha(1).translationY(0).setStartDelay(delay).setDuration(380).setInterpolator(EASE_OUT);
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private LinearLayout column() {
        LinearLayout result = new LinearLayout(this);
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }

    private TextView text(String label, int size, int color, boolean medium) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private void add(LinearLayout parent, View child, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(margin);
        parent.addView(child, params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Punto de estado dibujado (verde, ámbar o rojo). */
    private final class Dot extends View {
        int color = TERTIARY;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Dot() {
            super(RemoteActivity.this);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            paint.setColor(color);
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) / 2f, paint);
        }
    }
}
