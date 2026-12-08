package com.dinochromiums.game;

import android.content.Context;
import android.util.Log;

import com.eclipsesource.v8.V8;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Owns the standalone V8 isolate that runs Chromium's original Dino Runner.
 *
 * V8 objects are thread-affine. Every operation, including release(), is
 * serialized on this dedicated thread. The host shim and bundled Chromium
 * Runner run in the same isolate; Android receives recorded Canvas commands
 * and forwards touch/keyboard input. No WebView or browser process is created.
 */
public final class ChromiumV8Runtime implements AutoCloseable {
    private static final String TAG = "DinoChromiumV8";
    private static final String HOST_ASSET =
            "chromium_dino/native_host.js";
    private static final String RUNNER_ASSET =
            "chromium_dino/chromium-dino.js";

    private final Context appContext;
    private final ExecutorService v8Thread =
            Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "DinoChromium-V8");
                thread.setDaemon(true);
                return thread;
            });

    private V8 isolate;
    private volatile boolean closing;
    private boolean initialized;

    public ChromiumV8Runtime(Context context) {
        appContext = context.getApplicationContext();
    }

    /** Creates V8, installs the host adapter and starts Chromium Runner. */
    public CompletableFuture<String> initialize(
            int logicalWidth, int logicalHeight, int highScore, boolean darkMode) {
        return submit(() -> {
            if (isolate == null) {
                isolate = V8.createV8Runtime();
            }
            executeAsset(HOST_ASSET);
            executeAsset(RUNNER_ASSET);
            executeScript(
                    "DinoNative.boot(" + Math.max(240, logicalWidth) + ","
                            + Math.max(150, logicalHeight) + ","
                            + Math.max(0, highScore) + ","
                            + darkMode + ");",
                    "dino-native-boot.js");
            Object value = executeScript(
                    "DinoNative.start();", "dino-native-start.js");
            initialized = true;
            String json = value == null ? "{}" : String.valueOf(value);
            Log.i(TAG, "Original Chromium T-Rex Runner initialized in standalone V8");
            return json;
        });
    }

    /** Advance the original Runner's requestAnimationFrame queue. */
    public CompletableFuture<String> frame(double timestampMillis) {
        return submit(() -> {
            requireInitialized();
            Object value = executeScript(
                    "DinoNative.frame(" + timestampMillis + ");",
                    "dino-native-frame.js");
            return value == null ? "{}" : String.valueOf(value);
        });
    }

    /** Synchronize the Chromium media query with Android's current night mode. */
    public CompletableFuture<String> setDarkMode(boolean darkMode) {
        return simpleCall(
                "DinoNative.setDarkMode(" + darkMode + ");",
                "dino-native-dark-mode.js");
    }

    /** Send a touch or keyboard event to Runner.handleEvent(). */
    public CompletableFuture<String> input(String eventType, int keyCode) {
        return submit(() -> {
            requireInitialized();
            String safeType = eventType.replace("\\", "\\\\")
                    .replace("'", "\\'");
            Object value = executeScript(
                    "DinoNative.input('" + safeType + "'," + keyCode + ");",
                    "dino-native-input.js");
            return value == null ? "{}" : String.valueOf(value);
        });
    }

    /** Start the first native game using the same active state as a replay. */
    public CompletableFuture<String> startFirstGame() {
        return simpleCall(
                "DinoNative.startFirstGame();",
                "dino-native-first-game.js");
    }

    /** Pause the original Runner when Android leaves the foreground. */
    public CompletableFuture<String> pause() {
        return simpleCall("DinoNative.pause();", "dino-native-pause.js");
    }

    /** Resume the original Runner when Android returns to the foreground. */
    public CompletableFuture<String> resume() {
        return simpleCall("DinoNative.resume();", "dino-native-resume.js");
    }

    private CompletableFuture<String> simpleCall(String script, String name) {
        return submit(() -> {
            requireInitialized();
            Object value = executeScript(script, name);
            return value == null ? "{}" : String.valueOf(value);
        });
    }

    /** Notify Chromium Runner that the logical viewport changed. */
    public CompletableFuture<String> resize(int logicalWidth, int logicalHeight) {
        return submit(() -> {
            requireInitialized();
            Object value = executeScript(
                    "DinoNative.resize(" + Math.max(240, logicalWidth) + ","
                            + Math.max(150, logicalHeight) + ");",
                    "dino-native-resize.js");
            return value == null ? "{}" : String.valueOf(value);
        });
    }

    private CompletableFuture<String> submit(ScriptTask task) {
        CompletableFuture<String> result = new CompletableFuture<>();
        if (closing) {
            result.completeExceptionally(
                    new IllegalStateException("V8 runtime is closing"));
            return result;
        }
        try {
            v8Thread.execute(() -> {
                try {
                    if (closing) {
                        throw new IllegalStateException("V8 runtime is closing");
                    }
                    result.complete(task.run());
                } catch (Throwable error) {
                    Log.e(TAG, "Chromium Runner execution failed", error);
                    result.completeExceptionally(error);
                }
            });
        } catch (RuntimeException rejected) {
            result.completeExceptionally(rejected);
        }
        return result;
    }

    private void requireInitialized() {
        if (!initialized || isolate == null) {
            throw new IllegalStateException(
                    "Original Chromium Runner is not initialized");
        }
    }

    private void executeAsset(String path) throws IOException {
        executeScript(readAsset(path), path);
    }

    private Object executeScript(String source, String sourceName) {
        return isolate.executeScript(source, sourceName, 0);
    }

    private String readAsset(String path) throws IOException {
        try (InputStream input = appContext.getAssets().open(path);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    @Override
    public void close() {
        if (closing) return;
        closing = true;
        try {
            v8Thread.execute(() -> {
                try {
                    initialized = false;
                    if (isolate != null) {
                        isolate.release();
                        isolate = null;
                    }
                } catch (Throwable error) {
                    Log.w(TAG, "V8 isolate release failed", error);
                } finally {
                    v8Thread.shutdown();
                }
            });
        } catch (RuntimeException ignored) {
            v8Thread.shutdown();
        }
    }

    private interface ScriptTask {
        String run() throws Exception;
    }
}
