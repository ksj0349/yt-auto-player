# 📱 유튜브 카 플레이어 (yt-auto-player)

![Build APK](https://github.com/ksj0349/yt-auto-player/actions/workflows/build-apk.yml/badge.svg)

`m.youtube.com`을 그대로 띄우는 안드로이드 웹뷰 플레이어입니다. 폰에서 유튜브를 보면서
댓글과 라이브 채팅을 오른쪽 패널로 함께 볼 수 있고, Android Auto용 Car App Service도
포함되어 있습니다.

> 이 프로젝트는 처음부터 새로 작성한 Kotlin 앱입니다. 다른 앱의 APK를 디컴파일하거나
> 라이선스를 우회한 코드를 쓰지 않았습니다.

## 기능

- **유튜브 웹뷰 플레이어** — `m.youtube.com` 로드, JavaScript·DOM Storage·자동 재생 허용,
  영상 전체 화면 지원(`WebChromeClient` custom view)
- **상단 미니 컨트롤 바** — 뒤로, 홈, 새로고침, 재생/일시정지, 댓글, 라이브 채팅, 더보기(⋮)
- **라이브 채팅 패널** — 현재 영상 ID를 뽑아 `https://www.youtube.com/live_chat?is_popout=1&v=<ID>`를
  보조 웹뷰로 슬라이드 패널에 표시
- **댓글 패널** — 같은 영상의 데스크톱 시청 페이지를 보조 웹뷰로 열고 플레이어를 숨긴 뒤
  댓글 영역으로 스크롤. 더보기 메뉴의 "이 페이지에서 댓글로 이동"으로 모바일 페이지에서도 이동 가능
- **모바일/데스크톱 UA 전환** — 더보기 메뉴에서 즉시 전환하고 새로고침
- **Android Auto** — `automotive_app_desc.xml`, `YouTubeCarService`(Car App Library)로
  차량 화면에 안내/제어 템플릿 제공

## 로그인 유지 (v1.0.1)

앱을 다시 열 때마다 유튜브 로그인이 풀리던 원인과 수정 내용입니다.

- **서드파티 쿠키 차단** — 웹뷰는 API 21부터 서드파티 쿠키를 기본으로 막습니다. 구글 로그인은
  `accounts.google.com` 과 `youtube.com` 이 서로의 쿠키를 확인해야 성립하므로, 이 설정이 없으면
  로그인을 마쳐도 다음 실행에서 로그아웃 상태로 보입니다. `CookieManager.setAcceptCookie(true)` 와
  두 웹뷰(본문·댓글/채팅 패널) 모두에 `setAcceptThirdPartyCookies(webView, true)` 를 적용했습니다.
- **쿠키 flush 누락** — 웹뷰는 쿠키를 백그라운드에서 늦게 디스크에 씁니다. `onPageFinished`, `onPause`,
  `onStop`, `onDestroy`(destroy 직전·직후)에서 `CookieManager.flush()` 를 불러 세션을 남깁니다.
  기존 `onDestroy` 는 `about:blank` 로드를 건 뒤 곧바로 `destroy()` 해 기록 중인 쿠키를 버릴 수 있었습니다.
- **저장소 설정** — 두 웹뷰에 `domStorageEnabled`, `databaseEnabled`, `saveFormData` 를 켜고
  `cacheMode = LOAD_DEFAULT` 를 유지합니다(쿠키·로컬 스토리지를 지우는 코드는 없습니다).
- **UA 문자열** — `Chrome/121` 고정 UA 대신 웹뷰 기본 UA(실제 Chrome 버전, `wv` 토큰만 제거)를 씁니다.
  구글 로그인은 오래된 브라우저 문자열을 신뢰하지 않아 세션을 다시 요구할 수 있습니다. 데스크톱 UA도
  같은 버전 번호로 만들어 댓글·채팅 패널 레이아웃은 그대로 유지됩니다.

## 서명 키 고정 (업데이트 설치)

GitHub Actions 러너의 디버그 키는 실행마다 새로 만들어졌고, 그래서 빌드할 때마다 APK 서명이 달라져
이전에 설치한 앱 위에 덮어 설치할 수 없었습니다(설치 실패: `INSTALL_FAILED_UPDATE_INCOMPATIBLE`).
`keystore/ci-debug.p12`(비밀번호·별칭 모두 `android`)를 저장소에 두고 `debug` 빌드가 이 키로 서명합니다.
지문(SHA-256): `63:B3:C5:EA:E5:93:6C:69:79:36:07:4B:76:27:38:C5:E7:C6:6D:72:BA:55:70:9F:7B:BB:82:35:52:2C:D5:AA`

- 테스트용 키이며 스토어 배포에는 쓰지 않습니다(공개 저장소에 올라가 있으므로 신뢰 기반도 아닙니다).
- 이 고정 키가 생기기 전 빌드(2026-12-14 배포본)는 다른 키로 서명되어, **그 앱 위에는 한 번만**
  덮어 설치할 수 없습니다. 한 번 삭제 후 v1.0.1을 설치하면, 이후 업데이트는 그대로 덮어 설치됩니다.

## Android Auto 크래시 수정 (v1.0.2)

차량에서 앱을 열면 "치명적인 오류로 실행할 수 없습니다"와 함께 꺼지던 문제를 고쳤습니다.

- **원인** — `ListTemplate`의 `ActionStrip`에 글자(title) 버튼 두 개("플레이어 열기", "홈")를
  넣었습니다. Car App Library 계약상 `ActionStrip`은 액션 최대 2개, 그중 `setTitle(...)`을 가진
  액션은 최대 1개까지만 허용되고 나머지는 아이콘 전용(`setIcon(...)`, 제목 없음)이어야 합니다.
- **수정** — "홈" 액션에서 제목을 빼고 `ic_home` 벡터 아이콘(`CarIcon`)만 쓰는 아이콘 전용 버튼으로
  바꿨습니다.
- **방어** — `onGetTemplate()`에서 템플릿 검증 예외가 나면 세션이 죽지 않도록 `MessageTemplate`
  폴백 화면을 돌려줍니다.
- `versionCode 3` · `versionName 1.0.2`. 서명은 v1.0.1과 같은 `keystore/ci-debug.p12`라 그대로 덮어 설치됩니다.

## v1.0.2 템플릿 화면 복귀 (v1.1.1)

v1.1.0(Android 15+ 주차 앱 경로, `appCategory="video"` + `CAR_LAUNCHER`)은 차량 Android Auto
런처에 아예 뜨지 않아, v1.0.2의 Car App Library 템플릿 화면 선언으로 되돌렸습니다.

- 코드·매니페스트·문서는 v1.0.2와 같고, 이미 설치된 v1.1.0(`versionCode 4`) 위에
  삭제 없이 덮어 설치할 수 있도록 `versionCode 5` · `versionName 1.1.1`만 올렸습니다.
- `YouTubeCarService`(`androidx.car.app.CarAppService`, 카테고리 `IOT`)와
  `com.google.android.gms.car.application` 메타데이터가 복원되었습니다.
  `appCategory="video"` 와 `CAR_LAUNCHER` 카테고리는 제거되었습니다.

## Android Auto 내비게이션 Surface 웹뷰 (v1.2.0)

`v1.1.1`의 목록(`ListTemplate`) 안내 화면을, 차량 화면에 유튜브 웹뷰를 직접 띄우는
`NavigationTemplate` + `SurfaceCallback` + `VirtualDisplay` + `Presentation` + `WebView` 구조로 바꿨습니다.

- **매니페스트** — `androidx.car.app.ACCESS_SURFACE`, `androidx.car.app.NAVIGATION_TEMPLATES` 권한을
  추가하고 `YouTubeCarService` 카테고리를 `androidx.car.app.category.NAVIGATION`으로 바꿨습니다.
  `SurfaceCallback.onClick`을 쓰기 위해 `androidx.car.app.minCarApiLevel`을 `5`로 올렸습니다.
  `res/xml/automotive_app_desc.xml`의 `<uses name="template" />`는 그대로입니다.
- **CarWebScreen** (`CarSession.kt`) — `SurfaceCallback`을 등록하고, `NavigationTemplate`의
  `ActionStrip`에 뒤로·홈·새로고침 아이콘 버튼 3개를 둡니다(액션 4개 이하·기본 액션 1개 이하 제약 준수).
  - `onSurfaceAvailable`에서 `VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | VIRTUAL_DISPLAY_FLAG_PRESENTATION`
    가상 디스플레이를 만들고 그 위에 `CarWebPresentation`을 띄웁니다.
  - `onVisibleAreaChanged` / `onStableAreaChanged`의 안전 영역을 웹뷰 패딩으로 반영합니다.
  - `onSurfaceDestroyed`에서 Presentation·WebView·VirtualDisplay·Surface를 안전하게 해제합니다.
  - `onClick(x, y)`은 `ACTION_DOWN`/`ACTION_UP` `MotionEvent`로, `onScroll(dx, dy)`는
    `WebView.scrollBy`(`canScrollVertically` 확인)로 웹뷰에 전달합니다.
  - `AudioManager` 오디오 포커스(API 26+ `AudioFocusRequest`)를 요청하고, 상실 시 영상을 일시정지하며
    화면 파괴 시 해제합니다.
  - `onGetTemplate()`·`createPresentation()`의 `RuntimeException`은 원인을 담은 `MessageTemplate`
    폴백(다시 시도 버튼)으로 보여 줍니다.
- **CarWebPresentation** (`CarWebPresentation.kt`) — `m.youtube.com`을 띄우는 웹뷰.
  폰 `PlayerActivity`와 같은 로그인 유지 설정(서드파티 쿠키 허용, `CookieManager.flush()`
  (`onPageFinished`·`onStop`·해제 시), 웹뷰 기본 UA에서 `wv` 표시만 뗀 모바일 UA)을 쓰고,
  `mediaPlaybackRequiresUserGesture = false`, `MIXED_CONTENT_ALWAYS_ALLOW`, 하드웨어 가속,
  `WebChromeClient`(전체 화면·권한)를 설정합니다.
- `versionCode 6` · `versionName 1.2.0`. 서명은 기존 `keystore/ci-debug.p12` 그대로라 덮어 설치됩니다.
- 실차 확인 포인트와 한계
  - 사이드로딩 앱은 최신 Android Auto 런처에 안 보일 수 있습니다(별도 인스톨러가 필요할 수 있음).
  - 갤럭시(One UI)에서는 가상 디스플레이의 웹뷰 영상이 검게 나올 수 있습니다.
  - Android Auto 정책상 주행 중 영상 표시는 금지됩니다. **정차·주차 중에만** 사용하세요.
  - 문제가 생기면 `app-debug-v1.1.1-backup.apk`로 되돌리거나 커밋을 `git revert`하면 됩니다.

## 풀블리드 + 오버레이 아이콘 바 (v1.3.0)

v1.2.0의 차량 화면에서 상단 `ActionStrip`(←·🏠·↻)이 영상 영역을 줄이고 위·좌·우에 검은 여백이 크게 생기던 문제를 고쳤습니다.

- **원인** — v1.2.0은 `onVisibleAreaChanged`/`onStableAreaChanged`의 사각형을 교집합해 루트 `FrameLayout`에
  패딩으로 넣었습니다. `stableArea`는 액션 스트립이 숨겨져 있어도 늘 작은 사각형으로 남기 때문에,
  Android Auto가 스트립을 숨겨도 웹뷰가 커지지 않았습니다.
- **풀블리드** — 이제 웹뷰는 Surface 전체(`MATCH_PARENT × MATCH_PARENT`)를 채우고, 하단 작업표시줄이
  가리는 높이만 `setBottomInset`으로 아래쪽 패딩합니다(상단·좌우 패딩 없음).
- **호스트 ActionStrip 최소화** — `androidx.car.app:app:1.4.0`의 `NavigationTemplate.Builder.build()`는
  actionStrip이 없으면 `IllegalStateException("Action strip for this template must be set")`,
  `ActionStrip.Builder.build()`는 액션이 없으면 `IllegalStateException`을 던지므로 `setActionStrip`을
  뺄 수 없습니다. 그래서 표준 `Action.PAN` 1개만 남겼습니다(터치스크린에서는 PAN 버튼이 표시되지 않고,
  Android Auto는 10초 무입력 시 스트립을 숨깁니다).
- **터치 콜백** — `onClick`/`onScroll` 같은 Surface 상호작용 콜백은 map action strip에 `Action.PAN`이 있어야
  전달되므로 `setMapActionStrip(ActionStrip(PAN))`을 추가했습니다(터치스크린에서는 표시되지 않음).
- **오버레이 아이콘 바** (`CarWebPresentation`) — 루트 `FrameLayout` 위에 반투명 다크 원형 버튼 3개
  (← 뒤로, 🏠 홈, ↻ 새로고침, 지름 60dp)를 상단 중앙에 겹쳐 올립니다. 웹뷰 크기는 줄지 않습니다.
  - 처음 열리거나 나타난 뒤 4초가 지나면 250ms 페이드아웃 후 `View.GONE`.
  - 오버레이가 숨겨진 상태에서 화면을 터치하면 오버레이만 다시 보여 주고(첫 탭은 웹뷰로 넘기지 않아 영상
    오클릭을 막음), 오버레이가 보이는 상태에서는 버튼 히트 영역(±6dp 여유)이면 뒤로/홈/새로고침을 실행,
    버튼 바깥이면 웹뷰로 탭을 전달하고 4초 타이머를 다시 시작합니다.
  - 전체 화면 HTML5 영상은 오버레이 아래에 삽입해 아이콘이 가려지지 않게 했습니다.
- `versionCode 7` · `versionName 1.3.0`. 서명은 기존 `keystore/ci-debug.p12` 그대로라 덮어 설치됩니다.
- 문제가 생기면 `app-debug-v1.2.0-backup.apk`로 되돌리면 됩니다.

## 분할화면 모드 전환 (v1.4.0)

Coolwalk 분할화면에서 네이버지도·티맵 옆에 나란히 뜨게 하기 위해 **차량 화면 모드**를 추가했습니다.

- **두 개의 CarAppService, 한 번에 하나만 활성화** — 카테고리는 매니페스트 선언이라 런타임에 바꿀 수 없어,
  서비스를 두 개 선언하고 `PackageManager.setComponentEnabledSetting(..., DONT_KILL_APP)`으로
  항상 정확히 하나만 켭니다.
  - `YouTubeWeatherCarService` — `androidx.car.app.category.WEATHER`, **기본 활성**. 내비게이션 슬롯을
    네이버지도·티맵 등에 남겨 두고 분할화면에 함께 표시됩니다. 매니페스트 `minCarApiLevel=7`.
  - `YouTubeCarService` — `androidx.car.app.category.NAVIGATION`, **기본 비활성**. 기존 v1.3.0 전체화면.
- **구조 공유** — `YouTubeWeatherCarService`는 `YouTubeCarService`를 상속해 같은 `CarSession` /
  `CarWebScreen` / `CarWebPresentation`(NavigationTemplate + SurfaceCallback + VirtualDisplay + WebView +
  4초 자동 숨김 오버레이)을 그대로 씁니다. `NAVIGATION_TEMPLATES`·`ACCESS_SURFACE` 권한만 쓰고
  `MAP_TEMPLATES`는 넣지 않습니다.
- **별도 `minCarApiLevel`** — WEATHER 카테고리는 car-app 1.4.0에서 API 레벨 7부터 인식됩니다.
  라이브러리가 읽는 앱 전역 값(`<application>`)은 호환성을 위해 5를 유지하고(API 5~6 호스트에서도
  NAVIGATION 전체 모드가 바인딩됨), WEATHER 서비스 선언에는 7을 적었습니다.
- **폰 UI** (`MainActivity`) — 시작 화면의 ‘차량 화면 모드’ 카드에서 라디오로 고릅니다.
  `분할 모드 (WEATHER · 기본)` / `전체 모드 (NAVIGATION)`. 바꾸면 토스트로
  “차량(Android Auto)을 다시 연결하면 적용됩니다.”를 보여 줍니다. 앱을 열 때마다 저장된 모드와
  컴포넌트 상태를 `CarCategory.sync()`로 맞춥니다.
- `versionCode 8` · `versionName 1.4.0`. 서명은 기존 `keystore/ci-debug.p12` 그대로입니다.
- 문제가 생기면 `app-debug-v1.3.0-backup.apk`로 되돌리면 됩니다.

## 웹뷰 회색 화면 수정 (v1.4.1)

v1.4.0 Coolwalk 분할(WEATHER) 화면에서 오버레이 버튼(← · 🏠 · ↻)은 뜨는데 웹뷰 영역만 회색
스켈레톤 화면으로 멈추던 문제를 고쳤습니다. 분할 화면 배치·터치 콜백은 정상이었으므로,
WebView 의 타이머/렌더링과 Surface 재사용을 보강했습니다.

- **WebView 타이머·라이프사이클 보장** — `pauseTimers()` 는 프로세스 전역이라 다른 화면/웹뷰 때문에
  타이머가 멈춰 있을 수 있습니다. `setupWebView` 직후와 `Presentation.onStart()`, `ensureActive()`
  에서 매번 `wv.onResume()` + `wv.resumeTimers()` 를 호출합니다.
- **프레임 갱신** — `onPageFinished` 와 `onProgressChanged(>= 80)` 에서 `wv.postInvalidate()` 로
  가상 디스플레이 프레임 갱신을 보장합니다.
- **강제 다크 보정 제거 + 하드웨어 레이어** — `WebSettingsCompat.setAlgorithmicDarkeningAllowed`
  를 제거했습니다(유튜브 모바일이 이미 자체 다크 모드를 쓰고, 강제 다크닝이 밝은 로딩 스켈레톤을
  회색 덩어리로 왜곡할 수 있음). `wv.setBackgroundColor(Color.BLACK)` 유지 +
  `wv.setLayerType(View.LAYER_TYPE_HARDWARE, null)` 명시.
- **렌더러 복구** — `onRenderProcessGone` 에서 기존 WebView 를 정리(`removeView`·`destroy`)하고
  새 WebView 로 다시 만듭니다. 다른 WebView 의 콜백이면 정리만 하고 `true` 를 돌려줍니다.
- **상태 배지** — 메인 프레임 `onReceivedError` / `onReceivedHttpError(>= 400)`, 또는
  `onPageFinished` 후 10초(초기 로드는 15초) 안에 `progress < 100` 이면 화면 중앙에 작고 반투명한
  배지로 `오류 코드·HTTP 상태·URL·progress` 와 “탭하여 다시 시도”를 보여 줍니다. 배지를 탭하면
  다시 불러오고, `progress >= 100` 으로 정상 로드되면 스스로 사라집니다.
- **새로고침(↻)** — `wv.stopLoading()` → `loadUrl(wv.url ?: startUrl)` 로 다시 불러오며
  `onResume()`·`resumeTimers()` 를 함께 호출합니다. 로드 중에는 “다시 불러오는 중…” 배지를 띄웠다가
  완료되면 숨깁니다.
- **Surface 재사용 (`CarSession`)** — `onSurfaceAvailable` 에서 크기·dpi 가 그대로이고 Surface
  인스턴스만 바뀐 경우(분할화면 전환 등) `virtualDisplay.setSurface(surface)` 로 출력 Surface 만
  갈아 끼우고 WebView 는 다시 만들지 않습니다. `onSurfaceAvailable` / `onVisibleAreaChanged` /
  `onStableAreaChanged` 때 `presentation?.ensureActive()` 로 렌더링을 유지합니다.
- `versionCode 9` · `versionName 1.4.1`. 서명은 기존 `keystore/ci-debug.p12` 그대로입니다.
- 문제가 생기면 `app-debug-v1.4.0-backup.apk`로 되돌리면 됩니다.

## 백그라운드 재생·무리프레쉬 이어보기 (v1.5.0)

차량에서 재생 중 네이버지도로 목적지를 찍거나 앱서랍·후방카메라로 잠시 전환하면 소리가 멈추고
다시 열면 `m.youtube.com` 이 처음부터 리프레쉬되던 문제를 고쳤습니다. 이제 **오디오는 백그라운드에서
계속 재생되고, 차량 화면에 돌아오면 보던 시점 그대로 즉시 이어서** 나옵니다.

- **원인** — `CarWebScreen` 의 `ON_STOP` 에서 `abandonAudioFocus()` + `pauseVideo()` 를 불렀고,
  `onSurfaceDestroyed`(및 `ON_DESTROY`)에서 `CarWebPresentation`·`WebView` 를 완전히 파괴했습니다.
- **`CarWebHolder` (프로세스 싱글턴)** — VirtualDisplay·Presentation·WebView 를 `CarWebScreen` 의
  생명주기와 분리해 계속 살려 둡니다.
  - `onSurfaceDestroyed`: `virtualDisplay.setSurface(null)` 로 차량 Surface 만 분리합니다.
    Presentation·WebView 를 파괴하지 않고 `pauseVideo()` 도 부르지 않습니다.
  - `onSurfaceAvailable`: 살아 있는 VirtualDisplay 가 있으면 크기가 같을 때는 `setSurface(surface)`,
    바뀌었을 때는 `virtualDisplay.resize(w, h, dpi)` 후 `setSurface(surface)` 만 합니다.
    WebView 는 다시 만들지 않고 `ensureActive()`·`applySafeArea()` 로 즉시 이어 그립니다.
  - 최초 생성이거나 이전 VirtualDisplay 가 완전히 사라진 경우에만 새로 만듭니다.
- **`CarPlaybackService` (포그라운드 서비스, `foregroundServiceType="mediaPlayback"`)** —
  - 저중요도·무음 알림(“유튜브 백그라운드 재생 중”)과 **“종료” 버튼**을 띄웁니다. 종료 버튼을 누르면
    `CarWebHolder.releaseAll()` 로 WebView·VirtualDisplay·Presentation·오디오 포커스·서비스를 모두 정리합니다.
  - 오디오 포커스: `USAGE_MEDIA` / `CONTENT_TYPE_MOVIE`, `setWillPauseWhenDucked(false)`.
    `LOSS_TRANSIENT_CAN_DUCK`(내비 안내 음성)은 멈추지 않고 유지, `LOSS_TRANSIENT`(전화 수신)는
    일시정지 후 `AUDIOFOCUS_GAIN` 에서 이어 재생, `LOSS`(다른 음악 앱)는 일시정지합니다.
  - `ON_STOP`·`onSurfaceDestroyed` 에서는 오디오 포커스를 버리지 않고 영상을 일시정지하지 않습니다.
  - 매니페스트 권한: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `POST_NOTIFICATIONS`,
    `WAKE_LOCK`. Android 13+ 알림 권한은 앱 시작 시 요청하며 거부돼도 크래시 없이 동작합니다.
- **유튜브 모바일 백그라운드 방지 JS (`CarWebPresentation`)** — `document.hidden`·`visibilityState`
  (및 webkit 변형)를 항상 ‘보이는 상태’로 고정하고 `visibilitychange` 이벤트를 억제해 웹뷰가
  숨김 상태로 판단해 스스로 일시정지하지 않게 방어합니다(페이지마다 한 번만, `window.__ytapVis`).
  오디오 포커스가 돌아오면 `resumeVideo()` 로 일시정지된 영상을 이어 재생합니다.
- **완전 종료 경로** — (1) 알림의 **“종료”** 버튼, (2) 폰 앱(`MainActivity`)에 백그라운드 재생 중일
  때만 보이는 **“백그라운드 재생 중지”** 카드, (3) 차량 오버레이 뒤로가기로 히스토리 끝까지 나온 경우
  (의도적 종료 → 화면 `finish()` + 정리). 다른 앱 전환·앱서랍·후방카메라·세션 종료는 종료로
  취급하지 않습니다.
- `versionCode 10` · `versionName 1.5.0`. 서명은 기존 `keystore/ci-debug.p12` 그대로입니다.
- 문제가 생기면 `app-debug-v1.4.1-backup.apk`로 되돌리면 됩니다.

## 프로젝트 구조

```
yt-auto-player/
├─ settings.gradle.kts / build.gradle.kts / gradle.properties
├─ app/
│  ├─ build.gradle.kts
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/ksj/ytautoplayer/
│     │  ├─ MainActivity.kt            시작 화면
│     │  ├─ PlayerActivity.kt          웹뷰 플레이어 + 패널 + 전체 화면
│     │  ├─ car/
│     │  │  ├─ YouTubeCarService.kt    Car App Service (NAVIGATION, 전체 모드)
│     │  │  ├─ YouTubeWeatherCarService.kt  WEATHER 카테고리 서비스 (분할 모드, 기본)
│     │  │  ├─ CarCategory.kt          WEATHER/NAVIGATION 선택 저장·컴포넌트 전환
│     │  │  ├─ CarSession.kt           차량 화면(NavigationTemplate + SurfaceCallback)
│     │  │  ├─ CarWebHolder.kt         v1.5.0 프로세스 싱글턴(VirtualDisplay·WebView 보존)
│     │  │  ├─ CarPlaybackService.kt   v1.5.0 포그라운드 재생 서비스 + 오디오 포커스
│     │  │  └─ CarWebPresentation.kt   VirtualDisplay 위 웹뷰 Presentation
│     │  └─ player/
│     │     ├─ YoutubeUrlParser.kt     영상 ID 추출
│     │     ├─ PlayerCommand.kt        폰↔차량 명령 규약
│     │     ├─ PlayerBus.kt            명령 전달
│     │     └─ PlayerCommandReceiver.kt
│     └─ res/
│        ├─ layout/activity_main.xml, activity_player.xml
│        ├─ values/strings.xml, colors.xml, themes.xml
│        ├─ drawable/ (컨트롤 아이콘, 버튼 배경)
│        └─ xml/automotive_app_desc.xml
└─ .github/workflows/build-apk.yml
```

- 패키지: `com.ksj.ytautoplayer` · `compileSdk 34` · `minSdk 26` · `targetSdk 34`
- AGP 8.5.2 / Gradle 8.7 / JDK 17 / Kotlin 1.9.22
- `settings.gradle.kts`에는 Maven Central 미러(`https://maven-central.storage-download.googleapis.com/maven2/`)를
  함께 등록했습니다. CI 환경에 따라 `repo.maven.apache.org` 접근이 404로 막히는 경우가 있어
  같은 아티팩트를 미러에서 받도록 한 것입니다.

## APK 받기 (GitHub Actions)

이 저장소에 push하면 `.github/workflows/build-apk.yml`이 자동으로 디버그 APK를 빌드합니다.

1. GitHub 저장소의 **Actions** 탭 → **Build APK** 워크플로우 선택
2. 가장 최근 실행(초록 체크) 클릭
3. 페이지 아래 **Artifacts**에서 `yt-auto-player-debug-apk` 다운로드 (zip)
4. 압축을 풀면 `app-debug.apk`

수동 실행은 Actions 탭 → **Build APK** → **Run workflow**로도 됩니다.

빌드가 성공한 실행 예: https://github.com/ksj0349/yt-auto-player/actions/runs/49208307685
(2026-12-14, `completed` / `success`, 아티팩트 `yt-auto-player-debug-apk` 약 4.8MB, 내부 `app-debug.apk` 약 5.1MB)

로컬 환경에는 gradle이 없어도 되고, 저장소에는 gradle wrapper jar를 넣지 않았습니다.
워크플로우가 `gradle/actions/setup-gradle@v4`로 Gradle 8.7을 내려받아 `gradle :app:assembleDebug`를
실행합니다. Android SDK는 러너에 이미 설치된 것(`/usr/local/lib/android/sdk`)을 찾아 쓰고,
`platforms;android-34`가 없을 때만 `sdkmanager`로 설치합니다.

## 로컬에서 빌드하기

Android Studio(최신)에서 이 폴더를 열고 Gradle 동기화 후 `Run`하면 됩니다. 터미널에서 빌드하려면:

```bash
gradle wrapper --gradle-version 8.7   # 최초 1회, gradlew 생성
./gradlew :app:assembleDebug
# 결과: app/build/outputs/apk/debug/app-debug.apk
```

## 폰에 설치

1. `app-debug.apk`를 폰으로 옮깁니다(USB, 클라우드, 메신저 등).
2. 파일을 열면 "출처를 알 수 없는 앱" 경고가 나옵니다 → **설정**에서 해당 파일 관리자/브라우저의
   **앱 설치 허용**을 켭니다.
3. 설치 후 앱 목록의 **유튜브 카 플레이어**를 실행합니다.

## Android Auto 설정

1. 폰에 APK를 설치하고 앱을 한 번 실행합니다.
2. Android Auto 개발자 모드 켜기
   - Android 10 이상: **설정 → 앱 → 모든 앱 보기 → Android Auto → 고급 → 앱 내 추가 설정**
   - **정보(About)** 섹션에서 **버전**을 10번 탭 → "개발자 설정을 허용하시겠습니까?" → **확인**
3. Android Auto 개발자 설정에서 **알 수 없는 출처(Unknown sources)** 허용
4. 폰을 차량에 연결(USB 또는 무선)한 뒤 차량 화면 런처에서 앱을 찾습니다.

### 꼭 알아 둘 제한

- **차량 화면에서는 영상이 재생되지 않습니다.** Android Auto는 주행 중 영상 표시를 금지하고,
  영상 재생을 공식 지원하지 않습니다. 이 앱의 차량 화면은 안내와 제어 버튼만 제공하고,
  실제 재생은 폰 화면에서 합니다.
- Car App Library(템플릿) 방식 앱은 **Google Play를 거치지 않고 설치하면 실제 차량 헤드유닛
  런처에 나타나지 않을 수 있습니다.** Android Auto의 "알 수 없는 출처" 허용은 미디어·내비게이션·
  알림 등 일부 유형에만 적용되고, 템플릿 앱에는 적용되지 않는 것으로 알려져 있습니다. 기기와
  Android Auto 버전에 따라 동작이 달라지며, 별도의 프로젝션 인스톨러(예: AAAD, AARE 계열)가
  필요할 수 있습니다.
- Android 15 이상의 Android Auto는 **주차 상태에서** 일부 카테고리(주차용 앱)의 액티비티를
  헤드유닛에 직접 띄울 수 있습니다. 이 경로를 시도하려면 매니페스트에 다음을 추가해야 합니다
  (요구사항 범위 밖이라 기본값으로는 넣지 않았습니다).
  ```xml
  <application android:appCategory="video" ...>
  <activity android:name=".PlayerActivity" ...>
      <intent-filter>
          <action android:name="android.intent.action.MAIN" />
          <category android:name="android.intent.category.CAR_LAUNCHER" />
      </intent-filter>
  </activity>
  ```
  이 경우 `automotive_app_desc.xml`의 `projection`/`template` 선언과 충돌할 수 있으므로
  한 가지 방식만 남기고 시험하는 편이 안전합니다.
- Google 계정 로그인은 웹뷰에서 차단될 수 있습니다("이 브라우저는 보안이 적용되지 않았습니다").
  v1.0.1에서 쿠키 공유(서드파티 쿠키·flush)를 고쳤으므로, 그래도 막히면 폰의 Chrome에서 로그인한 뒤
  앱에서 같은 계정으로 다시 시도해 보세요.
- 프리미엄 전용 화질·다운로드·DRM 콘텐츠는 웹뷰에서 재생되지 않을 수 있습니다.

## 사용 팁

| 버튼 | 동작 |
| --- | --- |
| ← | 웹뷰 뒤로(패널이 열려 있으면 패널부터 닫힘) |
| ⌂ | `m.youtube.com` 홈으로 |
| ⟳ | 새로고침 |
| ▶/❚❚ | 페이지의 첫 `<video>` 재생·일시정지 |
| 💬 | 댓글 패널(현재 영상) |
| 🗨 | 라이브 채팅 패널(현재 영상) |
| ⋮ | 데스크톱/모바일 모드 전환, 댓글로 이동, 브라우저에서 열기 |

패널은 화면 오른쪽에서 미끄러져 나오며, 가로 화면에서는 44%, 세로 화면에서는 92% 폭을 씁니다.
영상이 바뀌면 열려 있는 패널도 새 영상 기준으로 다시 불러옵니다.

## 정적 검증

`scripts/verify.py`는 빌드 전에 흔한 실수를 잡아 줍니다.

```bash
python3 scripts/verify.py
```

검사 항목: XML 파싱, 리소스 참조(`@string`, `@color`, `@drawable`, `@layout`, `@style`,
`@xml`, `@mipmap`), Kotlin의 `R.*` 참조와 `findViewById(R.id.*)` 대상 존재 여부, 패키지 경로와
클래스 이름 일치, Kotlin 괄호/문자열 균형, 매니페스트에 선언된 클래스 파일 존재, 워크플로우 YAML 문법.

## 라이선스

MIT. 자세한 내용은 `LICENSE` 참고.
