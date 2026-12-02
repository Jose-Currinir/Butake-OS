package cl.butake.tv.inicio;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.widget.TextView;

final class Theme {
    static final int TEXT_PRIMARY = 0xffffffff;
    static final int TEXT_SECONDARY = 0xb3ffffff;
    static final int TEXT_TERTIARY = 0x73ffffff;
    static final int GLASS_FILL = 0x33ffffff;
    static final int GLASS_FILL_FOCUSED = 0xf2ffffff;
    static final int DARK_TEXT = 0xff111111;
    static final int SCRIM = 0x99000000;
    static final int SHADOW = 0x80000000;
    static final int BACKGROUND = 0xff0a0b0d;
    static final int SAFE_X = 48, SAFE_Y = 27, GAP = 28, CARD = 14, PANEL = 28, PILL = 999;
    static final int HERO = 44, TITLE = 30, SUBTITLE = 18, LABEL = 15, ROW = 18, BODY = 16, CLOCK = 20, CREDIT = 11,
        DETAIL = 12, SECTION = 17;

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context context, CharSequence value, int size, int color, boolean medium) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    static GradientDrawable round(Context context, int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radius));
        return shape;
    }

    static GradientDrawable gradient(Context context, int first, int last, int radius) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{first, last});
        shape.setCornerRadius(dp(context, radius));
        return shape;
    }
}
