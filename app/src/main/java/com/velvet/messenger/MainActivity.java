package com.velvet.messenger;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Window;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * W Messenger — 와인빛 메신저의 Android WebView 껍데기.
 *
 * <p>앱 화면은 {@code assets/index.html} 하나로 동작한다(오프라인, 인터넷 권한 없음).</p>
 * <ul>
 *   <li>버건디 상태 바(#6B1D2F) + 엣지투엣지 안전 인셋 처리</li>
 *   <li>사진 첨부: {@code onShowFileChooser} → 시스템 파일 선택기(ACTION_GET_CONTENT, image/*)</li>
 *   <li>뒤로가기: 열린 시트 → 채팅방 → WebView 히스토리 → 앱 종료 순서</li>
 *   <li>외부 http/https/tel/mailto 링크는 시스템 앱으로 위임</li>
 * </ul>
 */
public class MainActivity extends AppCompatActivity {

    /** 앱 본체 (assets/index.html) */
    private static final String APP_URL = "file:///android_asset/index.html";
    /** 앱 내부 assets 문서만 WebView 안에서 허용한다. */
    private static final String ASSET_PREFIX = "file:///android_asset/";

    /**
     * 뒤로가기 전에 페이지 안에 열려 있는 시트/채팅방을 먼저 닫는다.
     * 닫을 것이 없으면 false를 돌려 Java 쪽에서 WebView 히스토리/앱 종료로 넘어간다.
     */
    private static final String JS_CLOSE_OVERLAY =
            "(function(){try{"
            + "var layer=document.getElementById('sheetLayer');"
            + "if(layer&&layer.getAttribute('aria-hidden')==='false'){"
            + "var bd=layer.querySelector('[data-sheet-close]');"
            + "if(bd){bd.click();return true;}"
            + "}"
            + "var chat=document.getElementById('chatRoom');"
            + "if(chat&&chat.getAttribute('aria-hidden')==='false'){"
            + "var back=document.querySelector('#chatRoom [data-action=\"back\"]');"
            + "if(back){back.click();return true;}"
            + "}"
            + "}catch(e){}return false;})()";

    private WebView webView;
    private ValueCallback<Uri[]> pendingFileCallback;
    private ActivityResultLauncher<Intent> fileChooserLauncher;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureWindow();
        setContentView(R.layout.activity_main);

        applyWindowInsets();

        webView = findViewById(R.id.webview);
        configureWebView();

        // 사진 첨부: 시스템 파일 선택기 결과를 WebView의 파일 콜백으로 돌려준다.
        // (onCreate 안에서 등록 — STARTED 전에 등록해야 한다)
        fileChooserLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    Uri[] uris = null;
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        uris = WebChromeClient.FileChooserParams.parseResult(
                                result.getResultCode(), result.getData());
                    }
                    ValueCallback<Uri[]> callback = pendingFileCallback;
                    pendingFileCallback = null;
                    if (callback != null) {
                        callback.onReceiveValue(uris);
                    }
                });

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        }
        if (webView.getUrl() == null) {
            webView.loadUrl(APP_URL);
        }

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView == null) {
                    finish();
                    return;
                }
                // 1) 열린 시트/채팅방이 있으면 페이지 안에서 닫는다.
                webView.evaluateJavascript(JS_CLOSE_OVERLAY, value -> {
                    if ("true".equals(value)) {
                        return;
                    }
                    // 2) WebView 안에 이전 페이지가 있으면 뒤로 간다.
                    if (webView != null && webView.canGoBack()) {
                        webView.goBack();
                        return;
                    }
                    // 3) 더 갈 곳이 없으면 기본 동작(앱 종료)에 맡긴다.
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                });
            }
        });
    }

    /** 상태 바를 버건디(#6B1D2F)로 칠하고, 시스템 바 뒤까지 화면을 펼치는 준비. */
    private void configureWindow() {
        Window window = getWindow();
        window.setStatusBarColor(ContextCompat.getColor(this, R.color.burgundy_primary));
        window.setNavigationBarColor(ContextCompat.getColor(this, R.color.burgundy_dark));
        WindowCompat.setDecorFitsSystemWindows(window, false);

        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(window, window.getDecorView());
        // 버건디 배경 위에서는 흰색 아이콘(어두운 모드 아님)
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);
    }

    /** 엣지투엣지 상태에서 상태 바·노치·내비게이션 바·키보드 높이만큼 WebView를 안쪽으로 넣는다. */
    private void applyWindowInsets() {
        final FrameLayout root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
            Insets bars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout());
            Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            view.setPadding(
                    bars.left,
                    bars.top,
                    bars.right,
                    Math.max(bars.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView() {
        webView.setBackgroundColor(ContextCompat.getColor(this, R.color.burgundy_bg));
        webView.setOverScrollMode(WebView.OVER_SCROLL_NEVER);

        WebSettings s = webView.getSettings();
        // 앱(index.html)이 localStorage / sessionStorage 로 대화를 저장한다.
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);

        // 로컬 assets(index.html)만 로드한다. 파일 시스템/외부 파일 접근은 막는다.
        // (file:///android_asset/ 은 setAllowFileAccess(false) 여도 계속 허용된다)
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);

        s.setLoadsImagesAutomatically(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        // 앱 자체 테마(라이트/다크)를 쓰므로 WebView의 강제 다크 변환을 끈다 (Android 13+).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            s.setAlgorithmicDarkeningAllowed(false);
        }

        // debug 빌드에서만 원격 디버깅 허용 (adb/chrome://inspect)
        boolean debuggable =
                (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        WebView.setWebContentsDebuggingEnabled(debuggable);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(request.getUrl());
            }

            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(Uri.parse(url));
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(
                    WebView view,
                    ValueCallback<Uri[]> filePathCallback,
                    FileChooserParams fileChooserParams) {

                // 이전 콜백이 남아 있으면 취소 처리해 WebView가 멈추지 않게 한다.
                if (pendingFileCallback != null) {
                    pendingFileCallback.onReceiveValue(null);
                    pendingFileCallback = null;
                }
                pendingFileCallback = filePathCallback;

                Intent intent;
                try {
                    // <input type="file" accept="image/*"> 설정을 반영한 ACTION_GET_CONTENT
                    intent = fileChooserParams.createIntent();
                } catch (Exception e) {
                    intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("image/*");
                }
                if (intent.getType() == null || intent.getType().isEmpty()) {
                    intent.setType("image/*");
                }

                try {
                    fileChooserLauncher.launch(Intent.createChooser(
                            intent, getString(R.string.photo_chooser_title)));
                } catch (Exception e) {
                    // 파일 선택기를 띄울 수 없으면 WebView 콜백을 비워 입력이 멈추지 않게 한다.
                    pendingFileCallback = null;
                    filePathCallback.onReceiveValue(null);
                    return false;
                }
                return true;
            }
        });
    }

    /**
     * WebView 안에서 열 수 있는 주소인지 판단한다.
     *
     * @return true면 WebView가 직접 처리하지 않고(외부 앱 위임 등) 끝낸다.
     */
    private boolean handleUrl(Uri uri) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            return false;
        }
        switch (scheme) {
            case "file":
                // 앱 내부 assets 문서만 WebView에 맡기고, 그 밖의 file:// 경로는 차단
                return !uri.toString().startsWith(ASSET_PREFIX);
            case "about":
            case "javascript":
            case "data":
                return false;
            case "http":
            case "https":
            case "tel":
            case "mailto":
            case "sms":
                openExternal(uri);
                return true;
            default:
                openExternal(uri);
                return true;
        }
    }

    private void openExternal(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            // 이 주소를 열 수 있는 앱이 없으면 아무 일도 하지 않는다.
        } catch (SecurityException e) {
            // 외부 앱에 넘길 수 없는 주소는 무시한다.
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) {
            webView.saveState(outState);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) {
            webView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (pendingFileCallback != null) {
            pendingFileCallback.onReceiveValue(null);
            pendingFileCallback = null;
        }
        if (webView != null) {
            webView.stopLoading();
            webView.setWebChromeClient(null);
            webView.setWebViewClient(null);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
