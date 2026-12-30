package org.schabi.newpipe.settings;

import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;

import org.schabi.newpipe.R;
import org.schabi.newpipe.util.interest.InterestModel;
import org.schabi.newpipe.util.interest.InterestStore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Settings &gt; Content &gt; Your interests: how much new there is on Home, topics added by hand,
 * the topics learned from watching (each can be set to more, less or muted) and a reset button.
 */
public class InterestsFragment extends BasePreferenceFragment {
    private static final int SHOWN = 40;
    private static final String[] SUGGESTED = {
        "woodworking", "retro gaming", "speedrun", "cooking", "baking", "bbq", "coffee",
        "fitness", "yoga", "astronomy", "space", "history", "documentary", "science", "math",
        "nature", "wildlife", "diy", "home renovation", "gardening", "drawing", "animation",
        "photography", "filmmaking", "travel", "camping", "hiking", "fashion", "makeup",
        "guitar", "piano", "lofi", "synthesizer", "electronics", "arduino", "linux",
        "programming", "ai", "robotics", "car restoration", "motorcycles", "formula 1", "chess",
        "basketball", "soccer", "mma", "skateboarding", "comedy", "movie trailers", "podcast",
        "finance", "news",
    };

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
        final InterestStore store = InterestStore.get(requireContext());

        // Something new
        final Preference novelty = row("Something new",
                noveltyLabel(store.novelty()) + " \u00b7 how much of Home comes from outside "
                        + "your usual topics");
        novelty.setSelectable(true);
        novelty.setOnPreferenceClickListener(p -> {
            final InterestModel.Novelty[] all = InterestModel.Novelty.values();
            final String[] names = new String[all.length];
            for (int i = 0; i < all.length; i++) {
                names[i] = noveltyLabel(all[i]);
            }
            new AlertDialog.Builder(requireContext())
                    .setTitle("Something new")
                    .setSingleChoiceItems(names, store.novelty().ordinal(), (d, which) -> {
                        store.setNovelty(all[which]);
                        d.dismiss();
                        fill();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return true;
        });
        screen.addPreference(novelty);

        // Topics added by hand
        final PreferenceCategory mine = category("Topics you added");
        screen.addPreference(mine);
        final Preference add = row("Add a topic",
                "Anything you want to see, for example woodworking or retro handhelds");
        add.setSelectable(true);
        add.setOnPreferenceClickListener(p -> {
            final EditText input = new EditText(requireContext());
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setHint("Topic");
            new AlertDialog.Builder(requireContext())
                    .setTitle("Add a topic")
                    .setView(input)
                    .setPositiveButton(R.string.ok, (d, w) -> addTopic(store,
                            input.getText().toString()))
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return true;
        });
        mine.addPreference(add);
        final Preference suggested = row("Suggested topics", "Tap one to add it");
        suggested.setSelectable(true);
        suggested.setOnPreferenceClickListener(p -> {
            final List<String> options = new ArrayList<>(Arrays.asList(SUGGESTED));
            options.removeAll(store.addedTopics());
            new AlertDialog.Builder(requireContext())
                    .setTitle("Suggested topics")
                    .setItems(options.toArray(new String[0]),
                            (d, which) -> addTopic(store, options.get(which)))
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return true;
        });
        mine.addPreference(suggested);
        for (final String topic : store.addedTopics()) {
            final Preference item = row(topic, levelLabel(store.level(topic))
                    + " \u00b7 searched on every refresh");
            item.setSelectable(true);
            item.setOnPreferenceClickListener(p -> {
                chooseLevel(store, topic, true);
                return true;
            });
            mine.addPreference(item);
        }

        // Learned from watching
        final PreferenceCategory learned = category("Learned from what you watch");
        screen.addPreference(learned);
        final Map<String, Double> top = store.topInterests(SHOWN);
        // Muted learned topics no longer show a score; list them too so they can be undone.
        final List<String> muted = new ArrayList<>();
        for (final Map.Entry<String, InterestModel.Level> e : store.levels().entrySet()) {
            if (e.getValue() == InterestModel.Level.MUTE && !store.addedTopics()
                    .contains(e.getKey())) {
                muted.add(e.getKey());
            }
        }
        if (top.isEmpty() && muted.isEmpty()) {
            learned.addPreference(row(getString(R.string.interests_empty), null));
        }
        int rank = 1;
        for (final Map.Entry<String, Double> e : top.entrySet()) {
            final String topic = e.getKey();
            final Preference item = row(rank++ + ". " + topic, String.format(Locale.getDefault(),
                    "Score %.2f \u00b7 %s", e.getValue(), levelLabel(store.level(topic))));
            item.setSelectable(true);
            item.setOnPreferenceClickListener(p -> {
                chooseLevel(store, topic, false);
                return true;
            });
            learned.addPreference(item);
        }
        for (final String topic : muted) {
            final Preference item = row(topic, "Muted");
            item.setSelectable(true);
            item.setOnPreferenceClickListener(p -> {
                chooseLevel(store, topic, false);
                return true;
            });
            learned.addPreference(item);
        }

        final Preference reset = row(getString(R.string.interests_reset),
                getString(R.string.interests_reset_summary));
        reset.setSelectable(true);
        reset.setOnPreferenceClickListener(p -> {
            new AlertDialog.Builder(requireContext())
                    .setMessage(R.string.interests_reset_confirm)
                    .setPositiveButton(R.string.interests_reset, (d, w) -> {
                        store.reset();
                        fill();
                        Toast.makeText(requireContext(), R.string.interests_reset_done,
                                Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return true;
        });
        screen.addPreference(reset);
    }

    private void addTopic(final InterestStore store, final String text) {
        if (store.addTopic(text)) {
            Toast.makeText(requireContext(), "Added. It will show up on the next refresh.",
                    Toast.LENGTH_SHORT).show();
        }
        fill();
    }

    /** More / Normal / Less / Mute, plus remove. */
    private void chooseLevel(final InterestStore store, final String topic,
                             final boolean added) {
        final InterestModel.Level[] all = InterestModel.Level.values();
        final List<String> names = new ArrayList<>();
        for (final InterestModel.Level level : all) {
            names.add(levelLabel(level));
        }
        names.add("Remove");
        new AlertDialog.Builder(requireContext())
                .setTitle(topic)
                .setSingleChoiceItems(names.toArray(new String[0]),
                        store.level(topic).ordinal(), (d, which) -> {
                            if (which == all.length) {
                                if (added) {
                                    store.removeAddedTopic(topic);
                                } else {
                                    store.removeTopic(topic);
                                }
                            } else {
                                store.setLevel(topic, all[which]);
                            }
                            d.dismiss();
                            fill();
                        })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private static String levelLabel(final InterestModel.Level level) {
        switch (level) {
            case MORE:
                return "More";
            case LESS:
                return "Less";
            case MUTE:
                return "Muted";
            default:
                return "Normal";
        }
    }

    private static String noveltyLabel(final InterestModel.Novelty novelty) {
        switch (novelty) {
            case LOW:
                return "Low";
            case HIGH:
                return "High";
            default:
                return "Medium";
        }
    }

    private PreferenceCategory category(final String title) {
        final PreferenceCategory category = new PreferenceCategory(requireContext());
        category.setTitle(title);
        category.setIconSpaceReserved(false);
        category.setPersistent(false);
        return category;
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
