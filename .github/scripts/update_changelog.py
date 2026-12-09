#!/usr/bin/env python3
"""
CTECS Dynamic Dual-Channel (Stable & Beta) Changelog Generator & Validator.

Maintains repository root `changelog.json` automatically from Git commits and
merged pull requests between the previous build in the same release channel
and the current build.

Schema:
{
  "app": "CTECS",
  "last_updated": "AUTO_TIMESTAMP",
  "stable": {
    "latest_version": "AUTO_VERSION",
    "latest_build": "AUTO_BUILD",
    "releases": [
      {
        "version": "...",
        "build": "...",
        "previous_version": "...",
        "previous_build": "...",
        "date": "YYYY-MM-DD",
        "channel": "stable",
        "changes": [
          { "category": "New Features", "items": ["..."] }
        ]
      }
    ]
  },
  "beta": {
    "latest_version": "AUTO_VERSION",
    "latest_build": "AUTO_BUILD",
    "releases": [...]
  }
}

Design rules:
- Zero external dependencies (Python 3 stdlib only).
- Keeps Stable and Beta release histories strictly separated.
- Categorises verified changes into:
    New Features, Bug Fixes, Enhancements, Performance Improvements, UI/UX Improvements
- Filters merge commits, bot commits, CI/chore/test/docs noise, and automated changelog commits.
- Falls back strictly to:
    - Minor Bugs Fixed.
    - New features and enhancement added.
  ONLY when no meaningful user-facing changes exist.
- Preserves earlier release history, prevents duplicate entries, and validates JSON atomically.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple

APP_NAME = "CTECS"
CHANNELS: Tuple[str, str] = ("stable", "beta")

SUPPORTED_CATEGORIES: Tuple[str, ...] = (
    "New Features",
    "Bug Fixes",
    "Enhancements",
    "Performance Improvements",
    "UI/UX Improvements",
)

DEFAULT_BUG_FIX_ITEM = "Minor Bugs Fixed."
DEFAULT_FEATURE_ITEM = "New features and enhancement added."

SEMVER_RE = re.compile(
    r"^v?(\d+)\.(\d+)(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?$"
)
ISO_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")

SKIP_COMMIT_MARKERS = ("[skip ci]", "[ci skip]", "[changelog skip]", "[no changelog]")
BOT_AUTHORS = ("github-actions[bot]", "dependabot[bot]", "renovate[bot]")

MEANINGLESS_MESSAGES = {
    "wip",
    "work in progress",
    "update",
    "updated",
    "updates",
    "fix",
    "fixed",
    "fixes",
    "temp",
    "tmp",
    "test",
    "testing",
    "asdf",
    "asd",
    "qwerty",
    "minor",
    "changes",
    "misc",
    "cleanup",
    "clean up",
    "format",
    "formatting",
    "lint",
    "initial commit",
    "commit",
    "save",
    "checkpoint",
    "bump",
    "version bump",
    "bump version",
    "release",
    "sync",
    "merge",
}

NOISE_PREFIX_RE = re.compile(
    r"^(?:merge\s+pull\s+request|merge\s+branch|merge\s+remote-tracking|"
    r"revert\s+|chore|ci|build|docs|doc|test|tests|style|deps|dep|"
    r"co-authored-by:|signed-off-by:|release\s+v?\d|bump\s+version)\b",
    re.IGNORECASE,
)

CONVENTIONAL_RE = re.compile(
    r"^(?P<type>feat|feature|add|added|fix|fixed|bugfix|hotfix|perf|performance|"
    r"enhance|enhancement|improve|improved|improvement|ui|ux|design|refactor|update)"
    r"(?:\((?P<scope>[^)]+)\))?!?:\s*(?P<rest>.+)$",
    re.IGNORECASE,
)

MARKDOWN_LINK_RE = re.compile(r"\[([^\]]*)\]\(([^)]*)\)")
URL_RE = re.compile(r"https?://\S+", re.IGNORECASE)
AUTHOR_PR_RE = re.compile(r"\s+by\s+@[A-Za-z0-9_\-]+(?:\s+in\s+\S*)?", re.IGNORECASE)
IN_PR_RE = re.compile(r"\s+in\s+#\d+\b", re.IGNORECASE)
PAREN_REF_RE = re.compile(r"\s*\((?:#\d+|[0-9a-fA-F]{7,40})\)")
BRACKET_REF_RE = re.compile(r"\s*\[(?:#\d+|[0-9a-fA-F]{6,40})\]")
MENTION_RE = re.compile(r"@[A-Za-z0-9_\-]+")
HEX_HASH_RE = re.compile(r"\b[0-9a-fA-F]{7,40}\b")
HTML_TAG_RE = re.compile(r"<[^>]+>")
MULTI_SPACE_RE = re.compile(r"\s{2,}")
VERSION_ONLY_RE = re.compile(
    r"^(?:ctecs\s*)?(?:release\s*)?v?\d+(?:\.\d+)+(?:[.\-_a-z0-9]*)?(?:\s+release)?$",
    re.IGNORECASE,
)
BULLET_PREFIX_RE = re.compile(r"^(?:[-*•+]\s+|\d+[.)]\s+)")


def normalize_version(raw: str) -> str:
    cleaned = (raw or "").strip()
    if cleaned.lower().startswith("v"):
        cleaned = cleaned[1:].strip()
    return cleaned


def is_valid_version(version: str) -> bool:
    return bool(SEMVER_RE.match(normalize_version(version)))


def parse_version_sort_key(version: str) -> Tuple[int, int, int, int, int]:
    """Returns sortable tuple where stable > beta for identical base version."""
    norm = normalize_version(version)
    m = SEMVER_RE.match(norm)
    if not m:
        return (0, 0, 0, 0, 0)
    major = int(m.group(1))
    minor = int(m.group(2))
    patch = int(m.group(3) or 0)
    pre = (m.group(4) or "").lower()
    if not pre:
        return (major, minor, patch, 1, 0)
    beta_nums = re.findall(r"\d+", pre)
    beta_rev = int(beta_nums[-1]) if beta_nums else 0
    return (major, minor, patch, 0, beta_rev)


def compute_build_number(version: str, channel: Optional[str] = None) -> str:
    """
    Mirrors `.github/workflows/release.yml` versionCode calculation:
      - beta:   MAJOR * 100000 + MINOR * 1000 + PATCH * 10 + BETA_REV
      - stable: MAJOR * 100000 + MINOR * 1000 + PATCH * 10
    """
    norm = normalize_version(version)
    m = SEMVER_RE.match(norm)
    if not m:
        return "1"
    major = int(m.group(1))
    minor = int(m.group(2))
    patch = int(m.group(3) or 0)
    resolved_channel = infer_release_type(norm, explicit_type=channel)
    if resolved_channel == "beta":
        pre = m.group(4) or ""
        nums = re.findall(r"\d+", pre)
        beta_rev = int(nums[-1]) if nums else 1
        code = major * 100000 + minor * 1000 + patch * 10 + beta_rev
    else:
        code = major * 100000 + minor * 1000 + patch * 10
    return str(max(1, code))


def infer_release_type(version: str, explicit_type: Optional[str] = None, is_prerelease: bool = False) -> str:
    if explicit_type and explicit_type.strip().lower() in CHANNELS:
        return explicit_type.strip().lower()
    if is_prerelease or any(tag in version.lower() for tag in ("beta", "alpha", "rc")):
        return "beta"
    return "stable"


def normalize_iso_date(raw: Optional[str]) -> str:
    if raw:
        candidate = raw.strip()[:10]
        if ISO_DATE_RE.match(candidate):
            return candidate
    return dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%d")


def utc_now_iso() -> str:
    return dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def sanitize_change_text(raw: str) -> str:
    text = (raw or "").strip()
    if not text:
        return ""

    def _replace_link(match: re.Match[str]) -> str:
        label = match.group(1).strip()
        if not label or label.lower().startswith(("http://", "https://")):
            return ""
        if label.startswith("#") and label[1:].isdigit():
            return ""
        if re.match(r"^[0-9a-fA-F]{6,40}$", label):
            return ""
        return label

    text = MARKDOWN_LINK_RE.sub(_replace_link, text)
    text = URL_RE.sub("", text)
    text = AUTHOR_PR_RE.sub("", text)
    text = IN_PR_RE.sub("", text)
    text = PAREN_REF_RE.sub("", text)
    text = BRACKET_REF_RE.sub("", text)
    text = MENTION_RE.sub("", text)
    text = HEX_HASH_RE.sub("", text)
    text = HTML_TAG_RE.sub(" ", text)
    text = text.replace("**", "").replace("__", "").replace("~~", "").replace("`", "")
    text = re.sub(r"^\s*#+\s*", "", text)
    text = re.sub(r"^\s*>\s*", "", text)
    text = MULTI_SPACE_RE.sub(" ", text).strip(" \t\r\n-–—:")
    if not text:
        return ""
    text = text[0].upper() + text[1:]
    if text[-1] not in ".!?":
        text += "."
    return text


def is_noise_text(raw: str) -> bool:
    line = (raw or "").strip()
    if not line:
        return True
    lower = line.lower()
    if any(marker in lower for marker in SKIP_COMMIT_MARKERS):
        return True
    if line in ("---", "***", "___") or line.startswith("!["):
        return True
    if lower.startswith(("http://", "https://")):
        return True
    if any(
        phrase in lower
        for phrase in (
            "full changelog",
            "new contributors",
            "made their first contribution",
            "generated by",
            "what's changed",
            "changelog.json",
            "update changelog",
            "auto-update changelog",
        )
    ):
        return True
    if NOISE_PREFIX_RE.match(line):
        return True
    if VERSION_ONLY_RE.match(line.replace("*", "").strip()):
        return True

    stripped_alpha = re.sub(r"[^a-z0-9\s]", "", lower).strip()
    if stripped_alpha in MEANINGLESS_MESSAGES:
        return True
    words = [w for w in stripped_alpha.split() if len(w) > 1]
    if len(stripped_alpha) < 6 or len(words) < 2:
        return True
    return False


def detect_heading_category(line: str) -> Optional[str]:
    stripped = line.strip()
    is_heading = (
        stripped.startswith("#")
        or (stripped.endswith(":") and len(stripped) <= 48)
        or (stripped.startswith("**") and stripped.endswith("**") and len(stripped) <= 48)
    )
    if not is_heading:
        return None
    norm = stripped.lstrip("# ").replace("*", "").rstrip(": ").strip().lower()
    if any(k in norm for k in ("new feature", "feature", "added", "highlights")):
        return "New Features"
    if any(k in norm for k in ("bug fix", "bugfix", "fix", "fixed", "hotfix")):
        return "Bug Fixes"
    if any(k in norm for k in ("performance", "speed", "optimiz", "memory")):
        return "Performance Improvements"
    if any(k in norm for k in ("ui/ux", "ui ", "ux ", "interface", "design", "layout", "theme")):
        return "UI/UX Improvements"
    if any(k in norm for k in ("enhanc", "improv", "change", "update")):
        return "Enhancements"
    return None


def classify_change(raw_text: str, section_hint: Optional[str] = None) -> Optional[Tuple[str, str]]:
    """Returns (category, sanitized_message) or None if noise/meaningless."""
    raw = (raw_text or "").strip()
    if not raw or is_noise_text(raw):
        return None

    conv_match = CONVENTIONAL_RE.match(raw)
    commit_type = None
    scope = ""
    candidate = raw
    if conv_match:
        commit_type = conv_match.group("type").lower()
        scope = (conv_match.group("scope") or "").lower()
        candidate = conv_match.group("rest").strip()
        if is_noise_text(candidate):
            return None

    sanitized = sanitize_change_text(candidate)
    if not sanitized or is_noise_text(sanitized.rstrip(".")):
        return None

    lower = f"{scope} {sanitized}".lower()

    if commit_type in ("fix", "fixed", "bugfix", "hotfix"):
        return ("Bug Fixes", sanitized)
    if commit_type in ("perf", "performance"):
        return ("Performance Improvements", sanitized)
    if commit_type in ("ui", "ux", "design"):
        return ("UI/UX Improvements", sanitized)
    if commit_type in ("enhance", "enhancement", "improve", "improved", "improvement"):
        return ("Enhancements", sanitized)
    if commit_type in ("feat", "feature", "add", "added"):
        return ("New Features", sanitized)

    if section_hint in SUPPORTED_CATEGORIES:
        return (section_hint, sanitized)

    if any(k in lower for k in ("fix", "bug", "crash", "resolve", "prevent", "error", "issue", "hang", "freeze", "oom")):
        return ("Bug Fixes", sanitized)
    if any(k in lower for k in ("performance", "faster", "speed", "optimi", "memory", "latency", "cache", "stream")):
        return ("Performance Improvements", sanitized)
    if any(k in lower for k in ("ui ", "ux ", "button", "dialog", "theme", "layout", "screen", "navigation", "dark mode", "icon", "card")):
        return ("UI/UX Improvements", sanitized)
    if any(k in lower for k in ("add ", "added ", "new ", "support ", "implement", "introduce", "create ", "enable ")):
        return ("New Features", sanitized)
    if any(k in lower for k in ("improv", "enhanc", "upgrad", "refin", "better", "move ", "moved ", "relocat", "updat")):
        return ("Enhancements", sanitized)

    return ("Enhancements", sanitized)


def extract_changes_from_text_block(block: str) -> List[Tuple[str, str]]:
    """Extracts categorized items from a PR description or release body."""
    if not block or not block.strip():
        return []
    results: List[Tuple[str, str]] = []
    current_section: Optional[str] = None
    found_bullets = False
    prose_candidates: List[Tuple[Optional[str], str]] = []

    for raw_line in block.splitlines():
        line = raw_line.strip()
        if not line:
            continue
        heading_cat = detect_heading_category(line)
        if heading_cat:
            current_section = heading_cat
            continue
        if line.startswith("#"):
            continue
        if BULLET_PREFIX_RE.match(line):
            found_bullets = True
            content = BULLET_PREFIX_RE.sub("", line).strip()
            classified = classify_change(content, section_hint=current_section)
            if classified:
                results.append(classified)
        else:
            prose_candidates.append((current_section, line))

    if not found_bullets:
        for hint, line in prose_candidates:
            classified = classify_change(line, section_hint=hint)
            if classified:
                results.append(classified)

    return results


def default_changes_groups() -> List[Dict[str, Any]]:
    return [
        {"category": "Bug Fixes", "items": [DEFAULT_BUG_FIX_ITEM]},
        {"category": "New Features", "items": [DEFAULT_FEATURE_ITEM]},
    ]


def is_default_only_changes(changes: Sequence[Dict[str, Any]]) -> bool:
    all_items = {
        item.strip().lower()
        for group in changes
        for item in group.get("items", [])
        if isinstance(item, str) and item.strip()
    }
    defaults = {DEFAULT_BUG_FIX_ITEM.lower(), DEFAULT_FEATURE_ITEM.lower()}
    return bool(all_items) and all_items.issubset(defaults)


def merge_category_changes(
    existing_changes: Sequence[Dict[str, Any]],
    new_pairs: Sequence[Tuple[str, str]],
    ensure_default_if_empty: bool = False,
) -> List[Dict[str, Any]]:
    """
    Merges newly discovered (category, item) pairs into existing release changes while:
    - Preserving manually maintained entries
    - Replacing placeholder default items once real changes arrive
    - Preventing case-insensitive duplicates
    - Keeping categories ordered consistently
    """
    by_cat: Dict[str, List[str]] = {}
    seen_global: set[str] = set()

    base_groups = [] if (new_pairs and is_default_only_changes(existing_changes)) else list(existing_changes)

    for group in base_groups:
        cat = str(group.get("category", "")).strip() or "Enhancements"
        items = group.get("items", [])
        if not isinstance(items, list):
            continue
        for item in items:
            if not isinstance(item, str):
                continue
            cleaned = item.strip()
            if not cleaned:
                continue
            dedupe_key = cleaned.lower().rstrip(".")
            if dedupe_key in seen_global:
                continue
            seen_global.add(dedupe_key)
            by_cat.setdefault(cat, []).append(cleaned)

    for cat, text in new_pairs:
        norm_cat = cat if cat in SUPPORTED_CATEGORIES else "Enhancements"
        cleaned = text.strip()
        if not cleaned:
            continue
        dedupe_key = cleaned.lower().rstrip(".")
        if dedupe_key in seen_global:
            continue
        seen_global.add(dedupe_key)
        by_cat.setdefault(norm_cat, []).append(cleaned)

    ordered: List[Dict[str, Any]] = []
    for cat in SUPPORTED_CATEGORIES:
        if by_cat.get(cat):
            ordered.append({"category": cat, "items": by_cat[cat]})
    for cat, items in by_cat.items():
        if cat not in SUPPORTED_CATEGORIES and items:
            ordered.append({"category": cat, "items": items})

    if not ordered and ensure_default_if_empty:
        return default_changes_groups()
    return ordered


def _empty_channel_block() -> Dict[str, Any]:
    return {
        "latest_version": "",
        "latest_build": "",
        "releases": [],
    }


def _normalize_release_record(raw: Dict[str, Any], forced_channel: Optional[str] = None) -> Optional[Dict[str, Any]]:
    version = normalize_version(str(raw.get("version", "")))
    if not is_valid_version(version):
        return None
    raw_channel = forced_channel or str(raw.get("channel") or raw.get("release_type") or "")
    channel = infer_release_type(version, explicit_type=raw_channel)
    build = str(raw.get("build") or "").strip() or compute_build_number(version, channel)
    prev_ver = normalize_version(str(raw.get("previous_version") or ""))
    prev_build = str(raw.get("previous_build") or "").strip()
    if prev_ver and not prev_build:
        prev_build = compute_build_number(prev_ver, channel)
    date_val = normalize_iso_date(str(raw.get("date") or raw.get("release_date") or ""))
    changes = merge_category_changes(raw.get("changes") or [], [], ensure_default_if_empty=True)
    return {
        "version": version,
        "build": build,
        "previous_version": prev_ver,
        "previous_build": prev_build,
        "date": date_val,
        "channel": channel,
        "changes": changes,
    }


def _sort_and_link_channel_releases(releases: Sequence[Dict[str, Any]], channel: str) -> List[Dict[str, Any]]:
    """
    Sorts releases newest-first within a channel, deduplicates by semantic version,
    and fills in missing previous_version / previous_build links chronologically.
    """
    dedup: Dict[str, Dict[str, Any]] = {}
    for raw in releases:
        rec = _normalize_release_record(raw, forced_channel=channel)
        if not rec:
            continue
        key = rec["version"].lower()
        if key not in dedup:
            dedup[key] = rec
        else:
            existing = dedup[key]
            existing["changes"] = merge_category_changes(
                existing["changes"],
                [
                    (g["category"], item)
                    for g in rec["changes"]
                    for item in g.get("items", [])
                ],
                ensure_default_if_empty=True,
            )

    sorted_rels = sorted(
        dedup.values(),
        key=lambda r: (parse_version_sort_key(r["version"]), r["date"]),
        reverse=True,
    )

    # Link previous_version / previous_build when absent from the older entry in the same channel
    for i, rec in enumerate(sorted_rels):
        if i + 1 < len(sorted_rels):
            older = sorted_rels[i + 1]
            if not rec.get("previous_version"):
                rec["previous_version"] = older["version"]
            if not rec.get("previous_build"):
                rec["previous_build"] = older["build"]
        else:
            rec.setdefault("previous_version", "")
            rec.setdefault("previous_build", "")

    return sorted_rels


def _finalize_channel_block(releases: Sequence[Dict[str, Any]], channel: str) -> Dict[str, Any]:
    ordered = _sort_and_link_channel_releases(releases, channel)
    latest_ver = ordered[0]["version"] if ordered else ""
    latest_build = ordered[0]["build"] if ordered else ""
    return {
        "latest_version": latest_ver,
        "latest_build": latest_build,
        "releases": ordered,
    }


def migrate_to_dual_channel(raw_data: Dict[str, Any]) -> Dict[str, Any]:
    """
    Normalizes either the new dual-channel format (`stable` + `beta`) or the legacy
    flat `releases` format into the unified dual-channel structure without losing history.
    """
    stable_pool: List[Dict[str, Any]] = []
    beta_pool: List[Dict[str, Any]] = []

    if isinstance(raw_data.get("stable"), dict):
        stable_pool.extend(
            r for r in raw_data["stable"].get("releases", []) if isinstance(r, dict)
        )
    if isinstance(raw_data.get("beta"), dict):
        beta_pool.extend(
            r for r in raw_data["beta"].get("releases", []) if isinstance(r, dict)
        )

    # Migrate any legacy root-level `releases` array
    if isinstance(raw_data.get("releases"), list):
        for rel in raw_data["releases"]:
            if not isinstance(rel, dict):
                continue
            ver = normalize_version(str(rel.get("version", "")))
            if not is_valid_version(ver):
                continue
            ch = infer_release_type(ver, explicit_type=str(rel.get("channel") or rel.get("release_type") or ""))
            if ch == "beta":
                beta_pool.append(rel)
            else:
                stable_pool.append(rel)

    return {
        "app": str(raw_data.get("app") or APP_NAME).strip() or APP_NAME,
        "last_updated": str(raw_data.get("last_updated") or utc_now_iso()).strip() or utc_now_iso(),
        "stable": _finalize_channel_block(stable_pool, "stable"),
        "beta": _finalize_channel_block(beta_pool, "beta"),
    }


def load_changelog(path: Path) -> Dict[str, Any]:
    if not path.exists():
        return {
            "app": APP_NAME,
            "last_updated": utc_now_iso(),
            "stable": _empty_channel_block(),
            "beta": _empty_channel_block(),
        }
    with path.open("r", encoding="utf-8") as fh:
        raw_data = json.load(fh)
    if not isinstance(raw_data, dict):
        raise ValueError("changelog.json root must be a JSON object")
    return migrate_to_dual_channel(raw_data)


def detect_gradle_version(repo_root: Path) -> Optional[str]:
    gradle_file = repo_root / "app" / "build.gradle.kts"
    if not gradle_file.exists():
        return None
    content = gradle_file.read_text(encoding="utf-8", errors="ignore")
    m = re.search(r'versionName\s*=\s*"([^"]+)"', content)
    if m and is_valid_version(m.group(1)):
        return normalize_version(m.group(1))
    return None


def resolve_target_version(
    data: Dict[str, Any],
    repo_root: Path,
    channel: str,
    explicit_version: Optional[str] = None,
) -> str:
    if explicit_version and is_valid_version(explicit_version):
        return normalize_version(explicit_version)
    ch_block = data.get(channel) if isinstance(data.get(channel), dict) else {}
    latest_ver = normalize_version(str(ch_block.get("latest_version", "")))
    if is_valid_version(latest_ver):
        return latest_ver
    gradle_ver = detect_gradle_version(repo_root)
    if gradle_ver:
        return gradle_ver
    return "1.0.0"


def upsert_channel_release(
    data: Dict[str, Any],
    version: str,
    channel: str,
    release_date: str,
    new_pairs: Sequence[Tuple[str, str]],
    ensure_default_if_empty: bool,
    build_number: Optional[str] = None,
    previous_version: Optional[str] = None,
    previous_build: Optional[str] = None,
) -> Tuple[Dict[str, Any], bool]:
    """
    Inserts or updates a release strictly inside `data[channel]["releases"]`.
    Never modifies the other channel's history.
    Returns (updated_data, changed_flag).
    """
    norm_version = normalize_version(version)
    if not is_valid_version(norm_version):
        raise ValueError(f"Invalid semantic version: {version!r}")
    norm_channel = infer_release_type(norm_version, explicit_type=channel)
    resolved_build = (build_number or "").strip() or compute_build_number(norm_version, norm_channel)
    norm_prev_ver = normalize_version(previous_version or "")
    norm_prev_build = (previous_build or "").strip()
    if norm_prev_ver and not norm_prev_build:
        norm_prev_build = compute_build_number(norm_prev_ver, norm_channel)

    normalized = migrate_to_dual_channel(data)
    ch_block = normalized[norm_channel]
    releases: List[Dict[str, Any]] = [dict(r) for r in ch_block.get("releases", [])]

    existing_idx = next(
        (i for i, r in enumerate(releases) if normalize_version(str(r.get("version", ""))) == norm_version),
        None,
    )

    if existing_idx is not None:
        existing = releases[existing_idx]
        old_changes = existing.get("changes", [])
        merged = merge_category_changes(
            old_changes,
            new_pairs,
            ensure_default_if_empty=ensure_default_if_empty,
        )
        new_prev_ver = norm_prev_ver or existing.get("previous_version", "")
        new_prev_build = norm_prev_build or existing.get("previous_build", "")
        changed = (
            merged != old_changes
            or existing.get("build") != resolved_build
            or existing.get("previous_version", "") != new_prev_ver
            or existing.get("previous_build", "") != new_prev_build
        )
        if not changed:
            return normalized, False
        existing["version"] = norm_version
        existing["build"] = resolved_build
        existing["previous_version"] = new_prev_ver
        existing["previous_build"] = new_prev_build
        existing["date"] = existing.get("date") or normalize_iso_date(release_date)
        existing["channel"] = norm_channel
        existing["changes"] = merged
        releases[existing_idx] = existing
    else:
        merged = merge_category_changes(
            [],
            new_pairs,
            ensure_default_if_empty=ensure_default_if_empty,
        )
        if not merged:
            return normalized, False

        # Infer previous build from existing newest release in the SAME channel if not explicitly passed
        if not norm_prev_ver and releases:
            prev_candidate = next(
                (r for r in releases if normalize_version(str(r.get("version", ""))) != norm_version),
                None,
            )
            if prev_candidate:
                norm_prev_ver = normalize_version(str(prev_candidate.get("version", "")))
                norm_prev_build = str(prev_candidate.get("build") or compute_build_number(norm_prev_ver, norm_channel))

        releases.append(
            {
                "version": norm_version,
                "build": resolved_build,
                "previous_version": norm_prev_ver,
                "previous_build": norm_prev_build,
                "date": normalize_iso_date(release_date),
                "channel": norm_channel,
                "changes": merged,
            }
        )

    updated = {
        "app": normalized.get("app") or APP_NAME,
        "last_updated": utc_now_iso(),
        "stable": _finalize_channel_block(
            releases if norm_channel == "stable" else normalized["stable"]["releases"],
            "stable",
        ),
        "beta": _finalize_channel_block(
            releases if norm_channel == "beta" else normalized["beta"]["releases"],
            "beta",
        ),
    }
    return updated, True


def validate_changelog(data: Dict[str, Any]) -> None:
    if not isinstance(data, dict):
        raise ValueError("Changelog must be a JSON object")
    if data.get("app") != APP_NAME:
        raise ValueError(f"Expected app={APP_NAME!r}, got {data.get('app')!r}")
    if not isinstance(data.get("last_updated"), str) or not data["last_updated"].strip():
        raise ValueError("Missing last_updated ISO timestamp")

    total_releases = 0
    for channel in CHANNELS:
        ch_block = data.get(channel)
        if not isinstance(ch_block, dict):
            raise ValueError(f"Missing or invalid channel object: {channel!r}")
        releases = ch_block.get("releases")
        if not isinstance(releases, list):
            raise ValueError(f"{channel}.releases must be a JSON array")

        latest_ver = str(ch_block.get("latest_version", "")).strip()
        latest_build = str(ch_block.get("latest_build", "")).strip()
        if releases:
            if not is_valid_version(latest_ver):
                raise ValueError(f"Invalid {channel}.latest_version: {latest_ver!r}")
            if not latest_build or not latest_build.isdigit():
                raise ValueError(f"Invalid {channel}.latest_build: {latest_build!r}")

        seen_versions: set[str] = set()
        for idx, rel in enumerate(releases):
            total_releases += 1
            if not isinstance(rel, dict):
                raise ValueError(f"{channel}.releases[{idx}] must be an object")
            ver = normalize_version(str(rel.get("version", "")))
            if not is_valid_version(ver):
                raise ValueError(f"{channel}.releases[{idx}] has invalid version {ver!r}")
            if ver.lower() in seen_versions:
                raise ValueError(f"Duplicate {channel} release version {ver!r}")
            seen_versions.add(ver.lower())

            build = str(rel.get("build", "")).strip()
            if not build or not build.isdigit():
                raise ValueError(f"{channel} release {ver} has invalid build {build!r}")

            if "previous_version" not in rel or not isinstance(rel["previous_version"], str):
                raise ValueError(f"{channel} release {ver} missing string previous_version")
            if "previous_build" not in rel or not isinstance(rel["previous_build"], str):
                raise ValueError(f"{channel} release {ver} missing string previous_build")

            rdate = str(rel.get("date", ""))
            if not ISO_DATE_RE.match(rdate):
                raise ValueError(f"{channel} release {ver} has invalid date {rdate!r}")

            rchannel = str(rel.get("channel", ""))
            if rchannel != channel:
                raise ValueError(f"{channel} release {ver} has mismatched channel {rchannel!r}")

            changes = rel.get("changes")
            if not isinstance(changes, list) or not changes:
                raise ValueError(f"{channel} release {ver} must have non-empty changes list")
            for g_idx, group in enumerate(changes):
                if not isinstance(group, dict):
                    raise ValueError(f"{channel} release {ver} change group {g_idx} must be an object")
                cat = str(group.get("category", "")).strip()
                items = group.get("items")
                if not cat:
                    raise ValueError(f"{channel} release {ver} change group {g_idx} missing category")
                if not isinstance(items, list) or not items or not all(isinstance(x, str) and x.strip() for x in items):
                    raise ValueError(f"{channel} release {ver} category {cat!r} must have non-empty string items")

    if total_releases == 0:
        raise ValueError("changelog.json must contain at least one release across stable or beta")


def write_changelog_atomic(path: Path, data: Dict[str, Any]) -> None:
    validate_changelog(data)
    serialized = json.dumps(data, indent=2, ensure_ascii=False) + "\n"
    json.loads(serialized)
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=".changelog_", suffix=".json", dir=str(path.parent))
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as tmp_fh:
            tmp_fh.write(serialized)
        os.replace(tmp_name, path)
    except Exception:
        if os.path.exists(tmp_name):
            os.unlink(tmp_name)
        raise


def read_git_commits(repo_root: Path, commit_range: Optional[str]) -> List[Tuple[str, str]]:
    """
    Returns list of (author_name, commit_subject) from git log, ignoring merge commits,
    bot authors, and automated changelog-only commits.
    """
    if not (repo_root / ".git").exists():
        return []
    cmd = ["git", "-C", str(repo_root), "log", "--no-merges", "--format=%an%x1f%s%x1e"]
    if commit_range and not commit_range.startswith("0000000000000000"):
        cmd.append(commit_range)
    else:
        cmd.extend(["-n", "25"])
    try:
        out = subprocess.check_output(cmd, text=True, stderr=subprocess.DEVNULL)
    except Exception:
        return []
    commits: List[Tuple[str, str]] = []
    for rec in out.split("\x1e"):
        rec = rec.strip()
        if not rec or "\x1f" not in rec:
            continue
        author, subject = rec.split("\x1f", 1)
        author_l = author.strip().lower()
        subj_l = subject.strip().lower()
        if any(bot in author_l for bot in BOT_AUTHORS):
            continue
        if any(marker in subj_l for marker in SKIP_COMMIT_MARKERS):
            continue
        if "changelog.json" in subj_l or subj_l.startswith("chore(changelog)"):
            continue
        commits.append((author.strip(), subject.strip()))
    return commits


def collect_event_changes(
    event_name: str,
    repo_root: Path,
    commits: Sequence[str],
    pr_title: str = "",
    pr_body: str = "",
    release_body: str = "",
    custom_notes: str = "",
) -> List[Tuple[str, str]]:
    discovered: List[Tuple[str, str]] = []

    if custom_notes.strip():
        discovered.extend(extract_changes_from_text_block(custom_notes))

    if release_body.strip():
        discovered.extend(extract_changes_from_text_block(release_body))
    if pr_body.strip():
        discovered.extend(extract_changes_from_text_block(pr_body))
    if pr_title.strip():
        classified = classify_change(pr_title)
        if classified:
            discovered.append(classified)
    for msg in commits:
        classified = classify_change(msg)
        if classified:
            discovered.append(classified)

    unique: List[Tuple[str, str]] = []
    seen: set[str] = set()
    for cat, text in discovered:
        key = text.lower().rstrip(".")
        if key not in seen:
            seen.add(key)
            unique.append((cat, text))
    return unique


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Update dual-channel CTECS changelog.json dynamically.")
    parser.add_argument("--changelog-path", default="changelog.json", help="Path to changelog.json")
    parser.add_argument("--repo-root", default=".", help="Repository root path")
    parser.add_argument("--event", default=os.environ.get("GITHUB_EVENT_NAME", "release"), help="Event type")
    parser.add_argument("--version", default=os.environ.get("CHANGELOG_VERSION", ""), help="Release version/tag")
    parser.add_argument("--build", default=os.environ.get("CHANGELOG_BUILD", ""), help="Release build number / versionCode")
    parser.add_argument("--previous-version", default=os.environ.get("CHANGELOG_PREV_VERSION", ""), help="Previous version in same channel")
    parser.add_argument("--previous-build", default=os.environ.get("CHANGELOG_PREV_BUILD", ""), help="Previous build number in same channel")
    parser.add_argument("--channel", "--release-type", dest="channel", default=os.environ.get("CHANGELOG_RELEASE_TYPE", ""), help="stable or beta")
    parser.add_argument("--release-date", default=os.environ.get("CHANGELOG_RELEASE_DATE", ""), help="YYYY-MM-DD")
    parser.add_argument("--prerelease", action="store_true", default=os.environ.get("RELEASE_PRERELEASE", "").lower() == "true")
    parser.add_argument("--pr-title", default=os.environ.get("PR_TITLE", ""))
    parser.add_argument("--pr-body", default=os.environ.get("PR_BODY", ""))
    parser.add_argument("--release-body", default=os.environ.get("RELEASE_BODY", ""))
    parser.add_argument("--notes", default=os.environ.get("CHANGELOG_NOTES", ""))
    parser.add_argument("--commit-message", action="append", default=[], help="Explicit commit message(s) for testing/CI")
    parser.add_argument("--commit-range", default=os.environ.get("COMMIT_RANGE", ""), help="Git commit range (e.g. prevTag..HEAD)")
    parser.add_argument("--migrate-only", action="store_true", help="Migrate existing changelog.json to dual-channel format without adding a new release")
    parser.add_argument("--dry-run", action="store_true", help="Validate and print result without writing")
    args = parser.parse_args(argv)

    repo_root = Path(args.repo_root).resolve()
    changelog_path = Path(args.changelog_path)
    if not changelog_path.is_absolute():
        changelog_path = repo_root / changelog_path

    data = load_changelog(changelog_path)

    if args.migrate_only:
        validate_changelog(data)
        if args.dry_run:
            print(json.dumps(data, indent=2, ensure_ascii=False))
            return 0
        write_changelog_atomic(changelog_path, data)
        print(f"Migrated and validated {changelog_path} into dual-channel format.")
        return 0

    commits: List[str] = list(args.commit_message)
    if not commits:
        git_commits = read_git_commits(repo_root, args.commit_range or None)
        commits = [subj for _, subj in git_commits]

    inferred_ch = infer_release_type(args.version or "", explicit_type=args.channel or None, is_prerelease=args.prerelease)
    target_version = resolve_target_version(data, repo_root, channel=inferred_ch, explicit_version=args.version or None)
    channel = infer_release_type(target_version, explicit_type=args.channel or None, is_prerelease=args.prerelease)
    release_date = normalize_iso_date(args.release_date or None)
    build_number = (args.build or "").strip() or compute_build_number(target_version, channel)

    new_pairs = collect_event_changes(
        event_name=args.event,
        repo_root=repo_root,
        commits=commits,
        pr_title=args.pr_title,
        pr_body=args.pr_body,
        release_body=args.release_body,
        custom_notes=args.notes,
    )

    ch_releases = data.get(channel, {}).get("releases", [])
    existing_entry = next(
        (r for r in ch_releases if normalize_version(str(r.get("version", ""))) == target_version),
        None,
    )
    ensure_default = (
        args.event in ("release", "workflow_dispatch")
        or existing_entry is None
        or not existing_entry.get("changes")
    )

    updated, changed = upsert_channel_release(
        data=data,
        version=target_version,
        channel=channel,
        release_date=release_date,
        new_pairs=new_pairs,
        ensure_default_if_empty=ensure_default,
        build_number=build_number,
        previous_version=args.previous_version or None,
        previous_build=args.previous_build or None,
    )

    if args.dry_run:
        validate_changelog(updated)
        print(json.dumps(updated, indent=2, ensure_ascii=False))
        return 0

    if changed or not changelog_path.exists():
        write_changelog_atomic(changelog_path, updated)
        print(f"Updated {changelog_path} [{channel}] version {target_version} (build {build_number}).")
    else:
        validate_changelog(updated)
        print(f"No changelog changes needed for [{channel}] version {target_version}.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
