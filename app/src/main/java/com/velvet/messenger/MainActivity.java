package com.velvet.messenger;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.view.Window;
import android.webkit.JavascriptInterface;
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

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Cherry — 와인빛 메신저의 Android WebView 껍데기.
 *
 * <p>앱 화면은 {@code assets/index.html} 하나로 동작한다.
 * 로그인·친구 매칭·실시간 채팅은 화면 안의 {@code CherryCloud} 모듈이
 * Supabase(HTTPS)와 직접 통신한다.</p>
 * <ul>
 *   <li>버건디 상태 바(#6B1D2F) + 엣지투엣지 안전 인셋 처리</li>
 *   <li>사진 첨부: {@code onShowFileChooser} → 시스템 파일 선택기(ACTION_GET_CONTENT, image/*)</li>
 *   <li>뒤로가기: 열린 시트 → 채팅방 → WebView 히스토리 → 앱 종료 순서</li>
 *   <li>외부 http/https/tel/mailto 링크는 시스템 앱으로 위임</li>
 *   <li>{@code window.CherryNative} 브리지: 연락처 권한 확인/요청 →
 *       전화번호를 한국 번호로 정규화한 뒤 <b>SHA-256 해시로만</b> 변환해 JS로 전달.
 *       평문 전화번호는 서버로도, WebView 밖으로도 내보내지 않는다.</li>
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
    private ActivityResultLauncher<String> contactsPermissionLauncher;
    private ExecutorService ioExecutor;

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

        // 연락처 권한: 허용되면 해시 목록을 JS로 넘기고, 거부되면 오류 콜백을 부른다.
        contactsPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (granted) {
                        readContactsAndHash();
                    } else {
                        notifyContactsError("permission_denied");
                    }
                });

        ioExecutor = Executors.newSingleThreadExecutor();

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
        // 앱(index.html)이 localStorage / sessionStorage 로 대화와 로그인 세션을 저장한다.
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);

        // 로컬 assets(index.html)만 로드한다. 파일 시스템/외부 파일 접근은 막는다.
        // (file:///android_asset/ 은 setAllowFileAccess(false) 여도 계속 허용된다)
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(false);
        // file:// 페이지에서 Supabase(HTTPS)로 fetch 하려면 스킴 기반 출처가 필요하다.
        // (기본값 false 면 file:// 요청이 막혀 로그인/채팅 통신이 실패할 수 있다.
        //  앱 안에는 번들된 index.html 만 있고 외부 링크는 시스템 앱으로 넘기므로
        //  이 컨텍스트에서 실행되는 스크립트는 우리 앱 페이지 하나뿐이다.)
        s.setAllowUniversalAccessFromFileURLs(true);

        s.setLoadsImagesAutomatically(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        // 새 메시지 수신 시 알림음(assets/sounds/*)이 사용자 터치 없이도 재생될 수 있게 한다.
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        // 앱 자체 테마(라이트/다크)를 쓰므로 WebView의 강제 다크 변환을 끈다 (Android 13+).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            s.setAlgorithmicDarkeningAllowed(false);
        }

        // Native 브리지: window.CherryNative.{hasContactsPermission, requestContactsSync}
        webView.addJavascriptInterface(new CherryNativeBridge(), "CherryNative");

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

    // ============================================================
    // window.CherryNative — 연락처 권한 + SHA-256 해시 전달
    // ============================================================

    /**
     * JS({@code window.CherryNative})에서 호출하는 브리지.
     * {@code @JavascriptInterface} 메서드는 JavaBridge 스레드에서 불리므로
     * UI 작업은 모두 {@link #runOnUiThread(Runnable)}로 넘긴다.
     */
    private final class CherryNativeBridge {

        /** READ_CONTACTS 권한이 이미 허용되어 있는지 돌려준다. */
        @JavascriptInterface
        public boolean hasContactsPermission() {
            return ContextCompat.checkSelfPermission(
                    MainActivity.this, Manifest.permission.READ_CONTACTS)
                    == PackageManager.PERMISSION_GRANTED;
        }

        /**
         * 연락처 동기화 요청. 권한이 없으면 런타임 권한을 요청하고,
         * 허용되면 연락처를 해시로 바꿔 {@code window.__onCherryContactsHashed(jsonArray)}로 전달한다.
         * 거부되면 {@code window.__onCherryContactsError("permission_denied")}를 호출한다.
         */
        @JavascriptInterface
        public void requestContactsSync() {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    notifyContactsError("unavailable");
                    return;
                }
                if (ContextCompat.checkSelfPermission(
                        MainActivity.this, Manifest.permission.READ_CONTACTS)
                        == PackageManager.PERMISSION_GRANTED) {
                    readContactsAndHash();
                } else {
                    try {
                        contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS);
                    } catch (Exception e) {
                        notifyContactsError("permission_request_failed");
                    }
                }
            });
        }
    }

    /** 배경 스레드에서 연락처 전화번호를 읽어 정규화 → SHA-256 해시 배열로 JS에 전달한다. */
    private void readContactsAndHash() {
        ExecutorService executor = ioExecutor;
        if (executor == null || executor.isShutdown()) {
            notifyContactsError("unavailable");
            return;
        }
        executor.execute(() -> {
            String jsonArray;
            try {
                JSONArray out = new JSONArray();
                Set<String> seen = new LinkedHashSet<>();
                ContentResolver resolver = getContentResolver();
                String[] projection = {ContactsContract.CommonDataKinds.Phone.NUMBER};
                Cursor cursor = null;
                try {
                    cursor = resolver.query(
                            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                            projection, null, null, null);
                    if (cursor != null) {
                        int col = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER);
                        if (col >= 0) {
                            while (cursor.moveToNext()) {
                                if (cursor.isNull(col)) {
                                    continue;
                                }
                                String normalized = normalizeKoreanPhone(cursor.getString(col));
                                if (normalized == null) {
                                    continue;
                                }
                                String hash = sha256Hex(normalized);
                                if (hash != null && seen.add(hash)) {
                                    out.put(hash);
                                }
                            }
                        }
                    }
                } finally {
                    if (cursor != null) {
                        cursor.close();
                    }
                }
                jsonArray = out.toString();
            } catch (SecurityException e) {
                notifyContactsError("permission_denied");
                return;
            } catch (Exception e) {
                notifyContactsError("contacts_failed");
                return;
            }

            final String payload = jsonArray;
            runOnUiThread(() -> {
                if (webView == null) {
                    return;
                }
                webView.evaluateJavascript(
                        "window.__onCherryContactsHashed && window.__onCherryContactsHashed("
                                + payload + ")", null);
            });
        });
    }

    private void notifyContactsError(String code) {
        runOnUiThread(() -> {
            if (webView == null) {
                return;
            }
            webView.evaluateJavascript(
                    "window.__onCherryContactsError && window.__onCherryContactsError("
                            + JSONObject.quote(code) + ")", null);
        });
    }

    /**
     * 한국 전화번호 정규화: 숫자만 남기고 +82 / 82 / 0082 접두사를 0으로 통일한다.
     * 예) "+82 10-1234-5678" → "01012345678", "010-1234-5678" → "01012345678"
     *
     * @return 정규화된 숫자 문자열, 휴대폰/한국 번호 형태가 아니면 null
     */
    private static String normalizeKoreanPhone(String raw) {
        if (raw == null) {
            return null;
        }
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) {
            return null;
        }
        if (digits.startsWith("0082")) {
            digits = digits.substring(4);
        } else if (digits.startsWith("82") && digits.length() >= 11) {
            digits = digits.substring(2);
        }
        if (digits.startsWith("10") && digits.length() == 10) {
            digits = "0" + digits;
        }
        if (digits.length() < 9 || digits.length() > 11) {
            return null;
        }
        if (!digits.startsWith("0")) {
            return null;
        }
        return digits;
    }

    /** 문자열의 SHA-256을 소문자 16진수(64자)로 돌려준다. */
    private static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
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
            // 실시간 폴링(열린 방 3초 · 대화 목록 6초)을 다시 시작하라고 알린다.
            webView.evaluateJavascript(
                    "window.__onCherryAppVisibility && window.__onCherryAppVisibility(true)", null);
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) {
            // 백그라운드에서는 폴링을 멈춘다.
            webView.evaluateJavascript(
                    "window.__onCherryAppVisibility && window.__onCherryAppVisibility(false)", null);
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
        if (ioExecutor != null) {
            ioExecutor.shutdownNow();
            ioExecutor = null;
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
