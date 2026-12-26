# Cherry — Android WebView 앱

정창유 님의 와인빛 메신저 **Cherry**를 실제 설치 가능한 Android `.apk`로 빌드하는 WebView 프로젝트입니다.
앱 화면은 `app/src/main/assets/index.html` 하나로 동작하며, 화면 안의 `CherryCloud` 모듈이 Supabase(서울 리전 프로젝트)와 직접 통신해 **회원가입 · 로그인 · 연락처 SHA-256 해시 친구 매칭 · 실시간 1:1 채팅**을 제공합니다. 로그인하지 않아도 기존의 오프라인 데모 대화는 그대로 동작합니다.

> 이 폴더(`apps/velvet-android/`)의 **안을 그대로 저장소 루트**에 올리면 GitHub Actions가 바로 APK를 빌드합니다.
> (`.github/workflows/build-apk.yml`이 저장소 루트의 `.github/`에 있어야 Actions가 인식합니다.)

## 포함된 것

| 경로 | 역할 |
| --- | --- |
| `app/src/main/assets/index.html` | 앱 본체 (Cherry 화면 + `CherryCloud` Supabase 연동/폴링 코드 인라인) |
| `app/src/main/assets/sounds/` | 알림음 3종 — `velvet-pop.wav`(벨벳 팝), `midnight-wine.wav`(미드나잇 와인), `cherry-voice.mp3`(체리! 보이스) |
| `app/src/main/java/com/velvet/messenger/MainActivity.java` | WebView 보안 설정(WebViewAssetLoader 기반 HTTPS 자산 출처), 뒤로가기, 사진 첨부, 외부 링크, `window.CherryNative` 브리지(연락처 해시 · 상단 알림 · 화면 캡처 방지 · PIN 잠금) |
| `app/src/main/AndroidManifest.xml` | 앱 이름 `Cherry`, 런처 액티비티, `INTERNET` + `POST_NOTIFICATIONS` + `VIBRATE` + `READ_CONTACTS` 권한, `allowBackup=false`, 평문 통신 불허 |
| `supabase/schema.sql` | Supabase SQL Editor에서 1회 실행하는 DB 스키마(테이블·RLS·RPC, 여러 번 실행해도 안전) |
| `app/src/main/res/` | 버건디 테마·색·문자열, 적응형 벡터 아이콘 + PNG 런처 아이콘(48~192px) |
| `app/build.gradle` | `applicationId com.velvet.messenger`, `versionCode 2` / `1.1.0`, SDK 24~34, Java 17 |
| `settings.gradle`, `build.gradle`, `gradle.properties` | Gradle 8.9 + Android Gradle Plugin 8.7.3 (순수 Java, Kotlin 없음) |
| `.github/workflows/build-apk.yml` | push 시 `assembleDebug` → artifact `w-messenger-debug-apk` 업로드 |
| `tools/generate_icons.py` | PNG 런처 아이콘 재생성 스크립트 (Python + Pillow) |

## GitHub Actions로 빌드하기

1. 이 폴더의 내용을 GitHub 저장소 루트에 push한다.
2. **Actions** 탭 → `Build W Messenger Debug APK` 워크플로가 자동 실행된다(또는 `Run workflow`).
3. 완료되면 실행 화면 아래 **Artifacts**에서 `w-messenger-debug-apk`를 내려받는다.
4. 압축을 풀면 `app-debug.apk` — Android 폰에서 "출처를 알 수 없는 앱 설치"를 허용하고 설치한다.

## 직접 빌드하기

준비물: JDK 17, Android SDK(Platform 34, Build-Tools), Gradle 8.9.

```bash
# 이 폴더에서
gradle assembleDebug
# 결과물: app/build/outputs/apk/debug/app-debug.apk
```

debug 빌드는 Android 기본 debug 키로 서명되므로 별도 키 파일 없이 바로 설치됩니다.

## 앱 동작 요약

- **WebView 설정**: JavaScript, DOM Storage(localStorage/sessionStorage), Database 사용. 화면은 `WebViewAssetLoader`로 `https://appassets.androidplatform.net/assets/index.html`에서만 로드하며 파일 접근·content 접근·file URL 교차 접근을 모두 차단(`setAllowFileAccess/ContentAccess/FileAccessFromFileURLs/UniversalAccessFromFileURLs(false)`), 혼합 콘텐츠 불허. WebView 원격 디버깅은 debug 빌드에서만 허용.
- **뒤로가기**: 열린 시트 → 열린 채팅방 → WebView 히스토리 → 앱 종료 순서로 처리.
- **사진 첨부**: `<input type="file" accept="image/*">`를 누르면 `onShowFileChooser`가 시스템 파일 선택기(`ACTION_GET_CONTENT`, `image/*`)를 띄워 결과를 WebView에 돌려줍니다. 저장소 권한이 필요 없습니다(Android 7~15).
- **외부 링크**: `http/https/tel/mailto/sms`는 시스템 브라우저·전화·메일 앱으로 엽니다.
- **권한**: `INTERNET`(Supabase HTTPS 통신), `POST_NOTIFICATIONS`(Android 13+ 런타임 — 상단 알림), `VIBRATE`, `READ_CONTACTS`(런타임 요청 — '연락처 불러오기' 시에만). 연락처 전화번호는 휴대폰 안에서 한국 번호로 정규화한 뒤 **SHA-256 해시로만** 변환해 전송하며, 평문 번호는 서버로 전송·저장하지 않습니다. 평문(HTTP) 통신 불허(`usesCleartextTraffic="false"`), `allowBackup="false"`.
- **상단 알림**: `res/raw/`의 알림음 3종(`sound_velvet_pop.wav` · `sound_midnight_wine.wav` · `sound_cherry_voice.mp3`)으로 채널 3개(`cherry_msg_velvet_pop` · `cherry_msg_midnight_wine` · `cherry_msg_cherry_voice`, `IMPORTANCE_HIGH` + 진동)를 만들고 `window.CherryNative.notifyMessage(roomId, title, body, soundKey)`로 게시합니다. 알림을 탭하면 `open_room_id` extra로 해당 대화방을 엽니다. 알림이 꺼져 있거나 권한이 없으면 안전하게 무시합니다. 앱 실행·백그라운드에서는 즉시 작동하고, 완전 강제 종료 푸시는 추후 Firebase(FCM) 연동이 필요합니다.
- **보안 및 잠금**: 더보기 → 보안 및 잠금에서 ① 화면 캡처·미리보기 방지(`FLAG_SECURE`, `cherry_security` SharedPreferences 저장 · 시작 시 복원) ② 4자리 PIN 잠금(16바이트 랜덤 salt + SHA-256 해시 저장, `MessageDigest.isEqual` 상수시간 비교, 5회 오답 시 30초 쿨다운) ③ 지금 잠그기. `MainActivity.onResume`과 최초 진입 시 PIN이 있으면 잠금 화면 오버레이를 띄웁니다.
- **실시간 수신**: 로그인 상태에서 열린 방은 3초, 대화 목록은 6초 폴링. Android 앱에서는 백그라운드에서도 폴링을 유지해 상단 알림으로 알리고(웹 미리보기는 화면에 보일 때만), 새 메시지가 백그라운드이거나 보고 있지 않은 방에 오면 상단 알림을 게시합니다.
- **알림음**: 더보기 → 알림음에서 벨벳 팝 · 미드나잇 와인 · 체리! 보이스 · 무음 중 선택(탭하면 미리듣기 + `velvet.v1.sound` 저장). 새 메시지 수신 시 선택한 알림음 재생.
- **상태 바**: 버건디 `#6B1D2F`, 엣지투엣지 + 시스템 바/노치/키보드 인셋 안전 패딩.

## W Messenger 디자인

- **색**: 버건디 프라이머리 `#6B1D2F`, 딥 버건디 `#4E1321`, 로즈 그레이 배경 `#F5EFF0`, 황동 포인트 `#B6935B`
- **테마**: 액션 바 없는 라이트 테마(`Theme.WMessenger`), 상태 바 버건디 + 흰 아이콘
- **런처 아이콘**: 버건디 그라데이션 바탕 위 흰 말풍선 + 버건디 **W** 모노그램 + 황동 점
  - Android 8.0+: 적응형 아이콘 (`drawable/ic_launcher_background.xml`, `ic_launcher_foreground.xml`, `mipmap-anydpi-v26/`)
  - Android 7.x: PNG (`mipmap-{mdpi..xxxhdpi}/ic_launcher.png`, `ic_launcher_round.png` — 48/72/96/144/192px)

## Supabase 설정

1. Supabase Dashboard → SQL Editor → `supabase/schema.sql` 전체 붙여넣고 **Run** (여러 번 실행해도 안전).
2. Authentication → Sign In / Providers → Email: 무료 프로젝트는 확인 메일이 팀원 주소로만 발송되므로, 두 대의 폰으로 바로 테스트하려면 **Confirm email**을 끄는 것을 권장합니다(켜져 있어도 앱은 “확인 메일을 누른 뒤 로그인” 안내로 동작).
3. 프로젝트 URL과 publishable key는 `index.html`의 `CLOUD_CONFIG`에 들어 있습니다.

## 라이선스/출처

화면·디자인·문구는 창유 님의 W Messenger 데모(`apps/velvet-messenger/index.html`)를 그대로 담았습니다.
