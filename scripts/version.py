#!/usr/bin/env python3
"""Keep Plowmap's version numbers in step.

The root ``VERSION`` file is the source of truth. It is copied into:

* ``solver/src/plowmap_solver/__init__.py`` (``__version__``, used by the wheel)
* ``web/package.json`` and ``web/package-lock.json``
* ``android/gradle.properties`` (``VERSION_NAME``; versionCode is derived from it)

Build numbers are not stored: CI passes its run number as ``BUILD_NUMBER``.

Usage::

    python scripts/version.py show
    python scripts/version.py check [--tag v1.2.3]
    python scripts/version.py set 1.2.3
    python scripts/version.py bump {major,minor,patch}
    python scripts/version.py notes [1.2.3]     # release notes from CHANGELOG.md
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
VERSION_FILE = ROOT / "VERSION"
SOLVER_INIT = ROOT / "solver" / "src" / "plowmap_solver" / "__init__.py"
PACKAGE_JSON = ROOT / "web" / "package.json"
PACKAGE_LOCK = ROOT / "web" / "package-lock.json"
GRADLE_PROPS = ROOT / "android" / "gradle.properties"
CHANGELOG = ROOT / "CHANGELOG.md"

SEMVER = re.compile(r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-([0-9A-Za-z.-]+))?$")
INIT_RE = re.compile(r'^__version__ = "([^"]+)"$', re.M)
GRADLE_RE = re.compile(r"^VERSION_NAME=(.+)$", re.M)


def read_versions() -> dict[str, str]:
    lock = json.loads(PACKAGE_LOCK.read_text())
    init = INIT_RE.search(SOLVER_INIT.read_text())
    gradle = GRADLE_RE.search(GRADLE_PROPS.read_text())
    return {
        "VERSION": VERSION_FILE.read_text().strip(),
        "solver/__init__.py": init.group(1) if init else "<missing>",
        "web/package.json": json.loads(PACKAGE_JSON.read_text())["version"],
        "web/package-lock.json": lock["version"],
        "web/package-lock.json (root package)": lock["packages"][""]["version"],
        "android/gradle.properties": gradle.group(1).strip() if gradle else "<missing>",
    }


def validate(version: str) -> str:
    match = SEMVER.match(version)
    if not match:
        sys.exit(f"error: {version!r} is not a semantic version (MAJOR.MINOR.PATCH)")
    major, minor, patch = (int(match.group(i)) for i in (1, 2, 3))
    if minor > 99 or patch > 99:
        sys.exit("error: minor and patch must be at most 99 (Android versionCode scheme)")
    return version


def _indent_of(text: str) -> str | int:
    """The indentation a JSON file already uses (npm keeps package.json's tabs)."""
    match = re.search(r"\n([ \t]+)\S", text)
    if not match:
        return 2
    unit = match.group(1)
    return unit if unit.startswith("\t") else len(unit)


def android_version_code(version: str) -> int:
    major, minor, patch = (int(p) for p in version.split("-")[0].split("."))
    return major * 10_000 + minor * 100 + patch


def write_version(version: str) -> None:
    validate(version)
    VERSION_FILE.write_text(version + "\n")
    SOLVER_INIT.write_text(INIT_RE.sub(f'__version__ = "{version}"', SOLVER_INIT.read_text()))
    for path in (PACKAGE_JSON, PACKAGE_LOCK):
        text = path.read_text()
        data = json.loads(text)
        data["version"] = version
        if path == PACKAGE_LOCK:
            data["packages"][""]["version"] = version
        path.write_text(json.dumps(data, indent=_indent_of(text), ensure_ascii=False) + "\n")
    GRADLE_PROPS.write_text(GRADLE_RE.sub(f"VERSION_NAME={version}", GRADLE_PROPS.read_text()))


def cmd_show(_: argparse.Namespace) -> int:
    version = VERSION_FILE.read_text().strip()
    print(version)
    return 0


def cmd_check(args: argparse.Namespace) -> int:
    versions = read_versions()
    expected = versions["VERSION"]
    validate(expected)
    ok = True
    for where, found in versions.items():
        mark = "ok" if found == expected else "MISMATCH"
        ok &= found == expected
        print(f"  {mark:8} {where:40} {found}")
    if args.tag:
        tag = args.tag.removeprefix("refs/tags/")
        if tag != f"v{expected}":
            print(f"  MISMATCH tag {tag} does not match VERSION {expected} (expected v{expected})")
            ok = False
        else:
            print(f"  ok       tag {tag}")
    if expected not in notes_for(expected, quiet=True):
        print(f"  MISSING  CHANGELOG.md has no section for {expected}")
        ok = False
    print(f"Android versionCode: {android_version_code(expected)}")
    return 0 if ok else 1


def notes_for(version: str, quiet: bool = False) -> str:
    text = CHANGELOG.read_text() if CHANGELOG.exists() else ""
    pattern = re.compile(rf"^## \[{re.escape(version)}\][^\n]*\n(.*?)(?=^## \[|\Z)", re.M | re.S)
    match = pattern.search(text)
    if not match:
        if quiet:
            return ""
        sys.exit(f"error: CHANGELOG.md has no '## [{version}]' section")
    return f"## [{version}]\n" + match.group(1).strip() + "\n"


def cmd_notes(args: argparse.Namespace) -> int:
    version = args.version or VERSION_FILE.read_text().strip()
    body = notes_for(version)
    # drop the heading line; the release title already names the version
    sys.stdout.write(body.split("\n", 1)[1])
    return 0


def cmd_set(args: argparse.Namespace) -> int:
    write_version(args.version)
    print(f"Version set to {args.version}. Add a '## [{args.version}]' section to CHANGELOG.md.")
    return 0


def cmd_bump(args: argparse.Namespace) -> int:
    current = VERSION_FILE.read_text().strip().split("-")[0]
    major, minor, patch = (int(p) for p in current.split("."))
    if args.part == "major":
        new = f"{major + 1}.0.0"
    elif args.part == "minor":
        new = f"{major}.{minor + 1}.0"
    else:
        new = f"{major}.{minor}.{patch + 1}"
    write_version(new)
    print(f"{current} -> {new}. Add a '## [{new}]' section to CHANGELOG.md.")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("show").set_defaults(func=cmd_show)
    p = sub.add_parser("check")
    p.add_argument("--tag", help="git tag that must match, e.g. v1.2.3")
    p.set_defaults(func=cmd_check)
    p = sub.add_parser("set")
    p.add_argument("version")
    p.set_defaults(func=cmd_set)
    p = sub.add_parser("bump")
    p.add_argument("part", choices=["major", "minor", "patch"])
    p.set_defaults(func=cmd_bump)
    p = sub.add_parser("notes")
    p.add_argument("version", nargs="?")
    p.set_defaults(func=cmd_notes)
    args = parser.parse_args()
    return int(args.func(args))


if __name__ == "__main__":
    raise SystemExit(main())
