package com.dinochromiums.game;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewClientCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Native fullscreen shell for the offline Chromium T-Rex game.
 * The game itself stays packaged in the APK; the native Versions button
 * downloads published APK releases without opening a browser.
 */
public final class MainActivity extends Activity {
    private static final String GAME_URL =
            "https://appassets.androidplatform.net/assets/index.html";
    private static final String RELEASES_API =
            "https://api.github.com/repos/768ull/chromium/releases?per_page=30";
    private static final String APK_ASSET_NAME = "Dinochromiums.apk";
    private static final String RELEASE_DOWNLOAD_PREFIX =
            "https://github.com/768ull/chromium/releases/download/";

    private WebView gameView;
    private WebViewAssetLoader assetLoader;
    private ExecutorService networkExecutor;
    private Future<?> versionsRequest;
    private AlertDialog loadingDialog;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        networkExecutor = Executors.newSingleThreadExecutor();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
        applyImmersiveMode();

        assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        gameView = new WebView(this);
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
        // The game assets are local. Network access for release downloads is native Java only.
        settings.setBlockNetworkLoads(true);

        gameView.setWebViewClient(new WebViewClientCompat() {
            @Nullable
            @Override
            public WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if ("https".equals(uri.getScheme())
                        && "appassets.androidplatform.net".equals(uri.getHost())) {
                    return assetLoader.shouldInterceptRequest(uri);
                }
                return new WebResourceResponse(
                        "text/plain", "UTF-8",
                        new java.io.ByteArrayInputStream(new byte[0]));
            }

            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                // The app is a game, not a browser: never open external pages.
                return !"https".equals(uri.getScheme())
                        || !"appassets.androidplatform.net".equals(uri.getHost());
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

        FrameLayout gameLayout = new FrameLayout(this);
        gameLayout.setBackgroundColor(Color.rgb(247, 247, 247));
        gameLayout.addView(gameView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        TextView versionsButton = createVersionsButton();
        FrameLayout.LayoutParams buttonParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        int margin = dp(14);
        buttonParams.setMargins(margin, margin, margin, margin);
        gameLayout.addView(versionsButton, buttonParams);

        setContentView(gameLayout);
        gameView.loadUrl(GAME_URL);
    }

    private TextView createVersionsButton() {
        TextView button = new TextView(this);
        button.setText("Versões");
        button.setTextColor(Color.WHITE);
        button.setTextSize(14);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(15), dp(9), dp(15), dp(9));
        button.setMinHeight(dp(40));
        button.setClickable(true);
        button.setFocusable(true);
        button.setContentDescription("Ver e baixar versões do Dinochromiums");

        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.argb(218, 28, 38, 52));
        background.setCornerRadius(dp(18));
        background.setStroke(dp(1), Color.argb(150, 255, 255, 255));
        button.setBackground(background);
        button.setElevation(dp(8));
        button.setOnClickListener(view -> loadAvailableVersions());
        return button;
    }

    private void loadAvailableVersions() {
        if (networkExecutor == null || networkExecutor.isShutdown()) {
            return;
        }

        if (loadingDialog != null && loadingDialog.isShowing()) {
            loadingDialog.dismiss();
        }

        loadingDialog = new AlertDialog.Builder(this)
                .setTitle("Versões do Dinochromiums")
                .setMessage("Buscando versões disponíveis…")
                .setNegativeButton("Cancelar", (dialog, which) -> {
                    if (versionsRequest != null) {
                        versionsRequest.cancel(true);
                    }
                })
                .create();
        loadingDialog.show();

        versionsRequest = networkExecutor.submit(() -> {
            List<GameRelease> releases;
            String error = null;
            try {
                releases = fetchReleases();
            } catch (Exception exception) {
                releases = new ArrayList<>();
                error = exception.getMessage();
                if (error == null || error.trim().isEmpty()) {
                    error = "Não foi possível consultar as versões.";
                }
            }

            final List<GameRelease> result = releases;
            final String failure = error;
            runOnUiThread(() -> {
                if (loadingDialog != null && loadingDialog.isShowing()) {
                    loadingDialog.dismiss();
                }
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (failure != null) {
                    showMessage("Não foi possível carregar as versões",
                            failure + "\n\nVerifique sua conexão e tente novamente.");
                } else if (result.isEmpty()) {
                    showMessage("Nenhuma versão encontrada",
                            "Ainda não há uma versão publicada com o APK para download.");
                } else {
                    showReleaseList(result);
                }
            });
        });
    }

    private List<GameRelease> fetchReleases() throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(RELEASES_API).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            connection.setRequestProperty("User-Agent", "Dinochromiums-Android");

            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IllegalStateException("GitHub respondeu com HTTP " + status + ".");
            }

            StringBuilder response = new StringBuilder();
            try (InputStream stream = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    response.append(line);
                }
            }

            JSONArray releaseArray = new JSONArray(response.toString());
            List<GameRelease> releases = new ArrayList<>();
            for (int i = 0; i < releaseArray.length(); i++) {
                JSONObject release = releaseArray.optJSONObject(i);
                if (release == null || release.optBoolean("draft", false)) {
                    continue;
                }

                JSONArray assets = release.optJSONArray("assets");
                if (assets == null) {
                    continue;
                }

                String apkUrl = null;
                long apkSize = 0;
                for (int assetIndex = 0; assetIndex < assets.length(); assetIndex++) {
                    JSONObject asset = assets.optJSONObject(assetIndex);
                    if (asset == null || !APK_ASSET_NAME.equals(asset.optString("name"))) {
                        continue;
                    }

                    String candidate = asset.optString("browser_download_url", "");
                    Uri candidateUri = Uri.parse(candidate);
                    if ("https".equals(candidateUri.getScheme())
                            && "github.com".equals(candidateUri.getHost())
                            && candidateUri.getPath() != null
                            && candidateUri.getPath().startsWith(
                                    "/768ull/chromium/releases/download/")) {
                        apkUrl = candidate;
                        apkSize = asset.optLong("size", 0);
                    }
                    break;
                }

                if (apkUrl != null) {
                    releases.add(new GameRelease(
                            release.optString("name", ""),
                            release.optString("tag_name", "versão"),
                            release.optString("published_at", ""),
                            release.optString("body", ""),
                            apkUrl,
                            apkSize));
                }
            }
            return releases;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private void showReleaseList(List<GameRelease> releases) {
        String[] labels = new String[releases.size()];
        for (int i = 0; i < releases.size(); i++) {
            GameRelease release = releases.get(i);
            String title = release.name.trim().isEmpty()
                    ? release.tag : release.name.trim();
            labels[i] = title + "\n" + release.tag + "  •  " + formatDate(release.publishedAt);
        }

        new AlertDialog.Builder(this)
                .setTitle("Versões disponíveis")
                .setItems(labels, (dialog, which) -> showReleaseDetails(releases.get(which)))
                .setNegativeButton("Fechar", null)
                .show();
    }

    private void showReleaseDetails(GameRelease release) {
        String title = release.name.trim().isEmpty() ? release.tag : release.name.trim();
        StringBuilder message = new StringBuilder();
        message.append("Versão: ").append(release.tag);
        message.append("\nPublicada em: ").append(formatDate(release.publishedAt));
        if (release.apkSize > 0) {
            message.append("\nTamanho: ").append(formatFileSize(release.apkSize));
        }
        if (!release.notes.trim().isEmpty()) {
            message.append("\n\n").append(release.notes.trim());
        }

        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message.toString())
                .setPositiveButton("Baixar APK", (dialog, which) -> downloadRelease(release))
                .setNegativeButton("Voltar", (dialog, which) -> loadAvailableVersions())
                .show();
    }

    private void downloadRelease(GameRelease release) {
        try {
            DownloadManager manager =
                    (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (manager == null) {
                throw new IllegalStateException("O gerenciador de downloads do Android não está disponível.");
            }

            String safeTag = release.tag.replaceAll("[^A-Za-z0-9._-]", "_");
            String fileName = "Dinochromiums-" + safeTag + ".apk";
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(release.apkUrl));
            request.setTitle("Dinochromiums " + release.tag);
            request.setDescription("Baixando o APK do jogo");
            request.setMimeType("application/vnd.android.package-archive");
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(false);
            request.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, fileName);

            long downloadId = manager.enqueue(request);
            Toast.makeText(this,
                    "Download iniciado. A notificação do Android avisará quando terminar.",
                    Toast.LENGTH_LONG).show();
        } catch (Exception exception) {
            showMessage("Falha ao iniciar o download",
                    exception.getMessage() == null
                            ? "O Android não conseguiu iniciar o download."
                            : exception.getMessage());
        }
    }

    private void showMessage(String title, String message) {
        if (!isFinishing() && !isDestroyed()) {
            new AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton("OK", null)
                    .show();
        }
    }

    private String formatDate(String value) {
        if (value == null || value.isEmpty()) {
            return "data não informada";
        }
        SimpleDateFormat input = new SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        input.setTimeZone(TimeZone.getTimeZone("UTC"));
        try {
            Date date = input.parse(value);
            if (date != null) {
                return new SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(date);
            }
        } catch (ParseException ignored) {
            // Fall back to the original value if GitHub changes the date format.
        }
        return value;
    }

    private String formatFileSize(long bytes) {
        if (bytes < 1024 * 1024) {
            return String.format(Locale.getDefault(), "%.0f KB", bytes / 1024.0);
        }
        return String.format(Locale.getDefault(), "%.1f MB",
                bytes / (1024.0 * 1024.0));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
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
        if (versionsRequest != null) {
            versionsRequest.cancel(true);
        }
        if (networkExecutor != null) {
            networkExecutor.shutdownNow();
        }
        if (loadingDialog != null && loadingDialog.isShowing()) {
            loadingDialog.dismiss();
        }
        if (gameView != null) {
            gameView.stopLoading();
            gameView.destroy();
            gameView = null;
        }
        super.onDestroy();
    }

    private static final class GameRelease {
        final String name;
        final String tag;
        final String publishedAt;
        final String notes;
        final String apkUrl;
        final long apkSize;

        GameRelease(String name, String tag, String publishedAt,
                    String notes, String apkUrl, long apkSize) {
            this.name = name;
            this.tag = tag;
            this.publishedAt = publishedAt;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.apkSize = apkSize;
        }
    }
}
