package org.schabi.newpipe.listen;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Binder;
import android.os.IBinder;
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

/**
 * Plays podcast episodes and audiobook chapters, also with the screen off. It keeps its own
 * player so it never interferes with the video player.
 */
public final class ListenService extends Service {
    private static final int NOTIFICATION_ID = 7421;
    private static final String CHANNEL_ID = "prism_listen";

    /** Lets the screen reach the player. */
    public final class LocalBinder extends Binder {
        public ExoPlayer getPlayer() {
            return player;
        }

        public String getCurrentUrl() {
            return currentUrl;
        }
    }

    private final IBinder binder = new LocalBinder();
    private ExoPlayer player;
    private MediaSessionCompat session;
    private PlayerNotificationManager notifications;
    private ListenStore store;
    private String currentUrl;
    private String currentTitle = "";
    private String currentShow = "";

    /**
     * Starts or switches playback.
     *
     * @param context any context
     * @param audioUrl the episode audio
     * @param title the episode title
     * @param show the show or book title
     */
    public static void play(final Context context, final String audioUrl, final String title,
                            final String show) {
        final Intent intent = new Intent(context, ListenService.class)
                .putExtra("url", audioUrl).putExtra("title", title).putExtra("show", show);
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
        // Remember where you stopped whenever playback pauses or stops.
        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(final boolean isPlaying) {
                if (!isPlaying) {
                    saveCurrentPosition();
                }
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
        if (intent != null && intent.getStringExtra("url") != null) {
            saveCurrentPosition();
            currentUrl = intent.getStringExtra("url");
            currentTitle = intent.getStringExtra("title");
            currentShow = intent.getStringExtra("show");
            player.setMediaItem(MediaItem.fromUri(currentUrl), store.position(currentUrl));
            player.prepare();
            player.play();
        }
        return START_NOT_STICKY;
    }

    private void saveCurrentPosition() {
        if (currentUrl != null && player != null) {
            store.savePosition(currentUrl, Math.max(0, player.getCurrentPosition()));
        }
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
        saveCurrentPosition();
        notifications.setPlayer(null);
        session.release();
        player.release();
        super.onDestroy();
    }
}
