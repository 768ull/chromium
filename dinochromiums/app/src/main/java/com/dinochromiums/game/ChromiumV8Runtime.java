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
 * Owns a standalone V8 isolate for the Chromium Dino JavaScript engine.
 *
 * V8 objects are thread-affine. Every operation, including release(), is
 * therefore serialized on one dedicated worker thread. This class deliberately
 * does not use WebView or a browser process.
 *
 * The original Chromium Runner still needs a DOM/Canvas host adapter before it
 * can replace the current game view. Until that adapter is complete, this
 * class is an isolated runtime foundation and is not the active game loop.
 */
public final class ChromiumV8Runtime implements AutoCloseable {
    private static final String TAG = "DinoChromiumV8";
    private static final String SMOKE_TEST_ASSET =
            "chromium_dino/v8_smoke_test.js";

    private final Context appContext;
    private final ExecutorService v8Thread =
            Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "DinoChromium-V8");
                thread.setDaemon(true);
                return thread;
            });

    private V8 isolate;
    private boolean closed;

    public ChromiumV8Runtime(Context context) {
        appContext = context.getApplicationContext();
    }

    /** Creates the V8 isolate and evaluates a packaged engine self-test. */
    public CompletableFuture<String> initialize() {
        CompletableFuture<String> result = new CompletableFuture<>();
        v8Thread.execute(() -> {
            try {
                if (closed) {
                    throw new IllegalStateException("V8 runtime is closed");
                }
                if (isolate == null) {
                    isolate = V8.createV8Runtime();
                }
                String source = readAsset(SMOKE_TEST_ASSET);
                Object value = isolate.executeScript(
                        source, SMOKE_TEST_ASSET, 0);
                String message = String.valueOf(value);
                Log.i(TAG, "Standalone V8 initialized: " + message);
                result.complete(message);
            } catch (Throwable error) {
                Log.e(TAG, "Unable to initialize standalone V8", error);
                result.completeExceptionally(error);
            }
        });
        return result;
    }

    /** Evaluate engine JavaScript on the isolate's owning thread. */
    public CompletableFuture<String> evaluate(String source, String sourceName) {
        CompletableFuture<String> result = new CompletableFuture<>();
        v8Thread.execute(() -> {
            try {
                if (closed || isolate == null) {
                    throw new IllegalStateException("V8 runtime is not initialized");
                }
                Object value = isolate.executeScript(source, sourceName, 0);
                result.complete(value == null ? "" : String.valueOf(value));
            } catch (Throwable error) {
                result.completeExceptionally(error);
            }
        });
        return result;
    }

    private String readAsset(String path) throws IOException {
        try (InputStream input = appContext.getAssets().open(path);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    @Override
    public void close() {
        v8Thread.execute(() -> {
            closed = true;
            if (isolate != null) {
                isolate.release();
                isolate = null;
            }
            v8Thread.shutdown();
        });
    }
}
