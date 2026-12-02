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

    private static Typeface headingFace;
    private static Typeface bodyFace;
    private static Typeface bodyBoldFace;

    private static Typeface load(final Context context, final int fontRes, final String name,
                                 final String variation) {
        try {
            final java.io.File file = new java.io.File(context.getCacheDir(), name);
            if (!file.exists()) {
                try (java.io.InputStream in = context.getResources().openRawResource(fontRes);
                     java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                    final byte[] buffer = new byte[16384];
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        out.write(buffer, 0, read);
                    }
                }
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                final Typeface face = new Typeface.Builder(file)
                        .setFontVariationSettings(variation).build();
                if (face != null) {
                    return face;
                }
            }
            return Typeface.createFromFile(file);
        } catch (final Exception e) {
            return null;
        }
    }

    /** Space Grotesk (bold); the system sans if the font cannot be loaded. */
    public static synchronized Typeface headingFace(@NonNull final Context context) {
        if (headingFace == null) {
            headingFace = load(context, R.font.space_grotesk, "space_grotesk_700.ttf",
                    "'wght' 700");
            if (headingFace == null) {
                headingFace = Typeface.create("sans-serif-medium", Typeface.BOLD);
            }
        }
        return headingFace;
    }

    /** Inter (regular). */
    public static synchronized Typeface bodyFace(@NonNull final Context context) {
        if (bodyFace == null) {
            bodyFace = load(context, R.font.inter, "inter_400.ttf", "'wght' 400, 'opsz' 14");
            if (bodyFace == null) {
                bodyFace = Typeface.create("sans-serif", Typeface.NORMAL);
            }
        }
        return bodyFace;
    }

    /** Inter (semibold), for chips and small labels. */
    public static synchronized Typeface bodyBoldFace(@NonNull final Context context) {
        if (bodyBoldFace == null) {
            bodyBoldFace = load(context, R.font.inter, "inter_600.ttf", "'wght' 600, 'opsz' 14");
            if (bodyBoldFace == null) {
                bodyBoldFace = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            }
        }
        return bodyBoldFace;
    }

    public static TextView heading(@NonNull final Context context, final String text,
                                   final float sp) {
        final TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(sp);
        view.setTypeface(headingFace(context));
        view.setTextColor(color(context, R.color.v2_text));
        view.setLetterSpacing(-0.02f);
        return view;
    }

    public static TextView body(@NonNull final Context context, final String text,
                                final float sp, final int colorRes) {
        final TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(sp);
        view.setTypeface(bodyFace(context));
        view.setTextColor(color(context, colorRes));
        return view;
    }

    /** A rounded pill, filled when selected; at least 40dp tall. */
    public static TextView chip(@NonNull final Context context, final String label,
                                final boolean selected) {
        final TextView chip = new TextView(context);
        chip.setText(label);
        chip.setTextSize(14);
        chip.setTypeface(bodyBoldFace(context));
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

    /** Clips a view to rounded corners of the given radius in dp. */
    public static void round(final View view, final float radiusDp) {
        final float radius = radiusDp * view.getResources().getDisplayMetrics().density;
        view.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(final View v, final android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });
        view.setClipToOutline(true);
    }

    /** A live stream: live type, or an item with no duration and no date at all. */
    public static boolean isLive(@NonNull final org.schabi.newpipe.extractor.stream.StreamInfoItem item) {
        if (StreamTypeUtil.isLiveStream(item.getStreamType())) {
            return true;
        }
        return item.getDuration() <= 0 && item.getUploadDate() == null
                && (item.getTextualUploadDate() == null || item.getTextualUploadDate().isEmpty())
                && item.getStreamType() != org.schabi.newpipe.extractor.stream.StreamType.NONE;
    }

    /** Red "LIVE" pill for the bottom-left corner of a thumbnail frame. */
    public static TextView liveBadge(@NonNull final Context context) {
        final TextView badge = new TextView(context);
        badge.setText("LIVE");
        badge.setTextColor(0xFFFFFFFF);
        badge.setTextSize(11);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setLetterSpacing(0.08f);
        badge.setPadding(dp(context, 8), dp(context, 3), dp(context, 8), dp(context, 3));
        final android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xFFE5202B);
        bg.setCornerRadius(dp(context, 6));
        badge.setBackground(bg);
        return badge;
    }
}
