package com.dinochromiums.game;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Native Android implementation of the Chromium T-Rex Runner.
 *
 * The game uses Chromium's original sprite sheets, sprite coordinates,
 * collision boxes, obstacle parameters, movement coefficients and jump
 * physics. Rendering and frame scheduling are provided directly by Android:
 * a hardware-accelerated View Canvas driven by Choreographer/VSync.
 *
 * No WebView, browser engine, HTML, CSS or JavaScript is used at runtime.
 */
public final class NativeDinoGameView extends View implements Choreographer.FrameCallback {
    private static final float BASE_WIDTH = 600f;
    private static final float GAME_HEIGHT = 150f;
    private static final float FPS = 60f;
    private static final float MS_PER_FRAME = 1000f / FPS;
    private static final long SIMULATION_STEP_NANOS = 1_000_000_000L / 60L;
    private static final long MAX_FRAME_DELTA_NANOS = 50_000_000L;
    private static final int MAX_CATCH_UP_STEPS = 4;
    private static final int BACKGROUND = Color.rgb(247, 247, 247);
    private static final String PREFS = "dinochromiums.native";
    private static final String HIGH_SCORE_KEY = "highScore";
    private static final float TREX_START_X = 50f;
    private static final float TREX_WIDTH = 44f;
    private static final float TREX_HEIGHT = 47f;
    private static final float GROUND_Y = 93f;
    private static final float CLEAR_TIME_MS = 3000f;

    // Original Chromium HDPI sprite-sheet coordinates.
    private static final int SPRITE_TREX_X = 1678;
    private static final int SPRITE_TREX_Y = 2;
    private static final int SPRITE_SMALL_CACTUS_X = 446;
    private static final int SPRITE_LARGE_CACTUS_X = 652;
    private static final int SPRITE_PTERODACTYL_X = 260;
    private static final int SPRITE_CLOUD_X = 166;
    private static final int SPRITE_CLOUD_Y = 2;
    private static final int SPRITE_HORIZON_X = 4;
    private static final int SPRITE_HORIZON_Y = 104;
    private static final int SPRITE_TEXT_X = 1294;
    private static final int SPRITE_TEXT_Y = 2;
    private static final int SPRITE_RESTART_X = 2;
    private static final int SPRITE_RESTART_Y = 130;
    private static final int SPRITE_MOON_X = 954;
    private static final int SPRITE_MOON_Y = 2;
    private static final int SPRITE_STAR_X = 1276;
    private static final int SPRITE_STAR_Y = 2;
    private static final int[] NIGHT_MOON_PHASES = {140, 120, 100, 60, 40, 20, 0};

    private static final int[] TREX_WAIT_FRAMES = {44, 0};
    private static final int[] TREX_RUN_FRAMES = {88, 132};
    private static final int[] TREX_DUCK_FRAMES = {264, 323};
    private static final float[] TREX_RUN_BOXES = {
            22, 0, 17, 16,
            1, 18, 30, 9,
            10, 35, 14, 8,
            1, 24, 29, 5,
            5, 30, 21, 4,
            9, 34, 15, 4
    };
    private static final float[] TREX_DUCK_BOXES = {1, 18, 55, 25};

    private static final class ObstacleType {
        final String name;
        final int width;
        final int height;
        final int y;
        final int multipleSpeed;
        final int minGap;
        final float minSpeed;
        final int frames;
        final float frameRate;
        final float speedOffset;
        final float[] collisionBoxes;

        ObstacleType(String name, int width, int height, int y,
                     int multipleSpeed, int minGap, float minSpeed,
                     int frames, float frameRate, float speedOffset,
                     float[] collisionBoxes) {
            this.name = name;
            this.width = width;
            this.height = height;
            this.y = y;
            this.multipleSpeed = multipleSpeed;
            this.minGap = minGap;
            this.minSpeed = minSpeed;
            this.frames = frames;
            this.frameRate = frameRate;
            this.speedOffset = speedOffset;
            this.collisionBoxes = collisionBoxes;
        }
    }

    // Values and collision rectangles copied from Chromium's original
    // spriteDefinitionByType.original.obstacles.
    private static final ObstacleType SMALL_CACTUS = new ObstacleType(
            "small", 17, 35, 105, 4, 120, 0f, 0, 0f, 0f,
            new float[]{0, 7, 5, 27, 4, 0, 6, 34, 10, 4, 7, 14});
    private static final ObstacleType LARGE_CACTUS = new ObstacleType(
            "large", 25, 50, 90, 7, 120, 0f, 0, 0f, 0f,
            new float[]{0, 12, 7, 38, 8, 0, 7, 49, 13, 10, 10, 38});
    private static final ObstacleType PTERODACTYL = new ObstacleType(
            "pterodactyl", 46, 40, 100, 999, 150, 8.5f, 2,
            1000f / 6f, 0.8f,
            new float[]{15, 15, 16, 5, 18, 21, 24, 6, 2, 14, 4, 3,
                    6, 10, 4, 7, 10, 8, 6, 9});
    private static final ObstacleType[] OBSTACLE_TYPES = {
            SMALL_CACTUS, LARGE_CACTUS, PTERODACTYL
    };

    private static final class Obstacle {
        final ObstacleType type;
        final int size;
        final float width;
        final float y;
        final float speedOffset;
        final float gap;
        final float[] boxes;
        float x;
        float previousX;
        float frameTimer;
        int frame;
        boolean followingCreated;

        Obstacle(ObstacleType type, float worldWidth, float speed, Random random) {
            this.type = type;
            int chosenSize = 1 + random.nextInt(3);
            if (chosenSize > 1 && type.multipleSpeed > speed) {
                chosenSize = 1;
            }
            size = chosenSize;
            width = type.width * size;
            x = worldWidth + type.width;
            previousX = x;
            if (type == PTERODACTYL) {
                y = random.nextBoolean() ? 100f : 50f;
                speedOffset = random.nextBoolean() ? type.speedOffset : -type.speedOffset;
            } else {
                y = type.y;
                speedOffset = 0f;
            }
            boxes = type.collisionBoxes.clone();
            if (size > 1 && boxes.length >= 12) {
                boxes[6] = width - boxes[2] - boxes[10];
                boxes[8] = width - boxes[10];
            }
            float minGap = Math.round(width * speed + type.minGap * 0.6f);
            float maxGap = Math.round(minGap * 1.5f);
            gap = minGap + random.nextInt(Math.max(1, (int) (maxGap - minGap) + 1));
        }
    }

    private static final class CloudState {
        float x;
        float previousX;
        final float y;
        final float gap;

        CloudState(float worldWidth, Random random) {
            x = worldWidth;
            previousX = x;
            y = 30 + random.nextInt(42);
            gap = 100 + random.nextInt(301);
        }
    }

    private static final class Star {
        float x;
        final float y;
        final int sourceY;

        Star(float x, float y, int sourceY) {
            this.x = x;
            this.y = y;
            this.sourceY = sourceY;
        }
    }

    private final Paint spritePaint = new Paint();
    private final Paint backgroundPaint = new Paint();
    private final Rect sourceRect = new Rect();
    private final RectF destinationRect = new RectF();
    private final Random random = new Random();
    private final List<Obstacle> obstacles = new ArrayList<>();
    private final List<CloudState> clouds = new ArrayList<>();
    private final List<String> obstacleHistory = new ArrayList<>();

    private final Bitmap spriteSheet;
    private final ColorFilter invertFilter;
    private final SharedPreferences preferences;
    private final SoundPool soundPool;
    private final int pressSound;
    private final int hitSound;
    private final int scoreSound;
    private final Vibrator vibrator;
    private final Choreographer choreographer = Choreographer.getInstance();

    private float density;
    private float worldWidth = BASE_WIDTH;
    private float worldHeight = GAME_HEIGHT;
    private float gameTop;
    private float currentSpeed = 6f;
    private float distanceRan;
    private float runningTime;
    private int cachedScoreValue = Integer.MIN_VALUE;
    private int cachedHighScoreValue = Integer.MIN_VALUE;
    private String cachedScoreText = "00000";
    private String cachedHighScoreText = "HI 00000";
    private boolean highScoreDirty;
    // Chromium HorizonLine is made of two connected 600px source segments.
    private final float[] horizonX = {0f, 600f};
    private final float[] previousHorizonX = {0f, 600f};
    private final int[] horizonSourceX = {SPRITE_HORIZON_X, SPRITE_HORIZON_X + 600};
    private long lastFrameNanos;
    private long simulationAccumulatorNanos;
    private float renderAlpha;
    private float dinoX = 0f;
    private float dinoInitialX = 0f;
    private float dinoY = GROUND_Y;
    private float previousDinoX;
    private float previousDinoY = GROUND_Y;
    private float jumpVelocity;
    private float dinoAnimTimer;
    private float dinoBlinkTimer;
    private float introTime;
    private float crashTime;
    private float cloudElapsed;
    private float nightOpacity;
    private float nightX;
    private float nightStarX1;
    private float nightStarX2;
    private float nightStarY1;
    private float nightStarY2;
    private float nightTimer;
    private float scoreFlashTimer;
    private float restartAnimTimer;
    private int dinoFrame;
    private int dinoState;
    private int nightPhase;
    private int scoreFlashCount;
    private int restartFrame;
    private int highScore;
    private boolean playing;
    private boolean crashed;
    private boolean jumping;
    private boolean reachedMinHeight;
    private boolean speedDrop;
    private boolean ducking;
    private boolean introActive;
    private boolean landscapeReady;
    private boolean frameScheduled;
    private boolean attached;
    private boolean nightMode;
    private boolean nightTransitionTriggered;
    private boolean scoreFlashing;
    private boolean soundLoaded;
    private boolean restartedFromGameOver;
    private long lastCrashTime;
    private long highScoreTapTime;

    public NativeDinoGameView(Context context) {
        super(context);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClickable(true);
        setBackgroundColor(BACKGROUND);
        density = getResources().getDisplayMetrics().density;
        spritePaint.setAntiAlias(false);
        spritePaint.setFilterBitmap(false);
        spritePaint.setDither(false);
        backgroundPaint.setColor(BACKGROUND);

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inScaled = false;
        Bitmap decoded = BitmapFactory.decodeResource(
                getResources(), R.raw.dino_sprite_2x, options);
        if (decoded == null) {
            throw new IllegalStateException("Chromium's original 2x Dino sprite sheet is missing.");
        }
        spriteSheet = decoded;

        float[] inverse = {
                -1, 0, 0, 0, 255,
                0, -1, 0, 0, 255,
                0, 0, -1, 0, 255,
                0, 0, 0, 1, 0
        };
        ColorMatrix matrix = new ColorMatrix(inverse);
        invertFilter = new ColorMatrixColorFilter(matrix);

        preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        highScore = Math.max(0, preferences.getInt(HIGH_SCORE_KEY, 0));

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
        soundPool.setOnLoadCompleteListener((pool, sampleId, status) -> {
            if (status == 0) soundLoaded = true;
        });

        vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        resetClouds();
        placeStars();
        synchronizePreviousRenderState();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        lastFrameNanos = 0L;
        simulationAccumulatorNanos = 0L;
        scheduleFrame();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        choreographer.removeFrameCallback(this);
        frameScheduled = false;
        super.onDetachedFromWindow();
    }

    public void dispose() {
        onHostPause();
        soundPool.release();
    }

    public void onHostResume() {
        lastFrameNanos = 0L;
        simulationAccumulatorNanos = 0L;
        renderAlpha = 0f;
        synchronizePreviousRenderState();
        scheduleFrame();
    }

    public void onHostPause() {
        choreographer.removeFrameCallback(this);
        frameScheduled = false;
        lastFrameNanos = 0L;
        simulationAccumulatorNanos = 0L;
        renderAlpha = 0f;
        synchronizePreviousRenderState();
        saveHighScore();
    }

    private void scheduleFrame() {
        if (attached && !frameScheduled) {
            frameScheduled = true;
            choreographer.postFrameCallback(this);
        }
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        frameScheduled = false;
        if (!attached) return;

        // Keep gameplay physics at Chromium's 60 Hz simulation rate even when
        // Android delivers frames at 90/120 Hz or a frame arrives late.
        long elapsedNanos = lastFrameNanos == 0L
                ? 0L : Math.max(0L, frameTimeNanos - lastFrameNanos);
        lastFrameNanos = frameTimeNanos;

        long cappedElapsedNanos = Math.min(elapsedNanos, MAX_FRAME_DELTA_NANOS);
        if (cappedElapsedNanos > 0L) {
            simulationAccumulatorNanos += cappedElapsedNanos;
            int steps = 0;
            while (simulationAccumulatorNanos >= SIMULATION_STEP_NANOS
                    && steps < MAX_CATCH_UP_STEPS) {
                synchronizePreviousRenderState();
                boolean wasCrashed = crashed;
                updateGame(MS_PER_FRAME);
                simulationAccumulatorNanos -= SIMULATION_STEP_NANOS;
                steps++;
                if (!wasCrashed && crashed) {
                    // Do not carry the running-game time remainder into game-over.
                    simulationAccumulatorNanos = 0L;
                    renderAlpha = 0f;
                    synchronizePreviousRenderState();
                    break;
                }
            }

            // Drop only whole overdue simulation steps under sustained overload.
            // Keeping the fractional remainder prevents visible position jumps.
            if (steps == MAX_CATCH_UP_STEPS
                    && simulationAccumulatorNanos >= SIMULATION_STEP_NANOS) {
                simulationAccumulatorNanos %= SIMULATION_STEP_NANOS;
            }
            renderAlpha = Math.min(1f,
                    simulationAccumulatorNanos / (float) SIMULATION_STEP_NANOS);
        }

        postInvalidateOnAnimation();
        scheduleFrame();
    }

    private void synchronizePreviousRenderState() {
        System.arraycopy(horizonX, 0, previousHorizonX, 0, horizonX.length);
        previousDinoX = dinoX;
        previousDinoY = dinoY;
        for (int i = 0; i < obstacles.size(); i++) {
            Obstacle obstacle = obstacles.get(i);
            obstacle.previousX = obstacle.x;
        }
        for (int i = 0; i < clouds.size(); i++) {
            CloudState cloud = clouds.get(i);
            cloud.previousX = cloud.x;
        }
    }

    private static float interpolate(float previous, float current, float alpha) {
        return previous + (current - previous) * alpha;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        density = getResources().getDisplayMetrics().density;
        worldWidth = Math.max(320f, w / density);
        worldHeight = GAME_HEIGHT;
        gameTop = Math.max(0f, (h / density - GAME_HEIGHT) / 2f);
        landscapeReady = w > h;
        if (!playing && !crashed) {
            currentSpeed = scaledInitialSpeed();
        }
        resetClouds();
        placeStars();
        synchronizePreviousRenderState();
    }

    private float scaledInitialSpeed() {
        float mobileSpeed = 6f;
        if (worldWidth < BASE_WIDTH) {
            float adjusted = mobileSpeed * worldWidth / BASE_WIDTH * 1.2f;
            return Math.min(mobileSpeed, adjusted);
        }
        return mobileSpeed;
    }

    private void resetClouds() {
        clouds.clear();
        clouds.add(new CloudState(worldWidth, random));
        cloudElapsed = 0f;
    }

    private void placeStars() {
        nightX = worldWidth;
        nightStarX1 = worldWidth * 0.35f;
        nightStarX2 = worldWidth * 0.72f;
        nightStarY1 = 20 + random.nextInt(45);
        nightStarY2 = 20 + random.nextInt(45);
        nightPhase = 0;
        nightOpacity = 0f;
    }

    private void updateGame(float delta) {
        if (delta <= 0f) {
            updateWaitingAnimation(delta);
            return;
        }
        if (crashed) {
            restartAnimTimer += delta;
            if ((restartFrame == 0 && restartAnimTimer > 875f)
                    || (restartFrame > 0 && restartAnimTimer > 875f + restartFrame * (875f / 8f))) {
                restartFrame = Math.min(7, restartFrame + 1);
            }
            return;
        }

        if (!playing) {
            updateWaitingAnimation(delta);
            return;
        }

        if (introActive) {
            introTime += delta;
            dinoX = Math.min(TREX_START_X, dinoX + (TREX_START_X / 1500f) * delta);
            dinoInitialX = dinoX;
            if (introTime >= 400f) {
                introActive = false;
                runningTime = 0f;
                dinoX = Math.min(TREX_START_X, dinoX);
            }
        } else {
            runningTime += delta;
            updateGround(delta);
            updateClouds(delta);
            updateNightMode(delta);
        }

        updateTrexAnimation(delta);
        if (jumping) updateJump(delta);

        if (!introActive && runningTime > CLEAR_TIME_MS) {
            updateObstacles(delta);
            if (!obstacles.isEmpty() && checkCollision(obstacles.get(0))) {
                gameOver();
                return;
            }
        }

        float framesElapsed = delta / MS_PER_FRAME;
        distanceRan += currentSpeed * framesElapsed;
        if (currentSpeed < 13f) {
            // Chromium's acceleration is 0.001 per 60 Hz frame. Scale by
            // elapsed frame time so the native loop behaves identically at
            // 60, 90 and 120 Hz displays.
            currentSpeed = Math.min(13f, currentSpeed + 0.001f * framesElapsed);
        }

        int actualScore = getDisplayedScore();
        if (actualScore > highScore) {
            highScore = actualScore;
            highScoreDirty = true;
        }

        if (actualScore > 0 && actualScore % 100 == 0 && !scoreFlashing) {
            scoreFlashing = true;
            scoreFlashTimer = 0f;
            scoreFlashCount = 0;
            playSound(scoreSound);
        }
        if (scoreFlashing) {
            scoreFlashTimer += delta;
            if (scoreFlashTimer > 250f) {
                scoreFlashTimer = 0f;
                scoreFlashCount++;
                if (scoreFlashCount >= 6) scoreFlashing = false;
            }
        }
    }

    private void updateWaitingAnimation(float delta) {
        dinoAnimTimer += delta;
        dinoBlinkTimer += delta;
        if (dinoAnimTimer >= 1000f / 3f) {
            dinoAnimTimer = 0f;
            dinoFrame = (dinoFrame + 1) % TREX_WAIT_FRAMES.length;
        }
        if (dinoBlinkTimer > 7000f + random.nextInt(7000)) {
            dinoBlinkTimer = 0f;
        }
    }

    private void updateTrexAnimation(float delta) {
        dinoAnimTimer += delta;
        float frameDuration;
        if (ducking) {
            frameDuration = 1000f / 8f;
        } else if (dinoState == 1) {
            frameDuration = 1000f / 12f;
        } else {
            frameDuration = MS_PER_FRAME;
        }
        if (dinoAnimTimer >= frameDuration) {
            dinoAnimTimer -= frameDuration;
            if (dinoState == 1) {
                dinoFrame = (dinoFrame + 1) % TREX_RUN_FRAMES.length;
            } else if (ducking) {
                dinoFrame = (dinoFrame + 1) % TREX_DUCK_FRAMES.length;
            } else {
                dinoFrame = 0;
            }
        }
    }

    private void updateJump(float delta) {
        float framesElapsed = delta / MS_PER_FRAME;
        float movement = jumpVelocity * framesElapsed;
        if (speedDrop) {
            movement *= 3f;
        }
        dinoY += movement;
        jumpVelocity += 0.6f * framesElapsed;

        if (dinoY < GROUND_Y - 30f || speedDrop) {
            reachedMinHeight = true;
        }
        if (dinoY < 30f || speedDrop) {
            endJump();
        }
        if (dinoY > GROUND_Y) {
            dinoY = GROUND_Y;
            jumping = false;
            speedDrop = false;
            reachedMinHeight = false;
            dinoState = 1;
            dinoFrame = 0;
        }
    }

    private void startJump() {
        if (!jumping) {
            dinoState = 2;
            dinoFrame = 0;
            jumpVelocity = -10f - currentSpeed / 10f;
            jumping = true;
            reachedMinHeight = false;
            speedDrop = false;
            ducking = false;
            playSound(pressSound);
        }
    }

    private void endJump() {
        if (reachedMinHeight && jumpVelocity < -5f) {
            jumpVelocity = -5f;
        }
    }

    private void setDuck(boolean value) {
        if (value && !ducking && !jumping) {
            ducking = true;
            dinoState = 3;
            dinoFrame = 0;
            dinoY = GROUND_Y;
        } else if (!value && ducking) {
            ducking = false;
            dinoState = 1;
            dinoFrame = 0;
            dinoY = GROUND_Y;
        }
    }

    private void updateGround(float delta) {
        // Preserve sub-pixel movement instead of quantizing every frame.
        float increment = currentSpeed * delta / MS_PER_FRAME;
        int moving = horizonX[0] <= 0f ? 0 : 1;
        int following = moving == 0 ? 1 : 0;
        horizonX[moving] -= increment;
        horizonX[following] = horizonX[moving] + 600f;
        if (horizonX[moving] <= -600f) {
            horizonX[moving] += 1200f;
            horizonX[following] = horizonX[moving] - 600f;
            previousHorizonX[moving] = horizonX[moving];
            horizonSourceX[moving] = SPRITE_HORIZON_X
                    + (random.nextFloat() > 0.5f ? 600 : 0);
        }
    }

    private void updateClouds(float delta) {
        for (int i = 0; i < clouds.size(); i++) {
            CloudState cloud = clouds.get(i);
            // Preserve the original cloud speed, expressed in time units.
            cloud.x -= 60f * delta / 1000f;
        }
        for (int i = clouds.size() - 1; i >= 0; i--) {
            if (clouds.get(i).x + 46f <= 0f) {
                clouds.remove(i);
            }
        }
        if (clouds.isEmpty()) {
            clouds.add(new CloudState(worldWidth, random));
        } else {
            CloudState last = clouds.get(clouds.size() - 1);
            if (clouds.size() < 6 && (worldWidth - last.x) > last.gap
                    && random.nextFloat() < 0.5f) {
                clouds.add(new CloudState(worldWidth, random));
            }
        }
    }

    private void updateNightMode(float delta) {
        int actual = getActualDistance();
        if (actual > 0 && actual % 700 == 0 && !nightTransitionTriggered) {
            nightMode = !nightMode;
            nightTransitionTriggered = true;
            nightTimer = 0f;
            if (nightMode) {
                nightPhase = (nightPhase + 1) % 7;
            }
        } else if (actual % 700 != 0) {
            nightTransitionTriggered = false;
        }
        if (nightMode) {
            nightTimer += delta;
            nightOpacity = Math.min(1f, nightOpacity + 0.035f * delta / MS_PER_FRAME);
            nightX -= 0.25f * delta / MS_PER_FRAME;
            nightStarX1 -= 0.3f * delta / MS_PER_FRAME;
            nightStarX2 -= 0.3f * delta / MS_PER_FRAME;
            if (nightX < -20f) nightX = worldWidth;
            if (nightStarX1 < -9f) nightStarX1 = worldWidth;
            if (nightStarX2 < -9f) nightStarX2 = worldWidth;
            if (nightTimer > 12000f) {
                nightMode = false;
            }
        } else {
            nightOpacity = Math.max(0f, nightOpacity - 0.035f * delta / MS_PER_FRAME);
            if (nightOpacity == 0f) placeStars();
        }
    }

    private void updateObstacles(float delta) {
        // Indexed loops avoid iterator allocations in the frame-critical path.
        for (int i = 0; i < obstacles.size(); i++) {
            Obstacle obstacle = obstacles.get(i);
            float speed = currentSpeed + obstacle.speedOffset;
            // Fractional positions prevent the stop-start motion caused by floor().
            obstacle.x -= speed * delta / MS_PER_FRAME;
            if (obstacle.type.frames > 0) {
                obstacle.frameTimer += delta;
                while (obstacle.frameTimer >= obstacle.type.frameRate) {
                    obstacle.frame = (obstacle.frame + 1) % obstacle.type.frames;
                    obstacle.frameTimer -= obstacle.type.frameRate;
                }
            }
        }
        for (int i = obstacles.size() - 1; i >= 0; i--) {
            Obstacle obstacle = obstacles.get(i);
            if (obstacle.x + obstacle.width <= 0f) {
                obstacles.remove(i);
            }
        }

        if (obstacles.isEmpty()) {
            addNewObstacle();
        } else {
            Obstacle last = obstacles.get(obstacles.size() - 1);
            if (!last.followingCreated && last.x + last.width + last.gap < worldWidth) {
                addNewObstacle();
                last.followingCreated = true;
            }
        }
    }

    private void addNewObstacle() {
        ObstacleType chosen = null;
        for (int tries = 0; tries < 30; tries++) {
            ObstacleType candidate = OBSTACLE_TYPES[random.nextInt(OBSTACLE_TYPES.length)];
            if (currentSpeed < candidate.minSpeed || duplicateObstacleCheck(candidate.name)) {
                continue;
            }
            chosen = candidate;
            break;
        }
        if (chosen == null) chosen = SMALL_CACTUS;
        obstacles.add(new Obstacle(chosen, worldWidth, currentSpeed, random));
        obstacleHistory.add(0, chosen.name);
        while (obstacleHistory.size() > 2) obstacleHistory.remove(obstacleHistory.size() - 1);
    }

    private boolean duplicateObstacleCheck(String nextType) {
        int duplicateCount = 0;
        for (String previous : obstacleHistory) {
            duplicateCount = previous.equals(nextType) ? duplicateCount + 1 : 0;
        }
        return duplicateCount >= 2;
    }

    private boolean checkCollision(Obstacle obstacle) {
        float trexWidth = TREX_WIDTH;
        float trexHeight = TREX_HEIGHT;
        float left = dinoX + 1f;
        float top = dinoY + 1f;
        float right = left + trexWidth - 2f;
        float bottom = top + trexHeight - 2f;
        float obstacleLeft = obstacle.x + 1f;
        float obstacleTop = obstacle.y + 1f;
        float obstacleRight = obstacleLeft + obstacle.width - 2f;
        float obstacleBottom = obstacleTop + obstacle.type.height - 2f;
        if (left >= obstacleRight || right <= obstacleLeft
                || top >= obstacleBottom || bottom <= obstacleTop) {
            return false;
        }

        float[] playerBoxes = ducking ? TREX_DUCK_BOXES : TREX_RUN_BOXES;
        for (int p = 0; p < playerBoxes.length; p += 4) {
            float pLeft = left + playerBoxes[p];
            float pTop = top + playerBoxes[p + 1];
            float pRight = pLeft + playerBoxes[p + 2];
            float pBottom = pTop + playerBoxes[p + 3];
            for (int o = 0; o < obstacle.boxes.length; o += 4) {
                float oLeft = obstacleLeft + obstacle.boxes[o];
                float oTop = obstacleTop + obstacle.boxes[o + 1];
                float oRight = oLeft + obstacle.boxes[o + 2];
                float oBottom = oTop + obstacle.boxes[o + 3];
                if (pLeft < oRight && pRight > oLeft
                        && pTop < oBottom && pBottom > oTop) {
                    return true;
                }
            }
        }
        return false;
    }

    private void gameOver() {
        saveHighScore();
        crashed = true;
        playing = false;
        jumping = false;
        ducking = false;
        dinoState = 4;
        dinoFrame = 0;
        crashTime = 0f;
        restartFrame = 0;
        restartAnimTimer = 0f;
        lastCrashTime = SystemClock.uptimeMillis();
        playSound(hitSound);
        try {
            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= 26) {
                    vibrator.vibrate(VibrationEffect.createOneShot(
                            200, VibrationEffect.DEFAULT_AMPLITUDE));
                } else {
                    vibrator.vibrate(200);
                }
            }
        } catch (RuntimeException ignored) {
            // A missing vibration service must not interrupt the game.
        }
    }

    /**
     * Reset every run-specific game and render state. The initial run and every
     * post-game-over restart must begin with the same clean simulation clock.
     */
    private void resetRunState(boolean showIntro) {
        crashed = false;
        playing = true;
        introActive = showIntro;
        introTime = 0f;
        runningTime = 0f;
        distanceRan = 0f;
        currentSpeed = scaledInitialSpeed();

        float initialDinoX = showIntro ? 0f : dinoInitialX;
        dinoX = initialDinoX;
        dinoInitialX = dinoX;
        dinoY = GROUND_Y;
        previousDinoX = dinoX;
        previousDinoY = dinoY;
        dinoState = 1;
        dinoFrame = 0;
        dinoAnimTimer = 0f;
        dinoBlinkTimer = 0f;
        jumpVelocity = 0f;
        jumping = false;
        ducking = false;
        speedDrop = false;
        reachedMinHeight = false;

        obstacles.clear();
        obstacleHistory.clear();
        resetClouds();

        horizonX[0] = 0f;
        horizonX[1] = 600f;
        previousHorizonX[0] = 0f;
        previousHorizonX[1] = 600f;
        horizonSourceX[0] = SPRITE_HORIZON_X;
        horizonSourceX[1] = SPRITE_HORIZON_X + 600;

        scoreFlashing = false;
        scoreFlashTimer = 0f;
        scoreFlashCount = 0;
        restartAnimTimer = 0f;
        restartFrame = 0;
        crashTime = 0f;
        lastCrashTime = 0L;

        nightMode = false;
        nightTimer = 0f;
        nightOpacity = 0f;
        nightTransitionTriggered = false;
        placeStars();

        // Discard fractional ticks and timestamps from the previous run/game-over.
        lastFrameNanos = 0L;
        simulationAccumulatorNanos = 0L;
        renderAlpha = 0f;
        synchronizePreviousRenderState();
    }

    private void startGame() {
        resetRunState(true);
        startJump();
        synchronizePreviousRenderState();
    }

    private void restartGame() {
        resetRunState(false);
        playSound(pressSound);
    }

    private int getActualDistance() {
        // Preserve Chromium's original distance conversion for gameplay, including night-mode timing.
        return distanceRan > 0f ? Math.round(distanceRan * 0.025f) : 0;
    }

    private int getDisplayedScore() {
        // The native build's score display was advancing too quickly; show half the prior rate.
        return distanceRan > 0f ? Math.round(distanceRan * 0.0125f) : 0;
    }

    private void playSound(int soundId) {
        if (soundLoaded && soundId != 0) {
            try {
                soundPool.play(soundId, 0.75f, 0.75f, 1, 0, 1f);
            } catch (RuntimeException ignored) {
                // Audio is optional; game state and timing remain independent.
            }
        }
    }

    private void saveHighScore() {
        if (highScoreDirty) {
            preferences.edit().putInt(HIGH_SCORE_KEY, highScore).apply();
            highScoreDirty = false;
        }
    }

    private static String formatScoreText(int value) {
        String digits = Integer.toString(Math.max(0, value));
        if (digits.length() >= 5) return digits;
        StringBuilder result = new StringBuilder(5);
        for (int i = digits.length(); i < 5; i++) {
            result.append('0');
        }
        return result.append(digits).toString();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(nightMode || nightOpacity > 0.5f ? Color.BLACK : BACKGROUND);

        float viewWidthDp = getWidth() / density;
        float viewHeightDp = getHeight() / density;
        float top = Math.max(0f, (viewHeightDp - GAME_HEIGHT) / 2f);

        int save = canvas.save();
        canvas.scale(density, density);
        canvas.translate(0f, top);

        spritePaint.setColorFilter(nightMode || nightOpacity > 0.5f ? invertFilter : null);
        drawClouds(canvas);
        drawNight(canvas);
        drawGround(canvas);
        drawObstacles(canvas);
        drawTrex(canvas);
        if (crashed) drawGameOver(canvas);

        canvas.restoreToCount(save);

        int scoreSave = canvas.save();
        canvas.scale(density, density);
        drawScore(canvas, viewWidthDp);
        canvas.restoreToCount(scoreSave);
        spritePaint.setColorFilter(null);
    }

    private void drawSprite(Canvas canvas, int sx, int sy, int sw, int sh,
                            float dx, float dy, float dw, float dh) {
        sourceRect.set(sx, sy, sx + sw, sy + sh);
        destinationRect.set(dx, dy, dx + dw, dy + dh);
        canvas.drawBitmap(spriteSheet, sourceRect, destinationRect, spritePaint);
    }

    private void drawClouds(Canvas canvas) {
        for (int i = 0; i < clouds.size(); i++) {
            CloudState cloud = clouds.get(i);
            float cloudX = interpolate(cloud.previousX, cloud.x, renderAlpha);
            drawSprite(canvas, SPRITE_CLOUD_X, SPRITE_CLOUD_Y,
                    92, 28, cloudX, cloud.y, 46, 14);
        }
    }

    private void drawGround(Canvas canvas) {
        for (int i = 0; i < 2; i++) {
            float groundX = interpolate(previousHorizonX[i], horizonX[i], renderAlpha);
            drawSprite(canvas, horizonSourceX[i], SPRITE_HORIZON_Y,
                    1200, 24, groundX, 127f, 600f, 12f);
        }
    }

    private void drawObstacles(Canvas canvas) {
        for (int i = 0; i < obstacles.size(); i++) {
            Obstacle obstacle = obstacles.get(i);
            int spriteX;
            if (obstacle.type == SMALL_CACTUS) {
                spriteX = SPRITE_SMALL_CACTUS_X;
            } else if (obstacle.type == LARGE_CACTUS) {
                spriteX = SPRITE_LARGE_CACTUS_X;
            } else {
                spriteX = SPRITE_PTERODACTYL_X;
            }
            int sw = obstacle.type.width * 2;
            int sh = obstacle.type.height * 2;
            int sourceX = spriteX + (sw * obstacle.size) * (obstacle.size - 1) / 2;
            if (obstacle.frame > 0) sourceX += sw * obstacle.frame;
            float obstacleX = interpolate(obstacle.previousX, obstacle.x, renderAlpha);
            drawSprite(canvas, sourceX, 2, sw * obstacle.size, sh,
                    obstacleX, obstacle.y, obstacle.width, obstacle.type.height);
        }
    }

    private void drawTrex(Canvas canvas) {
        int frameOffset;
        int sourceWidth;
        int destWidth;
        int sourceHeight = 94;
        float destHeight = TREX_HEIGHT;
        if (dinoState == 4) {
            frameOffset = 220;
            sourceWidth = 88;
            destWidth = 44;
        } else if (jumping) {
            frameOffset = 0;
            sourceWidth = 88;
            destWidth = 44;
        } else if (ducking) {
            frameOffset = TREX_DUCK_FRAMES[dinoFrame % TREX_DUCK_FRAMES.length];
            sourceWidth = 118;
            destWidth = 59;
            sourceHeight = 94;
            destHeight = TREX_HEIGHT;
        } else if (playing) {
            frameOffset = TREX_RUN_FRAMES[dinoFrame % TREX_RUN_FRAMES.length];
            sourceWidth = 88;
            destWidth = 44;
        } else {
            frameOffset = TREX_WAIT_FRAMES[dinoFrame % TREX_WAIT_FRAMES.length];
            sourceWidth = 88;
            destWidth = 44;
        }
        float drawX = interpolate(previousDinoX, dinoX, renderAlpha);
        float drawY = interpolate(previousDinoY, dinoY, renderAlpha);
        drawSprite(canvas, SPRITE_TREX_X + frameOffset * 2,
                SPRITE_TREX_Y, sourceWidth, sourceHeight,
                drawX, drawY, destWidth, destHeight);
    }

    private void drawScore(Canvas canvas, float viewWidthDp) {
        int score = getDisplayedScore();
        if (score != cachedScoreValue) {
            cachedScoreValue = score;
            cachedScoreText = formatScoreText(score);
        }
        if (highScore != cachedHighScoreValue) {
            cachedHighScoreValue = highScore;
            cachedHighScoreText = "HI " + formatScoreText(highScore);
        }

        float panelLeft = Math.max(8f, viewWidthDp - 260f);
        float currentX = panelLeft + 194f;
        float highX = panelLeft + 94f;
        float y = 8f;

        if (!scoreFlashing || ((int) (scoreFlashTimer / 125f) % 2 == 0)) {
            drawScoreString(canvas, cachedScoreText, currentX, y, 1f);
        }
        drawScoreString(canvas, cachedHighScoreText, highX, y, 0.8f);
    }

    private void drawScoreString(Canvas canvas, String value, float x, float y, float alpha) {
        Paint old = spritePaint;
        int priorAlpha = old.getAlpha();
        old.setAlpha(Math.round(255f * alpha));
        float cursor = x;
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            int spriteIndex;
            if (character >= '0' && character <= '9') {
                spriteIndex = character - '0';
            } else if (character == 'H') {
                spriteIndex = 10;
            } else if (character == 'I') {
                spriteIndex = 11;
            } else {
                cursor += 11f;
                continue;
            }
            drawSprite(canvas, SPRITE_TEXT_X + spriteIndex * 20,
                    SPRITE_TEXT_Y, 20, 26, cursor, y, 10, 13);
            cursor += 11f;
        }
        old.setAlpha(priorAlpha);
    }

    private void drawGameOver(Canvas canvas) {
        // Chromium's original GAME OVER sprite crop and placement.
        drawSprite(canvas, SPRITE_TEXT_X, SPRITE_TEXT_Y + 26,
                382, 22, Math.round(worldWidth / 2f - 95.5f),
                Math.round((GAME_HEIGHT - 25f) / 3f), 191, 11);
        int frame = Math.min(7, restartFrame);
        drawSprite(canvas, SPRITE_RESTART_X + frame * 72,
                SPRITE_RESTART_Y, 72, 64,
                worldWidth / 2f - 16f, GAME_HEIGHT / 2f, 36, 32);
    }

    private void drawNight(Canvas canvas) {
        if (nightOpacity <= 0f) return;
        int oldAlpha = spritePaint.getAlpha();
        spritePaint.setAlpha(Math.round(255f * nightOpacity));
        int phase = NIGHT_MOON_PHASES[
                Math.max(0, Math.min(NIGHT_MOON_PHASES.length - 1, nightPhase))];
        int moonWidth = nightPhase == 3 ? 80 : 40;
        drawSprite(canvas, SPRITE_MOON_X + phase * 2, SPRITE_MOON_Y,
                moonWidth, 80, nightX, 30f, moonWidth / 2f, 40f);
        drawSprite(canvas, SPRITE_STAR_X, SPRITE_STAR_Y,
                18, 18, nightStarX1, nightStarY1, 9, 9);
        drawSprite(canvas, SPRITE_STAR_X, SPRITE_STAR_Y,
                18, 18, nightStarX2, nightStarY2, 9, 9);
        spritePaint.setAlpha(oldAlpha);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            requestFocus();
            if (crashed) {
                if (SystemClock.uptimeMillis() - lastCrashTime >= 1200L) {
                    restartGame();
                    invalidate();
                }
            } else if (!playing) {
                startGame();
            } else if (!jumping && !ducking) {
                startJump();
            }
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            endJump();
            performClick();
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            endJump();
            return true;
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (crashed) {
                if (SystemClock.uptimeMillis() - lastCrashTime >= 250L) restartGame();
            } else if (!playing) {
                startGame();
            } else {
                startJump();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && playing) {
            if (jumping) {
                speedDrop = true;
                jumpVelocity = 1f;
            } else {
                setDuck(true);
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_SPACE || keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            endJump();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            speedDrop = false;
            setDuck(false);
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }
}