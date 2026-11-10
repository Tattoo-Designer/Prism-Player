package org.schabi.newpipe.listen;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.support.v4.media.session.MediaSessionCompat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.ExoPlayer;
import com.google.android.exoplayer2.MediaItem;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.audio.AudioAttributes;
import com.google.android.exoplayer2.ext.mediasession.MediaSessionConnector;
import com.google.android.exoplayer2.ui.PlayerNotificationManager;

import org.schabi.newpipe.R;

import java.util.ArrayList;
import java.util.List;

/**
 * Plays podcast episodes and audiobook chapters, also with the screen off. It keeps its own
 * player so it never interferes with the video player. A book is loaded as a queue of chapters,
 * so the next chapter starts by itself.
 */
public final class ListenService extends Service {
    private static final int NOTIFICATION_ID = 7421;
    private static final String CHANNEL_ID = "prism_listen";
    private static final long SAVE_INTERVAL_MS = 10_000L;

    /** Lets the screen reach the player. */
    public final class LocalBinder extends Binder {
        public ExoPlayer getPlayer() {
            return player;
        }

        public String getCurrentUrl() {
            return currentUrl;
        }

        public String getCurrentTitle() {
            return currentTitle;
        }

        public String getCurrentShow() {
            return currentShow;
        }

        public String getCurrentShowRss() {
            return showRss;
        }

        /**
         * Pauses playback after a while, or at the end of the current chapter.
         *
         * @param minutes minutes to wait; 0 with endOfChapter false cancels the timer
         * @param endOfChapter stop when the current chapter ends instead
         */
        public void setSleepTimer(final int minutes, final boolean endOfChapter) {
            handler.removeCallbacks(sleepRunnable);
            handler.removeCallbacks(fadeRunnable);
            if (player != null) {
                player.setVolume(1f);
            }
            sleepEndsAt = 0;
            sleepAtChapterEnd = endOfChapter;
            if (!endOfChapter && minutes > 0) {
                sleepEndsAt = System.currentTimeMillis() + minutes * 60_000L;
                handler.postDelayed(fadeRunnable,
                        Math.max(0L, minutes * 60_000L - FADE_MS));
            }
        }

        /**
         * Whether a sleep timer is running.
         *
         * @return milliseconds left, -1 for end of chapter, 0 when no timer is set
         */
        public long getSleepRemaining() {
            if (sleepAtChapterEnd) {
                return -1;
            }
            return sleepEndsAt == 0 ? 0 : Math.max(1, sleepEndsAt - System.currentTimeMillis());
        }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ExoPlayer player;
    private MediaSessionCompat session;
    private PlayerNotificationManager notifications;
    private ListenStore store;
    private String currentUrl;
    private String currentTitle = "";
    private String currentShow = "";
    private String showRss = "";
    private List<String> urls = new ArrayList<>();
    private List<String> titles = new ArrayList<>();
    private long[] durationsSeconds = new long[0];
    private boolean isBook;
    private long sleepEndsAt;
    private boolean sleepAtChapterEnd;

    private static final long FADE_MS = 20_000L;
    private static final long FADE_STEP_MS = 500L;

    /** Lowers the volume over the last seconds of the sleep timer, then pauses. */
    private final Runnable fadeRunnable = new Runnable() {
        @Override
        public void run() {
            final long left = sleepEndsAt - System.currentTimeMillis();
            if (player == null || sleepEndsAt == 0) {
                return;
            }
            if (left <= 0) {
                sleepRunnable.run();
                return;
            }
            final float volume = Math.min(1f, (float) left / FADE_MS);
            player.setVolume(volume);
            if (org.schabi.newpipe.BuildConfig.DEBUG) {
                android.util.Log.d("ListenSleep", "fade volume=" + volume + " left=" + left);
            }
            handler.postDelayed(this, FADE_STEP_MS);
        }
    };

    private final Runnable sleepRunnable = new Runnable() {
        @Override
        public void run() {
            sleepEndsAt = 0;
            if (player != null) {
                player.pause();
                // Back to full volume for the next time it is played.
                player.setVolume(1f);
                if (org.schabi.newpipe.BuildConfig.DEBUG) {
                    android.util.Log.d("ListenSleep", "paused, volume restored to 1");
                }
            }
        }
    };

    private final Runnable periodicSave = new Runnable() {
        @Override
        public void run() {
            saveCurrentPosition();
            handler.postDelayed(this, SAVE_INTERVAL_MS);
        }
    };

    /**
     * Starts or switches playback of one episode.
     *
     * @param context any context
     * @param audioUrl the episode audio
     * @param title the episode title
     * @param show the show or book title
     */
    public static void play(final Context context, final String audioUrl, final String title,
                            final String show) {
        final Intent intent = new Intent(context, ListenService.class)
                .putExtra("urls", new String[] {audioUrl})
                .putExtra("titles", new String[] {title})
                .putExtra("durations", new long[] {0L})
                .putExtra("index", 0)
                .putExtra("show", show);
        ContextCompat.startForegroundService(context, intent);
    }

    /**
     * Starts or switches playback of a book: all chapters are queued, starting at one of them.
     *
     * @param context any context
     * @param urls the chapter audio links
     * @param titles the chapter titles
     * @param durationsSeconds the chapter lengths in seconds, 0 where unknown
     * @param startIndex the chapter to start with
     * @param show the book title
     * @param rssUrl the book feed, used to keep its progress
     */
    public static void playBook(final Context context, final String[] urls,
                                final String[] titles, final long[] durationsSeconds,
                                final int startIndex, final String show, final String rssUrl) {
        final Intent intent = new Intent(context, ListenService.class)
                .putExtra("urls", urls).putExtra("titles", titles)
                .putExtra("durations", durationsSeconds)
                .putExtra("index", startIndex).putExtra("show", show)
                .putExtra("rss", rssUrl).putExtra("book", true);
        ContextCompat.startForegroundService(context, intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        store = new ListenStore(this);
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                        .build(), true)
                .setHandleAudioBecomingNoisy(true)
                .setSeekBackIncrementMs(15_000)
                .setSeekForwardIncrementMs(30_000)
                .build();
        // Remember where you stopped whenever playback pauses or stops, and now and then while
        // it plays, so a crash or a killed app loses little.
        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(final boolean isPlaying) {
                handler.removeCallbacks(periodicSave);
                if (isPlaying) {
                    handler.postDelayed(periodicSave, SAVE_INTERVAL_MS);
                } else {
                    saveCurrentPosition();
                }
            }

            @Override
            public void onMediaItemTransition(@Nullable final MediaItem item, final int reason) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    // The chapter that just ended is finished: start it over if opened again.
                    if (currentUrl != null) {
                        store.savePosition(currentUrl, 0L);
                    }
                    if (sleepAtChapterEnd) {
                        sleepAtChapterEnd = false;
                        player.pause();
                    }
                }
                updateCurrentFromPlayer();
            }
        });
        session = new MediaSessionCompat(this, "PrismListen");
        new MediaSessionConnector(session).setPlayer(player);
        session.setActive(true);
        notifications = new PlayerNotificationManager.Builder(this, NOTIFICATION_ID, CHANNEL_ID)
                .setChannelNameResourceId(R.string.app_name)
                .setMediaDescriptionAdapter(
                        new PlayerNotificationManager.MediaDescriptionAdapter() {
                    @Override
                    public CharSequence getCurrentContentTitle(final Player p) {
                        return currentTitle;
                    }

                    @Nullable
                    @Override
                    public PendingIntent createCurrentContentIntent(final Player p) {
                        return null;
                    }

                    @Nullable
                    @Override
                    public CharSequence getCurrentContentText(final Player p) {
                        return currentShow;
                    }

                    @Nullable
                    @Override
                    public Bitmap getCurrentLargeIcon(
                            final Player p, final PlayerNotificationManager.BitmapCallback cb) {
                        return null;
                    }
                })
                .setNotificationListener(new PlayerNotificationManager.NotificationListener() {
                    @Override
                    public void onNotificationPosted(final int id, final Notification n,
                                                     final boolean ongoing) {
                        if (ongoing) {
                            startForeground(id, n);
                        } else {
                            stopForeground(false);
                        }
                    }

                    @Override
                    public void onNotificationCancelled(final int id, final boolean dismissed) {
                        stopSelf();
                    }
                })
                .build();
        notifications.setSmallIcon(R.drawable.ic_newpipe_triangle_white);
        notifications.setPlayer(player);
        notifications.setMediaSessionToken(session.getSessionToken());
    }

    @Override
    public int onStartCommand(final Intent intent, final int flags, final int startId) {
        final String[] newUrls = intent == null ? null : intent.getStringArrayExtra("urls");
        if (newUrls != null && newUrls.length > 0) {
            saveCurrentPosition();
            final String[] newTitles = intent.getStringArrayExtra("titles");
            urls = new ArrayList<>(java.util.Arrays.asList(newUrls));
            titles = new ArrayList<>();
            for (int i = 0; i < newUrls.length; i++) {
                titles.add(newTitles != null && i < newTitles.length ? newTitles[i] : "");
            }
            final long[] newDurations = intent.getLongArrayExtra("durations");
            durationsSeconds = newDurations == null ? new long[newUrls.length] : newDurations;
            currentShow = intent.getStringExtra("show") == null
                    ? "" : intent.getStringExtra("show");
            showRss = intent.getStringExtra("rss") == null ? "" : intent.getStringExtra("rss");
            isBook = intent.getBooleanExtra("book", false);
            final int start = Math.max(0, Math.min(intent.getIntExtra("index", 0),
                    newUrls.length - 1));
            final List<MediaItem> items = new ArrayList<>();
            for (final String url : urls) {
                items.add(MediaItem.fromUri(url));
            }
            player.setMediaItems(items, start, store.position(urls.get(start)));
            currentUrl = urls.get(start);
            currentTitle = titles.get(start);
            player.prepare();
            player.play();
        }
        return START_NOT_STICKY;
    }

    private void updateCurrentFromPlayer() {
        final int index = player.getCurrentMediaItemIndex();
        if (index >= 0 && index < urls.size()) {
            currentUrl = urls.get(index);
            currentTitle = titles.get(index);
        }
    }

    private void saveCurrentPosition() {
        if (currentUrl == null || player == null) {
            return;
        }
        final long position = Math.max(0, player.getCurrentPosition());
        store.savePosition(currentUrl, position);
        if (isBook && !showRss.isEmpty()) {
            saveBookProgress(position);
        }
    }

    // Works out how far into the whole book you are and how long is left.
    private void saveBookProgress(final long positionMillis) {
        final int index = player.getCurrentMediaItemIndex();
        long total = 0;
        long before = 0;
        for (int i = 0; i < durationsSeconds.length; i++) {
            total += durationsSeconds[i];
            if (i < index) {
                before += durationsSeconds[i];
            }
        }
        final ListenStore.Progress saved = store.allProgress().get(showRss);
        final ListenStore.Progress p = saved == null
                ? new ListenStore.Progress() : saved;
        p.lastAudioUrl = currentUrl;
        p.lastTitle = currentTitle;
        p.chapterIndex = index;
        p.chapterCount = urls.size();
        p.lastPlayed = System.currentTimeMillis();
        if (total > 0) {
            final long done = before + positionMillis / 1000;
            p.fraction = Math.min(1f, (float) done / total);
            p.remainingSeconds = Math.max(0, total - done);
        } else {
            p.fraction = urls.isEmpty() ? 0f : (float) index / urls.size();
            p.remainingSeconds = 0;
        }
        store.saveProgress(showRss, p);
    }

    @Nullable
    @Override
    public IBinder onBind(final Intent intent) {
        return binder;
    }

    @Override
    public void onTaskRemoved(@NonNull final Intent rootIntent) {
        saveCurrentPosition();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        saveCurrentPosition();
        notifications.setPlayer(null);
        session.release();
        player.release();
        super.onDestroy();
    }
}
