package com.dinochromiums.game;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.Surface;
import android.os.Build;
import android.view.WindowManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;

import androidx.annotation.Nullable;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewClientCompat;

/**
 * Minimal fullscreen native shell for the offline Chromium T-Rex game.
 * All game assets are packaged in the APK. Releases are published only
 * through the GitHub repository; the game UI contains no version controls.
 */
public final class MainActivity extends Activity {
    private static final String GAME_URL =
            "https://appassets.androidplatform.net/assets/index.html";

    private WebView gameView;
    private WebViewAssetLoader assetLoader;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
        applyImmersiveMode();

        assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        gameView = new WebView(this);
        // Chromium's Dino game simulation is designed around 60 FPS. Ask
        // Android to present this WebView at 60 Hz as well, avoiding uneven
        // frame pacing when the phone panel otherwise runs at 90/120 Hz.
        applyGameFrameRate();
        gameView.setBackgroundColor(Color.rgb(247, 247, 247));
        gameView.setVerticalScrollBarEnabled(false);
        gameView.setHorizontalScrollBarEnabled(false);
        gameView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        gameView.setLongClickable(false);
        gameView.setHapticFeedbackEnabled(true);
        gameView.setOnLongClickListener(view -> true);

        WebSettings settings = gameView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setLoadsImagesAutomatically(true);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setTextZoom(100);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        // Game assets are local. The APK itself does not perform network requests.
        settings.setBlockNetworkLoads(true);

        gameView.setWebViewClient(new WebViewClientCompat() {
            @Nullable
            @Override
            public WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView view, WebResourceRequest request) {
                // This APK is the game only; never navigate to external pages.
                return true;
            }

            @Override
            public boolean onRenderProcessGone(
                    WebView view, RenderProcessGoneDetail detail) {
                view.destroy();
                if (gameView == view) {
                    gameView = null;
                    finish();
                }
                return true;
            }
        });

        // The WebView now fills the window directly: no native overlay controls.
        setContentView(gameView);
        gameView.loadUrl(GAME_URL);
    }

    private void applyGameFrameRate() {
        // Window-level preference is supported on the app's minSdk (24).
        WindowManager.LayoutParams attributes = getWindow().getAttributes();
        attributes.preferredRefreshRate = 60f;
        getWindow().setAttributes(attributes);

        // On Android 11+, also annotate the WebView surface itself.
        // DEFAULT is the correct compatibility mode for an interactive game
        // (FIXED_SOURCE is intended for video playback).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && gameView != null) {
            gameView.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
        }
    }

    private void applyImmersiveMode() {
        final int flags =
                View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        getWindow().getDecorView().setSystemUiVisibility(flags);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveMode();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (gameView != null) {
            gameView.onResume();
            gameView.resumeTimers();
        }
    }

    @Override
    protected void onPause() {
        if (gameView != null) {
            gameView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (gameView != null) {
            gameView.stopLoading();
            gameView.destroy();
            gameView = null;
        }
        super.onDestroy();
    }
}
