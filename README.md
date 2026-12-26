# Cherry — Android WebView 앱 (v1.3.0)

정창유 님의 와인빛 메신저 **Cherry**를 실제 설치 가능한 Android `.apk`로 빌드하는 WebView 프로젝트입니다.
앱 화면은 `app/src/main/assets/index.html` 하나로 동작하며, 화면 안의 `CherryCloud` 모듈이 Supabase(서울 리전 프로젝트)와 직접 통신해 **회원가입 · 로그인 · 연락처 SHA-256 해시 친구 매칭 · 실시간 1:1 채팅 · 파일 전송 · 1:1 음성/영상통화 · 카톡/라인급 기본 메신저 기능**을 제공합니다.

> 이 폴더(`apps/velvet-android/`)의 **안을 그대로 저장소 루트**에 올리면 GitHub Actions가 바로 APK를 빌드합니다.
> (`.github/workflows/build-apk.yml`이 저장소 루트의 `.github/`에 있어야 Actions가 인식합니다.)

## 포함된 것

| 경로 | 역할 |
| --- | --- |
| `app/src/main/assets/index.html` | 앱 본체 (Cherry 화면 + `CherryCloud` Supabase 연동 / Realtime WebSocket / WebRTC 통화 코드 인라인) |
| `app/src/main/assets/sounds/` | 알림음 3종 — `velvet-pop.wav`(벨벳 팝), `midnight-wine.wav`(미드나잇 와인), `cherry-voice.mp3`(체리! 보이스) |
| `app/src/main/java/com/velvet/messenger/MainActivity.java` | WebView 보안 설정(WebViewAssetLoader 기반 HTTPS 자산 출처), 뒤로가기, 사진·일반 파일 첨부, 외부 링크, `window.CherryNative` 브리지(연락처 해시 · 상단 알림 · 화면 캡처 방지 · PIN 잠금 · 통화 오디오/스피커 · 파일 열기), WebView 미디어 권한(`onPermissionRequest`) |
| `app/src/main/AndroidManifest.xml` | 앱 이름 `Cherry`, 런처 액티비티, `INTERNET` + `POST_NOTIFICATIONS` + `VIBRATE` + `READ_CONTACTS` + `CAMERA` + `RECORD_AUDIO` + `MODIFY_AUDIO_MODE`, `allowBackup=false`, 평문 통신 불허 |
| `supabase/schema.sql` | Supabase SQL Editor에서 1회 실행하는 DB 스키마(테이블·RLS·RPC, 여러 번 실행해도 안전) |
| `app/src/main/res/` | 버건디 테마·색·문자열, 적응형 벡터 아이콘 + PNG 런처 아이콘(48~192px) |
| `app/build.gradle` | `applicationId com.velvet.messenger`, `versionCode 4` / `1.3.0`, SDK 24~34, Java 17 |
| `settings.gradle`, `build.gradle`, `gradle.properties` | Gradle 8.9 + Android Gradle Plugin 8.7.3 (순수 Java, Kotlin 없음) |
| `.github/workflows/build-apk.yml` | push 시 `assembleDebug` → artifact `cherry-debug-apk` 업로드 |
| `tools/generate_icons.py` | 최종 승인 로고(`tools/cherry-icon-approved.png`)로 PNG 런처 아이콘·적응형 전경 재생성 (Python + Pillow) |

## GitHub Actions로 빌드하기

1. 이 폴더의 내용을 GitHub 저장소 루트에 push한다.
2. **Actions** 탭 → `Build Cherry Debug APK` 워크플로가 자동 실행된다(또는 `Run workflow`).
3. 완료되면 실행 화면 아래 **Artifacts**에서 `cherry-debug-apk`를 내려받는다.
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

- **WebView 설정**: JavaScript, DOM Storage(localStorage/sessionStorage), Database 사용. 화면은 `WebViewAssetLoader`로 `https://appassets.androidplatform.net/assets/index.html`에서만 로드하며 파일 접근·content 접근·file URL 교차 접근을 모두 차단, 혼합 콘텐츠 불허. WebView 원격 디버깅은 debug 빌드에서만 허용.
- **뒤로가기**: 열린 시트 → 권한 온보딩 → 통화 → 열린 채팅방 → WebView 히스토리 → 앱 종료 순서로 처리.
- **최초 권한 온보딩(v1.2)**: 로그인 직후 최초 1회, 버건디 바텀시트로 `알림 권한` → `연락처 권한`을 순서대로 안내·요청합니다. "나중에 하기"를 누르면 건너뛰고, `더보기 › 권한 관리 · 알림 · 연락처`에서 언제든 다시 허용할 수 있습니다.
- **전화번호 자동 친구 추가 (기본 ON)**: `READ_CONTACTS`가 허용돼 있으면 로그인 직후·앱 실행 시 휴대폰 연락처를 기기 안에서 한국 번호로 정규화한 뒤 **SHA-256 해시로만** 변환해 `match_contact_hashes` RPC로 가입된 친구를 찾아 자동으로 친구 추가합니다(평문 번호는 서버로 전송·저장하지 않음).
- **파일 전송(v1.2)**: 입력창의 `📎` 버튼으로 사진뿐 아니라 PDF·문서·동영상·압축파일 등 모든 파일(최대 25MB)을 보낼 수 있습니다. Supabase Storage `chat-files` 버킷에 `{roomId}/{timestamp}_{name}`으로 업로드하고, 메시지 본문에는 `[CHERRY_FILE]{파일명·용량·MIME·경로}` JSON만 저장합니다(DB 스키마 변경 없음). 말풍선 안 파일 카드의 다운로드 버튼을 누르면 서명 URL(1시간)을 받아 `CherryNative.openFile` → 시스템 다운로드/열기(ACTION_VIEW)로 넘깁니다.
- **사진 전송**: 기존대로 경량 JPEG로 리사이징(최대 900px, ~520KB 이하)한 뒤 `chat-files`에 업로드하고 `[CHERRY_IMG]{경로·용량}` 메타만 메시지에 저장해 페이로드를 가볍게 유지합니다. 오래된 인라인 dataURL 메시지도 그대로 표시됩니다.
- **1:1 음성·영상통화(v1.2)**: 채팅방 상단의 `📞`·`📹` 버튼으로 1:1 대화에서 바로 통화합니다. WebRTC `RTCPeerConnection` + 공개 STUN(`stun.l.google.com:19302`) + Supabase Realtime Broadcast 채널 `cherry_call:{roomId}`로 invite/accept/offer/answer/ICE/hangup만 교환하며 별도 유료 서버가 필요 없습니다. 통화 오버레이(발신 중 · 전화가 왔어요(벨/수락/거절) · 연결 중 · 통화 중 타이머, 음소거 · 카메라 끄기 · 스피커 · 종료, 로컬 PIP/원격 영상)를 제공하고 `CherryNative.setCallAudio`로 통화 오디오 모드·스피커폰을 전환합니다. 동일 네트워크/일반 망은 P2P 무료 통화로 작동하며, 일부 제한된 모바일 망(대칭형 NAT)에서는 추후 TURN/LiveKit 연동이 필요합니다.
- **WebView 미디어 권한**: `onPermissionRequest`는 앱 내부 출처(`https://appassets.androidplatform.net`)의 `RECORD_AUDIO` / `CAMERA` 요청만 Android 런타임 권한을 확인·요청한 뒤 허용하고, 외부 출처·기타 리소스는 항상 거부합니다.
- **실시간 송수신 최적화(v1.2)**: Supabase Realtime WebSocket 한 연결(RT)로 `cherry_msg:{roomId}` 토픽을 구독해 새 메시지를 Broadcast(`new_message`)로 즉시 푸시하고, 상대 화면은 0.1~0.3초 안에 말풍선을 추가합니다(중복 ID 방지). 보내는 쪽은 누르는 즉시 임시 말풍선을 표시하고 서버 응답의 id로 교체하며(전체 200건 재조회 제거), 실패한 말풍선에만 빨간 `재전송` 버튼이 붙습니다. HTTP 폴링은 안전망으로만 유지합니다(열린 방 1.2초 증분 조회 `created_at=gte.{마지막}` · 대화 목록 3초).
- **상단 알림**: `res/raw/`의 알림음 3종으로 채널 3개(`IMPORTANCE_HIGH` + 진동)를 만들고 `window.CherryNative.notifyMessage(roomId, title, body, soundKey)`로 게시합니다. Broadcast로 받은 새 메시지도 백그라운드이거나 다른 방을 보고 있으면 즉시 알림을 띄웁니다. 알림을 탭하면 `open_room_id` extra로 해당 대화방을 엽니다. 앱 실행·백그라운드에서는 즉시 작동하고, 완전 강제 종료 푸시는 추후 Firebase(FCM) 연동이 필요합니다. (`v1.3`: 상태 바 `ic_stat_cherry`를 최종 승인 로고의 말풍선+쌍체리 흰색 실루엣 벡터로 교체, 알림창 펼침용 컬러 `setLargeIcon(cherry_icon_full)` + 딥 체리-레드 `setColor(0xFF8F1032)` 적용)
- **최종 로고 교체(v1.3)**: `downloads/cherry-icon-approved.png`(딥 체리-레드 배경 + 크림 말풍선 + 미니멀 쌍체리)를 모든 런처 아이콘(`mipmap-*` 48~192px, 적응형 `drawable-nodpi/cherry_icon_full.png`)·헤더/로그인/잠금 화면 로고(base64 인라인)에 전면 반영했습니다.
- **말풍선 길게 누르기(500ms) · 우클릭 메뉴(v1.3)**: 말풍선을 길게 누르거나 우클릭하면 버건디 팝업 시트가 열립니다. 공감 리액션 5종(`❤️ 😂 👍 😲 😢`, Realtime Broadcast `reaction` + 말풍선 아래 집계 배지), 답장(입력창 위 미리보기 바 → 본문은 `[CHERRY_REPLY]{replyToId,replyAuthor,replyPreview,text}`로 DB 스키마 변경 없이 호환), 복사, 삭제(내 메시지 → `DELETE /rest/v1/messages?id=eq.{id}` + Broadcast `delete_message` + 즉시 `삭제된 메시지예요` 교체), 공지 고정을 지원합니다.
- **채팅방 검색 점프 · 공지 고정(v1.3)**: 채팅방 헤더 `🔍` 검색 바에서 키워드 하이라이트, `1 / N건` 건수, 이전/다음 결과 점프(현재 결과 강조)를 제공합니다. 말풍선 메뉴의 `공지 고정`은 방 상단 1줄 배너로 고정되며 접기/펼치기·해제가 가능하고 Broadcast `notice`로 동기화 + 방별 localStorage에 영속 저장됩니다.
- **입력 중 표시(v1.3)**: 입력창에 입력하면 기존 Realtime 채널 `cherry_msg:{roomId}`로 `{type:'typing', room_id, user_id, name}`을 보내고(1.4초 스로틀), 상대방 채팅방 헤더 부제에 `OO 님이 입력 중…`이 3초간 표시됩니다.
- **친구 관리 · 계정 탈퇴(v1.3)**: 친구 항목의 `⋮` 또는 길게 누르기로 즐겨찾기(친구 탭 상단 고정 섹션)·숨김(숨긴 친구에서 복원)·차단(메시지 알림/읽지 않음/통화 초대 차단, 차단한 친구에서 해제)·신고(사유 선택 → 로컬 접수 기록 + 안내 시트)를 제공합니다. 더보기 › 계정의 `계정 탈퇴`는 2단계 확인(`탈퇴` 직접 입력) 후 로컬 데이터를 모두 지우고 서버 프로필 삭제·로그아웃을 시도합니다.
- **대화방 관리(v1.3)**: 대화 목록 `⋮`/길게 누르기와 채팅방 헤더 `⋮`에서 상단 고정 · 알림 끄기/켜기 · 모두 읽음 · 나가기(`room_members` 본인 행 DELETE) · 단체방 친구 초대(3명 이상 단체방 생성/추가) · 방 이름 변경(단체방)을 지원합니다. 고정/알림 설정은 방별 localStorage에 저장됩니다.
- **보안 및 잠금**: 더보기 → 보안 및 잠금에서 ① 화면 캡처·미리보기 방지(`FLAG_SECURE`) ② 4자리 PIN 잠금(16바이트 랜덤 salt + SHA-256 해시, 5회 오답 시 30초 쿨다운) ③ 지금 잠그기.
- **알림음**: 더보기 → 알림음에서 벨벳 팝 · 미드나잇 와인 · 체리! 보이스 · 무음 중 선택.
- **상태 바**: 버건디 `#6B1D2F`, 엣지투엣지 + 시스템 바/노치/키보드 인셋 안전 패딩.

## W Messenger 디자인

- **색**: 버건디 프라이머리 `#6B1D2F`, 딥 버건디 `#4E1321`, 로즈 그레이 배경 `#F5EFF0`, 황동 포인트 `#B6935B`
- **테마**: 액션 바 없는 라이트 테마(`Theme.WMessenger`), 상태 바 버건디 + 흰 아이콘
- **런처 아이콘**: 최종 승인 로고(딥 체리-레드 배경 + 크림 말풍선 + 미니멀 쌍체리) — 적응형 아이콘 + PNG 48~192px

## Supabase 설정

1. Supabase Dashboard → SQL Editor → `supabase/schema.sql` 전체 붙여넣고 **Run** (여러 번 실행해도 안전). v1.3의 메시지 삭제 · 대화방 나가기/이름 변경 · 단체방 생성/초대 · 계정 탈퇴 기능을 쓰려면 v1.3 섹션이 포함된 `schema.sql`을 다시 실행해 주세요.
2. Storage → 버킷 **`chat-files`**(비공개) 생성 + 로그인 사용자 업로드/조회 RLS 정책, 파일당 최대 25MB.
3. Realtime은 공개 Broadcast 채널(`cherry_msg:{roomId}`, `cherry_call:{roomId}`)을 publishable key로 바로 사용하므로 추가 스키마가 필요 없습니다.
4. Authentication → Sign In / Providers → Email: 두 대의 폰으로 바로 테스트하려면 **Confirm email**을 끄는 것을 권장합니다.
5. 프로젝트 URL과 publishable key는 `index.html`의 `CLOUD_CONFIG`에 들어 있습니다.

## 라이선스/출처

화면·디자인·문구는 창유 님의 W Messenger 데모(`apps/velvet-messenger/index.html`)를 그대로 담았습니다.
