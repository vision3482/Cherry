package com.velvet.messenger;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.webkit.WebViewAssetLoader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Cherry — 와인빛 메신저의 Android WebView 껍데기.
 *
 * <p>앱 화면은 {@code assets/index.html} 하나로 동작하며, WebViewAssetLoader 로
 * {@code https://appassets.androidplatform.net/assets/index.html} 라는 안전한 HTTPS 출처에서
 * 불러온다. (파일 접근·content 접근·file URL 교차 접근 모두 차단)</p>
 * <ul>
 *   <li>버건디 상태 바(#6B1D2F) + 엣지투엣지 안전 인셋 처리</li>
 *   <li>사진·파일 첨부: {@code onShowFileChooser} → 시스템 파일 선택기(ACTION_GET_CONTENT, accept MIME 타입 존중 · 이미지 또는 모든 파일)</li>
 *   <li>1:1 음성·영상 통화: {@code onPermissionRequest} — 앱 내부 출처(https://appassets.androidplatform.net)의
 *       RECORD_AUDIO / CAMERA 요청만 런타임 권한 확인 후 허용(외부 출처·기타 리소스는 거부)</li>
 *   <li>뒤로가기: 열린 시트 → 채팅방 → WebView 히스토리 → 앱 종료 순서</li>
 *   <li>외부 http/https/tel/mailto 링크는 시스템 앱으로 위임</li>
 *   <li>{@code window.CherryNative} 브리지:
 *       연락처 해시 매칭 · 상단 알림(POST_NOTIFICATIONS + 3개 알림 채널) ·
 *       화면 캡처 방지(FLAG_SECURE) · 4자리 PIN 잠금(salt+SHA-256 해시, 평문 저장 없음) ·
 *       통화 오디오 모드/스피커폰 · Storage 파일 열기(허용된 Supabase 호스트만)</li>
 * </ul>
 */
public class MainActivity extends AppCompatActivity {

    /** 앱 본체 (assets/index.html) — WebViewAssetLoader가 제공하는 HTTPS 출처 */
    private static final String ASSET_HOST = "appassets.androidplatform.net";
    private static final String APP_URL = "https://" + ASSET_HOST + "/assets/index.html";

    /** 알림 인텐트 extra — 알림을 탭하면 열 대화방(서버 room id) */
    private static final String EXTRA_OPEN_ROOM = "open_room_id";

    /** 파일 열기(ACTION_VIEW)를 허용하는 Supabase Storage 호스트 */
    private static final String SUPABASE_HOST = "jzpjzdsxjmauuerdjvtl.supabase.co";

    /* ---------- 알림 채널 ---------- */
    private static final String CH_VELVET_POP = "cherry_msg_velvet_pop";
    private static final String CH_MIDNIGHT_WINE = "cherry_msg_midnight_wine";
    private static final String CH_CHERRY_VOICE = "cherry_msg_cherry_voice";
    private static final String CH_SILENT = "cherry_msg_silent";
    private static final long[] VIBRATION_PATTERN = new long[]{0, 140, 90, 200};

    /* ---------- 보안 SharedPreferences ---------- */
    private static final String SEC_PREFS = "cherry_security";
    private static final String K_SECURE_SCREEN = "secure_screen";
    private static final String K_PIN_SALT = "pin_salt";
    private static final String K_PIN_HASH = "pin_hash";
    private static final String K_PIN_FAILS = "pin_fails";
    private static final String K_PIN_LOCK_UNTIL = "pin_lock_until";
    private static final int PIN_MAX_FAILS = 5;
    private static final long PIN_COOLDOWN_MS = 30_000L;

    /**
     * 뒤로가기 전에 페이지 안에 열려 있는 시트/채팅방을 먼저 닫는다.
     * 닫을 것이 없으면 false를 돌려 Java 쪽에서 WebView 히스토리/앱 종료로 넘어간다.
     */
    private static final String JS_CLOSE_OVERLAY =
            "(function(){try{"
            + "var lk=document.getElementById('lockScreen');"
            + "if(lk&&!lk.hidden&&lk.classList.contains('open')){return true;}"
            + "var layer=document.getElementById('sheetLayer');"
            + "if(layer&&layer.getAttribute('aria-hidden')==='false'){"
            + "var bd=layer.querySelector('[data-sheet-close]');"
            + "if(bd){bd.click();return true;}"
            + "}"
            + "var ob=document.getElementById('onboard');"
            + "if(ob&&!ob.hidden){var lt=document.querySelector('#onboard [data-ob-action=\"later\"]');if(lt){lt.click();return true;}}"
            + "if(window.CherryCall&&window.CherryCall.isActive&&window.CherryCall.isActive()){window.CherryCall.end('back');return true;}"
            + "var chat=document.getElementById('chatRoom');"
            + "if(chat&&chat.getAttribute('aria-hidden')==='false'){"
            + "var back=document.querySelector('#chatRoom [data-action=\"back\"]');"
            + "if(back){back.click();return true;}"
            + "}"
            + "}catch(e){}return false;})()";

    private WebView webView;
    private WebViewAssetLoader assetLoader;
    private ValueCallback<Uri[]> pendingFileCallback;
    private ActivityResultLauncher<Intent> fileChooserLauncher;
    private ActivityResultLauncher<String> contactsPermissionLauncher;
    private ActivityResultLauncher<String> notificationPermissionLauncher;
    private ActivityResultLauncher<String> webMediaPermissionLauncher;
    private ExecutorService ioExecutor;

    /* ---------- WebView 미디어 권한 요청(getUserMedia) 대기열 ---------- */
    private PermissionRequest pendingWebPermissionRequest;
    private String[] pendingWebPermissionResources;
    private final ArrayDeque<String> webPermissionQueue = new ArrayDeque<>();

    private SharedPreferences secPrefs;

    private boolean pageLoaded = false;
    private String pendingOpenRoomId = null;
    /** 파일 선택기·권한 대화상자로 잠깐 백그라운드에 갔다 오는 동안에는 잠금 화면을 띄우지 않는다. */
    private boolean skipLockOnNextResume = false;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        secPrefs = getSharedPreferences(SEC_PREFS, MODE_PRIVATE);

        configureWindow();
        // 저장된 화면 보호 설정을 앱 시작 시 즉시 복원한다.
        applySecureScreen(secPrefs.getBoolean(K_SECURE_SCREEN, false));

        setContentView(R.layout.activity_main);
        applyWindowInsets();

        createNotificationChannels();

        assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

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

        // 알림 권한(Android 13+): 결과를 JS 콜백으로 알린다.
        notificationPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> notifyJsCallback("__onCherryNotificationPermission",
                        String.valueOf(hasNotificationPermission())));

        // WebRTC(음성·영상통화) 카메라/마이크 권한: 결과를 받으면 대기 중인 PermissionRequest 를 이어서 처리한다.
        webMediaPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    webPermissionQueue.poll();
                    continueWebPermissionRequest();
                });

        ioExecutor = Executors.newSingleThreadExecutor();

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        }
        if (webView.getUrl() == null) {
            webView.loadUrl(APP_URL);
        }

        handleNotificationIntent(getIntent());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView == null) {
                    finish();
                    return;
                }
                // 1) 열린 시트/채팅방이 있으면 페이지 안에서 닫는다. (잠금 화면이 떠 있으면 무시)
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

        // 보안 강화: 로컬 파일·content·file:// 출처 교차 접근을 모두 막는다.
        // (화면은 WebViewAssetLoader 의 https://appassets.androidplatform.net/assets/ 로만 로드)
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setGeolocationEnabled(false);
        s.setSaveFormData(false);

        s.setLoadsImagesAutomatically(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        // 새 메시지 수신 시 알림음(assets/sounds/*)이 사용자 터치 없이도 재생될 수 있게 한다.
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        // 앱 자체 테마(라이트/다크)를 쓰므로 WebView의 강제 다크 변환을 끈다 (Android 13+).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            s.setAlgorithmicDarkeningAllowed(false);
        }

        // Native 브리지: window.CherryNative.*
        webView.addJavascriptInterface(new CherryNativeBridge(), "CherryNative");

        // debug 빌드에서만 원격 디버깅 허용 (릴리즈 빌드는 꺼짐)
        boolean debuggable =
                (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        WebView.setWebContentsDebuggingEnabled(debuggable);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                // 앱 번들(assets)은 WebViewAssetLoader 가 https://appassets.androidplatform.net/assets/ 로 제공
                if (request != null && request.getUrl() != null) {
                    WebResourceResponse local = assetLoader.shouldInterceptRequest(request.getUrl());
                    if (local != null) {
                        return local;
                    }
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                pageLoaded = true;
                // 앱 최초 진입: PIN이 설정돼 있으면 잠금 화면 오버레이를 띄운다.
                if (isPinSet()) {
                    notifyJsCallback("__onCherryRequireUnlock", null);
                }
                // 알림을 탭해 들어왔으면 해당 대화방을 연다.
                deliverPendingOpenRoom();
            }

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
                    // <input type="file" accept="image/*" 또는 "*/*"> 설정을 그대로 반영한 ACTION_GET_CONTENT
                    intent = fileChooserParams.createIntent();
                } catch (Exception e) {
                    intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                }
                if (intent.getType() == null || intent.getType().isEmpty()) {
                    intent.setType("*/*");
                }
                boolean imagesOnly = "image/*".equals(intent.getType());

                try {
                    skipLockOnNextResume = true;
                    fileChooserLauncher.launch(Intent.createChooser(
                            intent, getString(imagesOnly ? R.string.photo_chooser_title : R.string.file_chooser_title)));
                } catch (Exception e) {
                    // 파일 선택기를 띄울 수 없으면 WebView 콜백을 비워 입력이 멈추지 않게 한다.
                    skipLockOnNextResume = false;
                    pendingFileCallback = null;
                    filePathCallback.onReceiveValue(null);
                    return false;
                }
                return true;
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                handleWebPermissionRequest(request);
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                if (pendingWebPermissionRequest == request) {
                    pendingWebPermissionRequest = null;
                    pendingWebPermissionResources = null;
                    webPermissionQueue.clear();
                }
            }
        });
    }

    // ============================================================
    // WebView 미디어 권한 — 앱 내부 출처(https://appassets.androidplatform.net)만
    //   · 통화(getUserMedia) 요청은 RECORD_AUDIO / CAMERA 런타임 권한을 확인·요청한 뒤 허용
    //   · 외부 출처·그 밖의 리소스 요청은 항상 거부
    // ============================================================

    private void handleWebPermissionRequest(PermissionRequest request) {
        if (request == null) {
            return;
        }
        Uri origin = request.getOrigin();
        boolean trustedOrigin = origin != null
                && "https".equalsIgnoreCase(origin.getScheme())
                && ASSET_HOST.equalsIgnoreCase(origin.getHost());
        if (!trustedOrigin) {
            request.deny();
            return;
        }
        String[] resources = request.getResources();
        if (resources == null || resources.length == 0) {
            request.deny();
            return;
        }
        ArrayList<String> needed = new ArrayList<>();
        boolean wantsAudio = false;
        boolean wantsVideo = false;
        for (String res : resources) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                wantsAudio = true;
                if (!needed.contains(Manifest.permission.RECORD_AUDIO)) {
                    needed.add(Manifest.permission.RECORD_AUDIO);
                }
            } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                wantsVideo = true;
                if (!needed.contains(Manifest.permission.CAMERA)) {
                    needed.add(Manifest.permission.CAMERA);
                }
            } else {
                // 오디오·비디오 캡처 외의 리소스(보호 미디어 등)는 허용하지 않는다.
                request.deny();
                return;
            }
        }
        if (!wantsAudio && !wantsVideo) {
            request.deny();
            return;
        }
        // 이전에 대기 중이던 요청은 정리(거부)하고 새 요청을 처리한다.
        if (pendingWebPermissionRequest != null && pendingWebPermissionRequest != request) {
            try {
                pendingWebPermissionRequest.deny();
            } catch (Exception ignored) {
            }
        }
        pendingWebPermissionRequest = request;
        pendingWebPermissionResources = resources;
        webPermissionQueue.clear();
        webPermissionQueue.addAll(needed);
        continueWebPermissionRequest();
    }

    /** 대기열에서 아직 허용되지 않은 권한을 하나씩 런타임 요청하고, 모두 허용되면 request.grant 한다. */
    private void continueWebPermissionRequest() {
        PermissionRequest request = pendingWebPermissionRequest;
        if (request == null) {
            return;
        }
        while (!webPermissionQueue.isEmpty()) {
            String perm = webPermissionQueue.peek();
            if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
                webPermissionQueue.poll();
                continue;
            }
            try {
                skipLockOnNextResume = true;
                webMediaPermissionLauncher.launch(perm);
            } catch (Exception e) {
                webPermissionQueue.clear();
                pendingWebPermissionRequest = null;
                pendingWebPermissionResources = null;
                try {
                    request.deny();
                } catch (Exception ignored) {
                }
            }
            return;
        }
        boolean allGranted = true;
        String[] resources = pendingWebPermissionResources;
        if (resources != null) {
            for (String res : resources) {
                String perm = PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)
                        ? Manifest.permission.RECORD_AUDIO
                        : PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)
                        ? Manifest.permission.CAMERA : null;
                if (perm == null
                        || ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }
        }
        pendingWebPermissionRequest = null;
        pendingWebPermissionResources = null;
        try {
            if (allGranted && resources != null) {
                request.grant(resources);
            } else {
                request.deny();
            }
        } catch (Exception ignored) {
        }
    }

    // ============================================================
    // 상단 알림 — 채널 생성 · 권한 · notifyMessage
    // ============================================================

    /** 3개 알림 채널(벨벳 팝 · 미드나잇 와인 · 체리! 보이스) + 무음 채널을 만든다. */
    private void createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        if (nm.getNotificationChannel(CH_VELVET_POP) == null) {
            nm.createNotificationChannel(buildSoundChannel(
                    CH_VELVET_POP, "체리 메시지 · 벨벳 팝", R.raw.sound_velvet_pop));
        }
        if (nm.getNotificationChannel(CH_MIDNIGHT_WINE) == null) {
            nm.createNotificationChannel(buildSoundChannel(
                    CH_MIDNIGHT_WINE, "체리 메시지 · 미드나잇 와인", R.raw.sound_midnight_wine));
        }
        if (nm.getNotificationChannel(CH_CHERRY_VOICE) == null) {
            nm.createNotificationChannel(buildSoundChannel(
                    CH_CHERRY_VOICE, "체리 메시지 · 체리! 보이스", R.raw.sound_cherry_voice));
        }
        if (nm.getNotificationChannel(CH_SILENT) == null) {
            NotificationChannel silent = new NotificationChannel(
                    CH_SILENT, "체리 메시지 · 무음", NotificationManager.IMPORTANCE_HIGH);
            silent.setDescription("소리 없이 진동으로만 새 메시지를 알려요");
            silent.enableVibration(true);
            silent.setVibrationPattern(VIBRATION_PATTERN);
            silent.setSound(null, null);
            silent.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
            nm.createNotificationChannel(silent);
        }
    }

    private NotificationChannel buildSoundChannel(String id, String name, int rawRes) {
        NotificationChannel ch = new NotificationChannel(
                id, name, NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("새 Cherry 메시지가 오면 이 알림음과 진동으로 알려요");
        ch.enableVibration(true);
        ch.setVibrationPattern(VIBRATION_PATTERN);
        ch.enableLights(true);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        Uri sound = Uri.parse("android.resource://" + getPackageName() + "/" + rawRes);
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        ch.setSound(sound, attrs);
        return ch;
    }

    private boolean hasNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return NotificationManagerCompat.from(this).areNotificationsEnabled();
    }

    private void requestNotificationPermissionOnUi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            try {
                skipLockOnNextResume = true;
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            } catch (Exception e) {
                notifyJsCallback("__onCherryNotificationPermission", "false");
            }
            return;
        }
        // Android 12 이하이거나 이미 허용됨: 시스템 설정 기준 상태를 돌려준다.
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // 사용자가 시스템 설정에서 알림을 꺼 둔 경우 → 설정 화면을 연다.
            try {
                Intent it = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                it.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                skipLockOnNextResume = true;
                startActivity(it);
            } catch (Exception ignored) {
            }
        }
        notifyJsCallback("__onCherryNotificationPermission",
                String.valueOf(hasNotificationPermission()));
    }

    private String channelForSoundKey(String soundKey) {
        if (soundKey == null) {
            return CH_VELVET_POP;
        }
        switch (soundKey) {
            case "midnight-wine":
                return CH_MIDNIGHT_WINE;
            case "cherry-voice":
                return CH_CHERRY_VOICE;
            case "silent":
                return CH_SILENT;
            case "velvet-pop":
            default:
                return CH_VELVET_POP;
        }
    }

    /** 알림창을 펼쳤을 때 보이는 큰 아이콘 — 최종 승인 로고(cherry_icon_full) 비트맵을 한 번만 디코드해 재사용한다. */
    private Bitmap notificationLargeIcon;

    private Bitmap getNotificationLargeIcon() {
        if (notificationLargeIcon == null) {
            try {
                notificationLargeIcon = BitmapFactory.decodeResource(getResources(), R.drawable.cherry_icon_full);
            } catch (Throwable t) {
                notificationLargeIcon = null;
            }
        }
        return notificationLargeIcon;
    }

    /**
     * 새 메시지 상단 알림을 게시한다.
     *
     * @return 알림을 실제로 게시했으면 true, 권한이 없거나 꺼져 있으면 false(안전하게 무시)
     */
    private boolean postMessageNotification(String roomId, String title, String body, String soundKey) {
        if (!hasNotificationPermission()) {
            return false;
        }
        createNotificationChannels();

        String channelId = channelForSoundKey(soundKey);
        String safeTitle = (title == null || title.trim().isEmpty()) ? "Cherry" : title.trim();
        String safeBody = body == null ? "" : body;

        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (roomId != null && !roomId.isEmpty()) {
            intent.putExtra(EXTRA_OPEN_ROOM, roomId);
        }
        int requestCode = (roomId == null || roomId.isEmpty()) ? 0 : roomId.hashCode();
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, requestCode, intent, flags);

        NotificationCompat.Builder b = new NotificationCompat.Builder(this, channelId)
                .setSmallIcon(R.drawable.ic_stat_cherry)
                .setColor(0xFF8F1032) // v1.3 딥 체리-레드 강조색 (승인 로고 배경과 통일)
                .setContentTitle(safeTitle)
                .setContentText(safeBody)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(safeBody))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setOnlyAlertOnce(false)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis())
                .setContentIntent(pi)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE);
        Bitmap largeIcon = getNotificationLargeIcon();
        if (largeIcon != null) {
            b.setLargeIcon(largeIcon); // 알림창 펼침 시 최종 승인 로고 컬러 아이콘
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            b.setVibrate(VIBRATION_PATTERN);
            if (!"silent".equals(soundKey)) {
                int raw = "midnight-wine".equals(soundKey) ? R.raw.sound_midnight_wine
                        : "cherry-voice".equals(soundKey) ? R.raw.sound_cherry_voice
                        : R.raw.sound_velvet_pop;
                b.setSound(Uri.parse("android.resource://" + getPackageName() + "/" + raw));
            }
        }

        int notificationId = (roomId == null || roomId.isEmpty()) ? 1001 : 2000 + (roomId.hashCode() & 0xFFFF);
        try {
            NotificationManagerCompat.from(this).notify(notificationId, b.build());
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }

    private void handleNotificationIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String roomId = intent.getStringExtra(EXTRA_OPEN_ROOM);
        if (roomId != null && !roomId.isEmpty()) {
            pendingOpenRoomId = roomId;
            intent.removeExtra(EXTRA_OPEN_ROOM);
            if (pageLoaded) {
                deliverPendingOpenRoom();
            }
        }
    }

    private void deliverPendingOpenRoom() {
        if (pendingOpenRoomId == null || webView == null || !pageLoaded) {
            return;
        }
        final String roomId = pendingOpenRoomId;
        pendingOpenRoomId = null;
        webView.evaluateJavascript(
                "window.__onCherryOpenRoom && window.__onCherryOpenRoom("
                        + JSONObject.quote(roomId) + ")", null);
    }

    /** JS 콜백(window.__onCherryXxx)을 실행한다. argLiteral이 null이면 인자 없이 호출. */
    private void notifyJsCallback(final String fnName, final String argLiteral) {
        runOnUiThread(() -> {
            if (webView == null) {
                return;
            }
            String js = "window." + fnName + " && window." + fnName + "("
                    + (argLiteral == null ? "" : argLiteral) + ")";
            webView.evaluateJavascript(js, null);
        });
    }

    // ============================================================
    // 보안 — 화면 캡처 방지(FLAG_SECURE) · PIN 잠금(salt + SHA-256)
    // ============================================================

    private void applySecureScreen(boolean enabled) {
        Window window = getWindow();
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    private boolean isPinSet() {
        String salt = secPrefs.getString(K_PIN_SALT, null);
        String hash = secPrefs.getString(K_PIN_HASH, null);
        return salt != null && !salt.isEmpty() && hash != null && !hash.isEmpty();
    }

    private boolean setPinInternal(String pin) {
        if (pin == null || !pin.matches("^[0-9]{4}$")) {
            return false;
        }
        try {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            String hash = sha256HexWithSalt(salt, pin);
            if (hash == null) {
                return false;
            }
            secPrefs.edit()
                    .putString(K_PIN_SALT, bytesToHex(salt))
                    .putString(K_PIN_HASH, hash)
                    .putInt(K_PIN_FAILS, 0)
                    .putLong(K_PIN_LOCK_UNTIL, 0L)
                    .apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private String verifyPinInternal(String pin) {
        JSONObject out = new JSONObject();
        try {
            if (!isPinSet()) {
                out.put("ok", true);
                out.put("noPin", true);
                return out.toString();
            }
            long now = System.currentTimeMillis();
            long lockUntil = secPrefs.getLong(K_PIN_LOCK_UNTIL, 0L);
            if (lockUntil > now) {
                out.put("ok", false);
                out.put("cooldownMs", lockUntil - now);
                out.put("remaining", 0);
                return out.toString();
            }
            String saltHex = secPrefs.getString(K_PIN_SALT, "");
            byte[] salt = hexToBytes(saltHex == null ? "" : saltHex);
            String expected = secPrefs.getString(K_PIN_HASH, "");
            String actual = (pin != null && salt != null) ? sha256HexWithSalt(salt, pin) : null;
            boolean match = expected != null && actual != null
                    && MessageDigest.isEqual(
                            expected.getBytes(StandardCharsets.UTF_8),
                            actual.getBytes(StandardCharsets.UTF_8));
            if (match) {
                secPrefs.edit().putInt(K_PIN_FAILS, 0).putLong(K_PIN_LOCK_UNTIL, 0L).apply();
                out.put("ok", true);
                return out.toString();
            }
            int fails = secPrefs.getInt(K_PIN_FAILS, 0) + 1;
            if (fails >= PIN_MAX_FAILS) {
                secPrefs.edit().putInt(K_PIN_FAILS, 0)
                        .putLong(K_PIN_LOCK_UNTIL, now + PIN_COOLDOWN_MS).apply();
                out.put("ok", false);
                out.put("cooldownMs", PIN_COOLDOWN_MS);
                out.put("remaining", 0);
            } else {
                secPrefs.edit().putInt(K_PIN_FAILS, fails).apply();
                out.put("ok", false);
                out.put("remaining", PIN_MAX_FAILS - fails);
            }
            return out.toString();
        } catch (Exception e) {
            try {
                out.put("ok", false);
                out.put("error", "verify_failed");
                return out.toString();
            } catch (Exception ignore) {
                return "{\"ok\":false,\"error\":\"verify_failed\"}";
            }
        }
    }

    private boolean clearPinInternal() {
        secPrefs.edit()
                .remove(K_PIN_SALT)
                .remove(K_PIN_HASH)
                .putInt(K_PIN_FAILS, 0)
                .putLong(K_PIN_LOCK_UNTIL, 0L)
                .apply();
        return true;
    }

    /** salt(16바이트) + PIN 문자열의 SHA-256을 소문자 16진수로 돌려준다(평문 PIN은 저장하지 않는다). */
    private static String sha256HexWithSalt(byte[] salt, String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt);
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            return bytesToHex(digest);
        } catch (Exception e) {
            return null;
        }
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static byte[] hexToBytes(String hex) {
        if (hex == null || hex.length() % 2 != 0) {
            return null;
        }
        try {
            int n = hex.length() / 2;
            byte[] out = new byte[n];
            for (int i = 0; i < n; i++) {
                out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            }
            return out;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ============================================================
    // window.CherryNative — JS 브리지
    // ============================================================

    /**
     * JS({@code window.CherryNative})에서 호출하는 브리지.
     * {@code @JavascriptInterface} 메서드는 JavaBridge 스레드에서 불리므로
     * UI 작업은 모두 {@link #runOnUiThread(Runnable)}로 넘긴다.
     */
    private final class CherryNativeBridge {

        /* ---------- 연락처 ---------- */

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
                        skipLockOnNextResume = true;
                        contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS);
                    } catch (Exception e) {
                        notifyContactsError("permission_request_failed");
                    }
                }
            });
        }

        /* ---------- 상단 알림 ---------- */

        /** 알림 권한(Android 13+ POST_NOTIFICATIONS + 시스템 알림 켜짐) 상태 */
        @JavascriptInterface
        public boolean hasNotificationPermission() {
            return MainActivity.this.hasNotificationPermission();
        }

        /** 알림 권한 요청. 결과는 {@code window.__onCherryNotificationPermission(granted)}로 알린다. */
        @JavascriptInterface
        public void requestNotificationPermission() {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    notifyJsCallback("__onCherryNotificationPermission", "false");
                    return;
                }
                requestNotificationPermissionOnUi();
            });
        }

        /**
         * 새 메시지 상단 알림 게시.
         * 알림이 꺼져 있거나 권한이 없으면 아무 일도 하지 않고 false를 돌려준다.
         */
        @JavascriptInterface
        public boolean notifyMessage(String roomId, String title, String body, String soundKey) {
            return postMessageNotification(roomId, title, body, soundKey);
        }

        /* ---------- 화면 캡처·미리보기 방지 ---------- */

        @JavascriptInterface
        public boolean setSecureScreen(boolean enabled) {
            secPrefs.edit().putBoolean(K_SECURE_SCREEN, enabled).apply();
            runOnUiThread(() -> applySecureScreen(enabled));
            return enabled;
        }

        @JavascriptInterface
        public boolean isSecureScreen() {
            return secPrefs.getBoolean(K_SECURE_SCREEN, false);
        }

        /* ---------- 4자리 PIN 잠금 ---------- */

        /** 4자리 PIN을 salt+SHA-256 해시로만 저장한다. 평문은 저장·전송하지 않는다. */
        @JavascriptInterface
        public boolean setPin(String pin) {
            return setPinInternal(pin);
        }

        /** 반환: {"ok":true} | {"ok":false,"remaining":n} | {"ok":false,"cooldownMs":ms} */
        @JavascriptInterface
        public String verifyPin(String pin) {
            return verifyPinInternal(pin);
        }

        @JavascriptInterface
        public boolean hasPin() {
            return isPinSet();
        }

        @JavascriptInterface
        public boolean clearPin() {
            return clearPinInternal();
        }

        /** 잠금 화면을 지금 띄우라고 페이지에 알린다. */
        @JavascriptInterface
        public void lockNow() {
            notifyJsCallback("__onCherryRequireUnlock", null);
        }

        /* ---------- 1:1 통화(WebRTC) ---------- */

        @JavascriptInterface
        public boolean hasCameraPermission() {
            return ContextCompat.checkSelfPermission(
                    MainActivity.this, Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED;
        }

        @JavascriptInterface
        public boolean hasMicrophonePermission() {
            return ContextCompat.checkSelfPermission(
                    MainActivity.this, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;
        }

        /**
         * 통화 오디오 모드 전환. active=false 면 통화 종료로 보고 일반 모드로 되돌린다.
         * speaker=true 면 스피커폰을 켠다(영상통화 기본).
         */
        @JavascriptInterface
        public void setCallAudio(final boolean active, final boolean speaker) {
            runOnUiThread(() -> {
                try {
                    AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                    if (am == null) {
                        return;
                    }
                    if (active) {
                        am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                        am.setSpeakerphoneOn(speaker);
                    } else {
                        am.setSpeakerphoneOn(false);
                        am.setMode(AudioManager.MODE_NORMAL);
                    }
                } catch (Exception ignored) {
                }
            });
        }

        /**
         * 첨부 파일 열기/다운로드 — Supabase Storage 서명 URL(https + 허용 호스트 + /storage/v1/)만
         * 시스템 브라우저/다운로드 앱(ACTION_VIEW)으로 넘긴다.
         */
        @JavascriptInterface
        public boolean openFile(final String url) {
            try {
                Uri u = Uri.parse(url == null ? "" : url);
                if (u == null || !"https".equalsIgnoreCase(u.getScheme())
                        || !SUPABASE_HOST.equalsIgnoreCase(u.getHost())) {
                    return false;
                }
                String path = u.getPath();
                if (path == null || !path.startsWith("/storage/v1/")) {
                    return false;
                }
                runOnUiThread(() -> openExternal(u));
                return true;
            } catch (Exception e) {
                return false;
            }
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
            return bytesToHex(digest);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * WebView 안에서 열 주소인지 판단한다.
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
            case "https":
            case "http":
                if ("https".equals(scheme) && ASSET_HOST.equalsIgnoreCase(uri.getHost())) {
                    // 앱 번들(WebViewAssetLoader) 문서만 WebView 안에서 허용
                    return false;
                }
                openExternal(uri);
                return true;
            case "file":
            case "content":
                // 앱 화면은 HTTPS 자산 출처로만 불러온다 — 로컬 파일/콘텐츠 접근 차단
                return true;
            case "about":
            case "javascript":
            case "data":
                return false;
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
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleNotificationIntent(intent);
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
            // 실시간 폴링을 다시 시작하라고 알린다.
            webView.evaluateJavascript(
                    "window.__onCherryAppVisibility && window.__onCherryAppVisibility(true)", null);
            // onResume: PIN이 설정돼 있으면 잠금 화면 오버레이를 띄운다.
            // (파일 선택기·권한 대화상자에서 돌아온 직후는 제외)
            if (pageLoaded && isPinSet() && !skipLockOnNextResume) {
                webView.evaluateJavascript(
                        "window.__onCherryRequireUnlock && window.__onCherryRequireUnlock()", null);
            }
        }
        skipLockOnNextResume = false;
    }

    @Override
    protected void onPause() {
        if (webView != null) {
            // 백그라운드에서도 상단 알림을 받으려면 폴링이 계속 돌아야 하므로
            // WebView를 일시정지(onPause)하지 않고 가시성 플래그만 알린다.
            webView.evaluateJavascript(
                    "window.__onCherryAppVisibility && window.__onCherryAppVisibility(false)", null);
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (pendingWebPermissionRequest != null) {
            try {
                pendingWebPermissionRequest.deny();
            } catch (Exception ignored) {
            }
            pendingWebPermissionRequest = null;
        }
        webPermissionQueue.clear();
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
