package com.example.flappilot;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Everything drawn on top of the game: buttons, markers and the setup screen. */
final class Overlay {
    interface Listener {
        void onSetup();
        void onToggle();
        void onClose();
        void onCalibrated(Vision.Config config);
    }

    private final Context context;
    private final WindowManager windows;
    private final Listener listener;
    private final int screenW, screenH;
    private final LinearLayout panel;
    private final Markers markers;
    private TextView toggle;
    private View calibration;
    private boolean closed;

    Overlay(Context context, int screenW, int screenH, Listener listener) {
        this.context = context;
        this.listener = listener;
        this.screenW = screenW;
        this.screenH = screenH;
        windows = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);

        markers = new Markers(context);
        WindowManager.LayoutParams full = params(screenW, screenH,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        full.alpha = 0.7f;   // Android 12+ blocks taps through more opaque overlays
        windows.addView(markers, full);

        panel = new LinearLayout(context);
        button("SETUP", v -> listener.onSetup());
        toggle = button("START", v -> listener.onToggle());
        button("X", v -> listener.onClose());
        WindowManager.LayoutParams corner = params(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        corner.gravity = Gravity.TOP | Gravity.END;
        windows.addView(panel, corner);
    }

    private WindowManager.LayoutParams params(int w, int h, int flags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        return p;
    }

    private TextView button(String label, View.OnClickListener action) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextColor(Color.WHITE);
        view.setBackgroundColor(Color.argb(210, 30, 30, 30));
        view.setPadding(28, 22, 28, 22);
        view.setOnClickListener(action);
        panel.addView(view);
        return view;
    }

    void setRunning(boolean running) {
        if (!closed) toggle.setText(running ? "PAUSE" : "START");
    }

    void show(Vision.Result result, int frameH, int ground) {
        if (closed) return;
        int top = result.pipeFound ? result.gapTop : -1;
        int bottom = result.pipeFound ? result.gapBottom : -1;
        if (top == markers.gapTop && bottom == markers.gapBottom) return;
        markers.gapTop = top;
        markers.gapBottom = bottom;
        markers.frameH = frameH;
        markers.invalidate();
    }

    void flash(int frameH, int ground) {
        if (closed) return;
        markers.frameH = frameH;
        markers.ground = ground;
        markers.cue = true;
        markers.invalidate();
        markers.removeCallbacks(markers.hide);
        markers.postDelayed(markers.hide, 120);
    }

    void showCalibration(int[] pixels, int w, int h, int tolerance) {
        if (closed || calibration != null) return;
        calibration = new Calibrator(context, pixels, w, h, tolerance);
        windows.addView(calibration, params(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE));
    }

    private void closeCalibration() {
        if (calibration != null) windows.removeView(calibration);
        calibration = null;
    }

    void close() {
        if (closed) return;
        closed = true;
        closeCalibration();
        windows.removeView(markers);
        windows.removeView(panel);
    }

    private final class Markers extends View {
        int gapTop = -1, gapBottom = -1, frameH = 1, ground;
        boolean cue;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] origin = new int[2];
        final Runnable hide = () -> {
            cue = false;
            invalidate();
        };

        Markers(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            getLocationOnScreen(origin);
            float scale = (float) screenH / frameH;
            if (gapTop >= 0) {   // small ticks at the left edge showing the detected gap
                paint.setColor(Color.MAGENTA);
                for (int y : new int[]{gapTop, gapBottom}) {
                    float sy = y * scale - origin[1];
                    canvas.drawRect(0, sy - 4, screenW * 0.05f, sy + 4, paint);
                }
            }
            if (cue) {   // drawn below the ground line so it never confuses detection
                float cy = (ground * scale + screenH) / 2f - origin[1];
                float radius = screenH * 0.05f;
                paint.setColor(Color.RED);
                canvas.drawCircle(screenW / 2f, cy, radius, paint);
                paint.setColor(Color.WHITE);
                paint.setTextAlign(Paint.Align.CENTER);
                paint.setTextSize(radius * 0.7f);
                canvas.drawText("TAP", screenW / 2f, cy + radius * 0.25f, paint);
            }
        }
    }

    /** A frozen screenshot: tap the bird, then a pipe, then the top of the ground. */
    private final class Calibrator extends View {
        private final int[] pixels;
        private final int w, h;
        private final Bitmap bitmap;
        private final Vision.Config config = new Vision.Config();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Vision.Result found;
        private int step;
        private float scale = 1, dx, dy;

        Calibrator(Context c, int[] pixels, int w, int h, int tolerance) {
            super(c);
            this.pixels = pixels;
            this.w = w;
            this.h = h;
            bitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888);
            config.tolerance = tolerance;
            config.top = h * 12 / 100;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(Color.BLACK);
            scale = Math.min((float) getWidth() / w, (float) getHeight() / h);
            dx = (getWidth() - w * scale) / 2;
            dy = (getHeight() - h * scale) / 2;
            canvas.drawBitmap(bitmap, null, new RectF(dx, dy, dx + w * scale, dy + h * scale), paint);

            String[] steps = {"1/3: tap the BIRD", "2/3: tap a PIPE", "3/3: tap the TOP OF THE GROUND",
                    "Circle on bird, lines on gap?"};
            float band = getHeight() * 0.1f;
            bar(canvas, 0, band);
            label(canvas, steps[step], getWidth() * 0.37f, band * 0.65f);
            label(canvas, "CANCEL", getWidth() * 0.87f, band * 0.65f);

            if (step < 3) return;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(8);
            paint.setColor(Color.MAGENTA);
            if (found.birdFound) {
                canvas.drawCircle(dx + config.birdX * scale, dy + found.birdY * scale,
                        found.birdRadius * scale, paint);
            }
            if (found.pipeFound) {
                for (int y : new int[]{found.gapTop, found.gapBottom}) {
                    canvas.drawLine(dx + found.pipeLeft * scale, dy + y * scale,
                            dx + found.pipeRight * scale, dy + y * scale, paint);
                }
            }
            paint.setStyle(Paint.Style.FILL);
            bar(canvas, getHeight() - band, getHeight());
            label(canvas, "REDO", getWidth() * 0.25f, getHeight() - band * 0.4f);
            label(canvas, "SAVE", getWidth() * 0.75f, getHeight() - band * 0.4f);
        }

        private void bar(Canvas canvas, float from, float to) {
            paint.setColor(Color.argb(220, 0, 0, 0));
            canvas.drawRect(0, from, getWidth(), to, paint);
        }

        private void label(Canvas canvas, String value, float x, float y) {
            paint.setColor(Color.WHITE);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(getWidth() * 0.038f);
            canvas.drawText(value, x, y, paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() != MotionEvent.ACTION_DOWN) return true;
            float x = event.getX(), y = event.getY();
            float band = getHeight() * 0.1f;
            if (y < band) {
                if (x > getWidth() * 0.74f) closeCalibration();
                return true;
            }
            if (step == 3) {
                if (y > getHeight() - band) {
                    if (x < getWidth() / 2f) {
                        step = 0;
                    } else {
                        closeCalibration();
                        listener.onCalibrated(config);
                    }
                    invalidate();
                }
                return true;
            }
            int fx = (int) ((x - dx) / scale), fy = (int) ((y - dy) / scale);
            if (fx < 0 || fy < 0 || fx >= w || fy >= h) return true;
            if (step == 0) {
                config.birdColor = pixels[fy * w + fx];
                config.birdX = fx;
            } else if (step == 1) {
                config.pipeColor = pixels[fy * w + fx];
            } else {
                config.ground = fy - 3;
                found = Vision.analyze(pixels, w, h, config);
            }
            step++;
            invalidate();
            return true;
        }
    }
}
