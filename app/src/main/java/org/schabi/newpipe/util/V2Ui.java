package org.schabi.newpipe.util;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import org.schabi.newpipe.R;

/**
 * Small view helpers for the Prism v2 look: headings, body text, pill chips and cards.
 */
public final class V2Ui {
    private V2Ui() { }

    public static int dp(@NonNull final Context context, final float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static int color(@NonNull final Context context, final int colorRes) {
        return context.getResources().getColor(colorRes, context.getTheme());
    }

    public static Typeface headingFace() {
        return Typeface.create("sans-serif-medium", Typeface.BOLD);
    }

    public static Typeface bodyFace() {
        return Typeface.create("sans-serif", Typeface.NORMAL);
    }

    public static TextView heading(@NonNull final Context context, final String text,
                                   final float sp) {
        final TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(sp);
        view.setTypeface(headingFace());
        view.setTextColor(color(context, R.color.v2_text));
        view.setLetterSpacing(-0.02f);
        return view;
    }

    public static TextView body(@NonNull final Context context, final String text,
                                final float sp, final int colorRes) {
        final TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(sp);
        view.setTypeface(bodyFace());
        view.setTextColor(color(context, colorRes));
        return view;
    }

    /** A rounded pill, filled when selected; at least 40dp tall. */
    public static TextView chip(@NonNull final Context context, final String label,
                                final boolean selected) {
        final TextView chip = new TextView(context);
        chip.setText(label);
        chip.setTextSize(14);
        chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        chip.setGravity(Gravity.CENTER);
        chip.setMinHeight(dp(context, 40));
        chip.setPadding(dp(context, 16), 0, dp(context, 16), 0);
        styleChip(chip, selected);
        return chip;
    }

    public static void styleChip(@NonNull final TextView chip, final boolean selected) {
        final Context context = chip.getContext();
        chip.setBackgroundResource(selected ? R.drawable.v2_chip_on : R.drawable.v2_chip);
        chip.setTextColor(color(context,
                selected ? R.color.v2_ground : R.color.v2_text));
    }

    /** Vertical card with the v2 surface and 22dp corners. */
    public static LinearLayout card(@NonNull final Context context) {
        final LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.v2_card);
        card.setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 16));
        card.setClickable(true);
        card.setFocusable(true);
        return card;
    }

    public static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** Adds margins in dp to a view that is already in a parent with margin-capable params. */
    public static void margins(final View view, final int start, final int top, final int end,
                               final int bottom) {
        final Context context = view.getContext();
        final ViewGroup.LayoutParams params = view.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) params).setMargins(dp(context, start),
                    dp(context, top), dp(context, end), dp(context, bottom));
            view.setLayoutParams(params);
        }
    }
}
