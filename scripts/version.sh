#!/usr/bin/env bash
# Single-source version management for vela-otp.
#
# VERSION (repo root) is the source of truth and follows SemVer 2.0.0 (MAJOR.MINOR.PATCH).
# The watch app and the Android companion share one project version. Android/QuickApp build
# numbers are derived from it: versionCode = MAJOR * 10000 + MINOR * 100 + PATCH.
#
# Usage:
#   scripts/version.sh check               # verify every version field matches VERSION
#   scripts/version.sh set X.Y.Z           # set an explicit version and update all files
#   scripts/version.sh bump patch|minor|major   # bump VERSION and update all files
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MODE="${1:-check}"
ARG="${2:-}"

python3 - "$ROOT" "$MODE" "$ARG" <<'PY'
import json, re, sys
from pathlib import Path

root = Path(sys.argv[1])
mode = sys.argv[2]
arg = sys.argv[3]
ver_file = root / "VERSION"
SEMVER = re.compile(r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$")

def parse(v: str):
    m = SEMVER.match(v)
    if not m:
        sys.exit(f"error: '{v}' is not a SemVer MAJOR.MINOR.PATCH string")
    major, minor, patch = (int(x) for x in m.groups())
    if minor > 99 or patch > 99:
        sys.exit("error: MINOR and PATCH must stay below 100 (versionCode = major*10000 + minor*100 + patch)")
    return major, minor, patch

def version_code(major: int, minor: int, patch: int) -> int:
    return major * 10000 + minor * 100 + patch

def edit(path: Path, pattern: str, repl: str, count: int = 1) -> None:
    text = path.read_text(encoding="utf-8")
    new, n = re.subn(pattern, repl, text, count=count, flags=re.M)
    if n != count:
        sys.exit(f"error: pattern not found ({n}/{count}) in {path.relative_to(root)}")
    path.write_text(new, encoding="utf-8")

def apply(version: str) -> None:
    major, minor, patch = parse(version)
    code = version_code(major, minor, patch)
    ver_file.write_text(version + "\n", encoding="utf-8")

    # Watch app: manifest (versionName/versionCode), settings page constant, npm package.
    manifest = root / "watch-app/src/manifest.json"
    edit(manifest, r'"versionName":\s*"[^"]*"', f'"versionName": "{version}"')
    edit(manifest, r'"versionCode":\s*\d+', f'"versionCode": {code}')
    # sanity: keep the JSON valid
    json.loads(manifest.read_text(encoding="utf-8"))
    edit(root / "watch-app/src/pages/settings/index.ux", r"const VERSION = '[^']*'", f"const VERSION = '{version}'")
    edit(root / "watch-app/package.json", r'"version":\s*"[^"]*"', f'"version": "{version}"')

    # Android companion: Gradle defaultConfig + the in-app "about" constant.
    gradle = root / "android-companion/app/build.gradle.kts"
    edit(gradle, r"versionCode = \d+", f"versionCode = {code}")
    edit(gradle, r'versionName = "[^"]*"', f'versionName = "{version}"')
    edit(root / "android-companion/app/src/main/java/dev/velaotp/app/ui/CompanionScreen.kt",
         r'private const val APP_VERSION = "v[^"]*"', f'private const val APP_VERSION = "v{version}"')

    # User-facing docs that quote the current release.
    usage = root / "docs/usage.md"
    edit(usage, r"^适用版本：.*$", f"适用版本：{version}（手表端与手机端共用同一版本号）。")

def read_parts(path: Path, pattern: str):
    m = re.search(pattern, path.read_text(encoding="utf-8"), flags=re.M)
    return m.group(1) if m else None

def check() -> None:
    if not ver_file.exists():
        sys.exit("error: VERSION file is missing")
    version = ver_file.read_text(encoding="utf-8").strip()
    major, minor, patch = parse(version)
    code = str(version_code(major, minor, patch))
    # fields that must literally equal VERSION
    expected = {
        "watch-app/src/manifest.json versionName": read_parts(root / "watch-app/src/manifest.json", r'"versionName":\s*"([^"]*)"'),
        "watch-app/package.json version": read_parts(root / "watch-app/package.json", r'"version":\s*"([^"]*)"'),
        "watch-app/src/pages/settings/index.ux VERSION": read_parts(root / "watch-app/src/pages/settings/index.ux", r"const VERSION = '([^']*)'"),
        "android-companion versionName": read_parts(root / "android-companion/app/build.gradle.kts", r'versionName = "([^"]*)"'),
        "CompanionScreen.kt APP_VERSION": read_parts(root / "android-companion/app/src/main/java/dev/velaotp/app/ui/CompanionScreen.kt", r'private const val APP_VERSION = "v([^"]*)"'),
        "docs/usage.md": read_parts(root / "docs/usage.md", r"^适用版本：([^\s（]+)"),
    }
    # build numbers derived from VERSION
    codes = {
        "watch-app/src/manifest.json versionCode": read_parts(root / "watch-app/src/manifest.json", r'"versionCode":\s*(\d+)'),
        "android-companion versionCode": read_parts(root / "android-companion/app/build.gradle.kts", r"versionCode = (\d+)"),
    }
    bad = {k: (v, version) for k, v in expected.items() if v != version}
    bad.update({k: (v, code) for k, v in codes.items() if v != code})
    if bad:
        for k, (got, want) in bad.items():
            print(f"  {k}: {got!r}, expected {want!r}")
        sys.exit("error: version fields out of sync with VERSION; run scripts/version.sh set " + version)
    print(f"version ok: {version} (versionCode {code})")

if mode == "check":
    check()
elif mode == "set":
    parse(arg)
    apply(arg)
    print(f"version set to {arg} (versionCode {version_code(*parse(arg))})")
elif mode == "bump":
    cur = ver_file.read_text(encoding="utf-8").strip()
    major, minor, patch = parse(cur)
    if arg == "major":
        nxt = (major + 1, 0, 0)
    elif arg == "minor":
        nxt = (major, minor + 1, 0)
    elif arg == "patch":
        nxt = (major, minor, patch + 1)
    else:
        sys.exit("usage: scripts/version.sh bump patch|minor|major")
    new = ".".join(map(str, nxt))
    parse(new)
    apply(new)
    print(f"version bumped {cur} -> {new} (versionCode {version_code(*nxt)})")
else:
    sys.exit("usage: scripts/version.sh check | set X.Y.Z | bump patch|minor|major")
PY
