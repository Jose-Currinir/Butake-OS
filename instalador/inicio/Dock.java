package cl.butake.tv.inicio;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/**
 * Barra para el mouse: al llevar el puntero a cualquier punto del borde inferior de la pantalla aparece sobre
 * cualquier app con Atrás, Inicio, Apps abiertas y Centro de control. Una TV no tiene barra de navegación, y
 * sin esto no hay forma de salir de una app usando solo el mouse.
 */
public final class Dock extends AccessibilityService {
    static final String ACTION_SWITCHER = "cl.butake.tv.inicio.SWITCHER";
    static final String ACTION_CONTROL = "cl.butake.tv.inicio.CONTROL";
    static final String ACTION_WELCOME = "cl.butake.tv.inicio.BIENVENIDA";
    /** Alto de la franja sensible: lo justo para atrapar el puntero en el borde sin tapar botones de las apps. */
    private static final int EDGE = 10;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windows;
    private Handle strip;
    private LinearLayout dock;
    private boolean shown, launcherInFront, hovering;
    private final Runnable show = this::showDock;
    /** Ocultar solo si el puntero ya no está sobre la barra ni sobre el borde. */
    private final Runnable hide = () -> { if (!hovering) hideDock(); };
    private final Runnable sync = this::syncWithTopTask;

    @Override protected void onServiceConnected() {
        windows = getSystemService(WindowManager.class);
        strip = new Handle(this);
        strip.setOnHoverListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_HOVER_ENTER || action == MotionEvent.ACTION_HOVER_MOVE) {
                hovering = true;
                strip.setLit(true);
                handler.removeCallbacks(hide);
                if (!shown && !handler.hasCallbacks(show)) handler.postDelayed(show, 150);
            } else if (action == MotionEvent.ACTION_HOVER_EXIT) {
                hovering = false;
                strip.setLit(false);
                handler.removeCallbacks(show);
                if (shown) handler.postDelayed(hide, 900);
            }
            return true;
        });
        // Clic o toque en el borde (o en la manija) también la abre: sirve con pantalla táctil y con mando de aire.
        strip.setOnClickListener(view -> showDock());
        // Franja invisible a lo ancho de todo el borde inferior, con la manija visible al centro.
        windows.addView(strip, params(WindowManager.LayoutParams.MATCH_PARENT, Theme.dp(this, EDGE)));
        dock = buildDock();
        current = this;
        launcherInFront = topIsLauncher(launcherVisible);
        updateStrip();
    }

    private WindowManager.LayoutParams params(int width, int height) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(width, height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        params.setTitle("Butake barra");
        return params;
    }

    /** Dock de vidrio oscuro: cuatro botones con ícono y nombre, como el resto de Butake Inicio. */
    private LinearLayout buildDock() {
        LinearLayout column = new LinearLayout(this) {
            // Todo el puntero que pasa por la ventana, también sobre los botones: la barra sigue mientras se use.
            @Override public boolean dispatchHoverEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) {
                    hovering = false;
                    handler.removeCallbacks(hide);
                    handler.postDelayed(hide, 900);
                } else {
                    hovering = true;
                    handler.removeCallbacks(hide);
                }
                return super.dispatchHoverEvent(event);
            }
        };
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        column.setPadding(Theme.dp(this, 18), Theme.dp(this, 14), Theme.dp(this, 18), Theme.dp(this, 12));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setClipChildren(false);
        bar.setClipToPadding(false);
        int pad = Theme.dp(this, 7);
        bar.setPadding(pad, pad, pad, pad);
        GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xf02a2c31, 0xf517181b});
        glass.setCornerRadius(Theme.dp(this, 24));
        glass.setStroke(Math.max(1, Theme.dp(this, 1)), 0x33ffffff);
        bar.setBackground(glass);
        bar.setElevation(Theme.dp(this, 16));
        bar.setOutlineSpotShadowColor(0xcc000000);
        bar.addView(button("back", "Atrás", () -> performGlobalAction(GLOBAL_ACTION_BACK)));
        bar.addView(button("home", "Inicio", this::goHome));
        View divider = new View(this);
        divider.setBackgroundColor(0x2effffff);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(Math.max(1, Theme.dp(this, 1)), Theme.dp(this, 36));
        dividerParams.setMargins(Theme.dp(this, 6), 0, Theme.dp(this, 6), 0);
        bar.addView(divider, dividerParams);
        bar.addView(button("switch", "Apps abiertas", () -> openLauncher(ACTION_SWITCHER)));
        bar.addView(button("settings", "Centro de control", () -> openLauncher(ACTION_CONTROL)));
        // Ancho propio: con MATCH_PARENT (el valor por defecto) tomaría el ancho de la columna y se estiraría.
        column.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT));
        return column;
    }

    private View button(String symbol, String label, Runnable action) {
        DockButton item = new DockButton(this, symbol, label);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(Theme.dp(this, 96), Theme.dp(this, 64));
        params.setMargins(Theme.dp(this, 2), 0, Theme.dp(this, 2), 0);
        item.setLayoutParams(params);
        item.setOnClickListener(view -> {
            Motion.press(item, 1.06f);
            // Se ejecuta tras el gesto de pulsar: la barra se va con la acción, sin quedar encima de la app nueva.
            handler.postDelayed(() -> { hideDock(); action.run(); }, Motion.enabled() ? 90 : 0);
        });
        return item;
    }

    /** Botón de la barra: ícono arriba y nombre debajo; blanco con texto oscuro al pasar el mouse o pulsarlo. */
    private static final class DockButton extends LinearLayout {
        private final Glyph glyph;
        private final TextView name;
        private boolean lit;

        DockButton(Context context, String symbol, String label) {
            super(context);
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            setClickable(true);
            setFocusable(false);
            setContentDescription(label);
            glyph = new Glyph(context, symbol);
            glyph.followPressed = true;
            addView(glyph, new LinearLayout.LayoutParams(Theme.dp(context, 24), Theme.dp(context, 24)));
            name = Theme.text(context, label, 12, Theme.TEXT_SECONDARY, true);
            name.setSingleLine();
            name.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            nameParams.topMargin = Theme.dp(context, 5);
            addView(name, nameParams);
        }

        @Override public void onHoverChanged(boolean hovered) {
            super.onHoverChanged(hovered);
            style(hovered || isPressed());
        }

        @Override public void setPressed(boolean pressed) {
            super.setPressed(pressed);
            style(pressed || isHovered());
        }

        private void style(boolean on) {
            if (on == lit) return;
            lit = on;
            setBackground(on ? Theme.round(getContext(), Theme.GLASS_FILL_FOCUSED, 18) : null);
            name.setTextColor(on ? Theme.DARK_TEXT : Theme.TEXT_SECONDARY);
            glyph.invalidate();
            animate().cancel();
            animate().scaleX(on ? 1.06f : 1).scaleY(on ? 1.06f : 1).translationY(on ? -Theme.dp(getContext(), 2) : 0)
                .setDuration(Motion.duration(on ? 240 : 160)).setInterpolator(on ? Motion.SPRING : Motion.EASE_OUT);
        }
    }

    /**
     * Inicio de Butake directo, sin pasar por GLOBAL_ACTION_HOME: Android ignora esa acción cuando el equipo
     * no está marcado como configurado. Si el lanzador no llega al frente, queda la acción global de respaldo.
     */
    private void goHome() {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .setClass(this, Inicio.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        launchOrFallBack(home);
    }

    private void openLauncher(String action) {
        launchOrFallBack(new Intent(this, Inicio.class).setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private void launchOrFallBack(Intent intent) {
        try {
            startActivity(intent);
        } catch (RuntimeException unavailable) {
            performGlobalAction(GLOBAL_ACTION_HOME);
            return;
        }
        handler.postDelayed(() -> {
            if (!launcherVisible && !topIsLauncher(false)) performGlobalAction(GLOBAL_ACTION_HOME);
        }, 900);
    }

    private void showDock() {
        handler.removeCallbacks(show);
        if (dock == null || launcherInFront) return;
        if (shown) {
            // Ya visible (por ejemplo, la que se muestra sola al salir de Inicio): un toque más le da otros 4 s.
            handler.removeCallbacks(hide);
            handler.postDelayed(hide, 4000);
            return;
        }
        shown = true;
        dock.animate().cancel();
        if (!dock.isAttachedToWindow()) {
            windows.addView(dock, params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT));
        }
        Motion.enter(dock, 340, .92f, 0, Theme.dp(this, 40), Motion.SPRING);
        handler.removeCallbacks(hide);
        handler.postDelayed(hide, 4000);
    }

    private void hideDock() {
        handler.removeCallbacks(hide);
        handler.removeCallbacks(show);
        if (!shown) return;
        shown = false;
        LinearLayout leaving = dock;
        leaving.animate().cancel();
        leaving.animate().alpha(0).translationY(Theme.dp(this, 30)).setDuration(Motion.duration(180))
            .setInterpolator(Motion.EASE_IN).withEndAction(() -> {
                if (!shown && leaving.isAttachedToWindow()) windows.removeView(leaving);
            });
    }

    private static Dock current;
    private static boolean launcherVisible;

    /** El lanzador avisa cuándo está en pantalla (corre en el mismo proceso). */
    static void setLauncherVisible(boolean visible) {
        launcherVisible = visible;
        Dock dock = current;
        if (dock != null) dock.handler.post(() -> dock.launcherChanged(visible));
    }

    private void launcherChanged(boolean visible) {
        if (visible == launcherInFront) return;
        boolean wasLauncher = launcherInFront;
        launcherInFront = visible;
        updateStrip();
        // Las primeras veces que se sale a una app, la barra se muestra sola para enseñar dónde está.
        if (wasLauncher && !visible) {
            android.content.SharedPreferences prefs = getSharedPreferences("dock", MODE_PRIVATE);
            int taught = prefs.getInt("teach", 0);
            if (taught < 5) {
                prefs.edit().putInt("teach", taught + 1).apply();
                handler.postDelayed(show, 1200);
            }
        }
    }

    /**
     * Respaldo del aviso del lanzador: si el proceso se reinició con otra app delante (por ejemplo tras una
     * actualización), el lanzador no avisa nada. Cada cambio de ventana se compara con la tarea de arriba.
     */
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        // Historial propio de apps abiertas para "Apps abiertas" (solo el nombre del paquete, nada del contenido).
        if (event.getPackageName() != null) Tasks.seen(this, event.getPackageName().toString());
        handler.removeCallbacks(sync);
        handler.postDelayed(sync, 250);
    }

    private void syncWithTopTask() {
        boolean front = topIsLauncher(launcherInFront);
        if (front != launcherInFront) launcherChanged(front);
    }

    /** ¿Está Inicio arriba? Si no se puede saber, devuelve el valor que se le pasa. */
    private boolean topIsLauncher(boolean unknown) {
        try {
            List<ActivityManager.RunningTaskInfo> tasks = getSystemService(ActivityManager.class).getRunningTasks(1);
            if (tasks == null || tasks.isEmpty() || tasks.get(0).topActivity == null) return unknown;
            ComponentName top = tasks.get(0).topActivity;
            return getPackageName().equals(top.getPackageName()) && Inicio.class.getName().equals(top.getClassName());
        } catch (RuntimeException unavailable) {
            return unknown;
        }
    }

    private void updateStrip() {
        if (strip == null) return;
        strip.setVisibility(launcherInFront ? View.GONE : View.VISIBLE);
        if (launcherInFront) {
            hovering = false;
            hideDock();
        }
    }

    /** Franja del borde: transparente, con una pastilla blanca y fina al centro que se ilumina al acercarse. */
    private static final class Handle extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean lit;

        Handle(Context context) {
            super(context);
            paint.setColor(0x8cffffff);
            paint.setShadowLayer(Theme.dp(context, 2), 0, 0, 0x80000000);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
            setClickable(true);
            setContentDescription("Barra de Butake: Atrás, Inicio, Apps abiertas y Centro de control");
        }

        void setLit(boolean value) {
            if (value == lit) return;
            lit = value;
            paint.setColor(value ? 0xf2ffffff : 0x8cffffff);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float width = Theme.dp(getContext(), lit ? 132 : 112), height = Theme.dp(getContext(), 4);
            float left = (getWidth() - width) / 2f, top = getHeight() - height - Theme.dp(getContext(), 3);
            canvas.drawRoundRect(left, top, left + width, top + height, height / 2, height / 2, paint);
        }
    }

    @Override public void onInterrupt() {}

    @Override public void onDestroy() {
        if (current == this) current = null;
        handler.removeCallbacksAndMessages(null);
        if (strip != null && strip.isAttachedToWindow()) windows.removeView(strip);
        if (dock != null && dock.isAttachedToWindow()) windows.removeView(dock);
        super.onDestroy();
    }
}
