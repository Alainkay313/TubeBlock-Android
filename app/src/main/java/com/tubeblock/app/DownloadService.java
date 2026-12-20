package com.tubeblock.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

public final class DownloadService extends Service {
    static final String CANCEL = "com.tubeblock.app.CANCEL_DOWNLOAD";
    private static final int NOTIFICATION = 21;
    private static final String CHANNEL = "mp4_downloads";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExtractorNetwork network = new ExtractorNetwork();
    private Thread worker;
    private PowerManager.WakeLock wakeLock;
    private volatile boolean destroyed;
    private volatile boolean timedOut;
    private long lastUpdate;
    private String lastPhase = "";
    private String job = "";
    private String title = "TubeBlock";
    private boolean wrotePartial;

    static void clearNotice(Context context) {
        context.getSystemService(NotificationManager.class).cancel(NOTIFICATION);
    }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, getString(R.string.downloads_button), NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || CANCEL.equals(intent.getAction())) {
            if (worker == null) stopSelf(startId);
            else if (intent == null || job.equals(intent.getStringExtra("job"))) {
                network.cancel();
                worker.interrupt();
            }
            return START_NOT_STICKY;
        }
        if (worker != null) return START_NOT_STICKY;
        job = intent.getStringExtra("job");
        String url = YouTubeLinks.canonicalVideoUrl(intent.getStringExtra("url"));
        String target = intent.getStringExtra("uri");
        title = intent.getStringExtra("title");
        int height = intent.getIntExtra("height", 360);
        if (job == null || !DownloadStore.active(this) || !job.equals(DownloadStore.prefs(this).getString("job", ""))
                || url == null || target == null || !"content".equals(Uri.parse(target).getScheme())
                || !target.equals(DownloadStore.prefs(this).getString("pending_uri", ""))
                || height != 360 && height != 720) { stopSelf(); return START_NOT_STICKY; }
        Notification notification = notification(true);
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTIFICATION, notification);
        wakeLock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TubeBlock:mp4-download");
        wakeLock.acquire(125 * 60 * 1000L);
        handler.postDelayed(() -> { timedOut = true; network.cancel(); if (worker != null) worker.interrupt(); }, 120 * 60 * 1000L);
        worker = new Thread(() -> runJob(url, Uri.parse(target), height), "TubeBlock-mp4");
        worker.start();
        return START_NOT_STICKY;
    }

    private void runJob(String url, Uri destination, int height) {
        File directory = new File(new File(getNoBackupFilesDir(), "mp4_work"), job);
        String state = "FAILED", error = "NETWORK";
        String details = "";
        boolean saved = false;
        try {
            if (!directory.exists() && !directory.mkdirs()) throw new IOException("SPACE");
            clearTemporaryFiles(directory);
            update("PREPARING", 0, -1);
            Mp4Resolver.Result result = Mp4Resolver.resolve(url, height, network);
            title = result.title + " · " + result.video.getResolution();
            long videoSize = Mp4Resolver.length(result.video);
            long audioSize = result.audio == null ? 0 : Mp4Resolver.length(result.audio);
            if (videoSize > 0 && audioSize >= 0 && directory.getUsableSpace()
                    < 2 * (videoSize + audioSize) + DownloadRules.SPACE_RESERVE) throw new IOException("SPACE");
            File video = new File(directory, "video.part");
            File audio = result.audio == null ? null : new File(directory, "audio.part");
            File output = new File(directory, "ready.mp4");
            update("VIDEO", 0, videoSize);
            MediaTransfer.download(result.video.getContent(), videoSize, video, network,
                    (done, total) -> update("VIDEO", done, total));
            if (audio != null) {
                update("AUDIO", 0, audioSize);
                MediaTransfer.download(result.audio.getContent(), audioSize, audio, network,
                        (done, total) -> update("AUDIO", done, total));
            }
            update("MUXING", 0, -1);
            Mp4Muxer.mux(video, audio, output, result.durationSeconds, network,
                    (done, total) -> update("MUXING", done, total));
            network.checkCancelled();
            // Only the validated MP4 is needed during export. Reclaim the inputs now
            // so saving to the same storage volume doesn't need a third file-sized copy.
            video.delete();
            if (audio != null) audio.delete();
            update("SAVING", 0, output.length());
            save(output, destination);
            saved = true;
            state = "COMPLETE";
            error = "";
        } catch (Exception failure) {
            if (network.cancelled.get()) { state = timedOut ? "FAILED" : "CANCELLED"; error = timedOut ? "TIMEOUT" : ""; }
            else error = DownloadFailure.code(failure, lastPhase);
            if (!"CANCELLED".equals(state)) details = DownloadFailure.describe(failure, lastPhase, error, network.requestSummary());
        } catch (LinkageError failure) {
            // Dependency/OS compatibility failures must not leave a false success or a crashing loop.
            error = "COMPATIBILITY";
            details = DownloadFailure.describe(failure, lastPhase, error, network.requestSummary());
        } finally {
            if (!saved && !DownloadStore.discard(this, destination, wrotePartial)) {
                // Preserve the original failure even when the provider also refuses cleanup.
                details += "\nCleanup: FAILED";
                state = "FAILED"; error = "CLEANUP";
            }
            clearTemporaryFiles(directory);
            directory.delete();
            DownloadStore.finish(this, job, state, error, saved ? destination : null, title, details);
            handler.post(() -> {
                handler.removeCallbacksAndMessages(null);
                stopForeground(STOP_FOREGROUND_REMOVE);
                if (!destroyed) {
                    try { getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(false)); }
                    catch (SecurityException ignored) { }
                    stopSelf();
                }
                releaseWakeLock();
            });
        }
    }

    private void save(File source, Uri uri) throws IOException {
        try {
            // ACTION_CREATE_DOCUMENT supplies a new local document. Refuse to truncate
            // a populated file if a provider returns one or another app wrote to it.
            try (ParcelFileDescriptor descriptor = getContentResolver().openFileDescriptor(uri, "rw");
                 FileInputStream input = new FileInputStream(source)) {
                if (descriptor == null || descriptor.getStatSize() != 0) throw new IOException("SAVE");
                try (ParcelFileDescriptor.AutoCloseOutputStream output = new ParcelFileDescriptor.AutoCloseOutputStream(descriptor)) {
                    byte[] buffer = new byte[65536];
                    long total = source.length();
                    long written = 0;
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        network.checkCancelled();
                        wrotePartial = true;
                        output.write(buffer, 0, read);
                        written += read;
                        update("SAVING", written, total);
                    }
                    if (written != total) throw new IOException("INCOMPLETE");
                    output.flush();
                    output.getFD().sync();
                    network.checkCancelled();
                }
            }
        } catch (IOException failure) {
            if (network.cancelled.get()) throw failure;
            throw new IOException("SAVE", failure);
        }
    }

    private void update(String phase, long done, long total) throws IOException {
        network.checkCancelled();
        long now = SystemClock.elapsedRealtime();
        if (phase.equals(lastPhase) && now - lastUpdate < 1000) return;
        lastUpdate = now;
        lastPhase = phase;
        DownloadStore.progress(this, job, phase, DownloadRules.percent(done, total), title);
        if (!destroyed) try { getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(true)); }
        catch (SecurityException ignored) { }
    }

    private Notification notification(boolean ongoing) {
        Intent show = new Intent(this, MainActivity.class).putExtra("show_downloads", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 20, show, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_download).setContentTitle(title == null ? "TubeBlock" : title)
                .setContentText(DownloadStore.status(this)).setStyle(new Notification.BigTextStyle().bigText(DownloadStore.status(this)))
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setContentIntent(content).setOnlyAlertOnce(true).setOngoing(ongoing).setAutoCancel(!ongoing);
        if (ongoing) {
            int percent = DownloadStore.prefs(this).getInt("progress", -1);
            builder.setProgress(100, Math.max(0, percent), percent < 0);
            Intent cancel = new Intent(this, DownloadService.class).setAction(CANCEL).putExtra("job", job)
                    .setData(Uri.fromParts("tubeblock", job, null));
            PendingIntent action = PendingIntent.getService(this, 21, cancel, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(null, getString(R.string.download_cancel), action).build());
        }
        return builder.build();
    }

    private void clearTemporaryFiles(File directory) {
        // Fixed app-owned names only; never traverse document-provider or shared-storage folders.
        for (String name : new String[]{"video.part", "audio.part", "ready.mp4"}) {
            File file = new File(directory, name);
            if (file.exists()) file.delete();
        }
    }

    @Override public void onTimeout(int startId, int foregroundServiceType) {
        timedOut = true;
        network.cancel();
        if (worker != null) worker.interrupt();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void releaseWakeLock() { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); }

    @Override public void onDestroy() {
        destroyed = true;
        network.cancel();
        if (worker != null) worker.interrupt();
        handler.removeCallbacksAndMessages(null);
        releaseWakeLock();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
