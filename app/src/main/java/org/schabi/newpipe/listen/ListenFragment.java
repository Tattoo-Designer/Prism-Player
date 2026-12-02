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
    private LinearLayout continueHolder;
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
            // The timer fired (or was cleared by the service): the label goes back to off.
            if (binder != null && sleepIndex != 0 && sleep != null
                    && binder.getSleepRemaining() == 0) {
                sleepIndex = 0;
                sleep.setText("Sleep: off");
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
        final LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.VERTICAL);
        final android.widget.ScrollView topScroll = new android.widget.ScrollView(context);
        topScroll.setVerticalScrollBarEnabled(false);
        topScroll.addView(top, V2Ui.matchWrap());
        root.addView(topScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        top.addView(V2Ui.heading(context, "Listen", 28), V2Ui.matchWrap());
        final TextView sub = V2Ui.body(context, "Podcasts and audiobooks", 14,
                R.color.v2_text_dim);
        top.addView(sub, V2Ui.matchWrap());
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
        top.addView(input, V2Ui.matchWrap());

        final LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.addView(button("Add show", v -> addPodcast()));
        buttons.addView(button("Find books", v -> findBooks()));
        buttons.addView(button("My list", v -> showMyList()));
        top.addView(buttons, V2Ui.matchWrap());
        V2Ui.margins(buttons, 0, 8, 0, 0);

        continueHolder = new LinearLayout(context);
        continueHolder.setOrientation(LinearLayout.VERTICAL);
        top.addView(continueHolder, V2Ui.matchWrap());

        status = V2Ui.body(context, "", 13, R.color.v2_text_muted);
        status.setPadding(0, (int) (10 * d), 0, (int) (6 * d));
        top.addView(status);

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
        list.setNestedScrollingEnabled(false);
        list.setScrollContainer(false);
        top.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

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

    // The 1 minute step exists in debug builds only, so the fade can be checked quickly.
    private static final int[] SLEEP_MINUTES = org.schabi.newpipe.BuildConfig.DEBUG
            ? new int[] {0, 1, 15, 30, 60, -1} : new int[] {0, 15, 30, 60, -1};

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

    /** The list sits inside a scrolling page, so it is made as tall as all of its rows. */
    private void fitList() {
        list.post(() -> {
            if (list == null || adapter == null) {
                return;
            }
            int total = 0;
            final int width = View.MeasureSpec.makeMeasureSpec(
                    Math.max(1, list.getWidth()), View.MeasureSpec.EXACTLY);
            for (int i = 0; i < adapter.getCount(); i++) {
                final View row = adapter.getView(i, null, list);
                row.measure(width, View.MeasureSpec.makeMeasureSpec(0,
                        View.MeasureSpec.UNSPECIFIED));
                total += row.getMeasuredHeight();
            }
            total += Math.max(0, adapter.getCount() - 1) * list.getDividerHeight();
            final ViewGroup.LayoutParams params = list.getLayoutParams();
            params.height = total;
            list.setLayoutParams(params);
        });
    }

    private void setRows(final List<String> texts, final List<Runnable> actions) {
        showingMyList = false;
        rowText.clear();
        rowText.addAll(texts);
        rowAction.clear();
        rowAction.addAll(actions);
        adapter.notifyDataSetChanged();
        fitList();
    }

    private void showMyList() {
        final List<String> texts = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        myShows = store.shows();
        final Map<String, ListenStore.Progress> progress = store.allProgress();
        ListenStore.Show latest = null;
        long latestTime = -1;
        for (final ListenStore.Show show : myShows) {
            final ListenStore.Progress p = progress.get(show.rssUrl);
            String line = show.title;
            if (p != null && p.chapterCount > 0) {
                line += "\n" + (p.fraction >= 0.99f ? "Finished" : "Chapter "
                        + (p.chapterIndex + 1) + " of " + p.chapterCount + " · "
                        + Math.round(p.fraction * 100) + "%");
                if (p.lastPlayed > latestTime && p.fraction < 0.99f) {
                    latestTime = p.lastPlayed;
                    latest = show;
                }
            }
            texts.add(line);
            actions.add(() -> openShow(show.title, show.rssUrl));
        }
        showContinueCard(latest, latest == null ? null : progress.get(latest.rssUrl));
        setRows(texts, actions);
        showingMyList = true;
        status.setText(texts.isEmpty()
                ? "Nothing yet. Paste a podcast link above, or find a free audiobook."
                : "Your podcasts and audiobooks (long-press to remove)");
    }

    /** The "Continue listening" card: cover, where you are in the book, and a Resume button. */
    private void showContinueCard(@Nullable final ListenStore.Show show,
                                  @Nullable final ListenStore.Progress p) {
        continueHolder.removeAllViews();
        if (show == null || p == null) {
            return;
        }
        final Context context = requireContext();
        final LinearLayout card = V2Ui.card(context);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setClickable(false);

        final android.widget.ImageView cover = new android.widget.ImageView(context);
        cover.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        cover.setBackgroundColor(V2Ui.color(context, R.color.v2_surface_high));
        V2Ui.round(cover, 12);
        if (!p.coverUrl.isEmpty()) {
            org.schabi.newpipe.util.image.CoilHelper.INSTANCE.loadThumbnail(cover, p.coverUrl);
        }
        card.addView(cover, new LinearLayout.LayoutParams(V2Ui.dp(context, 84),
                V2Ui.dp(context, 118)));

        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textParams.setMarginStart(V2Ui.dp(context, 14));
        card.addView(texts, textParams);

        texts.addView(V2Ui.body(context, "CONTINUE LISTENING", 11, R.color.v2_accent));
        final TextView title = V2Ui.heading(context, show.title, 17);
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(title, V2Ui.matchWrap());
        if (!p.author.isEmpty()) {
            texts.addView(V2Ui.body(context, p.author, 13, R.color.v2_text_dim));
        }
        final long minutes = Math.max(1, p.remainingSeconds / 60);
        final TextView where = V2Ui.body(context, "Chapter " + (p.chapterIndex + 1) + " of "
                + p.chapterCount + " · " + (minutes >= 60 ? minutes / 60 + " h " + minutes % 60
                : minutes) + " min left", 12, R.color.v2_text_dim);
        texts.addView(where, V2Ui.matchWrap());
        V2Ui.margins(where, 0, 6, 0, 0);

        final android.widget.ProgressBar bar = new android.widget.ProgressBar(context, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setProgressDrawable(context.getDrawable(R.drawable.v2_progress));
        bar.setMax(1000);
        bar.setProgress(Math.round(p.fraction * 1000));
        texts.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                V2Ui.dp(context, 4)));
        V2Ui.margins(bar, 0, 8, 0, 0);

        final TextView resume = V2Ui.chip(context, "Resume", true);
        resume.setOnClickListener(v -> {
            Feedback.tap(v);
            openShow(show.title, show.rssUrl);
        });
        texts.addView(resume, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, V2Ui.dp(context, 44)));
        V2Ui.margins(resume, 0, 10, 0, 0);

        continueHolder.addView(card, V2Ui.matchWrap());
        V2Ui.margins(card, 0, 12, 0, 0);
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
        final boolean book = rssUrl.contains("librivox.org");
        currentShowTitle = title;
        continueHolder.removeAllViews();
        final List<String> texts = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        if (book) {
            // A book plays as one queue of chapters, so the next chapter starts by itself and
            // the book keeps its own progress.
            store.addShow(title, rssUrl, ListenStore.KIND_BOOK);
            store.saveDetails(rssUrl, feed.author == null ? "" : feed.author,
                    feed.imageUrl == null ? "" : feed.imageUrl);
            final int count = feed.episodes.size();
            final String[] urls = new String[count];
            final String[] titles = new String[count];
            final long[] durations = new long[count];
            for (int i = 0; i < count; i++) {
                urls[i] = feed.episodes.get(i).audioUrl;
                titles[i] = feed.episodes.get(i).title;
                durations[i] = feed.episodes.get(i).durationSeconds;
            }
            final ListenStore.Progress progress = store.allProgress().get(rssUrl);
            for (int i = 0; i < count; i++) {
                final int index = i;
                final long minutes = durations[i] / 60;
                final boolean current = progress != null && progress.chapterIndex == i;
                texts.add((current ? "▶ " : "") + (i + 1) + ". " + titles[i]
                        + (minutes > 0 ? "  ·  " + minutes + " min" : ""));
                actions.add(() -> {
                    nowPlaying.setText(titles[index]);
                    ListenService.playBook(requireContext(), urls, titles, durations, index,
                            title, rssUrl);
                    requireContext().bindService(
                            new Intent(requireContext(), ListenService.class), connection, 0);
                });
            }
            setRows(texts, actions);
            status.setText(title + " - " + count + " chapters");
            return;
        }
        store.addShow(title, rssUrl);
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
                final String q = URLEncoder.encode(query, "UTF-8");
                final String base = "https://librivox.org/api/feed/audiobooks?format=json&limit=25";
                // LibriVox answers 404 when nothing matches, so each try may come back empty.
                // Try the title start, then any word of the title, then the author's last name.
                final String last = query.substring(query.lastIndexOf(' ') + 1);
                final JSONArray books = new JSONArray();
                final java.util.Set<String> seenIds = new java.util.HashSet<>();
                for (final String tail : new String[] {"&title=%5E" + q, "&title=" + q,
                        "&author=" + URLEncoder.encode(last, "UTF-8")}) {
                    final JSONArray part = searchBooks(base + tail);
                    for (int i = 0; i < part.length(); i++) {
                        if (seenIds.add(part.getJSONObject(i).optString("id"))) {
                            books.put(part.getJSONObject(i));
                        }
                    }
                    if (books.length() >= 10) {
                        break;
                    }
                }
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

    private static JSONArray searchBooks(final String api) {
        try {
            final JSONObject result = new JSONObject(readAll(open(api)));
            return result.optJSONArray("books") == null
                    ? new JSONArray() : result.getJSONArray("books");
        } catch (final IOException e) {
            if (String.valueOf(e.getMessage()).startsWith("HTTP 404")) {
                return new JSONArray();
            }
            throw new RuntimeException(e);
        } catch (final Exception e) {
            throw new RuntimeException(e);
        }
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
