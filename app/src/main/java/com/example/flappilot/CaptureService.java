package com.example.flappilot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.widget.Toast;

import java.nio.ByteBuffer;

/** Reads the screen, asks Vision and Pilot what to do, then taps or shows a cue. */
public class CaptureService extends Service implements Overlay.Listener {
    private static final int W = 360;   // frames are scaled down to this width

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Pilot pilot = new Pilot();   // used on the worker thread only
    private HandlerThread thread;
    private Handler worker;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private Overlay overlay;
    private int screenW, screenH, h;
    private int[] pixels;
    private byte[] row;
    private boolean haveFrame;
    private volatile boolean running, autoTap;
    private Vision.Config config;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (projection != null) return START_NOT_STICKY;
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startInForeground();
        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        projection = manager.getMediaProjection(
                intent.getIntExtra("code", 0), (Intent) intent.getParcelableExtra("data"));
        if (projection == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        DisplayMetrics metrics = new DisplayMetrics();
        ((WindowManager) getSystemService(Context.WINDOW_SERVICE))
                .getDefaultDisplay().getRealMetrics(metrics);
        screenW = metrics.widthPixels;
        screenH = metrics.heightPixels;
        h = Math.round((float) W * screenH / screenW);
        pixels = new int[W * h];

        thread = new HandlerThread("capture");
        thread.start();
        worker = new Handler(thread.getLooper());
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                stopSelf();
            }
        }, main);
        reader = ImageReader.newInstance(W, h, PixelFormat.RGBA_8888, 3);
        reader.setOnImageAvailableListener(source -> onFrame(), worker);
        display = projection.createVirtualDisplay("flappilot", W, h, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, null);
        overlay = new Overlay(this, screenW, screenH, this);
        return START_NOT_STICKY;
    }

    private void startInForeground() {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("run", "Running", NotificationManager.IMPORTANCE_LOW));
        Notification notification = new Notification.Builder(this, "run")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Flap Pilot is watching the screen")
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, notification);
        }
    }

    private void onFrame() {
        Image image = reader.acquireLatestImage();
        if (image == null) return;
        try {
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int rowStride = plane.getRowStride();
            int step = plane.getPixelStride();
            if (row == null) row = new byte[W * step];
            for (int y = 0; y < h; y++) {
                buffer.position(y * rowStride);
                buffer.get(row, 0, W * step);
                for (int x = 0; x < W; x++) {
                    int i = x * step;
                    pixels[y * W + x] = 0xff000000 | (row[i] & 255) << 16
                            | (row[i + 1] & 255) << 8 | (row[i + 2] & 255);
                }
            }
        } finally {
            image.close();
        }
        haveFrame = true;
        if (!running) return;

        Vision.Config current = config;
        Vision.Result result = Vision.analyze(pixels, W, h, current);
        long now = SystemClock.uptimeMillis();
        if (pilot.update(result, now, current.top, current.ground)) {
            main.post(this::act);
        }
        if (autoTap && pilot.gameLikelyOver(now)) {
            running = false;
            main.post(() -> overlay.setRunning(false));
        }
        main.post(() -> overlay.show(result, h, current.ground));
    }

    private void act() {
        if (!running) return;
        if (!autoTap) {
            overlay.flash(h, config.ground);
            return;
        }
        TapService tapper = TapService.instance;
        if (tapper != null) tapper.tap(screenW * 0.8f, screenH * 0.65f);
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    private void say(String message) {
        main.post(() -> Toast.makeText(this, message, Toast.LENGTH_LONG).show());
    }

    @Override
    public void onSetup() {
        running = false;
        overlay.setRunning(false);
        worker.post(() -> {
            if (!haveFrame) {
                say("No picture yet, try again");
                return;
            }
            int[] copy = pixels.clone();
            int tolerance = prefs().getInt("tol", 35);
            main.post(() -> overlay.showCalibration(copy, W, h, tolerance));
        });
    }

    @Override
    public void onCalibrated(Vision.Config c) {
        prefs().edit()
                .putInt("bird", c.birdColor)
                .putInt("pipe", c.pipeColor)
                .putInt("birdX", c.birdX)
                .putInt("ground", c.ground)
                .putInt("frameH", h)
                .apply();
        say("Saved. Press START, then play.");
    }

    @Override
    public void onToggle() {
        if (running) {
            running = false;
            overlay.setRunning(false);
            return;
        }
        worker.post(() -> {
            SharedPreferences p = prefs();
            if (p.getInt("frameH", 0) != h) {
                say("Press SETUP first");
                return;
            }
            autoTap = p.getBoolean("auto", true);
            if (autoTap && TapService.instance == null) {
                say("Auto-tap is off in Accessibility settings");
                return;
            }
            Vision.Config c = new Vision.Config();
            c.birdColor = p.getInt("bird", 0);
            c.pipeColor = p.getInt("pipe", 0);
            c.birdX = p.getInt("birdX", 0);
            c.ground = p.getInt("ground", h);
            c.top = h * 12 / 100;
            c.tolerance = p.getInt("tol", 35);
            config = c;
            pilot.reset();
            pilot.aim = p.getInt("aim", 72) / 100f;
            // A person reacts much slower than the phone, so cue mode warns earlier.
            pilot.leadMs = p.getInt("lead", 70) + (autoTap ? 0 : 200);
            running = true;
            main.post(() -> overlay.setRunning(true));
        });
    }

    @Override
    public void onClose() {
        stopSelf();
    }

    @Override
    public void onDestroy() {
        running = false;
        if (overlay != null) overlay.close();
        if (display != null) display.release();
        if (worker != null) {
            worker.post(() -> reader.close());
            thread.quitSafely();
        }
        if (projection != null) projection.stop();
        super.onDestroy();
    }
}
