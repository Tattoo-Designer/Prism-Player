package org.schabi.newpipe.util;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

import org.schabi.newpipe.R;

/**
 * A short welcome card, shown once, that explains the four tabs and the main gestures.
 */
public final class V2Onboarding {
    private static final String SHOWN_KEY = "prism_v2_onboarding_shown";

    private V2Onboarding() { }

    public static void showIfNeeded(@NonNull final Context context) {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (prefs.getBoolean(SHOWN_KEY, false)) {
            return;
        }
        // Marked first, so a crash or a rotation never shows the card twice.
        prefs.edit().putBoolean(SHOWN_KEY, true).apply();

        final Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        final LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.v2_card);
        final int pad = V2Ui.dp(context, 24);
        card.setPadding(pad, pad, pad, V2Ui.dp(context, 16));

        card.addView(V2Ui.body(context, "WELCOME TO PRISM", 12, R.color.v2_accent),
                V2Ui.matchWrap());
        final TextView title = V2Ui.heading(context, "Four places, one calm app", 24);
        card.addView(title, V2Ui.matchWrap());
        V2Ui.margins(title, 0, 6, 0, 14);

        final String[][] lines = {
                {"Home", "videos picked from what you watch, and where you left off"},
                {"Search", "recent searches and suggestions, kept only on this phone"},
                {"Listen", "podcasts and audiobooks, with chapters and a sleep timer"},
                {"Library", "your feed, subscriptions, playlists, downloads and history"},
                {"Tip", "on Home, swipe a card right to queue it, left to hide a channel"}
        };
        for (final String[] line : lines) {
            final TextView row = V2Ui.body(context, line[0] + "  " + line[1], 14,
                    R.color.v2_text_muted);
            final android.text.SpannableString text = new android.text.SpannableString(
                    row.getText());
            text.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0,
                    line[0].length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new android.text.style.ForegroundColorSpan(
                            V2Ui.color(context, R.color.v2_text)), 0, line[0].length(),
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            row.setText(text);
            card.addView(row, V2Ui.matchWrap());
            V2Ui.margins(row, 0, 6, 0, 6);
        }

        final TextView go = V2Ui.chip(context, "Let's go", true);
        go.setOnClickListener(v -> {
            Feedback.tap(v);
            dialog.dismiss();
        });
        final LinearLayout.LayoutParams goParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, V2Ui.dp(context, 48));
        goParams.topMargin = V2Ui.dp(context, 18);
        card.addView(go, goParams);
        go.setGravity(Gravity.CENTER);

        dialog.setContentView(card);
        final Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(
                    context.getResources().getDisplayMetrics().widthPixels
                            - V2Ui.dp(context, 32), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }
}
