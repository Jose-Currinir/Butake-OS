package cl.butake.tv.inicio;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import java.util.ArrayDeque;

final class Overlay {
    private final Context context;
    private final FrameLayout root;
    private final View underlying;
    private final Runnable layersChanged;
    private final ArrayDeque<Layer> layers = new ArrayDeque<>();

    private static final class Layer {
        final FrameLayout shade;
        final ScrollView panel;
        final View previousFocus;
        final Runnable closed;
        Layer(FrameLayout shade, ScrollView panel, View previousFocus, Runnable closed) {
            this.shade = shade; this.panel = panel; this.previousFocus = previousFocus; this.closed = closed;
        }
    }

    Overlay(Context context, FrameLayout root, View underlying, Runnable layersChanged) {
        this.context = context;
        this.root = root;
        this.underlying = underlying;
        this.layersChanged = layersChanged;
    }

    boolean open() { return !layers.isEmpty(); }

    /** Contenido del panel de arriba (el que cierra Atrás), o null si no hay paneles. */
    View top() { return layers.isEmpty() ? null : layers.peek().panel.getChildAt(0); }

    LinearLayout panel(int width, boolean side, Runnable closed) {
        View focus = root.findFocus();
        if (layers.isEmpty()) underlying.setVisibility(View.INVISIBLE);
        else layers.peek().shade.setVisibility(View.INVISIBLE);
        FrameLayout shade = new FrameLayout(context);
        shade.setBackgroundColor(Theme.SCRIM);
        shade.setAlpha(0);
        shade.setOnClickListener(view -> pop());
        shade.setFocusableInTouchMode(true);
        ScrollView panel = new ScrollView(context);
        if (side) {
            // Panel lateral: vidrio oscuro con borde de luz, como el Centro de control de tvOS.
            android.graphics.drawable.GradientDrawable glass = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xeb26282d, 0xf2141518});
            glass.setCornerRadius(Theme.dp(context, 30));
            glass.setStroke(Math.max(1, Theme.dp(context, 1)), 0x29ffffff);
            panel.setBackground(glass);
            panel.setElevation(Theme.dp(context, 24));
        } else {
            panel.setBackground(Theme.round(context, Theme.GLASS_FILL, Theme.PANEL));
        }
        panel.setClipToOutline(true);
        panel.setVerticalScrollBarEnabled(false);
        panel.setClickable(true);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        // Los botones enfocados crecen un poco: que no se recorten contra el margen del panel.
        content.setClipToPadding(false);
        content.setClipChildren(false);
        int padding = Theme.dp(context, 24);
        content.setPadding(padding, padding, padding, padding);
        panel.addView(content);
        int screen = root.getWidth();
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
            Math.min(Theme.dp(context, width), screen - padding * 2),
            side ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT,
            side ? Gravity.RIGHT | Gravity.CENTER_VERTICAL : Gravity.CENTER);
        params.setMargins(padding, padding, padding, padding);
        shade.addView(panel, params);
        root.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        layers.push(new Layer(shade, panel, focus, closed));
        shade.requestFocus();
        layersChanged.run();
        shade.animate().alpha(1).setDuration(Motion.duration(240)).setInterpolator(Motion.EASE_OUT);
        Motion.enter(panel, side ? 340 : 320, side ? 1 : .94f, side ? params.width : 0, 0, Motion.SPRING);
        return content;
    }

    void pop() {
        if (layers.isEmpty()) return;
        Layer layer = layers.pop();
        // Al cerrar un panel con campo de texto (Buscar, nombre de perfil) se esconde el teclado en pantalla;
        // si no, queda abierto sobre el inicio sin campo al que escribir.
        InputMethodManager teclado = layer.panel.getContext().getSystemService(InputMethodManager.class);
        if (teclado != null) teclado.hideSoftInputFromWindow(layer.panel.getWindowToken(), 0);
        if (layer.closed != null) layer.closed.run();
        View next = layers.isEmpty() ? underlying : layers.peek().shade;
        next.setVisibility(View.VISIBLE);
        if (layer.previousFocus != null && layer.previousFocus.isAttachedToWindow()) layer.previousFocus.requestFocus();
        layer.shade.setClickable(false);
        layer.shade.setFocusable(false);
        layer.panel.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        layer.shade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        layer.panel.animate().cancel();
        float exitScale = Motion.enabled() ? .94f : 1;
        layer.panel.animate().alpha(0).scaleX(exitScale).scaleY(exitScale).setDuration(Motion.duration(200))
            .setInterpolator(Motion.EASE_IN).withLayer();
        layer.shade.animate().alpha(0).setDuration(Motion.duration(200)).setInterpolator(Motion.EASE_IN)
            .withEndAction(() -> root.removeView(layer.shade));
        layersChanged.run();
    }

    void closeAll() { while (open()) pop(); }
}
