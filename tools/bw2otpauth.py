#!/usr/bin/env python3
"""Convert a Bitwarden unencrypted JSON export into vela-otp import formats.

Outputs (choose with --format):
  otpauth  one otpauth:// URI per line (paste into an authenticator / sync plugin)
  sync     vela-otp protocol v1 payload: {"type": "velaotp.sync", ...}
  summary  non-secret overview (issuer, account, algorithm, digits, period)

WARNING: `otpauth` and `sync` outputs contain PLAINTEXT TOTP secrets.
Delete the output file after use and never commit it (see .gitignore).

Only the Python standard library is used. See docs/protocol.md for the sync schema.
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import re
import sys
import time
import urllib.parse
from dataclasses import dataclass
from typing import Any, Dict, Iterable, List, Optional, Tuple

PROTOCOL_VERSION = 1
MAX_ITEMS = 200
BASE32_RE = re.compile(r"^[A-Z2-7]+$")
ALGORITHMS = {"SHA1", "SHA256", "SHA512"}
ID_RE = re.compile(r"^[A-Za-z0-9_-]{1,32}$")


class ExportError(Exception):
    """Raised when the input is not a usable Bitwarden export."""


@dataclass
class TotpItem:
    id: str
    issuer: str
    account: str
    secret: str
    algorithm: str
    digits: int
    period: int
    category: str
    pinned: bool

    def to_protocol(self) -> Dict[str, Any]:
        return {
            "id": self.id,
            "issuer": self.issuer,
            "account": self.account,
            "secret": self.secret,
            "algorithm": self.algorithm,
            "digits": self.digits,
            "period": self.period,
            "category": self.category,
            "pinned": self.pinned,
        }

    def to_otpauth(self) -> str:
        label = self.issuer
        if self.account:
            label = f"{self.issuer}:{self.account}"
        params = {
            "secret": self.secret,
            "issuer": self.issuer,
            "algorithm": self.algorithm,
            "digits": str(self.digits),
            "period": str(self.period),
        }
        return "otpauth://totp/" + urllib.parse.quote(label, safe=":@") + "?" + urllib.parse.urlencode(params)


def normalize_base32(value: str) -> str:
    return re.sub(r"[\s=_\-]", "", value.upper())


def is_valid_secret(value: str) -> bool:
    return 16 <= len(value) <= 128 and bool(BASE32_RE.match(value))


def compute_id(issuer: str, account: str, secret: str) -> str:
    """Same rule as watch-app protocol.js computeId(): sha256(issuer \\0 account \\0 secret)[:16]."""
    raw = (issuer + "\u0000" + account + "\u0000" + secret).encode("utf-8")
    return hashlib.sha256(raw).hexdigest()[:16]


def _clean_text(value: Any, limit: int, default: str = "") -> str:
    text = "" if value is None else str(value).strip()
    return (text or default)[:limit]


def parse_otpauth(uri: str, *, folder: str = "默认", pinned: bool = False) -> TotpItem:
    """Parse otpauth://totp/... into a TotpItem. Raises ValueError on unsupported input."""
    parsed = urllib.parse.urlsplit(uri.strip())
    if parsed.scheme.lower() != "otpauth":
        raise ValueError("not an otpauth URI")
    if parsed.netloc.lower() != "totp":
        raise ValueError(f"unsupported OTP type: {parsed.netloc or 'unknown'}")
    query = urllib.parse.parse_qs(parsed.query, keep_blank_values=False)

    def first(name: str) -> Optional[str]:
        values = query.get(name)
        return values[0] if values else None

    label = urllib.parse.unquote(parsed.path.lstrip("/"))
    if ":" in label:
        label_issuer, _, label_account = label.partition(":")
    else:
        # otpauth convention: without "issuer:account", the whole label is the account name
        label_issuer, label_account = "", label
    secret = normalize_base32(first("secret") or "")
    if not is_valid_secret(secret):
        raise ValueError("invalid or missing Base32 secret")
    if first("encoder") == "steam":
        raise ValueError("Steam encoder is not supported")

    algorithm = (first("algorithm") or "SHA1").upper()
    if algorithm not in ALGORITHMS:
        raise ValueError(f"unsupported algorithm: {algorithm}")
    digits = int(first("digits") or 6)
    if digits not in (6, 8):
        raise ValueError(f"unsupported digits: {digits}")
    period = int(first("period") or 30)
    if not 15 <= period <= 120:
        raise ValueError(f"unsupported period: {period}")

    issuer = _clean_text(first("issuer") or label_issuer, 64, "未命名")
    account = _clean_text(label_account, 96)
    category = _clean_text(folder, 32, "默认")
    return TotpItem(
        id=compute_id(issuer, account, secret),
        issuer=issuer,
        account=account,
        secret=secret,
        algorithm=algorithm,
        digits=digits,
        period=period,
        category=category,
        pinned=bool(pinned),
    )


def load_export(data: Any) -> Dict[str, Any]:
    if not isinstance(data, dict):
        raise ExportError("export root is not a JSON object")
    if data.get("encrypted") is True:
        raise ExportError(
            "this is an encrypted export; create an unencrypted export "
            "(Bitwarden: 工具 → 导出密码库 → .json) instead"
        )
    if not isinstance(data.get("items"), list):
        raise ExportError("export has no 'items' list")
    return data


def extract_items(data: Dict[str, Any]) -> Tuple[List[TotpItem], List[Tuple[str, str]]]:
    """Returns (items, skipped[(name, reason)])."""
    folders: Dict[str, str] = {}
    for folder in data.get("folders") or []:
        if isinstance(folder, dict) and folder.get("id"):
            folders[str(folder["id"])] = _clean_text(folder.get("name"), 32, "默认")

    items: List[TotpItem] = []
    skipped: List[Tuple[str, str]] = []
    seen: set[str] = set()
    for raw in data.get("items") or []:
        if not isinstance(raw, dict):
            continue
        name = _clean_text(raw.get("name"), 64, "未命名")
        login = raw.get("login")
        if raw.get("type") not in (None, 1) or not isinstance(login, dict):
            continue
        totp = login.get("totp")
        if not totp:
            continue
        category = folders.get(str(raw.get("folderId")), "默认") if raw.get("folderId") else "默认"
        try:
            if isinstance(totp, str) and totp.lower().startswith("otpauth://"):
                item = parse_otpauth(totp, folder=category, pinned=raw.get("favorite") is True)
            else:
                # Bare Base32 secret stored without the otpauth wrapper.
                secret = normalize_base32(str(totp))
                if not is_valid_secret(secret):
                    raise ValueError("totp field is neither otpauth URI nor valid Base32")
                account = _clean_text(login.get("username"), 96)
                item = TotpItem(
                    id=compute_id(name, account, secret),
                    issuer=name,
                    account=account,
                    secret=secret,
                    algorithm="SHA1",
                    digits=6,
                    period=30,
                    category=_clean_text(category, 32, "默认"),
                    pinned=raw.get("favorite") is True,
                )
        except (ValueError, TypeError) as error:
            skipped.append((name, str(error)))
            continue
        if item.id in seen:
            skipped.append((name, "duplicate"))
            continue
        seen.add(item.id)
        items.append(item)
    return items, skipped


def build_sync_payload(items: Iterable[TotpItem], *, now_ms: Optional[int] = None) -> Dict[str, Any]:
    items = list(items)
    if len(items) > MAX_ITEMS:
        raise ExportError(f"too many items: {len(items)} (protocol limit is {MAX_ITEMS})")
    return {
        "type": "velaotp.sync",
        "version": PROTOCOL_VERSION,
        "sentAt": int(now_ms if now_ms is not None else time.time() * 1000),
        "mode": "replace",
        "items": [item.to_protocol() for item in items],
    }


def format_summary(items: List[TotpItem], skipped: List[Tuple[str, str]]) -> str:
    lines = ["issuer\taccount\talgorithm\tdigits\tperiod\tcategory\tpinned"]
    for item in items:
        lines.append(
            "\t".join(
                [
                    item.issuer,
                    item.account or "-",
                    item.algorithm,
                    str(item.digits),
                    str(item.period),
                    item.category,
                    "yes" if item.pinned else "no",
                ]
            )
        )
    lines.append("")
    lines.append(f"total={len(items)} skipped={len(skipped)}")
    for name, reason in skipped:
        lines.append(f"skipped: {name} ({reason})")
    return "\n".join(lines) + "\n"


def render(items: List[TotpItem], skipped: List[Tuple[str, str]], fmt: str, now_ms: Optional[int] = None) -> str:
    if fmt == "otpauth":
        return "\n".join(item.to_otpauth() for item in items) + ("\n" if items else "")
    if fmt == "sync":
        return json.dumps(build_sync_payload(items, now_ms=now_ms), ensure_ascii=False, indent=2) + "\n"
    if fmt == "summary":
        return format_summary(items, skipped)
    raise ValueError(f"unknown format: {fmt}")


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Convert a Bitwarden unencrypted JSON export into vela-otp import formats.",
        epilog="Outputs with --format otpauth/sync contain PLAINTEXT secrets; delete them after use.",
    )
    parser.add_argument("input", help="Bitwarden unencrypted JSON export, or - for stdin")
    parser.add_argument("-f", "--format", choices=["otpauth", "sync", "summary"], default="summary")
    parser.add_argument("-o", "--output", help="output file (default: stdout)")
    parser.add_argument("--no-folder-category", action="store_true", help="ignore Bitwarden folders; use 默认 for all")
    parser.add_argument("--now", type=int, help="override sentAt (ms) for reproducible sync output")
    args = parser.parse_args(argv)

    try:
        if args.input == "-":
            data = json.load(sys.stdin)
        else:
            with open(args.input, "r", encoding="utf-8") as handle:
                data = json.load(handle)
        export = load_export(data)
        if args.no_folder_category:
            export = dict(export, folders=[])
        items, skipped = extract_items(export)
        text = render(items, skipped, args.format, now_ms=args.now)
    except (OSError, json.JSONDecodeError, ExportError, ValueError) as error:
        print(f"error: {error}", file=sys.stderr)
        return 1

    if args.output:
        with open(args.output, "w", encoding="utf-8") as handle:
            handle.write(text)
        if args.format in ("otpauth", "sync"):
            print(
                f"wrote {len(items)} items ({len(skipped)} skipped) to {args.output}\n"
                "WARNING: the output contains plaintext TOTP secrets — delete it after use.",
                file=sys.stderr,
            )
        else:
            print(f"wrote summary ({len(items)} items, {len(skipped)} skipped) to {args.output}", file=sys.stderr)
    else:
        sys.stdout.write(text)
        if args.format in ("otpauth", "sync"):
            print(
                f"NOTE: {len(items)} items written to stdout with plaintext secrets; {len(skipped)} skipped.",
                file=sys.stderr,
            )
        else:
            print(f"ok: {len(items)} items, {len(skipped)} skipped", file=sys.stderr)

    for name, reason in skipped:
        print(f"skipped: {name}: {reason}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
