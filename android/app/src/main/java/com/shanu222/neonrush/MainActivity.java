package com.shanu222.neonrush;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.window.OnBackInvokedDispatcher;

import androidx.annotation.NonNull;
import androidx.webkit.WebViewAssetLoader;

import com.google.android.gms.ads.AdListener;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.interstitial.InterstitialAd;
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;
import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.UserMessagingPlatform;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Hosts the NEON RUSH web build (assets/www) in a full-screen WebView and
 * shows AdMob ads around it:
 *
 *  - an adaptive banner under the game on the menu, pause and game-over
 *    screens (never while a run is in progress), and
 *  - a full-screen interstitial on every Nth game over.
 *
 * The game reports its state through the `NeonRushNative` JavaScript bridge;
 * it contains no advertising code itself. Ad unit ids live in ads.properties.
 */
public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String START_URL = "https://" + HOST + "/www/index.html";
    private static final long RETRY_MS = 60_000L;
    private static final long INTERSTITIAL_DELAY_MS = 1_200L;
    private static final String BACK_SCRIPT =
            "(function(){try{return !!(window.NeonRushBack&&window.NeonRushBack())}catch(e){return false}})()";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean adsInitRequested = new AtomicBoolean(false);

    private LinearLayout root;
    private WebView webView;
    private FrameLayout bannerSlot;
    private AdView banner;
    private boolean bannerLoaded;
    private int bannerWidthDp;
    private InterstitialAd interstitial;
    private boolean interstitialLoading;
    private boolean adsReady;
    private boolean resumed;
    private boolean destroyed;
    private String gameState = "loading";
    private int runsSinceInterstitial;
    private long lastInterstitialAt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lastInterstitialAt = SystemClock.elapsedRealtime();

        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
        }

        int bg = Color.rgb(0x07, 0x04, 0x1A);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);

        webView = createWebView(bg);
        root.addView(webView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bannerSlot = new FrameLayout(this);
        bannerSlot.setBackgroundColor(bg);
        bannerSlot.setVisibility(View.GONE);
        root.addView(bannerSlot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
        hideSystemBars();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBack);
        }

        webView.loadUrl(START_URL);
        requestConsentThenStartAds();
    }

    // ---- WebView ---------------------------------------------------------------

    @SuppressLint({"SetJavaScriptEnabled", "ClickableViewAccessibility"})
    private WebView createWebView(int bg) {
        final WebViewAssetLoader assets = new WebViewAssetLoader.Builder()
                .setDomain(HOST)
                .addPathHandler("/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        WebView view = new WebView(this);
        view.setBackgroundColor(bg);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.setHapticFeedbackEnabled(false);
        view.setLongClickable(false);
        view.setOnLongClickListener(v -> true);

        WebSettings s = view.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);
        s.setSupportMultipleWindows(false);

        view.addJavascriptInterface(new Bridge(), "NeonRushNative");
        view.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                return assets.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                // The game is fully local; never navigate anywhere else.
                Uri url = request.getUrl();
                return !HOST.equals(url.getHost());
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                // The renderer was killed (usually low memory): rebuild the screen.
                if (v == webView) {
                    root.removeView(webView);
                    webView.destroy();
                    webView = null;
                    recreate();
                }
                return true;
            }
        });
        return view;
    }

    /** Called from the game's JavaScript (on a WebView thread). */
    private final class Bridge {
        @JavascriptInterface
        public void onState(final String state) {
            main.post(() -> handleGameState(state == null ? "" : state));
        }

        @JavascriptInterface
        public void haptic(int ms) {
            vibrate(Math.max(1, Math.min(120, ms)));
        }
    }

    private void vibrate(int ms) {
        try {
            Vibrator vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (vibrator == null || !vibrator.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vibrator.vibrate(ms);
            }
        } catch (RuntimeException ignored) {
            // Haptics are optional.
        }
    }

    private boolean inRun() {
        return "playing".equals(gameState) || "ready".equals(gameState);
    }

    private void handleGameState(String state) {
        if (destroyed) return;
        gameState = state;
        if (inRun()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateBannerVisibility();
        if ("gameover".equals(state)) {
            runsSinceInterstitial++;
            main.postDelayed(this::maybeShowInterstitial, INTERSTITIAL_DELAY_MS);
        }
    }

    // ---- ads -------------------------------------------------------------------

    private void requestConsentThenStartAds() {
        final ConsentInformation consent = UserMessagingPlatform.getConsentInformation(this);
        ConsentRequestParameters params = new ConsentRequestParameters.Builder().build();
        consent.requestConsentInfoUpdate(this, params,
                () -> UserMessagingPlatform.loadAndShowConsentFormIfRequired(this, formError -> {
                    if (consent.canRequestAds()) startAds();
                }),
                requestError -> {
                    if (consent.canRequestAds()) startAds();
                });
        // Consent from an earlier session is still valid: do not wait for the network.
        if (consent.canRequestAds()) startAds();
    }

    private void startAds() {
        if (!adsInitRequested.compareAndSet(false, true)) return;
        new Thread(() -> MobileAds.initialize(getApplicationContext(), status -> main.post(() -> {
            if (destroyed) return;
            adsReady = true;
            loadBanner();
            loadInterstitial();
        }))).start();
    }

    private int screenWidthDp() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return Math.max(1, (int) (dm.widthPixels / dm.density));
    }

    private void loadBanner() {
        if (!adsReady || destroyed) return;
        if (banner != null) {
            bannerSlot.removeAllViews();
            banner.destroy();
        }
        bannerLoaded = false;
        updateBannerVisibility();
        bannerWidthDp = screenWidthDp();

        final AdView view = new AdView(this);
        banner = view;
        view.setAdUnitId(BuildConfig.ADMOB_BANNER_ID);
        view.setAdSize(AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(this, bannerWidthDp));
        view.setAdListener(new AdListener() {
            @Override
            public void onAdLoaded() {
                if (banner != view) return;
                bannerLoaded = true;
                updateBannerVisibility();
            }

            @Override
            public void onAdFailedToLoad(@NonNull LoadAdError error) {
                if (banner != view || bannerLoaded) return;
                main.postDelayed(() -> {
                    if (banner == view && !bannerLoaded) loadBanner();
                }, RETRY_MS);
            }
        });
        bannerSlot.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        view.loadAd(new AdRequest.Builder().build());
    }

    private void updateBannerVisibility() {
        boolean show = bannerLoaded
                && ("menu".equals(gameState) || "paused".equals(gameState) || "gameover".equals(gameState));
        bannerSlot.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void loadInterstitial() {
        if (!adsReady || destroyed || interstitial != null || interstitialLoading) return;
        interstitialLoading = true;
        InterstitialAd.load(this, BuildConfig.ADMOB_INTERSTITIAL_ID, new AdRequest.Builder().build(),
                new InterstitialAdLoadCallback() {
                    @Override
                    public void onAdLoaded(@NonNull InterstitialAd ad) {
                        interstitialLoading = false;
                        interstitial = ad;
                    }

                    @Override
                    public void onAdFailedToLoad(@NonNull LoadAdError error) {
                        interstitialLoading = false;
                        main.postDelayed(MainActivity.this::loadInterstitial, RETRY_MS);
                    }
                });
    }

    private void maybeShowInterstitial() {
        if (destroyed || !resumed || interstitial == null || !"gameover".equals(gameState)) return;
        if (runsSinceInterstitial < BuildConfig.INTERSTITIAL_EVERY_N_RUNS) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastInterstitialAt < BuildConfig.INTERSTITIAL_MIN_INTERVAL_SECONDS * 1000L) return;

        InterstitialAd ad = interstitial;
        interstitial = null;
        runsSinceInterstitial = 0;
        lastInterstitialAt = now;
        ad.setFullScreenContentCallback(new FullScreenContentCallback() {
            @Override
            public void onAdDismissedFullScreenContent() {
                lastInterstitialAt = SystemClock.elapsedRealtime();
                hideSystemBars();
                loadInterstitial();
            }

            @Override
            public void onAdFailedToShowFullScreenContent(@NonNull com.google.android.gms.ads.AdError error) {
                loadInterstitial();
            }
        });
        ad.show(this);
    }

    // ---- system UI, back, lifecycle ---------------------------------------------

    @SuppressWarnings("deprecation")
    private void hideSystemBars() {
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    /** Back closes panels / pauses / returns to the menu in the game; on the menu it exits. */
    private void handleBack() {
        if (webView == null) {
            finish();
            return;
        }
        webView.evaluateJavascript(BACK_SCRIPT, handled -> {
            if (!"true".equals(handled)) finish();
        });
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        handleBack();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // An adaptive banner is sized for one screen width: reload after rotation.
        main.post(() -> {
            if (adsReady && screenWidthDp() != bannerWidthDp) loadBanner();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (webView != null) webView.onResume();
        if (banner != null) banner.resume();
        hideSystemBars();
    }

    @Override
    protected void onPause() {
        resumed = false;
        if (banner != null) banner.pause();
        // Fires visibilitychange in the page, which pauses the run and the audio.
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        main.removeCallbacksAndMessages(null);
        if (banner != null) banner.destroy();
        if (webView != null) {
            root.removeView(webView);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
