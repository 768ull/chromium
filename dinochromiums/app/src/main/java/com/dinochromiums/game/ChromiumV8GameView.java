package com.dinochromiums.game;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.util.AttributeSet;
import android.util.Log;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native Android presentation/input layer for Chromium's original T-Rex Runner.
 *
 * The original TypeScript game runs inside standalone V8. Its Canvas 2D calls
 * are recorded by native_host.js and replayed here through Android Canvas.
 * Android does not reimplement game physics, obstacle generation or collision.
 *
 * Resource split: V8/game simulation and command preparation run on CPU worker
 * threads; Android Canvas is composited by HWUI on the GPU; working surfaces
 * and immutable frame snapshots are kept in RAM and retired after publication.
 * The hardware layer must remain enabled to avoid slow software composition.
 */
public final class ChromiumV8GameView extends View
        implements Choreographer.FrameCallback {
    private static final String TAG = "DinoChromiumNative";
    private static final String PREFS = "dinochromiums.native.v8";
    private static final String HIGH_SCORE_KEY = "highScore";
    private static final String THEME_MODE_KEY = "themeMode";
    private static final int THEME_AUTO = 0;
    private static final int THEME_LIGHT = 1;
    private static final int THEME_DARK = 2;
    private static final int CONTROL_NONE = 0;
    private static final int CONTROL_PLAY = 1;
    private static final int CONTROL_SETTINGS = 2;
    private static final int CONTROL_THEME_AUTO = 3;
    private static final int CONTROL_THEME_LIGHT = 4;
    private static final int CONTROL_THEME_DARK = 5;
    private static final int CONTROL_RESTART = 6;
    private static final float GAME_HEIGHT = 150f;
    private static final float SCORE_WIDTH = 260f;
    private static final float SCORE_HEIGHT = 24f;
    private static final long FRAME_INTERVAL_NANOS = 1_000_000_000L / 60L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Choreographer choreographer = Choreographer.getInstance();
    private final ChromiumV8Runtime runtime;
    private final ExecutorService renderExecutor =
            Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "DinoChromium-Renderer");
                thread.setDaemon(true);
                return thread;
            });
    private final Object surfaceLock = new Object();
    private final SharedPreferences preferences;
    private final SoundPool soundPool;
    private final int pressSound;
    private final int hitSound;
    private final int scoreSound;
    private final Vibrator vibrator;
    private final Bitmap spriteSheet;
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint invertedBitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint surfacePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint clearPaint = new Paint();
    private final Paint fillRectPaint = new Paint();
    private final Paint strokeRectPaint = new Paint();
    private final Paint uiFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint uiStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint uiTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect reusableSpriteSource = new Rect();
    private final RectF reusableSpriteDestination = new RectF();
    private final float[] reusableAlphaStack = new float[16];
    private final ColorMatrixColorFilter invertFilter;
    private final RectF settingsButtonBounds = new RectF();
    private final RectF playButtonBounds = new RectF();
    private final RectF settingsPanelBounds = new RectF();
    private final RectF themeAutoBounds = new RectF();
    private final RectF themeLightBounds = new RectF();
    private final RectF themeDarkBounds = new RectF();
    // Bounds are captured from Chromium's final replay sprite after its Game Over animation.
    private final RectF gameOverReplayCanvasBounds = new RectF();
    private final Matrix reusableReplayMatrix = new Matrix();
    private final RectF reusableReplaySpriteBounds = new RectF();

    // The renderer mutates working surfaces. The View draws immutable
    // snapshots so HWUI never samples a Bitmap while Canvas is changing it.
    private static final int SNAPSHOT_RETIRE_COUNT = 3;
    private final Bitmap[] retiredMainSnapshots = new Bitmap[SNAPSHOT_RETIRE_COUNT];
    private final Bitmap[] retiredScoreSnapshots = new Bitmap[SNAPSHOT_RETIRE_COUNT];
    private int snapshotRetireCursor;
    private Bitmap mainSurfaceBitmap;
    private Bitmap scoreSurfaceBitmap;
    private Bitmap displayMainSnapshot;
    private Bitmap displayScoreSnapshot;
    private Canvas mainSurfaceCanvas;
    private Canvas scoreSurfaceCanvas;
    private boolean hasRenderedFrame;
    private volatile int mainCanvasId = 1;
    private volatile int scoreCanvasId = 2;
    private volatile int logicalWidth = 600;
    private volatile int logicalHeight = 150;
    private volatile boolean inverted;
    private volatile boolean darkMode;
    private volatile boolean crashed;
    private volatile String runtimeError = "";
    private volatile boolean frameInFlight;
    private volatile boolean engineReady;
    private volatile boolean disposed;
    private boolean attached;
    private boolean initializationStarted;
    private boolean frameScheduled;
    private boolean foreground = true;
    private boolean nativeGameStarted;
    private boolean settingsOpen;
    private volatile int themeMode;
    private int pressedControl = CONTROL_NONE;
    private boolean forwardedGameTouch;
    // Fixed 60 Hz simulation clock. Choreographer may run at 90/120 Hz;
    // feeding every display callback directly made the original 60 FPS game
    // run too fast and made distance-based animations flicker.
    private long lastVsyncNanos;
    private long frameAccumulatorNanos;
    private double engineElapsedMillis;
    private int highScore;

    public ChromiumV8GameView(Context context) {
        this(context, null);
    }

    public ChromiumV8GameView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClickable(true);
        // Keep Android's hardware compositor. Published snapshots are
        // immutable, avoiding mutable-Bitmap GPU races without forcing
        // expensive software rasterization (notably for the dark-mode filter).
        setLayerType(View.LAYER_TYPE_HARDWARE, null);

        preferences = context.getApplicationContext().getSharedPreferences(
                PREFS, Context.MODE_PRIVATE);
        highScore = Math.max(0, preferences.getInt(HIGH_SCORE_KEY, 0));
        int savedThemeMode = preferences.getInt(THEME_MODE_KEY, THEME_AUTO);
        // Older builds stored Colorido as value 3. Reset it to automatic mode
        // so removing that feature never leaves a stale setting selected.
        themeMode = savedThemeMode > THEME_DARK
                ? THEME_AUTO : Math.max(THEME_AUTO, savedThemeMode);
        runtime = new ChromiumV8Runtime(context);

        AudioAttributes audioAttributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        soundPool = new SoundPool.Builder()
                .setMaxStreams(4)
                .setAudioAttributes(audioAttributes)
                .build();
        pressSound = soundPool.load(context, R.raw.dino_press, 1);
        hitSound = soundPool.load(context, R.raw.dino_hit, 1);
        scoreSound = soundPool.load(context, R.raw.dino_score, 1);
        vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inScaled = false;
        spriteSheet = BitmapFactory.decodeResource(
                getResources(), R.raw.dino_sprite_2x, options);
        if (spriteSheet == null) {
            runtimeError = "A folha de sprites original do Chromium não foi encontrada.";
        }

        float[] inverse = {
                -1, 0, 0, 0, 255,
                0, -1, 0, 0, 255,
                0, 0, -1, 0, 255,
                0, 0, 0, 1, 0
        };
        invertFilter = new ColorMatrixColorFilter(new ColorMatrix(inverse));
        bitmapPaint.setFilterBitmap(false);
        bitmapPaint.setAntiAlias(false);
        invertedBitmapPaint.setFilterBitmap(false);
        invertedBitmapPaint.setAntiAlias(false);
        surfacePaint.setFilterBitmap(false);
        surfacePaint.setAntiAlias(false);
        clearPaint.setStyle(Paint.Style.FILL);
        clearPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        fillRectPaint.setStyle(Paint.Style.FILL);
        fillRectPaint.setAntiAlias(false);
        strokeRectPaint.setStyle(Paint.Style.STROKE);
        strokeRectPaint.setAntiAlias(false);
        uiFillPaint.setStyle(Paint.Style.FILL);
        uiStrokePaint.setStyle(Paint.Style.STROKE);
        uiTextPaint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        uiTextPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(Color.DKGRAY);
        textPaint.setTextSize(16f);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        startEngineWhenMeasured();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        removeFrameCallback();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (width > 0 && height > 0) {
            logicalWidth = Math.max(240, Math.round(width / getResources()
                    .getDisplayMetrics().density));
            logicalHeight = Math.max(150, Math.round(height / getResources()
                    .getDisplayMetrics().density));
            ensureSurfaceCanvases();
            if (initializationStarted && engineReady
                    && (width != oldWidth || height != oldHeight)) {
                runtime.resize(logicalWidth, logicalHeight)
                        .whenComplete((json, error) -> {
                            if (error != null) {
                                Log.w(TAG, "Runner viewport update failed", error);
                            } else {
                                acceptFrame(json);
                            }
                        });
            }
        }
        startEngineWhenMeasured();
    }

    private void startEngineWhenMeasured() {
        if (!attached || initializationStarted || getWidth() <= 0 || getHeight() <= 0
                || disposed) {
            return;
        }
        initializationStarted = true;
        logicalWidth = Math.max(240, Math.round(getWidth()
                / getResources().getDisplayMetrics().density));
        logicalHeight = Math.max(150, Math.round(getHeight()
                / getResources().getDisplayMetrics().density));
        ensureSurfaceCanvases();
        resetFrameClock();
        engineElapsedMillis = 0d;
        runtime.initialize(logicalWidth, logicalHeight, highScore, effectiveDarkMode())
                .whenComplete((json, error) -> mainHandler.post(() -> {
                    if (disposed) return;
                    if (error != null) {
                        runtimeError = "Falha ao inicializar o motor V8: "
                                + rootMessage(error);
                        Log.e(TAG, runtimeError, error);
                    } else {
                        engineReady = true;
                        acceptFrame(json);
                        requestNextFrame();
                    }
                    invalidate();
                }));
    }

    private boolean isSystemNightMode() {
        int nightMask = getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return nightMask == Configuration.UI_MODE_NIGHT_YES;
    }

    private void resetFrameClock() {
        lastVsyncNanos = 0L;
        frameAccumulatorNanos = 0L;
    }

    private boolean effectiveDarkMode() {
        if (themeMode == THEME_LIGHT) return false;
        if (themeMode == THEME_DARK) return true;
        return isSystemNightMode();
    }

    private float nativeUiScale() {
        float density = getResources().getDisplayMetrics().density;
        if (getHeight() <= 0) return density;
        // Keep the native controls inside short landscape displays.
        return Math.min(density, Math.max(0.8f, getHeight() / 300f));
    }

    private static String rootMessage(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null) root = root.getCause();
        return root.getMessage() == null ? root.getClass().getSimpleName()
                : root.getMessage();
    }

    private void requestNextFrame() {
        if (attached && foreground && engineReady && !frameScheduled
                && !settingsOpen && !disposed) {
            frameScheduled = true;
            choreographer.postFrameCallback(this);
        }
    }

    private void removeFrameCallback() {
        if (frameScheduled) {
            choreographer.removeFrameCallback(this);
            frameScheduled = false;
        }
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        frameScheduled = false;
        if (!attached || !foreground || !engineReady || settingsOpen || disposed) return;

        if (lastVsyncNanos == 0L) {
            lastVsyncNanos = frameTimeNanos;
            frameAccumulatorNanos = FRAME_INTERVAL_NANOS;
        } else {
            long elapsed = Math.max(0L, frameTimeNanos - lastVsyncNanos);
            lastVsyncNanos = frameTimeNanos;
            if (frameInFlight) {
                // Keep at most one pending tick while V8 or the UI is busy.
                // Dropping excess time avoids a catch-up burst that makes
                // the dinosaur and obstacles jump ahead after a slow frame.
                frameAccumulatorNanos = Math.min(
                        FRAME_INTERVAL_NANOS,
                        frameAccumulatorNanos + elapsed);
            } else {
                frameAccumulatorNanos = Math.min(
                        FRAME_INTERVAL_NANOS * 2L,
                        frameAccumulatorNanos + elapsed);
            }
        }

        if (!frameInFlight && frameAccumulatorNanos >= FRAME_INTERVAL_NANOS) {
            frameAccumulatorNanos -= FRAME_INTERVAL_NANOS;
            if (frameAccumulatorNanos >= FRAME_INTERVAL_NANOS) {
                frameAccumulatorNanos = 0L;
            }

            frameInFlight = true;
            engineElapsedMillis += FRAME_INTERVAL_NANOS / 1_000_000d;
            double frameTimestamp = engineElapsedMillis;
            runtime.frame(frameTimestamp).whenComplete((json, error) -> {
                if (error != null) {
                    mainHandler.post(() -> {
                        frameInFlight = false;
                        if (disposed) return;
                        runtimeError = "Falha no motor Chromium: " + rootMessage(error);
                        Log.e(TAG, runtimeError, error);
                        invalidate();
                    });
                } else {
                    try {
                        renderExecutor.execute(() -> {
                            try {
                                if (!disposed) applyFrame(json);
                            } catch (Throwable renderError) {
                                if (!disposed) {
                                    runtimeError = "Falha ao desenhar quadro do Chromium: "
                                            + rootMessage(renderError);
                                    Log.e(TAG, runtimeError, renderError);
                                }
                            } finally {
                                mainHandler.post(() -> {
                                    frameInFlight = false;
                                    if (!disposed) postInvalidateOnAnimation();
                                });
                            }
                        });
                    } catch (RuntimeException rejected) {
                        mainHandler.post(() -> {
                            frameInFlight = false;
                            if (!disposed) {
                                runtimeError = "O renderizador nativo foi interrompido.";
                                invalidate();
                            }
                        });
                    }
                }
            });
        }
        requestNextFrame();
    }

    private void acceptFrame(String json) {
        if (json == null || json.isEmpty() || disposed) return;
        // Parsing the JSON command stream and replaying Canvas operations on
        // the UI thread caused missed vsyncs and visible obstacle judder.
        // All frames are now consumed in order on this dedicated renderer.
        try {
            renderExecutor.execute(() -> {
                try {
                    applyFrame(json);
                } finally {
                    mainHandler.post(this::postInvalidateOnAnimation);
                }
            });
        } catch (RuntimeException rejected) {
            if (!disposed) Log.w(TAG, "Renderer rejected a frame", rejected);
        }
    }

    /** Apply V8 output on the UI thread and update the persistent Canvas surfaces. */
    private void applyFrame(String json) {
        if (disposed) return;
        try {
            JSONObject payload = new JSONObject(json);
            String error = payload.optString("error", "");
            if (!error.isEmpty()) {
                runtimeError = error;
                Log.e(TAG, "V8 host error: " + error);
            }

            int newHighScore = payload.optInt("highScore", highScore);
            if (newHighScore > highScore) {
                highScore = newHighScore;
                preferences.edit().putInt(HIGH_SCORE_KEY, highScore).apply();
            }

            mainCanvasId = payload.optInt("mainCanvasId", mainCanvasId);
            scoreCanvasId = payload.optInt("scoreCanvasId", scoreCanvasId);
            inverted = payload.optBoolean("inverted", inverted);
            darkMode = payload.optBoolean("darkMode", darkMode);
            boolean nextCrashed = payload.optBoolean("crashed", crashed);
            if (nextCrashed != crashed) {
                synchronized (surfaceLock) {
                    gameOverReplayCanvasBounds.setEmpty();
                }
            }
            crashed = nextCrashed;

            JSONArray operations = payload.optJSONArray("ops");
            if (operations != null && operations.length() > 0 && spriteSheet != null) {
                synchronized (surfaceLock) {
                    if (disposed) return;
                    renderOperations(operations);
                    publishSurfaceSnapshotsLocked();
                    hasRenderedFrame = displayMainSnapshot != null;
                }
            }

            JSONArray sounds = payload.optJSONArray("sounds");
            if (sounds != null) {
                for (int i = 0; i < sounds.length(); i++) {
                    playSound(sounds.optString(i, ""));
                }
            }
            JSONArray vibrations = payload.optJSONArray("vibrations");
            if (vibrations != null && vibrator != null && vibrator.hasVibrator()) {
                for (int i = 0; i < vibrations.length(); i++) {
                    vibrate(vibrations.optInt(i, 0));
                }
            }
        } catch (Exception parseError) {
            runtimeError = "Resposta inválida do motor Chromium: "
                    + rootMessage(parseError);
            Log.e(TAG, runtimeError, parseError);
        }
    }

    private void playSound(String soundId) {
        int sample = 0;
        if (soundId.contains("press")) sample = pressSound;
        else if (soundId.contains("hit")) sample = hitSound;
        else if (soundId.contains("score")) sample = scoreSound;
        if (sample != 0) soundPool.play(sample, 1f, 1f, 1, 0, 1f);
    }

    private void vibrate(int durationMillis) {
        if (vibrator == null || durationMillis <= 0) return;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(android.os.VibrationEffect.createOneShot(
                        Math.min(durationMillis, 500), 90));
            } else {
                vibrator.vibrate(Math.min(durationMillis, 500));
            }
        } catch (SecurityException ignored) {
            // Vibration is optional; gameplay remains available without it.
        }
    }

    private void ensureSurfaceCanvases() {
        int mainWidth = Math.max(240, logicalWidth);
        int mainHeight = (int) GAME_HEIGHT;
        boolean resized = false;

        if (mainSurfaceBitmap == null || mainSurfaceBitmap.getWidth() != mainWidth
                || mainSurfaceBitmap.getHeight() != mainHeight) {
            if (mainSurfaceBitmap != null) mainSurfaceBitmap.recycle();
            mainSurfaceBitmap = Bitmap.createBitmap(
                    mainWidth, mainHeight, Bitmap.Config.ARGB_8888);
            mainSurfaceCanvas = new Canvas(mainSurfaceBitmap);
            resized = true;
        }

        int scoreWidth = (int) SCORE_WIDTH;
        int scoreHeight = (int) SCORE_HEIGHT;
        if (scoreSurfaceBitmap == null || scoreSurfaceBitmap.getWidth() != scoreWidth
                || scoreSurfaceBitmap.getHeight() != scoreHeight) {
            if (scoreSurfaceBitmap != null) scoreSurfaceBitmap.recycle();
            scoreSurfaceBitmap = Bitmap.createBitmap(
                    scoreWidth, scoreHeight, Bitmap.Config.ARGB_8888);
            scoreSurfaceCanvas = new Canvas(scoreSurfaceBitmap);
            resized = true;
        }

        if (resized) hasRenderedFrame = false;
    }

    /**
     * Publish stable, immutable images for HWUI. The working canvases remain
     * incremental and writable; only these snapshots are passed to onDraw.
     */
    private void publishSurfaceSnapshotsLocked() {
        if (mainSurfaceBitmap == null || scoreSurfaceBitmap == null) return;
        Bitmap nextMain = mainSurfaceBitmap.copy(Bitmap.Config.ARGB_8888, false);
        Bitmap nextScore = scoreSurfaceBitmap.copy(Bitmap.Config.ARGB_8888, false);
        if (nextMain == null || nextScore == null) {
            if (nextMain != null) nextMain.recycle();
            if (nextScore != null) nextScore.recycle();
            throw new IllegalStateException("Não foi possível publicar o quadro do jogo.");
        }

        // Prepare immutable snapshots for HWUI/GPU upload before onDraw()
        // requests them. CPU continues to update the working Canvas bitmaps;
        // the hardware-accelerated View composites these prepared frames.
        nextMain.prepareToDraw();
        nextScore.prepareToDraw();

        int retire = snapshotRetireCursor;
        retiredMainSnapshots[retire] = displayMainSnapshot;
        retiredScoreSnapshots[retire] = displayScoreSnapshot;
        displayMainSnapshot = nextMain;
        displayScoreSnapshot = nextScore;
        snapshotRetireCursor = (retire + 1) % SNAPSHOT_RETIRE_COUNT;
    }

    /**
     * V8 returns only the Canvas commands emitted since the previous frame.
     * Replay those commands into persistent bitmaps so a jump or game-over
     * update cannot erase scenery that Chromium did not redraw in that batch.
     */
    private void renderOperations(JSONArray operations) {
        ensureSurfaceCanvases();
        drawSurface(mainSurfaceCanvas, operations, mainCanvasId);
        drawSurface(scoreSurfaceCanvas, operations, scoreCanvasId);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        boolean useDarkPalette = darkMode || inverted;
        int background = useDarkPalette
                ? Color.rgb(8, 8, 8) : Color.rgb(247, 247, 247);
        canvas.drawColor(background);

        // Immutable snapshots remain safe for HWUI even after newer frames
        // are published by the renderer worker.
        Bitmap mainFrame;
        Bitmap scoreFrame;
        synchronized (surfaceLock) {
            mainFrame = displayMainSnapshot;
            scoreFrame = displayScoreSnapshot;
        }
        if (spriteSheet != null && hasRenderedFrame
                && mainFrame != null && scoreFrame != null) {
            float density = getResources().getDisplayMetrics().density;
            float gameX = Math.max(0f,
                    (getWidth() - logicalWidth * density) / 2f);
            float gameY = Math.max(0f,
                    (getHeight() - GAME_HEIGHT * density) / 2f);

            Paint framePaint = useDarkPalette
                    ? invertedBitmapPaint : surfacePaint;
            framePaint.setAlpha(255);
            framePaint.setColorFilter(useDarkPalette ? invertFilter : null);

            canvas.save();
            canvas.translate(gameX, gameY);
            canvas.scale(density, density);
            canvas.drawBitmap(mainFrame, 0f, 0f, framePaint);
            canvas.restore();

            float scoreX = gameX
                    + Math.max(0f, logicalWidth - SCORE_WIDTH) * density;
            float scoreY = 6f * density;
            canvas.save();
            canvas.translate(scoreX, scoreY);
            canvas.scale(density, density);
            canvas.drawBitmap(scoreFrame, 0f, 0f, framePaint);
            canvas.restore();

            framePaint.setColorFilter(null);
        }

        if (!runtimeError.isEmpty() && !hasRenderedFrame) {
            textPaint.setColor(useDarkPalette ? Color.WHITE : Color.DKGRAY);
            canvas.drawText("Dinochromiums", 18f,
                    getHeight() / 2f - 12f, textPaint);
            textPaint.setTextSize(12f);
            canvas.drawText(runtimeError, 18f,
                    getHeight() / 2f + 12f, textPaint);
        }
        drawNativeControls(canvas, useDarkPalette);
    }

    private void drawNativeControls(Canvas canvas, boolean darkPalette) {
        float density = nativeUiScale();
        float margin = 12f * density;
        float gearSize = 38f * density;
        settingsButtonBounds.set(margin, margin,
                margin + gearSize, margin + gearSize);
        drawSettingsGear(canvas, settingsButtonBounds, darkPalette);

        if (!nativeGameStarted) {
            float buttonWidth = 148f * density;
            float buttonHeight = 50f * density;
            float left = (getWidth() - buttonWidth) / 2f;
            float top = (getHeight() - buttonHeight) / 2f;
            playButtonBounds.set(left, top, left + buttonWidth, top + buttonHeight);
            drawNativeButton(canvas, playButtonBounds, "Play!", true, darkPalette);
        } else {
            playButtonBounds.setEmpty();
        }

        if (!settingsOpen) {
            settingsPanelBounds.setEmpty();
            themeAutoBounds.setEmpty();
            themeLightBounds.setEmpty();
            themeDarkBounds.setEmpty();
            return;
        }

        float panelLeft = margin;
        float panelTop = margin + gearSize + 8f * density;
        float panelWidth = 194f * density;
        float rowHeight = 36f * density;
        float panelHeight = 48f * density + rowHeight * 3f + 12f * density;
        settingsPanelBounds.set(panelLeft, panelTop,
                panelLeft + panelWidth, panelTop + panelHeight);
        uiFillPaint.setColor(darkPalette
                ? Color.rgb(35, 35, 35) : Color.rgb(250, 250, 250));
        canvas.drawRoundRect(settingsPanelBounds, 12f * density,
                12f * density, uiFillPaint);
        uiStrokePaint.setColor(darkPalette
                ? Color.rgb(125, 125, 125) : Color.rgb(175, 175, 175));
        canvas.drawRoundRect(settingsPanelBounds, 12f * density,
                12f * density, uiStrokePaint);

        uiTextPaint.setTextSize(14f * density);
        uiTextPaint.setTextAlign(Paint.Align.LEFT);
        uiTextPaint.setColor(darkPalette ? Color.WHITE : Color.DKGRAY);
        canvas.drawText("Aparência", panelLeft + 12f * density,
                panelTop + 28f * density, uiTextPaint);

        float rowLeft = panelLeft + 8f * density;
        float rowWidth = panelWidth - 16f * density;
        float firstTop = panelTop + 40f * density;
        themeAutoBounds.set(rowLeft, firstTop,
                rowLeft + rowWidth, firstTop + rowHeight);
        themeLightBounds.set(rowLeft, firstTop + rowHeight,
                rowLeft + rowWidth, firstTop + rowHeight * 2f);
        themeDarkBounds.set(rowLeft, firstTop + rowHeight * 2f,
                rowLeft + rowWidth, firstTop + rowHeight * 3f);
        drawThemeRow(canvas, themeAutoBounds, "Automático",
                themeMode == THEME_AUTO, darkPalette, density);
        drawThemeRow(canvas, themeLightBounds, "Dia / claro",
                themeMode == THEME_LIGHT, darkPalette, density);
        drawThemeRow(canvas, themeDarkBounds, "Noite / escuro",
                themeMode == THEME_DARK, darkPalette, density);
    }

    private void drawSettingsGear(Canvas canvas, RectF bounds, boolean darkPalette) {
        float cx = bounds.centerX();
        float cy = bounds.centerY();
        float density = nativeUiScale();
        float radius = 9f * density;
        int iconColor = darkPalette ? Color.WHITE : Color.DKGRAY;

        uiFillPaint.setColor(darkPalette
                ? Color.rgb(38, 38, 38) : Color.rgb(250, 250, 250));
        canvas.drawRoundRect(bounds, 10f * density, 10f * density, uiFillPaint);
        uiStrokePaint.setColor(darkPalette
                ? Color.rgb(130, 130, 130) : Color.rgb(170, 170, 170));
        canvas.drawRoundRect(bounds, 10f * density, 10f * density, uiStrokePaint);
        uiStrokePaint.setColor(iconColor);
        uiStrokePaint.setStrokeWidth(2f * density);
        for (int i = 0; i < 8; i++) {
            double angle = Math.PI * 2d * i / 8d;
            float x1 = cx + (float) Math.cos(angle) * radius;
            float y1 = cy + (float) Math.sin(angle) * radius;
            float x2 = cx + (float) Math.cos(angle) * (radius + 4f * density);
            float y2 = cy + (float) Math.sin(angle) * (radius + 4f * density);
            canvas.drawLine(x1, y1, x2, y2, uiStrokePaint);
        }
        canvas.drawCircle(cx, cy, radius, uiStrokePaint);
        uiFillPaint.setColor(iconColor);
        canvas.drawCircle(cx, cy, 3f * density, uiFillPaint);
        uiStrokePaint.setStrokeWidth(1.5f);
    }

    private void drawNativeButton(Canvas canvas, RectF bounds, String label,
                                  boolean primary, boolean darkPalette) {
        float density = nativeUiScale();
        uiFillPaint.setColor(primary
                ? (darkPalette ? Color.rgb(235, 235, 235) : Color.rgb(65, 65, 65))
                : (darkPalette ? Color.rgb(45, 45, 45) : Color.WHITE));
        canvas.drawRoundRect(bounds, 12f * density, 12f * density, uiFillPaint);
        uiStrokePaint.setColor(darkPalette
                ? Color.rgb(170, 170, 170) : Color.rgb(100, 100, 100));
        canvas.drawRoundRect(bounds, 12f * density, 12f * density, uiStrokePaint);
        uiTextPaint.setTextAlign(Paint.Align.CENTER);
        uiTextPaint.setTextSize(18f * density);
        uiTextPaint.setColor(primary
                ? (darkPalette ? Color.rgb(25, 25, 25) : Color.WHITE)
                : (darkPalette ? Color.WHITE : Color.DKGRAY));
        float baseline = bounds.centerY()
                - (uiTextPaint.ascent() + uiTextPaint.descent()) / 2f;
        canvas.drawText(label, bounds.centerX(), baseline, uiTextPaint);
    }

    private void drawThemeRow(Canvas canvas, RectF bounds, String label,
                              boolean selected, boolean darkPalette, float density) {
        uiFillPaint.setColor(selected
                ? (darkPalette ? Color.rgb(76, 76, 76) : Color.rgb(225, 225, 225))
                : (darkPalette ? Color.rgb(35, 35, 35) : Color.rgb(250, 250, 250)));
        canvas.drawRoundRect(bounds, 7f * density, 7f * density, uiFillPaint);
        uiTextPaint.setTextAlign(Paint.Align.LEFT);
        uiTextPaint.setTextSize(13f * density);
        uiTextPaint.setColor(darkPalette ? Color.WHITE : Color.DKGRAY);
        float baseline = bounds.centerY()
                - (uiTextPaint.ascent() + uiTextPaint.descent()) / 2f;
        canvas.drawText(label, bounds.left + 10f * density, baseline, uiTextPaint);
        if (selected) {
            uiTextPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("✓", bounds.right - 10f * density, baseline, uiTextPaint);
        }
    }

    private void handleNativeControl(int control) {
        if (control == CONTROL_RESTART) {
            // Only Chromium's visible, fully animated replay icon can restart a crashed run.
            if (crashed && isGameOverReplayButtonHit(
                    gameOverReplayCanvasBounds.centerX() * getResources()
                            .getDisplayMetrics().density
                            + Math.max(0f, (getWidth() - logicalWidth
                                    * getResources().getDisplayMetrics().density) / 2f),
                    gameOverReplayCanvasBounds.centerY() * getResources()
                            .getDisplayMetrics().density
                            + Math.max(0f, (getHeight() - GAME_HEIGHT
                                    * getResources().getDisplayMetrics().density) / 2f))) {
                sendInput("restart", 13);
                resetFrameClock();
                requestNextFrame();
            }
            return;
        }
        if (control == CONTROL_SETTINGS) {
            settingsOpen = !settingsOpen;
            if (nativeGameStarted && engineReady) {
                CompletableFuture<String> action = settingsOpen
                        ? runtime.pause() : runtime.resume();
                action.whenComplete((json, error) -> {
                    if (error == null) acceptFrame(json);
                    else Log.w(TAG, "Unable to pause/resume while settings are open", error);
                    mainHandler.post(() -> {
                        resetFrameClock();
                        if (!settingsOpen) requestNextFrame();
                        invalidate();
                    });
                });
            } else if (!settingsOpen) {
                resetFrameClock();
                requestNextFrame();
            }
            invalidate();
            return;
        }

        if (control == CONTROL_PLAY && !nativeGameStarted) {
            nativeGameStarted = true;
            settingsOpen = false;
            invalidate();
            // Native Canvas is already full width. Start Chromium in the same
            // active state used after a replay, then perform the first jump
            // through the original touch handlers (without the browser-only intro).
            runtime.startFirstGame().whenComplete((json, error) -> {
                if (error != null) {
                    runtimeError = "Falha ao iniciar a primeira partida: "
                            + rootMessage(error);
                    Log.e(TAG, runtimeError, error);
                } else {
                    acceptFrame(json);
                }
                mainHandler.post(() -> {
                    resetFrameClock();
                    requestNextFrame();
                    invalidate();
                });
            });
            return;
        }

        int selectedTheme = themeMode;
        if (control == CONTROL_THEME_AUTO) selectedTheme = THEME_AUTO;
        if (control == CONTROL_THEME_LIGHT) selectedTheme = THEME_LIGHT;
        if (control == CONTROL_THEME_DARK) selectedTheme = THEME_DARK;
        if (selectedTheme != themeMode) {
            themeMode = selectedTheme;
            preferences.edit().putInt(THEME_MODE_KEY, themeMode).apply();
            CompletableFuture<String> applyTheme =
                    runtime.setDarkMode(effectiveDarkMode());
            if (nativeGameStarted) {
                applyTheme = applyTheme.thenCompose(ignored -> runtime.resume());
            }
            applyTheme.whenComplete((json, error) -> {
                if (error == null) acceptFrame(json);
                else Log.w(TAG, "Unable to apply the selected game appearance", error);
                mainHandler.post(() -> {
                    resetFrameClock();
                    requestNextFrame();
                    invalidate();
                });
            });
        }
        settingsOpen = false;
        invalidate();
    }

    private int hitTestNativeControls(float x, float y) {
        if (settingsButtonBounds.contains(x, y)) return CONTROL_SETTINGS;
        if (settingsOpen) {
            if (themeAutoBounds.contains(x, y)) return CONTROL_THEME_AUTO;
            if (themeLightBounds.contains(x, y)) return CONTROL_THEME_LIGHT;
            if (themeDarkBounds.contains(x, y)) return CONTROL_THEME_DARK;
            return CONTROL_SETTINGS;
        }
        if (crashed && isGameOverReplayButtonHit(x, y)) {
            return CONTROL_RESTART;
        }
        if (!nativeGameStarted && playButtonBounds.contains(x, y)) {
            return CONTROL_PLAY;
        }
        return CONTROL_NONE;
    }

    private boolean isGameOverReplayButtonHit(float x, float y) {
        synchronized (surfaceLock) {
            if (gameOverReplayCanvasBounds.isEmpty()) return false;
            float density = getResources().getDisplayMetrics().density;
            float gameX = Math.max(0f,
                    (getWidth() - logicalWidth * density) / 2f);
            float gameY = Math.max(0f,
                    (getHeight() - GAME_HEIGHT * density) / 2f);
            float padding = 10f * density;
            float left = gameX + gameOverReplayCanvasBounds.left * density - padding;
            float top = gameY + gameOverReplayCanvasBounds.top * density - padding;
            float right = gameX + gameOverReplayCanvasBounds.right * density + padding;
            float bottom = gameY + gameOverReplayCanvasBounds.bottom * density + padding;
            return x >= left && x <= right && y >= top && y <= bottom;
        }
    }

    private void resumeAfterSettingsOutsideTap() {
        if (settingsOpen && nativeGameStarted && engineReady) {
            runtime.resume().whenComplete((json, error) -> {
                if (error == null) acceptFrame(json);
                mainHandler.post(() -> {
                    resetFrameClock();
                    requestNextFrame();
                    invalidate();
                });
            });
        }
        settingsOpen = false;
        invalidate();
    }

    private void drawSurface(Canvas target, JSONArray operations, int canvasId) {
        if (target == null) return;
        int baseSaveCount = target.save();
        float alpha = 1f;
        int alphaDepth = 0;
        Rect source = reusableSpriteSource;
        RectF destination = reusableSpriteDestination;

        try {
            for (int i = 0; i < operations.length(); i++) {
                JSONArray operation = operations.optJSONArray(i);
                if (operation == null || operation.length() < 2
                        || operation.optInt(0, -1) != canvasId) {
                    continue;
                }
                String name = operation.optString(1, "");
                switch (name) {
                    case "save":
                        target.save();
                        if (alphaDepth < reusableAlphaStack.length) {
                            reusableAlphaStack[alphaDepth++] = alpha;
                        }
                        break;
                    case "restore":
                        if (alphaDepth > 0) {
                            target.restore();
                            alpha = reusableAlphaStack[--alphaDepth];
                        }
                        break;
                    case "translate":
                        target.translate((float) operation.optDouble(2, 0),
                                (float) operation.optDouble(3, 0));
                        break;
                    case "scale":
                        target.scale((float) operation.optDouble(2, 1),
                                (float) operation.optDouble(3, 1));
                        break;
                    case "alpha":
                        alpha = (float) Math.max(0, Math.min(1,
                                operation.optDouble(2, 1)));
                        break;
                    case "drawImage":
                        if (canvasId == mainCanvasId && crashed
                                && isFinalGameOverReplaySprite(operation)) {
                            reusableReplaySpriteBounds.set(
                                    (float) operation.optDouble(7, 0),
                                    (float) operation.optDouble(8, 0),
                                    (float) (operation.optDouble(7, 0)
                                            + operation.optDouble(9, 0)),
                                    (float) (operation.optDouble(8, 0)
                                            + operation.optDouble(10, 0)));
                            target.getMatrix(reusableReplayMatrix);
                            reusableReplayMatrix.mapRect(reusableReplaySpriteBounds);
                            gameOverReplayCanvasBounds.set(reusableReplaySpriteBounds);
                        }
                        drawSprite(target, operation, source, destination, alpha);
                        break;
                    case "fillRect":
                        drawFillRect(target, operation, alpha);
                        break;
                    case "strokeRect":
                        drawStrokeRect(target, operation, alpha);
                        break;
                    case "clearRect":
                        drawClearRect(target, operation);
                        break;
                    default:
                        break;
                }
            }
        } finally {
            target.restoreToCount(baseSaveCount);
        }
    }

    private boolean isFinalGameOverReplaySprite(JSONArray operation) {
        return operation.length() >= 12
                && "sprite2x".equals(operation.optString(2, ""))
                && Math.round(operation.optDouble(3, 0)) == 506
                && Math.round(operation.optDouble(4, 0)) == 130
                && Math.round(operation.optDouble(5, 0)) == 72
                && Math.round(operation.optDouble(6, 0)) == 64;
    }

    private void drawClearRect(Canvas canvas, JSONArray op) {
        if (op.length() < 6) return;
        float left = (float) op.optDouble(2, 0);
        float top = (float) op.optDouble(3, 0);
        float right = left + (float) op.optDouble(4, 0);
        float bottom = top + (float) op.optDouble(5, 0);
        canvas.drawRect(left, top, right, bottom, clearPaint);
    }

    private void drawSprite(Canvas canvas, JSONArray op, Rect src,
                            RectF dst, float currentAlpha) {
        if (op.length() < 12 || !"sprite2x".equals(op.optString(2, ""))) return;
        int sx = (int) Math.round(op.optDouble(3, 0));
        int sy = (int) Math.round(op.optDouble(4, 0));
        int sw = (int) Math.round(op.optDouble(5, 0));
        int sh = (int) Math.round(op.optDouble(6, 0));
        float dx = (float) op.optDouble(7, 0);
        float dy = (float) op.optDouble(8, 0);
        float dw = (float) op.optDouble(9, 0);
        float dh = (float) op.optDouble(10, 0);
        float recordedAlpha = (float) op.optDouble(11, currentAlpha);
        if (sw <= 0 || sh <= 0 || dw <= 0 || dh <= 0) return;

        sx = Math.max(0, Math.min(spriteSheet.getWidth() - 1, sx));
        sy = Math.max(0, Math.min(spriteSheet.getHeight() - 1, sy));
        sw = Math.max(1, Math.min(spriteSheet.getWidth() - sx, sw));
        sh = Math.max(1, Math.min(spriteSheet.getHeight() - sy, sh));
        src.set(sx, sy, sx + sw, sy + sh);
        dst.set(dx, dy, dx + dw, dy + dh);

        // Preserve Chromium's original monochrome sprite sheet. Night mode
        // is applied once to the complete rendered surface, never per sprite.
        bitmapPaint.setAlpha((int) (255f * Math.max(0f,
                Math.min(1f, recordedAlpha))));
        bitmapPaint.setColorFilter(null);
        canvas.drawBitmap(spriteSheet, src, dst, bitmapPaint);
        bitmapPaint.setAlpha(255);
    }

    private void drawFillRect(Canvas canvas, JSONArray op, float alpha) {
        if (op.length() < 7) return;
        Paint paint = fillRectPaint;
        paint.setColor(parseColor(op.optString(6, "#f7f7f7")));
        paint.setAlpha((int) (Color.alpha(paint.getColor()) * alpha));
        canvas.drawRect((float) op.optDouble(2, 0),
                (float) op.optDouble(3, 0),
                (float) (op.optDouble(2, 0) + op.optDouble(4, 0)),
                (float) (op.optDouble(3, 0) + op.optDouble(5, 0)), paint);
    }

    private void drawStrokeRect(Canvas canvas, JSONArray op, float alpha) {
        if (op.length() < 8) return;
        Paint paint = strokeRectPaint;
        paint.setStrokeWidth((float) op.optDouble(7, 1));
        paint.setColor(parseColor(op.optString(6, "#000000")));
        paint.setAlpha((int) (Color.alpha(paint.getColor()) * alpha));
        canvas.drawRect((float) op.optDouble(2, 0),
                (float) op.optDouble(3, 0),
                (float) (op.optDouble(2, 0) + op.optDouble(4, 0)),
                (float) (op.optDouble(3, 0) + op.optDouble(5, 0)), paint);
    }

    private static int parseColor(String value) {
        try {
            return Color.parseColor(value);
        } catch (IllegalArgumentException ignored) {
            return Color.BLACK;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!engineReady || disposed) return true;
        int action = event.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            pressedControl = hitTestNativeControls(event.getX(), event.getY());
            if (pressedControl != CONTROL_NONE) return true;
            if (settingsOpen || !nativeGameStarted || crashed) return true;

            forwardedGameTouch = true;
            sendInput("touchstart", 0);
            return true;
        }

        if (action == MotionEvent.ACTION_UP) {
            if (pressedControl != CONTROL_NONE) {
                int releasedControl = pressedControl;
                pressedControl = CONTROL_NONE;
                int hitControl = hitTestNativeControls(event.getX(), event.getY());
                if (releasedControl == hitControl) {
                    handleNativeControl(releasedControl);
                } else if (settingsOpen) {
                    resumeAfterSettingsOutsideTap();
                }
                return true;
            }
            if (settingsOpen) {
                resumeAfterSettingsOutsideTap();
                return true;
            }
            if (forwardedGameTouch && nativeGameStarted && !crashed) {
                sendInput("touchend", 0);
            }
            forwardedGameTouch = false;
            return true;
        }

        if (action == MotionEvent.ACTION_CANCEL) {
            pressedControl = CONTROL_NONE;
            if (forwardedGameTouch) sendInput("touchend", 0);
            forwardedGameTouch = false;
            return true;
        }
        return true;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int chromiumCode = mapKeyCode(keyCode);
        if (!nativeGameStarted || settingsOpen || crashed) {
            return chromiumCode != 0 || super.onKeyDown(keyCode, event);
        }
        if (chromiumCode != 0) {
            sendInput("keydown", chromiumCode);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int chromiumCode = mapKeyCode(keyCode);
        if (!nativeGameStarted || settingsOpen || crashed) {
            return chromiumCode != 0 || super.onKeyUp(keyCode, event);
        }
        if (chromiumCode != 0) {
            sendInput("keyup", chromiumCode);
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    private static int mapKeyCode(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_SPACE:
                return 32;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return 40;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                return 13;
            default:
                return 0;
        }
    }

    private void sendInput(String type, int keyCode) {
        runtime.input(type, keyCode).whenComplete((json, error) -> {
            if (error != null) {
                Log.e(TAG, "Unable to send game input", error);
            } else {
                acceptFrame(json);
            }
        });
    }

    public void onSystemThemeChanged() {
        if (!engineReady || disposed) return;
        runtime.setDarkMode(effectiveDarkMode()).whenComplete((json, error) -> {
            if (error != null) {
                Log.w(TAG, "Unable to synchronize Android day/night appearance", error);
            } else {
                acceptFrame(json);
            }
        });
    }

    public void onHostResume() {
        foreground = true;
        resetFrameClock();
        if (engineReady && !disposed) {
            runtime.setDarkMode(effectiveDarkMode())
                    .thenCompose(ignored -> runtime.resume())
                    .whenComplete((json, error) -> {
                        if (error == null) acceptFrame(json);
                        else Log.w(TAG, "Unable to resume Chromium Runner", error);
                        mainHandler.post(() -> {
                            requestNextFrame();
                            invalidate();
                        });
                    });
        } else {
            startEngineWhenMeasured();
        }
        requestNextFrame();
    }

    public void onHostPause() {
        foreground = false;
        resetFrameClock();
        removeFrameCallback();
        if (engineReady && !disposed) {
            runtime.pause().whenComplete((json, error) -> {
                if (error == null) acceptFrame(json);
            });
        }
        soundPool.autoPause();
        preferences.edit().putInt(HIGH_SCORE_KEY, highScore).apply();
    }

    public void dispose() {
        if (disposed) return;
        disposed = true;
        removeFrameCallback();
        runtime.close();
        soundPool.release();
        synchronized (surfaceLock) {
            if (mainSurfaceBitmap != null) {
                mainSurfaceBitmap.recycle();
                mainSurfaceBitmap = null;
                mainSurfaceCanvas = null;
            }
            if (scoreSurfaceBitmap != null) {
                scoreSurfaceBitmap.recycle();
                scoreSurfaceBitmap = null;
                scoreSurfaceCanvas = null;
            }
            displayMainSnapshot = null;
            displayScoreSnapshot = null;
            // Do not recycle displayed snapshots while HWUI may still hold a
            // native reference. Dropping Java references lets Android reclaim
            // them after outstanding hardware draws complete.
            for (int i = 0; i < SNAPSHOT_RETIRE_COUNT; i++) {
                retiredMainSnapshots[i] = null;
                retiredScoreSnapshots[i] = null;
            }
        }
        renderExecutor.shutdownNow();
    }
}
