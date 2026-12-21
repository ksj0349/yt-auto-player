# 📱 유튜브 카 플레이어 (yt-auto-player)

![Build APK](https://github.com/ksj0349/yt-auto-player/actions/workflows/build-apk.yml/badge.svg)

`m.youtube.com`을 그대로 띄우는 안드로이드 웹뷰 플레이어입니다. 폰에서 유튜브를 보면서
댓글과 라이브 채팅을 오른쪽 패널로 함께 볼 수 있고, v1.1.0은 Android Auto **주차 앱(parked video app)**
경로로 주차 중 차량 화면에 플레이어를 직접 띄웁니다(아래 “Android Auto 주차 앱 경로 (v1.1.0)” 참고).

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
- **Android Auto** — v1.0.x: `automotive_app_desc.xml`, `YouTubeCarService`(Car App Library)로
  차량 화면에 안내/제어 템플릿 제공. v1.1.0: `android:appCategory="video"` + `CAR_LAUNCHER` 주차 앱 경로로
  주차 상태에서 차량 화면에 `PlayerActivity` 표시(템플릿 선언은 매니페스트에서 주석 처리)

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

## Android Auto 주차 앱 경로 (v1.1.0)

v1.0.2까지의 Car App Library(템플릿) 화면은 차량 화면에서 안내·제어만 하고 영상은 폰에서 재생했습니다.
v1.1.0은 Android 15 이상 Android Auto가 지원하는 **주차 앱(parked app)** 경로로 바꿔, 차가 P(주차)
상태일 때 차량 화면에 `PlayerActivity`(m.youtube.com 웹뷰)를 직접 띄우는 방식입니다.
`versionCode 4` · `versionName 1.1.0`.

### 공식 문서에서 확인한 요구사항 (developer.android.com, 2026-12-21 갱신)
- 영상 주차 앱은 `<application android:appCategory="video">` 를 선언합니다.
  (`Build video apps for Android Automotive OS`, `android-for-cars-parked-apps` 스킬)
- Android Auto 지원은 액티비티의 `MAIN` intent-filter에
  `<category android:name="android.intent.category.CAR_LAUNCHER" />` 를 넣어 선언합니다
  (`Add support for Android Auto to your parked app`). `LAUNCHER`와 같은 필터에 넣어도 되고
  다른 필터에 둬도 된다고 문서에 적혀 있습니다. 이 앱은 폰 런처 아이콘이 중복되지 않도록
  `MainActivity`(MAIN+LAUNCHER)와 `PlayerActivity`(MAIN+CAR_LAUNCHER)로 분리했습니다.
- `automotive_app_desc.xml`에 `<uses name="video"/>` 를 넣으면 안 됩니다(영상 주차 앱 금지 항목).
- 어떤 액티비티에도 `distractionOptimized` 메타데이터를 넣지 않습니다.
- `configChanges` 에 `orientation`, `screenSize`, `smallestScreenSize`, `screenLayout`, `density` 를 넣습니다(LS-C1).
- Android Auto만 대상으로 하므로 `android.hardware.type.automotive` 는 넣지 않습니다.

### v1.1.0 매니페스트·코드 변경
- `<application android:appCategory="video">` 추가.
- `PlayerActivity`를 `exported="true"` + `MAIN`/`CAR_LAUNCHER` 필터로 공개(차량의 Android Auto 호스트가 실행).
  `configChanges`에 `density` 추가. `resizeableActivity="true"` 유지, `screenOrientation`은 지정하지 않아
  차량 디스플레이 방향(가로)을 그대로 따라갑니다.
- v1.0.x의 템플릿 선언(`com.google.android.gms.car.application` 메타데이터, `androidx.car.app.minCarApiLevel`,
  `YouTubeCarService`)은 `AndroidManifest.xml`에서 주석 처리했습니다. `car/` 소스와
  `res/xml/automotive_app_desc.xml` 은 되돌리기 쉽도록 남겨 두었습니다(주석 해제 또는 `git revert`).
- `PlayerActivity.onPause()`에서 페이지의 `<video>`를 먼저 일시정지합니다(주행 전환·화면 가림 시 소리 중단, DD-2/DD-3).
- 폰 런처(`MainActivity`)와 로그인 유지 설정(서드파티 쿠키·`flush()`·웹뷰 기본 UA)은 v1.0.2와 동일합니다.

### 차량에서 확인할 것 / 제약
- 공식 표(`Build parked apps for cars`)에서 Video 카테고리는 Android Automotive OS 쪽으로만 표시되어 있고,
  `Add support for Android Auto to your parked app`에도 **“Games are the only parked app category supported by
  Android Auto at this time.”** 라고 적혀 있습니다. 영상 주차 앱을 Android Auto에서 지원하는 것은 아직 제한적입니다.
- 구글 지원 페이지(2026-12-21 보도 기준)는 Android Auto 주차 영상 재생이 **폰 Android 17 이상**, 현대·기아 등
  **일부 호환 차량**에서 된다고 안내합니다. Android Auto 설정의 연결된 차량 이름 아래에
  `Parked video playback available` 표시가 있으면 지원 차량입니다. **현재 YouTube만 공식 영상 앱**이라고
  되어 있어, 직접 설치한 이 앱은 런처에 나타나지 않을 수 있습니다.
- 개발자 설정의 **알 수 없는 출처(Unknown sources)** 는 미디어·메시지·**주차 앱**에는 적용되고
  Car App Library(템플릿) 앱에는 적용되지 않는다고 공식 문서(`Test Android apps for cars`)에 적혀 있습니다.
  v1.1.0은 주차 앱 경로이므로 이 설정이 적용됩니다.
- Android Auto는 차량 움직임을 감지하면 주차 앱을 자동으로 종료합니다.
- 실기기·에뮬레이터 테스트를 하지 못했으므로 실제 차량 표시 여부는 차량에서 확인해야 합니다.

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
│     │  ├─ car/                         v1.0.x 템플릿(매니페스트에서 주석 처리, 소스 보존)
│     │  │  ├─ YouTubeCarService.kt    Car App Service
│     │  │  └─ CarSession.kt           차량 화면 템플릿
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
  헤드유닛에 직접 띄울 수 있습니다. v1.1.0은 이 경로를 씁니다 — 매니페스트에
  `android:appCategory="video"` 와 `PlayerActivity`의 `MAIN`/`CAR_LAUNCHER` 필터를 넣고,
  기존 `automotive_app_desc.xml`(projection/template) 선언은 매니페스트에서 주석 처리했습니다.
  위 “Android Auto 주차 앱 경로 (v1.1.0)”의 제약(Android 17+ 폰, 호환 차량, YouTube만 공식 영상 앱)을 참고하세요.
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
