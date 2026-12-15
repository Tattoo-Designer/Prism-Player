package org.schabi.newpipe.settings;

import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;

import org.schabi.newpipe.R;
import org.schabi.newpipe.util.interest.InterestStore;

import java.util.Locale;
import java.util.Map;

/** Settings &gt; Content &gt; Your interests: the learned topics and a reset button. */
public class InterestsFragment extends BasePreferenceFragment {
    private static final int SHOWN = 40;

    @Override
    public void onCreatePreferences(@Nullable final Bundle savedInstanceState,
                                    @Nullable final String rootKey) {
        final PreferenceScreen screen =
                getPreferenceManager().createPreferenceScreen(requireContext());
        screen.setTitle(R.string.interests_title);
        setPreferenceScreen(screen);
        fill();
    }

    private void fill() {
        final PreferenceScreen screen = getPreferenceScreen();
        screen.removeAll();

        final Preference reset = row(getString(R.string.interests_reset),
                getString(R.string.interests_reset_summary));
        reset.setSelectable(true);
        reset.setOnPreferenceClickListener(p -> {
            new AlertDialog.Builder(requireContext())
                    .setMessage(R.string.interests_reset_confirm)
                    .setPositiveButton(R.string.interests_reset, (d, w) -> {
                        InterestStore.get(requireContext()).reset();
                        fill();
                        Toast.makeText(requireContext(), R.string.interests_reset_done,
                                Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return true;
        });
        screen.addPreference(reset);

        final Map<String, Double> top =
                InterestStore.get(requireContext()).topInterests(SHOWN);
        if (top.isEmpty()) {
            screen.addPreference(row(getString(R.string.interests_empty), null));
        }
        int rank = 1;
        for (final Map.Entry<String, Double> e : top.entrySet()) {
            final String topic = e.getKey();
            final Preference item = row(rank++ + ". " + topic, String.format(Locale.getDefault(),
                    "Score %.2f \u00b7 %s", e.getValue(),
                    getString(R.string.interests_tap_to_remove)));
            item.setSelectable(true);
            item.setOnPreferenceClickListener(p -> {
                new AlertDialog.Builder(requireContext())
                        .setMessage(getString(R.string.interests_remove_confirm, topic))
                        .setPositiveButton(R.string.interests_remove, (d, w) -> {
                            InterestStore.get(requireContext()).removeTopic(topic);
                            fill();
                        })
                        .setNegativeButton(R.string.cancel, null)
                        .show();
                return true;
            });
            screen.addPreference(item);
        }
    }

    private Preference row(final String title, final String summary) {
        final Preference preference = new Preference(requireContext());
        preference.setTitle(title);
        preference.setSummary(summary);
        preference.setIconSpaceReserved(false);
        preference.setSingleLineTitle(false);
        preference.setPersistent(false);
        preference.setSelectable(false);
        return preference;
    }
}
