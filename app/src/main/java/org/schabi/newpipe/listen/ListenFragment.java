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
import org.schabi.newpipe.R;
import org.schabi.newpipe.util.Feedback;
import org.schabi.newpipe.util.V2Ui;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;

/**
 * Podcasts and audiobooks: paste a podcast RSS link, or search LibriVox's free public-domain
 * audiobooks, keep a list, and listen with resume, skip and speed controls.
 */
public class ListenFragment extends Fragment {
    private static final float[] SPEEDS = {1f, 1.25f, 1.5f, 2f, 0.85f};

    private static final long FEED_TTL_MS = 5 * 60_000L;
    // Parsed feeds kept briefly so reopening a show is instant.
    private static final Map<String, CachedFeed> FEED_CACHE = new HashMap<>();

    private static final class CachedFeed {
        final RssFeed feed;
        final long time = System.currentTimeMillis();

        CachedFeed(final RssFeed feed) {
            this.feed = feed;
        }
    }

    private ListenStore store;
    private ListView list;
    private TextView status;
    private TextView nowPlaying;
    private SeekBar seek;
    private Button playPause;
    private Button speed;
    private EditText input;
    private ExoPlayer player;
    private ListenService.LocalBinder binder;
    private int sleepIndex;
    private TextView sleep;
    private boolean bound;
    private boolean dragging;
    private int speedIndex;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<String> rowText = new ArrayList<>();
    private final List<Runnable> rowAction = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private String currentShowTitle = "";
    // Bumped on every load so a slow, older feed never overwrites a newer one.
    private int loadId;
    private List<ListenStore.Show> myShows = new ArrayList<>();
    private boolean showingMyList;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(final ComponentName name, final IBinder service) {
            binder = (ListenService.LocalBinder) service;
            player = binder.getPlayer();
            bound = true;
        }

        @Override
        public void onServiceDisconnected(final ComponentName name) {
            player = null;
            binder = null;
            bound = false;
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            boolean playing = false;
            if (player != null && !dragging && player.getDuration() > 0) {
                seek.setMax((int) player.getDuration());
                seek.setProgress((int) player.getCurrentPosition());
                playing = player.isPlaying();
                playPause.setText(playing ? "Pause" : "Play");
            }
            // Poll fast only while audio plays; idle polling wastes battery.
            handler.postDelayed(this, playing ? 500 : 1500);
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
        root.setPadding((int) (16 * d), (int) (12 * d), (int) (16 * d),
                (int) (96 * d) + org.schabi.newpipe.MainActivity.getNavigationBarInset());
        root.setBackgroundColor(V2Ui.color(context, R.color.v2_ground));

        root.addView(V2Ui.heading(context, "Listen", 28), V2Ui.matchWrap());
        final TextView sub = V2Ui.body(context, "Podcasts and audiobooks", 14,
                R.color.v2_text_dim);
        root.addView(sub, V2Ui.matchWrap());
        V2Ui.margins(sub, 0, 2, 0, 12);

        input = new EditText(context);
        input.setHint("RSS link, or book search");
        input.setHintTextColor(V2Ui.color(context, R.color.v2_text_dim));
        input.setTextColor(V2Ui.color(context, R.color.v2_text));
        input.setTypeface(V2Ui.bodyFace(context));
        input.setSingleLine(true);
        input.setBackgroundResource(R.drawable.v2_chip);
        input.setMinHeight((int) (52 * d));
        input.setPadding((int) (20 * d), 0, (int) (20 * d), 0);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(input, V2Ui.matchWrap());

        final LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.addView(button("Add show", v -> addPodcast()));
        buttons.addView(button("Find books", v -> findBooks()));
        buttons.addView(button("My list", v -> showMyList()));
        root.addView(buttons, V2Ui.matchWrap());
        V2Ui.margins(buttons, 0, 8, 0, 0);

        status = V2Ui.body(context, "", 13, R.color.v2_text_muted);
        status.setPadding(0, (int) (10 * d), 0, (int) (6 * d));
        root.addView(status);

        list = new ListView(context);
        list.setDivider(null);
        list.setDividerHeight((int) (8 * d));
        list.setSelector(android.R.color.transparent);
        adapter = new ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, rowText) {
            @NonNull
            @Override
            public View getView(final int position, @Nullable final View convert,
                                @NonNull final ViewGroup parent) {
                final TextView v = (TextView) super.getView(position, convert, parent);
                v.setTextColor(V2Ui.color(context, R.color.v2_text));
                v.setTypeface(V2Ui.bodyBoldFace(context));
                v.setTextSize(16);
                v.setMinHeight((int) (64 * d));
                v.setGravity(Gravity.CENTER_VERTICAL);
                v.setBackgroundResource(R.drawable.vita_glass_row);
                v.setPadding((int) (18 * d), (int) (10 * d), (int) (18 * d), (int) (10 * d));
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
        list.setOnItemLongClickListener((p, v, position, id) -> {
            if (position < myShows.size() && showingMyList) {
                final ListenStore.Show show = myShows.get(position);
                store.removeShow(show.rssUrl);
                Feedback.tap(v);
                showMyList();
                status.setText("Removed " + show.title);
                return true;
            }
            return false;
        });
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        nowPlaying = V2Ui.heading(context, "", 16);
        nowPlaying.setSingleLine(true);
        nowPlaying.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nowPlaying.setGravity(Gravity.CENTER);
        root.addView(nowPlaying, V2Ui.matchWrap());
        V2Ui.margins(nowPlaying, 0, 8, 0, 0);
        seek = new SeekBar(context);
        final android.content.res.ColorStateList accent =
                android.content.res.ColorStateList.valueOf(V2Ui.color(context, R.color.v2_accent));
        seek.setProgressTintList(accent);
        seek.setThumbTintList(accent);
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
        root.addView(controls, V2Ui.matchWrap());
        V2Ui.styleChip(playPause, true);

        final LinearLayout extras = new LinearLayout(context);
        extras.setOrientation(LinearLayout.HORIZONTAL);
        sleep = button("Sleep: off", v -> nextSleep());
        extras.addView(sleep);
        extras.addView(button("Bookmark", v -> addBookmark()));
        root.addView(extras, V2Ui.matchWrap());

        showMyList();
        return root;
    }

    private Button button(final String text, final View.OnClickListener listener) {
        final Button b = new Button(requireContext());
        b.setText(text);
        b.setAllCaps(false);
        b.setTypeface(V2Ui.bodyBoldFace(requireContext()));
        b.setTextSize(14);
        b.setStateListAnimator(null);
        b.setBackgroundResource(R.drawable.v2_chip);
        b.setTextColor(V2Ui.color(requireContext(), R.color.v2_text));
        b.setOnClickListener(v -> {
            Feedback.tap(v);
            listener.onClick(v);
        });
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                V2Ui.dp(requireContext(), 48), 1f);
        params.setMargins(V2Ui.dp(requireContext(), 3), V2Ui.dp(requireContext(), 4),
                V2Ui.dp(requireContext(), 3), V2Ui.dp(requireContext(), 4));
        b.setLayoutParams(params);
        return b;
    }

    private static final int[] SLEEP_MINUTES = {0, 15, 30, 60, -1};

    /** Cycles the sleep timer: off, 15, 30 and 60 minutes, end of the chapter. */
    private void nextSleep() {
        if (binder == null) {
            status.setText("Start something playing first.");
            return;
        }
        sleepIndex = (sleepIndex + 1) % SLEEP_MINUTES.length;
        final int minutes = SLEEP_MINUTES[sleepIndex];
        binder.setSleepTimer(Math.max(minutes, 0), minutes < 0);
        sleep.setText(minutes == 0 ? "Sleep: off"
                : minutes < 0 ? "Sleep: end of chapter" : "Sleep: " + minutes + " min");
    }

    /** Saves the current spot so it can be found again later. */
    private void addBookmark() {
        if (binder == null || player == null || binder.getCurrentUrl() == null
                || binder.getCurrentUrl().isEmpty()) {
            status.setText("Start something playing first.");
            return;
        }
        store.addBookmark(new ListenStore.Bookmark(binder.getCurrentShowRss(),
                binder.getCurrentUrl(), binder.getCurrentTitle(),
                Math.max(0, player.getCurrentPosition()), System.currentTimeMillis()));
        status.setText("Bookmarked " + binder.getCurrentTitle());
    }

    @Override
    public void onStart() {
        super.onStart();
        requireContext().bindService(new Intent(requireContext(), ListenService.class),
                connection, 0);
        handler.post(ticker);
    }

    @Override
    public void onDestroyView() {
        loadId++; // drop any load still in flight
        handler.removeCallbacksAndMessages(null);
        super.onDestroyView();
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
        showingMyList = false;
        rowText.clear();
        rowText.addAll(texts);
        rowAction.clear();
        rowAction.addAll(actions);
        adapter.notifyDataSetChanged();
    }

    private void showMyList() {
        final List<String> texts = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        myShows = store.shows();
        for (final ListenStore.Show show : myShows) {
            texts.add(show.title);
            actions.add(() -> openShow(show.title, show.rssUrl));
        }
        setRows(texts, actions);
        showingMyList = true;
        status.setText(texts.isEmpty()
                ? "Nothing yet. Paste a podcast link above, or find a free audiobook."
                : "Your podcasts and audiobooks (long-press to remove)");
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
        final int id = ++loadId;
        new Thread(() -> {
            try {
                final RssFeed feed = loadFeed(rssUrl);
                final String title = feed.title.isEmpty() && knownTitle != null
                        ? knownTitle : feed.title;
                // Read saved positions here, off the main thread, in one pass.
                final Map<String, Long> positions = store.positions();
                handler.post(() -> {
                    if (id == loadId && isAdded()) {
                        showEpisodes(title, rssUrl, feed, positions);
                    }
                });
            } catch (final Exception e) {
                handler.post(() -> {
                    if (id == loadId && isAdded()) {
                        status.setText("Could not read that feed.");
                    }
                });
            }
        }).start();
    }

    private void showEpisodes(final String title, final String rssUrl, final RssFeed feed,
                              final Map<String, Long> positions) {
        if (!isAdded()) {
            return;
        }
        store.addShow(title, rssUrl);
        currentShowTitle = title;
        final List<String> texts = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        for (final RssFeed.Episode e : feed.episodes) {
            final Long saved = positions.get(e.audioUrl);
            final long resume = (saved == null ? 0L : saved) / 1000;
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
        final int id = ++loadId;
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
                    if (isAdded() && id == loadId) {
                        setRows(texts, actions);
                        status.setText(texts.isEmpty()
                                ? "No audiobooks found." : "Tap a book to open it");
                    }
                });
            } catch (final Exception e) {
                handler.post(() -> {
                    if (isAdded() && id == loadId) {
                        status.setText("The audiobook search is not reachable.");
                    }
                });
            }
        }).start();
    }

    private static RssFeed loadFeed(final String rssUrl) throws Exception {
        synchronized (FEED_CACHE) {
            final CachedFeed cached = FEED_CACHE.get(rssUrl);
            if (cached != null && System.currentTimeMillis() - cached.time < FEED_TTL_MS) {
                return cached.feed;
            }
        }
        try (InputStream in = open(rssUrl)) {
            final RssFeed feed = RssFeed.parse(in);
            synchronized (FEED_CACHE) {
                if (FEED_CACHE.size() > 20) {
                    FEED_CACHE.clear();
                }
                FEED_CACHE.put(rssUrl, new CachedFeed(feed));
            }
            return feed;
        }
    }

    // Follows redirects by hand, including http to https which HttpURLConnection will not do.
    private static InputStream open(final String address) throws Exception {
        String target = address;
        for (int hops = 0; hops < 5; hops++) {
            final HttpURLConnection c = (HttpURLConnection) new URL(target).openConnection();
            c.setConnectTimeout(15_000);
            c.setReadTimeout(20_000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "Prism");
            final int code = c.getResponseCode();
            final String location = c.getHeaderField("Location");
            if (code >= 300 && code < 400 && location != null) {
                target = new URL(new URL(target), location).toString();
                c.disconnect();
                continue;
            }
            if (code >= 400) {
                c.disconnect();
                throw new IOException("HTTP " + code);
            }
            return c.getInputStream();
        }
        throw new IOException("Too many redirects");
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
                bar.setTitle("");
            }
        }
    }
}
