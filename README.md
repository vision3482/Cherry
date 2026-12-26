# W Messenger — Android WebView 앱

정창유 님의 와인빛 메신저 **W Messenger**를 실제 설치 가능한 Android `.apk`로 빌드하는 WebView 프로젝트입니다.
앱 화면은 `app/src/main/assets/index.html` 하나로 동작하며(오프라인, 인터넷 권한 없음), 나머지는 그 화면을 감싸는 얇은 Android 껍데기입니다.

> 이 폴더(`apps/velvet-android/`)의 **안을 그대로 저장소 루트**에 올리면 GitHub Actions가 바로 APK를 빌드합니다.
> (`.github/workflows/build-apk.yml`이 저장소 루트의 `.github/`에 있어야 Actions가 인식합니다.)

## 포함된 것

| 경로 | 역할 |
| --- | --- |
| `app/src/main/assets/index.html` | 앱 본체 (W Messenger 화면 전체, `apps/velvet-messenger/index.html` 최신 복사본) |
| `app/src/main/java/com/velvet/messenger/MainActivity.java` | WebView 설정, 뒤로가기, 사진 첨부, 외부 링크 처리 |
| `app/src/main/AndroidManifest.xml` | 앱 이름 `W Messenger`, 런처 액티비티, 권한 없음, 평문 통신 불허 |
| `app/src/main/res/` | 버건디 테마·색·문자열, 적응형 벡터 아이콘 + PNG 런처 아이콘(48~192px) |
| `app/build.gradle` | `applicationId com.velvet.messenger`, `versionCode 1` / `1.0.0`, SDK 24~34, Java 17 |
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

- **WebView 설정**: JavaScript, DOM Storage(localStorage/sessionStorage), Database 사용. 로컬 `file:///android_asset/index.html`만 로드하고 파일 시스템 접근은 차단(`setAllowFileAccess(false)`).
- **뒤로가기**: 열린 시트 → 열린 채팅방 → WebView 히스토리 → 앱 종료 순서로 처리.
- **사진 첨부**: `<input type="file" accept="image/*">`를 누르면 `onShowFileChooser`가 시스템 파일 선택기(`ACTION_GET_CONTENT`, `image/*`)를 띄워 결과를 WebView에 돌려줍니다. 저장소 권한이 필요 없습니다(Android 7~15).
- **외부 링크**: `http/https/tel/mailto/sms`는 시스템 브라우저·전화·메일 앱으로 엽니다.
- **권한**: 인터넷·저장소·연락처 등 어떤 위험 권한도 요청하지 않습니다. 평문(HTTP) 통신 불허(`usesCleartextTraffic="false"`).
- **상태 바**: 버건디 `#6B1D2F`, 엣지투엣지 + 시스템 바/노치/키보드 인셋 안전 패딩.

## W Messenger 디자인

- **색**: 버건디 프라이머리 `#6B1D2F`, 딥 버건디 `#4E1321`, 로즈 그레이 배경 `#F5EFF0`, 황동 포인트 `#B6935B`
- **테마**: 액션 바 없는 라이트 테마(`Theme.WMessenger`), 상태 바 버건디 + 흰 아이콘
- **런처 아이콘**: 버건디 그라데이션 바탕 위 흰 말풍선 + 버건디 **W** 모노그램 + 황동 점
  - Android 8.0+: 적응형 아이콘 (`drawable/ic_launcher_background.xml`, `ic_launcher_foreground.xml`, `mipmap-anydpi-v26/`)
  - Android 7.x: PNG (`mipmap-{mdpi..xxxhdpi}/ic_launcher.png`, `ic_launcher_round.png` — 48/72/96/144/192px)

## 라이선스/출처

화면·디자인·문구는 창유 님의 W Messenger 데모(`apps/velvet-messenger/index.html`)를 그대로 담았습니다.
