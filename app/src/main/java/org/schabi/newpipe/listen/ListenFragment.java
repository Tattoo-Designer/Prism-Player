package org.schabi.newpipe.listen;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.PlaybackParameters;

import org.json.JSONArray;
import org.json.JSONObject;
import org.schabi.newpipe.util.Feedback;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

/**
 * Podcasts and audiobooks: paste a podcast RSS link, or search LibriVox's free public-domain
 * audiobooks, keep a list, and listen with resume, skip and speed controls.
 */
public class ListenFragment extends Fragment {
    private static final float[] SPEEDS = {1f, 1.25f, 1.5f, 2f, 0.85f};

    private ListenStore store;
    private ListView list;
    private TextView status;
    private TextView nowPlaying;
    private SeekBar seek;
    private Button playPause;
    private Button speed;
    private EditText input;
    private ExoPlayer player;
    private boolean bound;
    private boolean dragging;
    private int speedIndex;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<String> rowText = new ArrayList<>();
    private final List<Runnable> rowAction = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private String currentShowTitle = "";

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(final ComponentName name, final IBinder service) {
            player = ((ListenService.LocalBinder) service).getPlayer();
            bound = true;
        }

        @Override
        public void onServiceDisconnected(final ComponentName name) {
            player = null;
            bound = false;
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (player != null && !dragging && player.getDuration() > 0) {
                seek.setMax((int) player.getDuration());
                seek.setProgress((int) player.getCurrentPosition());
                playPause.setText(player.isPlaying() ? "Pause" : "Play");
            }
            handler.postDelayed(this, 500);
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        final Context context = requireContext();
        store = new ListenStore(context);
        final float d = getResources().getDisplayMetrics().density;
        final LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding((int) (14 * d), (int) (8 * d), (int) (14 * d), (int) (150 * d));

        input = new EditText(context);
        input.setHint("Podcast RSS link, or search audiobooks");
        input.setHintTextColor(0x99FFFFFF);
        input.setTextColor(Color.WHITE);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(input);

        final LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.addView(button("Add podcast", v -> addPodcast()));
        buttons.addView(button("Find audiobooks", v -> findBooks()));
        buttons.addView(button("My list", v -> showMyList()));
        root.addView(buttons);

        status = new TextView(context);
        status.setTextColor(0xCCFFFFFF);
        status.setPadding(0, (int) (6 * d), 0, (int) (6 * d));
        root.addView(status);

        list = new ListView(context);
        adapter = new ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, rowText) {
            @NonNull
            @Override
            public View getView(final int position, @Nullable final View convert,
                                @NonNull final ViewGroup parent) {
                final TextView v = (TextView) super.getView(position, convert, parent);
                v.setTextColor(Color.WHITE);
                return v;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, position, id) -> {
            Feedback.tap(v);
            if (position < rowAction.size()) {
                rowAction.get(position).run();
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        nowPlaying = new TextView(context);
        nowPlaying.setTextColor(Color.WHITE);
        nowPlaying.setSingleLine(true);
        nowPlaying.setGravity(Gravity.CENTER);
        root.addView(nowPlaying);
        seek = new SeekBar(context);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(final SeekBar bar, final int progress,
                                          final boolean fromUser) {
                if (fromUser && player != null) {
                    player.seekTo(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(final SeekBar bar) {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(final SeekBar bar) {
                dragging = false;
            }
        });
        root.addView(seek);
        final LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.addView(button("-15s", v -> skip(-15_000)));
        playPause = button("Play", v -> togglePlay());
        controls.addView(playPause);
        controls.addView(button("+30s", v -> skip(30_000)));
        speed = button("1x", v -> nextSpeed());
        controls.addView(speed);
        root.addView(controls);

        showMyList();
        return root;
    }

    private Button button(final String text, final View.OnClickListener listener) {
        final Button b = new Button(requireContext());
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(v -> {
            Feedback.tap(v);
            listener.onClick(v);
        });
        b.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return b;
    }

    @Override
    public void onStart() {
        super.onStart();
        requireContext().bindService(new Intent(requireContext(), ListenService.class),
                connection, 0);
        handler.post(ticker);
    }

    @Override
    public void onStop() {
        handler.removeCallbacks(ticker);
        if (bound) {
            requireContext().unbindService(connection);
            bound = false;
        }
        super.onStop();
    }

    private void togglePlay() {
        if (player == null) {
            status.setText("Pick an episode first.");
        } else if (player.isPlaying()) {
            player.pause();
        } else {
            player.play();
        }
    }

    private void skip(final long millis) {
        if (player != null) {
            player.seekTo(Math.max(0, player.getCurrentPosition() + millis));
        }
    }

    private void nextSpeed() {
        speedIndex = (speedIndex + 1) % SPEEDS.length;
        speed.setText(SPEEDS[speedIndex] + "x");
        if (player != null) {
            player.setPlaybackParameters(new PlaybackParameters(SPEEDS[speedIndex]));
        }
    }

    private void setRows(final List<String> texts, final List<Runnable> actions) {
        rowText.clear();
        rowText.addAll(texts);
        rowAction.clear();
        rowAction.addAll(actions);
        adapter.notifyDataSetChanged();
    }

    private void showMyList() {
        final List<String> texts = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        for (final ListenStore.Show show : store.shows()) {
            texts.add(show.title);
            actions.add(() -> openShow(show.title, show.rssUrl));
        }
        setRows(texts, actions);
        status.setText(texts.isEmpty()
                ? "Nothing yet. Paste a podcast link above, or find a free audiobook."
                : "Your podcasts and audiobooks");
    }

    private void addPodcast() {
        final String url = input.getText().toString().trim();
        if (!url.startsWith("http")) {
            status.setText("Paste a podcast RSS link that starts with http.");
            return;
        }
        openShow(null, url);
    }

    // Loads a feed and lists its episodes; the show is saved once it loads.
    private void openShow(@Nullable final String knownTitle, final String rssUrl) {
        status.setText("Loading...");
        new Thread(() -> {
            try {
                final RssFeed feed = RssFeed.parse(open(rssUrl));
                final String title = feed.title.isEmpty() && knownTitle != null
                        ? knownTitle : feed.title;
                handler.post(() -> showEpisodes(title, rssUrl, feed));
            } catch (final Exception e) {
                handler.post(() -> status.setText("Could not read that feed."));
            }
        }).start();
    }

    private void showEpisodes(final String title, final String rssUrl, final RssFeed feed) {
        if (!isAdded()) {
            return;
        }
        store.addShow(title, rssUrl);
        currentShowTitle = title;
        final List<String> texts = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        for (final RssFeed.Episode e : feed.episodes) {
            final long resume = store.position(e.audioUrl) / 1000;
            texts.add(e.title + (resume > 30 ? "  (resume " + resume / 60 + " min)" : ""));
            actions.add(() -> {
                nowPlaying.setText(e.title);
                ListenService.play(requireContext(), e.audioUrl, e.title, currentShowTitle);
                requireContext().bindService(
                        new Intent(requireContext(), ListenService.class), connection, 0);
            });
        }
        setRows(texts, actions);
        status.setText(title + " - " + feed.episodes.size() + " episodes");
    }

    private void findBooks() {
        final String query = input.getText().toString().trim();
        if (query.isEmpty()) {
            status.setText("Type a title or an author, then tap Find audiobooks.");
            return;
        }
        status.setText("Searching LibriVox...");
        new Thread(() -> {
            try {
                final String api = "https://librivox.org/api/feed/audiobooks?format=json&limit=25"
                        + "&title=%5E" + URLEncoder.encode(query, "UTF-8");
                final JSONArray books = new JSONObject(readAll(open(api))).getJSONArray("books");
                final List<String> texts = new ArrayList<>();
                final List<Runnable> actions = new ArrayList<>();
                for (int i = 0; i < books.length(); i++) {
                    final JSONObject b = books.getJSONObject(i);
                    final String title = b.getString("title");
                    final String rss = b.optString("url_rss");
                    if (!rss.isEmpty()) {
                        texts.add(title);
                        actions.add(() -> openShow(title, rss));
                    }
                }
                handler.post(() -> {
                    if (isAdded()) {
                        setRows(texts, actions);
                        status.setText(texts.isEmpty()
                                ? "No audiobooks found." : "Tap a book to open it");
                    }
                });
            } catch (final Exception e) {
                handler.post(() -> status.setText("The audiobook search is not reachable."));
            }
        }).start();
    }

    private static InputStream open(final String address) throws Exception {
        final HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(15_000);
        c.setReadTimeout(20_000);
        c.setRequestProperty("User-Agent", "Prism");
        return c.getInputStream();
    }

    private static String readAll(final InputStream in) {
        try (Scanner s = new Scanner(in, "UTF-8").useDelimiter("\\A")) {
            return s.hasNext() ? s.next() : "";
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() instanceof androidx.appcompat.app.AppCompatActivity) {
            final androidx.appcompat.app.ActionBar bar =
                    ((androidx.appcompat.app.AppCompatActivity) getActivity())
                            .getSupportActionBar();
            if (bar != null) {
                bar.setTitle("Podcasts and books");
            }
        }
    }
}
