#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""MicMask 分层依赖检查（轻量静态守卫，不依赖 Gradle）。

分层规则（由下往上）：
  L1 基础/公共：core(:core 纯 JVM)、beacon(:beacon)、app 根包基础工具（L/tr/Prefs/Dirs/...）
  L2 音频/DSP：inject 里的纯 DSP 类 + 根包 AudioIo/SoftAecDsp/SoundBoard/TtsEngine...
  L3 能力/服务：inject 控制器、link、repo、update、backup、platform 端口
  L4 应用编排：MainViewModel / UiState / 各 Service / MainActivity
  L5 界面：ui2、ui2.glass、ui.theme

只检查最容易反向的几条硬边界，发现违规退出码 1。
"""
from __future__ import annotations
import re, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "app/src/main/kotlin/com/taocrypt/micmask"
CORE = ROOT / "core/src/main"
BEACON = ROOT / "beacon/src/main"
violations: list[str] = []

def read(p: Path) -> str:
    try:
        return p.read_text(encoding="utf-8", errors="replace")
    except Exception:
        return ""

def strip_code(src: str) -> str:
    """去掉 // 与 /* */ 注释，保留字符串字面量但把内容替换为空串，避免注释/文案误报。"""
    out = []
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        if c == "/" and i + 1 < n and src[i + 1] == "/":
            j = src.find("\n", i)
            i = n if j < 0 else j
        elif c == "/" and i + 1 < n and src[i + 1] == "*":
            j = src.find("*/", i + 2)
            i = n if j < 0 else j + 2
        elif c == '"':
            # 粗略跳过普通/三引号字符串
            triple = src.startswith('"""', i)
            q = '"""' if triple else '"'
            j = i + len(q)
            while j < n:
                if src[j] == "\\":
                    j += 2; continue
                if src.startswith(q, j):
                    j += len(q); break
                j += 1
            out.append('""')
            i = j
        else:
            out.append(c); i += 1
    return "".join(out)

def add(rel: str, msg: str) -> None:
    violations.append(f"{rel}: {msg}")

def imports_of(rel: Path) -> list[str]:
    return re.findall(r"^import\s+([\w.]+)", read(rel), re.M)

# ---------- 1) Gradle 模块依赖图（读 build.gradle.kts 里的 project(":xxx")） ----------
def gradle_project_deps(path: Path) -> set[str]:
    return set(re.findall(r'project\("(:[\w-]+)"\)', read(path)))

mod_files = {
    ":app": ROOT / "app/build.gradle.kts",
    ":core": ROOT / "core/build.gradle.kts",
    ":beacon": ROOT / "beacon/build.gradle.kts",
    ":cli": ROOT / "cli/build.gradle.kts",
    ":perftest": ROOT / "testapps/perftest/build.gradle.kts",
    ":audiodiag": ROOT / "testapps/audiodiag/build.gradle.kts",
}
mods = {m: gradle_project_deps(f) for m, f in mod_files.items()}
allowed_mod_deps = {
    ":app": {":core", ":beacon"},
    ":core": set(),
    ":beacon": set(),
    ":cli": {":core"},
    ":perftest": set(),
    ":audiodiag": set(),
}
for m, deps in mods.items():
    for d in sorted(deps - allowed_mod_deps.get(m, set())):
        add(f"build.gradle.kts({m})", f"不允许的模块依赖：{m} -> {d}")

# 检查 :core 是纯 Kotlin/JVM：不依赖 Android / app
for p in CORE.rglob("*.kt"):
    code = strip_code(read(p))
    if re.search(r"\bimport\s+android\.", code) or "com.taocrypt.micmask" in code:
        add(str(p.relative_to(ROOT)), ":core 必须是纯 JVM，不得依赖 Android 或 app")

# 检查 :beacon 不反向依赖 app
for p in list(BEACON.rglob("*.kt")) + list(BEACON.rglob("*.java")):
    code = strip_code(read(p))
    if "com.taocrypt.micmask" in code:
        add(str(p.relative_to(ROOT)), ":beacon 不得依赖 app（com.taocrypt.micmask）")

if not APP.exists():
    print("找不到 app 源码目录:", APP)
    sys.exit(2)

def app_files():
    return sorted(APP.rglob("*.kt"))

# ---------- 2) 包级规则 ----------
FORBIDDEN_FOR_INJECT = ("ui2", "ui.", "link.", "repo.", "update.", "backup.")
FORBIDDEN_FOR_THEME = ("inject.", "link.", "ui2.", "repo.", "update.", "backup.")
FORBIDDEN_FOR_PLATFORM = ("inject.", "link.", "ui2.", "ui.", "repo.", "update.", "backup.")

for p in app_files():
    rel = p.relative_to(APP).as_posix()
    code = strip_code(read(p))
    text = read(p)
    imps = imports_of(p)

    # inject 实现不能反向依赖 UI / 其它功能层
    if rel.startswith("inject/") and rel.endswith(".kt"):
        for im in imps:
            if any(im.startswith("com.taocrypt.micmask." + f.rstrip(".")) for f in FORBIDDEN_FOR_INJECT):
                add(rel, f"inject 不得依赖上层包：{im}")
        # 排除注释后仍出现显式全限定引用也检查
        for m in re.finditer(r"com\.taocrypt\.micmask\.(ui2|link|repo|update|backup)\.", code):
            add(rel, f"inject 不得引用上层类型：{m.group(0)}")
        for m in re.finditer(r"com\.taocrypt\.micmask\.ui\.theme\.", code):
            add(rel, "inject 不得引用 UI 主题")

    # platform 是端口契约层：只能依赖标准库/根基础类型，不得依赖实现包
    if rel.startswith("platform/"):
        for im in imps:
            if any(im.startswith("com.taocrypt.micmask." + f.rstrip(".")) for f in FORBIDDEN_FOR_PLATFORM):
                add(rel, f"platform 端口层不得依赖实现包：{im}")
        for m in re.finditer(r"com\.taocrypt\.micmask\.(inject|link|ui2|ui|repo|update|backup)\.", code):
            add(rel, f"platform 端口层不得引用实现类型：{m.group(0)}")

    # ui/themes 共享主题：不得依赖任何业务/功能包
    if rel.startswith("ui/theme/"):
        for im in imps:
            if any(im.startswith("com.taocrypt.micmask." + f.rstrip(".")) for f in FORBIDDEN_FOR_THEME):
                add(rel, f"ui.theme 不得依赖业务包：{im}")

    # LogcatFeed（日志基础设施）不得依赖 inject
    if rel == "LogcatFeed.kt":
        if "import com.taocrypt.micmask.inject." in text or re.search(r"\bMicInjector\b", code):
            add(rel, "LogcatFeed 不得直接依赖 MicInjector（请走 platform.ShellRunner）")

# 根包（L1-L4 混排）不得 import/引用 ui2，唯一例外：MainActivity 作为应用入口挂载 V2App
for p in APP.glob("*.kt"):
    rel = p.relative_to(APP).as_posix()
    if rel == "MainActivity.kt":
        continue
    code = strip_code(read(p))
    if "com.taocrypt.micmask.ui2" in code:
        add(rel, "根包/服务层不得反向依赖 ui2（界面层）；需要共享数据请下沉到 inject/domain 或调用 ViewModel")

# ui2.glass 只能依赖 compose/androidx 与自身
for p in (APP / "ui2/glass").glob("*.kt"):
    rel = p.relative_to(APP).as_posix()
    for im in imports_of(p):
        if im.startswith("com.taocrypt.micmask") and not im.startswith("com.taocrypt.micmask.ui2.glass"):
            add(rel, f"ui2.glass 只能依赖自身：{im}")

if violations:
    print("分层依赖检查失败：")
    for v in violations:
        print(" -", v)
    sys.exit(1)

print(f"分层依赖检查通过（app {len(app_files())} 个 .kt；模块依赖 {mods}；core/beacon 边界正常；无反向依赖违规）")
