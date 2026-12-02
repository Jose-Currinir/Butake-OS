package cl.butake.tv.inicio;

import android.animation.ValueAnimator;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

final class Motion {
    static final Interpolator EASE_OUT = new PathInterpolator(.2f, .9f, .25f, 1);
    static final Interpolator EASE_IN_OUT = new PathInterpolator(.45f, 0, .2f, 1);
    static final Interpolator EASE_IN = new PathInterpolator(.4f, 0, 1, 1);
    static final Interpolator SPRING = t -> {
        if (t == 1f) return 1f;
        double z = .72, w = 12, damped = w * Math.sqrt(1 - z * z);
        return (float) (1 - Math.exp(-z * w * t) *
            (Math.cos(damped * t) + z * w / damped * Math.sin(damped * t)));
    };

    static boolean enabled() { return ValueAnimator.areAnimatorsEnabled(); }
    static int duration(int millis) { return enabled() ? millis : 0; }

    /** Pulsación física: se hunde un poco y vuelve con resorte a su escala de reposo. */
    static void press(View view, float rest) {
        if (!enabled()) return;
        view.animate().cancel();
        view.setScaleX(rest * .94f);
        view.setScaleY(rest * .94f);
        view.animate().scaleX(rest).scaleY(rest).setDuration(160).setInterpolator(SPRING);
    }

    static void enter(View view, int millis, float scale, float x, float y, Interpolator curve) {
        view.animate().cancel();
        view.setAlpha(0);
        if (enabled()) {
            view.setScaleX(scale);
            view.setScaleY(scale);
            view.setTranslationX(x);
            view.setTranslationY(y);
        }
        view.animate().alpha(1).scaleX(1).scaleY(1).translationX(0).translationY(0)
            .setDuration(duration(millis)).setInterpolator(curve).withLayer();
    }
}
