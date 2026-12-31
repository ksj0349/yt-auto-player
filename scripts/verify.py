#!/usr/bin/env python3
"""yt-auto-player 정적 검증 스크립트.

빌드(Gradle) 없이 흔한 실수를 잡는다.
  python3 scripts/verify.py
"""

from __future__ import annotations

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "app"
MAIN = APP / "src" / "main"
JAVA_ROOT = MAIN / "java"
RES = MAIN / "res"
MANIFEST = MAIN / "AndroidManifest.xml"

errors: list[str] = []
warnings: list[str] = []


def err(msg: str) -> None:
    errors.append(msg)


def warn(msg: str) -> None:
    warnings.append(msg)


# --------------------------------------------------------------------------- XML

def all_xml_files() -> list[Path]:
    return sorted(p for p in MAIN.rglob("*.xml") if p.is_file())


def parse_xml(path: Path) -> ET.Element | None:
    try:
        return ET.parse(path).getroot()
    except ET.ParseError as exc:
        err(f"XML 파싱 실패: {path.relative_to(ROOT)} -> {exc}")
        return None


def check_xml_wellformed() -> dict[Path, ET.Element]:
    trees: dict[Path, ET.Element] = {}
    for path in all_xml_files():
        root = parse_xml(path)
        if root is not None:
            trees[path] = root
    return trees


# ---------------------------------------------------------------------- resources

def collect_resources(trees: dict[Path, ET.Element]) -> dict[str, set[str]]:
    res: dict[str, set[str]] = {
        "string": set(),
        "color": set(),
        "style": set(),
        "dimen": set(),
        "bool": set(),
        "integer": set(),
        "array": set(),
        "layout": set(
            p.stem for p in (RES / "layout").glob("*.xml")
        ) if (RES / "layout").exists() else set(),
        "drawable": set(),
        "mipmap": set(),
        "xml": set(),
    }

    if (RES / "drawable").exists():
        for p in (RES / "drawable").iterdir():
            if p.is_file():
                res["drawable"].add(p.name.split(".")[0])

    for d in RES.glob("mipmap*"):
        for p in d.iterdir():
            if p.is_file():
                res["mipmap"].add(p.name.split(".")[0])

    if (RES / "xml").exists():
        for p in (RES / "xml").glob("*.xml"):
            res["xml"].add(p.stem)

    values_dir = RES / "values"
    if values_dir.exists():
        for path in sorted(values_dir.glob("*.xml")):
            root = trees.get(path)
            if root is None:
                continue
            for child in root:
                if not isinstance(child.tag, str):
                    continue
                name = child.attrib.get("name")
                if not name:
                    continue
                if child.tag in res:
                    res[child.tag].add(name)
                elif child.tag == "item" and child.attrib.get("type"):
                    res.setdefault(child.attrib["type"], set()).add(name)

    # res/color/*.xml 은 @color/<name> 으로 참조되는 상태 목록이다.
    color_dir = RES / "color"
    if color_dir.exists():
        for p in color_dir.glob("*.xml"):
            res["color"].add(p.stem)

    return res


REF_RE = re.compile(r"@(?!android:|id/|\+)([a-z]+)/([A-Za-z0-9_.]+)")


def check_references(trees: dict[Path, ET.Element], res: dict[str, set[str]]) -> None:
    for path, root in trees.items():
        text = path.read_text(encoding="utf-8")
        rel = path.relative_to(ROOT)
        for typ, name in REF_RE.findall(text):
            if typ in ("string", "color", "style", "dimen", "bool", "integer", "array",
                       "layout", "drawable", "mipmap", "xml"):
                if name not in res.get(typ, set()):
                    err(f"정의되지 않은 리소스 참조: @{typ}/{name} ({rel})")
            elif typ not in ("android",):
                warn(f"확인하지 못한 참조 형식: @{typ}/{name} ({rel})")

        # 매니페스트 안의 @xml/... 등은 위 루프가 처리한다.
        if path == MANIFEST:
            check_manifest_refs(root, res)


def check_manifest_refs(root: ET.Element, res: dict[str, set[str]]) -> None:
    for el in root.iter():
        for attr, value in el.attrib.items():
            m = re.fullmatch(r"@xml/([A-Za-z0-9_.]+)", value or "")
            if m and m.group(1) not in res["xml"]:
                err(f"매니페스트가 참조하는 xml 리소스 없음: {value}")


def check_layout_ids(trees: dict[Path, ET.Element]) -> dict[str, dict[str, set[str]]]:
    layout_ids: dict[str, dict[str, set[str]]] = {}
    for path in sorted((RES / "layout").glob("*.xml")):
        root = trees.get(path)
        if root is None:
            continue
        ids: set[str] = set()
        seen: dict[str, int] = {}
        for el in root.iter():
            raw = el.attrib.get("{http://schemas.android.com/apk/res/android}id", "")
            if raw.startswith("@+id/"):
                name = raw[len("@+id/"):]
                ids.add(name)
                seen[name] = seen.get(name, 0) + 1
                if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_]*", name):
                    err(f"id 이름 규칙 위반: {name} ({path.name})")
                if seen[name] > 1:
                    err(f"한 레이아웃에 중복 id: {name} ({path.name})")
            if raw and raw.startswith("@id/") and raw[len("@id/"):] not in ids:
                warn(f"선언 전 참조 id: {raw} ({path.name})")
        layout_ids[path.stem] = {"ids": ids}
    return layout_ids


# ------------------------------------------------------------------------ Kotlin

KOTLIN_DIRS = [p for p in [JAVA_ROOT] if p.exists()]


def kotlin_files() -> list[Path]:
    out: list[Path] = []
    for d in KOTLIN_DIRS:
        out.extend(sorted(d.rglob("*.kt")))
    return out


def strip_kotlin(text: str) -> str:
    """주석과 문자열/문자 리터럴을 지운다(괄호 균형 검사용)."""
    out: list[str] = []
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if text.startswith('"""', i):
            i += 3
            while i < n and not text.startswith('"""', i):
                i += 1
            i += 3
            out.append('""')
            continue
        if ch == '"':
            i += 1
            while i < n:
                if text[i] == "\\":
                    i += 2
                    continue
                if text[i] == '"':
                    i += 1
                    break
                i += 1
            out.append('""')
            continue
        if ch == "'":
            i += 1
            while i < n:
                if text[i] == "\\":
                    i += 2
                    continue
                if text[i] == "'":
                    i += 1
                    break
                i += 1
            out.append("''")
            continue
        if text.startswith("//", i):
            while i < n and text[i] != "\n":
                i += 1
            continue
        if text.startswith("/*", i):
            depth = 1
            i += 2
            while i < n and depth > 0:
                if text.startswith("/*", i):
                    depth += 1
                    i += 2
                elif text.startswith("*/", i):
                    depth -= 1
                    i += 2
                else:
                    i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def check_balance(path: Path, text: str) -> None:
    stripped = strip_kotlin(text)
    pairs = {")": "(", "]": "[", "}": "{"}
    stack: list[tuple[str, int]] = []
    line = 1
    for ch in stripped:
        if ch == "\n":
            line += 1
        elif ch in "([{":
            stack.append((ch, line))
        elif ch in ")]}":
            if not stack:
                err(f"괄호 짝이 맞지 않음: {path.name} {line}행 '{ch}'")
                return
            opener, open_line = stack.pop()
            if opener != pairs[ch]:
                err(
                    f"괄호 짝이 맞지 않음: {path.name} {line}행 '{ch}' "
                    f"(여는 괄호 '{opener}' {open_line}행)"
                )
                return
    if stack:
        opener, open_line = stack[-1]
        err(f"닫히지 않은 '{opener}': {path.name} {open_line}행")


# android.R.* 는 프레임워크 리소스라 이 앱의 R 정의를 검사하지 않는다.
R_REF_RE = re.compile(
    r"(?<!android\.)\bR\.(string|color|drawable|layout|id|style|xml|mipmap|dimen)\.([A-Za-z0-9_]+)"
)


def check_kotlin(trees: dict[Path, ET.Element], res: dict[str, set[str]],
                 layout_ids: dict[str, dict[str, set[str]]]) -> None:
    files = kotlin_files()
    if not files:
        err("Kotlin 소스가 없습니다.")
        return

    for path in files:
        text = path.read_text(encoding="utf-8")
        rel = path.relative_to(ROOT)
        check_balance(path, text)

        pkg_match = re.search(r"^package\s+([A-Za-z0-9_.]+)\s*$", text, re.M)
        if not pkg_match:
            err(f"package 선언 없음: {rel}")
            continue
        pkg = pkg_match.group(1)
        expected_dir = JAVA_ROOT / Path(*pkg.split("."))
        if path.parent != expected_dir:
            err(f"package와 폴더 경로 불일치: {rel} (package {pkg})")

        decl = re.findall(r"^(?:(?:private|internal|public|open|abstract|sealed|data|enum|inner|annotation|value)\s+)*(?:class|object|interface)\s+([A-Za-z0-9_]+)", text, re.M)
        if not decl:
            err(f"클래스/오브젝트 선언 없음: {rel}")
        elif path.stem not in decl:
            warn(f"파일 이름과 선언 이름 불일치: {rel} {decl}")

        for typ, name in R_REF_RE.findall(text):
            if typ == "id":
                continue
            if name not in res.get(typ, set()):
                err(f"정의되지 않은 리소스: R.{typ}.{name} ({rel})")

        # setContentView 로 쓰는 레이아웃의 id만 검사한다.
        target_layout = None
        m = re.search(r"setContentView\(R\.layout\.([A-Za-z0-9_]+)\)", text)
        if m:
            target_layout = m.group(1)
            if target_layout not in layout_ids:
                err(f"레이아웃 없음: {target_layout} ({rel})")
        if target_layout and target_layout in layout_ids:
            known = layout_ids[target_layout]["ids"]
            for rid in re.findall(r"R\.id\.([A-Za-z0-9_]+)", text):
                if rid not in known:
                    err(f"{target_layout}.xml 에 없는 id: R.id.{rid} ({rel})")
        elif re.search(r"R\.id\.", text):
            for rid in set(re.findall(r"R\.id\.([A-Za-z0-9_]+)", text)):
                if not any(rid in info["ids"] for info in layout_ids.values()):
                    err(f"어느 레이아웃에도 없는 id: R.id.{rid} ({rel})")

        # import 한 심볼이 실제로 쓰였는지(오타/미사용 확인용 경고)
        for imp in re.findall(r"^import\s+([A-Za-z0-9_.]+)\s*$", text, re.M):
            symbol = imp.split(".")[-1]
            body = text.replace(f"import {imp}", "")
            if symbol not in body:
                warn(f"사용되지 않는 import: {imp} ({rel})")


def check_manifest_classes(trees: dict[Path, ET.Element]) -> None:
    root = trees.get(MANIFEST)
    if root is None:
        err("AndroidManifest.xml 을 읽지 못했습니다.")
        return
    ns = "{http://schemas.android.com/apk/res/android}"
    app = root.find("application")
    if app is None:
        err("매니페스트에 <application> 이 없습니다.")
        return

    pkg = root.attrib.get("package")
    if pkg:
        warn(f"매니페스트 package 속성은 AGP 8에서 namespace를 씁니다: {pkg}")

    for tag in ("activity", "service", "receiver"):
        for el in app.findall(tag):
            name = el.attrib.get(ns + "name", "")
            if not name.startswith("."):
                warn(f"{tag} 이름이 '.'으로 시작하지 않음: {name}")
                continue
            rel_path = Path(*name[1:].split("."))
            kt = JAVA_ROOT / "com" / "ksj" / "ytautoplayer" / rel_path.with_suffix(".kt")
            if not kt.exists():
                err(f"매니페스트 {tag} 클래스 파일 없음: {name} -> {kt.relative_to(ROOT)}")
            if el.attrib.get(ns + "exported") is None:
                err(f"{tag} {name}: exported 속성 필요(API 31+)")

    checks = {
        "com.google.android.gms.car.application": "@xml/automotive_app_desc",
    }
    metas = {m.attrib.get(ns + "name"): m.attrib.get(ns + "resource") for m in app.findall("meta-data")}
    for key, expected in checks.items():
        if metas.get(key) != expected:
            err(f"application meta-data 누락/불일치: {key} -> {metas.get(key)}")

    # v1.2.0: NavigationTemplate + Surface 를 쓰려면 두 권한과 minCarApiLevel=5 가 필요하다.
    app_meta_values = {m.attrib.get(ns + "name"): m.attrib.get(ns + "value") for m in app.findall("meta-data")}
    if app_meta_values.get("androidx.car.app.minCarApiLevel") != "5":
        err(
            "application minCarApiLevel 은 5 여야 함: "
            f"{app_meta_values.get('androidx.car.app.minCarApiLevel')}"
        )
    permissions = {
        p.attrib.get(ns + "name") for p in root.findall("uses-permission")
    }
    for needed in ("androidx.car.app.ACCESS_SURFACE", "androidx.car.app.NAVIGATION_TEMPLATES"):
        if needed not in permissions:
            err(f"매니페스트 권한 누락: {needed}")

    for svc in app.findall("service"):
        if svc.attrib.get(ns + "name", "").endswith("YouTubeCarService"):
            actions = [
                a.attrib.get(ns + "name")
                for f in svc.findall("intent-filter")
                for a in f.findall("action")
            ]
            if "androidx.car.app.CarAppService" not in actions:
                err("CarAppService 액션 누락")
            cats = [
                c.attrib.get(ns + "name")
                for f in svc.findall("intent-filter")
                for c in f.findall("category")
            ]
            if "androidx.car.app.category.NAVIGATION" not in cats:
                err("CarAppService 카테고리 누락 (NAVIGATION)")
            svc_meta = {m.attrib.get(ns + "name") for m in svc.findall("meta-data")}
            if "androidx.car.app.minCarApiLevel" not in svc_meta:
                warn("CarAppService에 minCarApiLevel 메타데이터가 없습니다.")
            svc_meta_values = {
                m.attrib.get(ns + "name"): m.attrib.get(ns + "value")
                for m in svc.findall("meta-data")
            }
            if svc_meta_values.get("androidx.car.app.minCarApiLevel") != "5":
                err(
                    "CarAppService minCarApiLevel 은 5 여야 함: "
                    f"{svc_meta_values.get('androidx.car.app.minCarApiLevel')}"
                )

    # v1.4.0: WEATHER(분할) / NAVIGATION(전체) 서비스 두 개를 두고 하나만 활성화한다.
    if "androidx.car.app.MAP_TEMPLATES" in permissions:
        err("MAP_TEMPLATES 권한을 추가하면 안 됩니다(NAVIGATION_TEMPLATES 와 함께 두면 검토 거부).")
    services = {svc.attrib.get(ns + "name", ""): svc for svc in app.findall("service")}
    nav = services.get(".car.YouTubeCarService")
    if nav is not None and nav.attrib.get(ns + "enabled") != "false":
        err("YouTubeCarService 는 기본 비활성(android:enabled=\"false\")이어야 합니다.")
    weather = services.get(".car.YouTubeWeatherCarService")
    if weather is None:
        err("매니페스트에 YouTubeWeatherCarService 서비스가 없습니다.")
    else:
        w_actions = [
            a.attrib.get(ns + "name")
            for f in weather.findall("intent-filter")
            for a in f.findall("action")
        ]
        w_cats = [
            c.attrib.get(ns + "name")
            for f in weather.findall("intent-filter")
            for c in f.findall("category")
        ]
        if "androidx.car.app.CarAppService" not in w_actions:
            err("YouTubeWeatherCarService: CarAppService 액션 누락")
        if "androidx.car.app.category.WEATHER" not in w_cats:
            err("YouTubeWeatherCarService: WEATHER 카테고리 누락")
        if weather.attrib.get(ns + "enabled") == "false":
            err("YouTubeWeatherCarService 는 기본 활성이어야 합니다.")
        w_meta_values = {
            m.attrib.get(ns + "name"): m.attrib.get(ns + "value")
            for m in weather.findall("meta-data")
        }
        if w_meta_values.get("androidx.car.app.minCarApiLevel") != "7":
            err(
                "YouTubeWeatherCarService minCarApiLevel 은 7 이어야 함: "
                f"{w_meta_values.get('androidx.car.app.minCarApiLevel')}"
            )


# ------------------------------------------------------------------ car screen


def check_car_screen() -> None:
    """v1.3.0~v1.5.0 차량 화면(NavigationTemplate + Surface 오버레이 + 프로세스 싱글턴 홀더) 구조 검사."""
    car_dir = JAVA_ROOT / "com" / "ksj" / "ytautoplayer" / "car"
    session = car_dir / "CarSession.kt"
    presentation = car_dir / "CarWebPresentation.kt"
    holder = car_dir / "CarWebHolder.kt"
    if not session.exists() or not presentation.exists():
        err("차량 화면 소스(CarSession.kt / CarWebPresentation.kt)가 없습니다.")
        return
    if not holder.exists():
        err("CarWebHolder.kt 가 없습니다(v1.5.0 프로세스 싱글턴 홀더).")
        return
    s = session.read_text(encoding="utf-8")
    p = presentation.read_text(encoding="utf-8")
    h = holder.read_text(encoding="utf-8")

    # car-app 1.4.0: NavigationTemplate.Builder.build()는 actionStrip이 없으면
    # IllegalStateException("Action strip for this template must be set"),
    # ActionStrip.Builder.build()는 액션이 없으면 IllegalStateException을 던진다.
    if "NavigationTemplate.Builder()" not in s:
        err("CarSession.kt: NavigationTemplate.Builder() 를 찾지 못했습니다.")
    if ".setActionStrip(" not in s:
        err("CarSession.kt: NavigationTemplate은 actionStrip이 필수라 .setActionStrip(...)이 있어야 합니다.")
    if ".setMapActionStrip(" not in s:
        err("CarSession.kt: 터치 콜백을 받으려면 .setMapActionStrip(...)에 Action.PAN이 필요합니다.")
    if "Action.PAN" not in s:
        err("CarSession.kt: 최소 액션은 표준 Action.PAN 이어야 합니다.")
    if "onExitRequested" not in h:
        err("CarWebHolder.kt: CarWebPresentation.onExitRequested(뒤로가기 종료 요청) 연결이 없습니다.")
    if "setContentPadding" in s or "setContentPadding" in h:
        err("CarSession.kt: v1.3.0 풀블리드에서는 setContentPadding을 쓰지 않고 setBottomInset만 씁니다.")
    if ".setBottomInset(" not in h:
        err("CarWebHolder.kt: 하단 작업표시줄 여백용 setBottomInset 호출이 없습니다.")
    if "override fun onClick(" not in s:
        err("CarSession.kt: SurfaceCallback.onClick 구현이 없습니다.")
    if "override fun onScroll(" not in s:
        err("CarSession.kt: SurfaceCallback.onScroll 구현이 없습니다.")

    # CarWebPresentation: 풀블리드 WebView + 오버레이 아이콘 3개 + 4초 자동 숨김 + 터치 재표시.
    checks = [
        ("FrameLayout", "루트 FrameLayout"),
        ("OVERLAY_HIDE_DELAY_MS = 4_000L", "오버레이 4초 자동 숨김 상수"),
        ("View.GONE", "오버레이 GONE 처리"),
        (".alpha(0f)", "오버레이 페이드아웃"),
        ("R.drawable.ic_back", "뒤로 오버레이 버튼(PNG/벡터 ic_back)"),
        ("R.drawable.ic_home", "홈 오버레이 버튼(ic_home)"),
        ("R.drawable.ic_refresh", "새로고침 오버레이 버튼(ic_refresh)"),
        ("onExitRequested", "뒤로가기 종료 요청 콜백"),
        ("fun tap(", "탭 처리 tap(x, y)"),
        ("fun setBottomInset(", "하단 여백 setBottomInset"),
        ("fun scrollBy(", "스크롤 처리 scrollBy"),
        ("offsetDescendantRectToMyCoords", "버튼 히트 판정"),
    ]
    for needle, label in checks:
        if needle not in p:
            err(f"CarWebPresentation.kt: {label} 누락({needle})")

    # v1.5.0: CarWebPresentation 생성은 프로세스 싱글턴 홀더가 맡는다.
    if "CarWebPresentation(" not in h:
        err("CarWebHolder.kt: CarWebPresentation 생성이 없습니다.")


def check_car_mode_switch() -> None:
    """v1.4.0 WEATHER/NAVIGATION 카테고리 스위치 검사."""
    car_dir = JAVA_ROOT / "com" / "ksj" / "ytautoplayer" / "car"
    category = car_dir / "CarCategory.kt"
    weather = car_dir / "YouTubeWeatherCarService.kt"
    main_activity = JAVA_ROOT / "com" / "ksj" / "ytautoplayer" / "MainActivity.kt"
    if not category.exists():
        err("CarCategory.kt 가 없습니다.")
    else:
        c = category.read_text(encoding="utf-8")
        for needle, label in [
            ("setComponentEnabledSetting", "컴포넌트 활성 상태 전환"),
            ("DONT_KILL_APP", "프로세스 유지 플래그"),
            ("YouTubeWeatherCarService", "WEATHER 서비스 참조"),
            ("YouTubeCarService", "NAVIGATION 서비스 참조"),
            ("WEATHER", "WEATHER 모드"),
            ("NAVIGATION", "NAVIGATION 모드"),
        ]:
            if needle not in c:
                err(f"CarCategory.kt: {label} 누락({needle})")
    if not weather.exists():
        err("YouTubeWeatherCarService.kt 가 없습니다.")
    if main_activity.exists():
        m = main_activity.read_text(encoding="utf-8")
        if "CarCategory.sync(" not in m:
            err("MainActivity.kt: 앱 시작 시 CarCategory.sync 호출이 없습니다.")
        if "CarCategory.applyMode(" not in m:
            err("MainActivity.kt: 모드 변경 시 CarCategory.applyMode 호출이 없습니다.")
        if "carModeGroup" not in m:
            err("MainActivity.kt: 차량 화면 모드 라디오(carModeGroup) 연결이 없습니다.")


# ------------------------------------------------------------------------ Gradle

def check_car_webview_recovery() -> None:
    """v1.4.1 웹뷰 회색 화면 수정 검사(타이머·리드로우·렌더러 복구·상태 배지·Surface 재사용)."""
    car_dir = JAVA_ROOT / "com" / "ksj" / "ytautoplayer" / "car"
    session = car_dir / "CarSession.kt"
    presentation = car_dir / "CarWebPresentation.kt"
    if not session.exists() or not presentation.exists():
        return
    s = session.read_text(encoding="utf-8")
    p = presentation.read_text(encoding="utf-8")

    if "setAlgorithmicDarkeningAllowed" in p:
        err("CarWebPresentation.kt: v1.4.1 부터 강제 다크 보정(setAlgorithmicDarkeningAllowed)을 쓰지 않습니다.")

    p_checks = [
        ("wv.onResume()", "웹뷰 onResume"),
        ("wv.resumeTimers()", "웹뷰 resumeTimers"),
        ("View.LAYER_TYPE_HARDWARE", "하드웨어 레이어 지정"),
        ("postInvalidate()", "프레임 갱신 postInvalidate"),
        ("onProgressChanged", "로드 progress 콜백"),
        ("onReceivedHttpError", "HTTP 오류 콜백"),
        ("onRenderProcessGone", "렌더러 종료 복구"),
        ("recreateWebView", "웹뷰 재생성"),
        ("showBadge", "상태 배지 표시"),
        ("hideBadge", "상태 배지 자동 숨김"),
        ("fun ensureActive(", "렌더링 재개 ensureActive"),
        ("stopLoading()", "새로고침 stopLoading"),
        ("wv.url", "새로고침 URL fallback"),
        ("setUserAgentString(mobileUserAgent(context))", "모바일 UA 유지"),
        ("setBackgroundColor(Color.BLACK)", "웹뷰 검은 배경 유지"),
    ]
    for needle, label in p_checks:
        if needle not in p:
            err(f"CarWebPresentation.kt: {label} 누락({needle})")

    s_checks = [
        (".setSurface(", "Surface 인스턴스 교체 재사용"),
        ("ensureActive()", "Surface/영역 변경 시 렌더링 재개"),
    ]
    holder = car_dir / "CarWebHolder.kt"
    if not holder.exists():
        err("CarWebHolder.kt 가 없습니다.")
        return
    h = holder.read_text(encoding="utf-8")
    for needle, label in s_checks:
        if needle not in h:
            err(f"CarWebHolder.kt: {label} 누락({needle})")


def check_background_playback() -> None:
    """v1.5.0 백그라운드 오디오 연속 재생·무리프레쉬 이어보기 구조 검사."""
    car_dir = JAVA_ROOT / "com" / "ksj" / "ytautoplayer" / "car"
    session = car_dir / "CarSession.kt"
    presentation = car_dir / "CarWebPresentation.kt"
    holder = car_dir / "CarWebHolder.kt"
    service = car_dir / "CarPlaybackService.kt"
    main_activity = JAVA_ROOT / "com" / "ksj" / "ytautoplayer" / "MainActivity.kt"
    layout = RES / "layout" / "activity_main.xml"
    for path in (session, presentation, holder, service, main_activity, layout):
        if not path.exists():
            err(f"v1.5.0 파일 없음: {path.relative_to(ROOT)}")
            return
    s = session.read_text(encoding="utf-8")
    p = presentation.read_text(encoding="utf-8")
    h = holder.read_text(encoding="utf-8")
    svc = service.read_text(encoding="utf-8")
    m = main_activity.read_text(encoding="utf-8")
    lay = layout.read_text(encoding="utf-8")

    # --- CarWebHolder: 프로세스 싱글턴이 VirtualDisplay·Presentation·WebView 보존
    h_checks = [
        ("object CarWebHolder", "프로세스 싱글턴 object"),
        ("VirtualDisplay", "VirtualDisplay 보존"),
        ("createVirtualDisplay(", "VirtualDisplay 생성"),
        (".resize(", "크기 변경 시 VirtualDisplay.resize"),
        (".setSurface(null)", "표면 분리 setSurface(null)"),
        ("fun onSurfaceAvailable(", "표면 재연결 처리"),
        ("fun onSurfaceDestroyed(", "표면 분리 처리"),
        ("fun releaseAll(", "완전 종료 releaseAll"),
        ("CarPlaybackService.start(", "백그라운드 재생 서비스 시작"),
        ("CarPlaybackService.stop(", "백그라운드 재생 서비스 종료"),
        ("isActive", "재생 활성 상태 노출"),
    ]
    for needle, label in h_checks:
        if needle not in h:
            err(f"CarWebHolder.kt: {label} 누락({needle})")

    # onSurfaceDestroyed 안에서는 pauseVideo/abandonAudioFocus 를 부르지 않는다.
    destroy_start = h.find("fun onSurfaceDestroyed(")
    if destroy_start >= 0:
        nxt = h.find("\n    fun ", destroy_start + 10)
        body = strip_kotlin(h[destroy_start:nxt if nxt > 0 else len(h)])
        for forbidden in ("pauseVideo", "abandonAudioFocus", "releasePresentation", "dismiss"):
            if forbidden in body:
                err(f"CarWebHolder.kt: onSurfaceDestroyed 에서 {forbidden} 를 부르면 안 됩니다.")

    # --- CarWebScreen: ON_STOP·ON_DESTROY 에서 멈추거나 파괴하지 않는다
    s_checks = [
        ("CarWebHolder.attachScreen(", "화면 attach"),
        ("CarWebHolder.detachScreen(", "화면 detach"),
        ("CarWebHolder.onSurfaceAvailable(", "표면 위임"),
        ("CarWebHolder.onSurfaceDestroyed()", "표면 분리 위임"),
        ("CarWebHolder.tap(", "터치 위임"),
        ("CarWebHolder.scrollBy(", "스크롤 위임"),
        ("CarWebHolder.onScreenStarted()", "ON_START 처리"),
        ("CarWebHolder.onScreenStopped()", "ON_STOP 처리"),
        ("CarWebHolder.error", "오류 표시 위임"),
    ]
    for needle, label in s_checks:
        if needle not in s:
            err(f"CarSession.kt: {label} 누락({needle})")
    for forbidden in ("abandonAudioFocus", "releasePresentation"):
        if forbidden in s:
            err(f"CarSession.kt: v1.5.0 에서 {forbidden} 는 CarPlaybackService/CarWebHolder 가 맡습니다.")
    stop_start = s.find("Lifecycle.Event.ON_STOP")
    if stop_start >= 0:
        nxt = s.find("Lifecycle.Event.", stop_start + 10)
        body = strip_kotlin(s[stop_start:nxt if nxt > 0 else len(s)])
        for forbidden in ("pauseVideo", "abandonAudioFocus", "releaseAll"):
            if forbidden in body:
                err(f"CarSession.kt: ON_STOP 에서 {forbidden} 를 부르면 안 됩니다.")
    destroy_start = s.find("Lifecycle.Event.ON_DESTROY")
    if destroy_start >= 0:
        nxt = s.find("Lifecycle.Event.", destroy_start + 10)
        body = strip_kotlin(s[destroy_start:nxt if nxt > 0 else len(s)])
        for forbidden in ("pauseVideo", "releaseAll", "releasePresentation"):
            if forbidden in body:
                err(f"CarSession.kt: ON_DESTROY 에서 {forbidden} 를 부르면 안 됩니다.")

    # --- CarWebPresentation: 백그라운드 가시성 방어 JS + 재개
    p_checks = [
        ("fun resumeVideo(", "오디오 포커스 복귀 시 이어 재생"),
        ("fun pauseVideo(", "일시정지"),
        ("injectVisibilityShield(", "가시성 방어 주입"),
        ("__ytapVis", "가시성 방어 중복 방지 플래그"),
        ("'visibilityState'", "visibilityState 고정"),
        ("'hidden'", "document.hidden 고정"),
        ("'visibilitychange'", "visibilitychange 억제"),
        ("e.stopImmediatePropagation()", "이벤트 전파 차단"),
    ]
    for needle, label in p_checks:
        if needle not in p:
            err(f"CarWebPresentation.kt: {label} 누락({needle})")

    # --- CarPlaybackService: 포그라운드 + 오디오 포커스
    svc_checks = [
        ("class CarPlaybackService", "서비스 클래스"),
        ("ServiceCompat.startForeground(", "포그라운드 시작"),
        ("FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK", "mediaPlayback 타입"),
        ("NotificationChannel(", "알림 채널"),
        ("IMPORTANCE_LOW", "저중요도 채널"),
        ("setOngoing(true)", "진행 중 알림"),
        ("ic_notification", "알림 아이콘"),
        ("addAction(", "알림 종료 액션"),
        ("R.string.notif_action_stop", "종료 버튼 문구"),
        ("ACTION_STOP", "종료 액션 상수"),
        ("CarWebHolder.releaseAll(this)", "종료 시 웹뷰·가상디스플레이 정리"),
        ("setWillPauseWhenDucked(false)", "덕킹 시 일시정지 안 함"),
        ("CONTENT_TYPE_MOVIE", "콘텐츠 타입"),
        ("USAGE_MEDIA", "사용 용도"),
        ("AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK", "내비 안내 덕킹"),
        ("AUDIOFOCUS_LOSS_TRANSIENT", "전화 수신 일시정지"),
        ("AUDIOFOCUS_LOSS ->", "영구 포커스 상실"),
        ("AUDIOFOCUS_GAIN ->", "포커스 복귀 재생"),
        ("CarWebHolder.pause()", "일시정지 위임"),
        ("CarWebHolder.resume()", "재개 위임"),
        ("abandonAudioFocusRequest(", "종료 시 포커스 반납"),
    ]
    for needle, label in svc_checks:
        if needle not in svc:
            err(f"CarPlaybackService.kt: {label} 누락({needle})")

    # --- 매니페스트: 권한 + 서비스 등록
    root = parse_xml(MANIFEST)
    if root is not None:
        ns = "{http://schemas.android.com/apk/res/android}"
        permissions = {p.attrib.get(ns + "name") for p in root.findall("uses-permission")}
        for needed in (
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.WAKE_LOCK",
        ):
            if needed not in permissions:
                err(f"매니페스트 권한 누락: {needed}")
        app = root.find("application")
        playback = None
        if app is not None:
            for svc_el in app.findall("service"):
                if svc_el.attrib.get(ns + "name") == ".car.CarPlaybackService":
                    playback = svc_el
        if playback is None:
            err("매니페스트에 .car.CarPlaybackService 서비스 등록이 없습니다.")
        else:
            if playback.attrib.get(ns + "exported") != "false":
                err("CarPlaybackService 는 android:exported=\"false\" 여야 합니다.")
            if playback.attrib.get(ns + "foregroundServiceType") != "mediaPlayback":
                err("CarPlaybackService foregroundServiceType 은 mediaPlayback 이어야 합니다.")

    # --- MainActivity: 백그라운드 재생 중지 버튼
    m_checks = [
        ("stopBackgroundButton", "중지 버튼 연결"),
        ("bgPlaybackCard", "재생 중일 때만 보이는 카드"),
        ("CarWebHolder.releaseAll(this)", "중지 시 웹뷰·가상디스플레이 정리"),
        ("CarPlaybackService.stop(this)", "중지 시 서비스 정지"),
        ("POST_NOTIFICATIONS", "Android 13+ 알림 권한 요청"),
    ]
    for needle, label in m_checks:
        if needle not in m:
            err(f"MainActivity.kt: {label} 누락({needle})")
    for needle in ("@+id/bgPlaybackCard", "@+id/stopBackgroundButton"):
        if needle not in lay:
            err(f"activity_main.xml: {needle} 누락")


def check_gradle() -> None:
    app_gradle = (APP / "build.gradle.kts").read_text(encoding="utf-8")
    expected = {
        "namespace": r'namespace\s*=\s*"([^"]+)"',
        "compileSdk": r"compileSdk\s*=\s*(\d+)",
        "minSdk": r"minSdk\s*=\s*(\d+)",
        "targetSdk": r"targetSdk\s*=\s*(\d+)",
        "applicationId": r'applicationId\s*=\s*"([^"]+)"',
    }
    values = {}
    for key, pattern in expected.items():
        m = re.search(pattern, app_gradle)
        if not m:
            err(f"app/build.gradle.kts 에 {key} 없음")
        else:
            values[key] = m.group(1)

    if values.get("namespace") != "com.ksj.ytautoplayer":
        err(f"namespace 값 확인: {values.get('namespace')}")
    if values.get("applicationId") != "com.ksj.ytautoplayer":
        err(f"applicationId 값 확인: {values.get('applicationId')}")
    if values.get("compileSdk") != "34":
        err(f"compileSdk 는 34 여야 함: {values.get('compileSdk')}")
    if values.get("minSdk") != "26":
        err(f"minSdk 는 26 이어야 함: {values.get('minSdk')}")
    if values.get("targetSdk") != "34":
        err(f"targetSdk 는 34 여야 함: {values.get('targetSdk')}")
    if not re.search(r"versionCode\s*=\s*\d+", app_gradle):
        err("app/build.gradle.kts 에 versionCode 없음")
    if not re.search(r'versionName\s*=\s*"[^"]+"', app_gradle):
        err("app/build.gradle.kts 에 versionName 없음")

    for dep in [
        "androidx.appcompat:appcompat",
        "androidx.webkit:webkit",
        "androidx.constraintlayout:constraintlayout",
        "androidx.car.app:app",
        "androidx.car.app:app-projected",
    ]:
        if dep not in app_gradle:
            err(f"의존성 누락: {dep}")

    settings = (ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
    for needle in ["pluginManagement", "google()", "mavenCentral()", "include(\":app\")"]:
        if needle not in settings:
            err(f"settings.gradle.kts 에 {needle} 없음")

    root_gradle = (ROOT / "build.gradle.kts").read_text(encoding="utf-8")
    agp = re.search(r'id\("com\.android\.application"\)\s+version\s+"([^"]+)"', root_gradle)
    kotlin = re.search(r'id\("org\.jetbrains\.kotlin\.android"\)\s+version\s+"([^"]+)"', root_gradle)
    if not agp:
        err("AGP 버전 선언 없음")
    elif agp.group(1) != "8.5.2":
        warn(f"AGP 버전 {agp.group(1)} (Gradle 8.7 호환은 8.5~8.6)")
    if not kotlin:
        err("Kotlin 플러그인 버전 선언 없음")


# -------------------------------------------------------------------- workflow

def check_workflow() -> None:
    path = ROOT / ".github" / "workflows" / "build-apk.yml"
    if not path.exists():
        err("워크플로우 파일 없음")
        return
    text = path.read_text(encoding="utf-8")
    try:
        import yaml  # type: ignore

        data = yaml.safe_load(text)
    except Exception as exc:  # noqa: BLE001
        err(f"워크플로우 YAML 파싱 실패: {exc}")
        return

    if not isinstance(data, dict):
        err("워크플로우 YAML 구조가 사전이 아님")
        return
    if True not in data and "on" not in data:
        err("워크플로우에 on 트리거가 없음")

    jobs = data.get("jobs") or {}
    steps = []
    for job in jobs.values():
        steps.extend(job.get("steps") or [])
    uses = [str(s.get("uses", "")) for s in steps]
    for needle in [
        "actions/checkout@v4",
        "actions/setup-java@v4",
        "gradle/actions/setup-gradle@v4",
        "actions/upload-artifact@v4",
    ]:
        if not any(u.startswith(needle) for u in uses):
            err(f"워크플로우 스텝 누락: {needle}")

    runs = " ".join(str(s.get("run", "")) for s in steps)
    if "assembleDebug" not in runs:
        err("워크플로우에 assembleDebug 실행이 없음")
    if "gradle-version" not in text or "8.7" not in text:
        err("워크플로우에 gradle-version 8.7 설정이 없음")
    if "app/build/outputs/apk/debug/app-debug.apk" not in text:
        err("워크플로우 artifact 경로 확인 필요")


# ------------------------------------------------------------------------ main

def main() -> int:
    trees = check_xml_wellformed()
    res = collect_resources(trees)
    check_references(trees, res)
    layout_ids = check_layout_ids(trees)
    check_kotlin(trees, res, layout_ids)
    check_manifest_classes(trees)
    check_car_screen()
    check_car_mode_switch()
    check_car_webview_recovery()
    check_background_playback()
    check_gradle()
    check_workflow()

    print("== 리소스 요약 ==")
    for key in ("string", "color", "drawable", "layout", "style", "xml", "mipmap"):
        print(f"  {key:9s}: {sorted(res.get(key, set()))}")

    if warnings:
        print("\n== 경고 ==")
        for w in warnings:
            print("  !", w)

    if errors:
        print("\n== 오류 ==")
        for e in errors:
            print("  x", e)
        print(f"\n실패: 오류 {len(errors)}건, 경고 {len(warnings)}건")
        return 1

    print(f"\n통과: 오류 0건, 경고 {len(warnings)}건")
    return 0


if __name__ == "__main__":
    sys.exit(main())
