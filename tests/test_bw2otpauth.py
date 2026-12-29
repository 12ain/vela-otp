"""Unit tests for tools/bw2otpauth.py. Run: python3 -m unittest discover -s tests -v"""

import importlib.util
import json
import os
import subprocess
import sys
import tempfile
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOOL = os.path.join(ROOT, "tools", "bw2otpauth.py")

spec = importlib.util.spec_from_file_location("bw2otpauth", TOOL)
bw = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = bw  # dataclasses resolve annotations through sys.modules
spec.loader.exec_module(bw)

SECRET_A = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
SECRET_B = "JBSWY3DPEHPK3PXP3HI7K4QN6FZ5C2TA"


def sample_export():
    return {
        "encrypted": False,
        "folders": [{"id": "f1", "name": "开发"}],
        "items": [
            {
                "type": 1,
                "name": "GitHub",
                "folderId": "f1",
                "favorite": True,
                "login": {
                    "username": "me@example.com",
                    "totp": f"otpauth://totp/GitHub:me%40example.com?secret={SECRET_A}&issuer=GitHub&algorithm=SHA1&digits=6&period=30",
                },
            },
            {
                "type": 1,
                "name": "Cloud",
                "login": {
                    "username": "ops@corp",
                    "totp": f"otpauth://totp/ops%40corp?secret={SECRET_B}&issuer=Cloud&algorithm=sha256&digits=8&period=60",
                },
            },
            {
                "type": 1,
                "name": "Bare",
                "login": {"username": "alice", "totp": SECRET_A},
            },
            {"type": 2, "name": "a note", "notes": "no totp"},
            {"type": 1, "name": "OnlyPass", "login": {"username": "x", "password": "y"}},
        ],
    }


class ParseTests(unittest.TestCase):
    def test_parse_full_uri(self):
        item = bw.parse_otpauth(
            f"otpauth://totp/GitHub:me%40example.com?secret={SECRET_A}&issuer=GitHub&digits=6&period=30",
            folder="开发",
            pinned=True,
        )
        self.assertEqual(item.issuer, "GitHub")
        self.assertEqual(item.account, "me@example.com")
        self.assertEqual(item.secret, SECRET_A)
        self.assertEqual((item.algorithm, item.digits, item.period, item.category, item.pinned), ("SHA1", 6, 30, "开发", True))
        self.assertEqual(item.id, bw.compute_id("GitHub", "me@example.com", SECRET_A))
        self.assertEqual(len(item.id), 16)

    def test_defaults_and_issuer_from_label(self):
        item = bw.parse_otpauth(f"otpauth://totp/ACME%20Co:john@example.com?secret={SECRET_A.lower()}")
        self.assertEqual(item.issuer, "ACME Co")
        self.assertEqual(item.account, "john@example.com")
        self.assertEqual((item.algorithm, item.digits, item.period), ("SHA1", 6, 30))
        self.assertEqual(item.category, "默认")
        self.assertFalse(item.pinned)

    def test_label_without_colon_uses_issuer_param(self):
        item = bw.parse_otpauth(f"otpauth://totp/alice%40example.com?secret={SECRET_A}&issuer=Example&digits=8")
        self.assertEqual(item.issuer, "Example")
        self.assertEqual(item.account, "alice@example.com")

    def test_secret_is_normalized(self):
        spaced = f"{SECRET_A[:8]} {SECRET_A[8:16]}-{SECRET_A[16:]}="
        item = bw.parse_otpauth(f"otpauth://totp/X:y?secret={spaced.replace(' ', '%20')}")
        self.assertEqual(item.secret, SECRET_A)

    def test_rejects_unsupported(self):
        bad = [
            f"otpauth://totp/X:y?secret=SHORT",
            f"otpauth://totp/X:y?secret={SECRET_A}&algorithm=MD5",
            f"otpauth://totp/X:y?secret={SECRET_A}&digits=7",
            f"otpauth://totp/X:y?secret={SECRET_A}&period=10",
            f"otpauth://totp/X:y?secret={SECRET_A}&encoder=steam",
            f"otpauth://hotp/X:y?secret={SECRET_A}&counter=1",
            "https://example.com",
        ]
        for uri in bad:
            with self.subTest(uri=uri):
                with self.assertRaises(ValueError):
                    bw.parse_otpauth(uri)

    def test_to_otpauth_roundtrip(self):
        item = bw.TotpItem("id", "ISS", "acc@example.com", SECRET_A, "SHA256", 8, 60, "默认", False)
        again = bw.parse_otpauth(item.to_otpauth())
        self.assertEqual((again.issuer, again.account, again.secret, again.algorithm, again.digits, again.period),
                         ("ISS", "acc@example.com", SECRET_A, "SHA256", 8, 60))


class ExtractTests(unittest.TestCase):
    def test_extract_items_and_skip_reasons(self):
        export = sample_export()
        export["items"] += [
            {"type": 1, "name": "BadAlg", "login": {"totp": f"otpauth://totp/BadAlg:x?secret={SECRET_A}&algorithm=MD5"}},
            {"type": 1, "name": "Dupe", "login": {"totp": f"otpauth://totp/GitHub:me%40example.com?secret={SECRET_A}&issuer=GitHub"}},
        ]
        items, skipped = bw.extract_items(export)
        self.assertEqual([i.issuer for i in items], ["GitHub", "Cloud", "Bare"])
        github, cloud, bare = items
        self.assertEqual(github.category, "开发")
        self.assertTrue(github.pinned)
        self.assertEqual((cloud.algorithm, cloud.digits, cloud.period), ("SHA256", 8, 60))
        self.assertEqual(cloud.category, "默认")
        self.assertEqual((bare.issuer, bare.account, bare.secret), ("Bare", "alice", SECRET_A))
        reasons = {name: reason for name, reason in skipped}
        self.assertIn("BadAlg", reasons)
        self.assertEqual(reasons["Dupe"], "duplicate")

    def test_encrypted_export_rejected(self):
        with self.assertRaises(bw.ExportError):
            bw.load_export({"encrypted": True, "items": []})
        with self.assertRaises(bw.ExportError):
            bw.load_export({"encrypted": False})

    def test_build_sync_payload(self):
        items, _ = bw.extract_items(sample_export())
        payload = bw.build_sync_payload(items, now_ms=1767225600000)
        self.assertEqual(payload["type"], "velaotp.sync")
        self.assertEqual(payload["version"], 1)
        self.assertEqual(payload["mode"], "replace")
        self.assertEqual(payload["sentAt"], 1767225600000)
        self.assertEqual(len(payload["items"]), 3)
        self.assertEqual(
            set(payload["items"][0].keys()),
            {"id", "issuer", "account", "secret", "algorithm", "digits", "period", "category", "pinned"},
        )

    def test_build_sync_payload_item_limit(self):
        one = bw.TotpItem("i", "I", "", SECRET_A, "SHA1", 6, 30, "默认", False)
        with self.assertRaises(bw.ExportError):
            bw.build_sync_payload([one] * 201)

    def test_summary_hides_secrets(self):
        items, skipped = bw.extract_items(sample_export())
        summary = bw.format_summary(items, skipped)
        self.assertIn("GitHub", summary)
        self.assertNotIn(SECRET_A, summary)
        self.assertNotIn(SECRET_B, summary)


class CliTests(unittest.TestCase):
    def run_cli(self, *args, stdin=None):
        return subprocess.run([sys.executable, TOOL, *args], input=stdin, capture_output=True, text=True)

    def test_cli_sync_to_file(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = os.path.join(tmp, "export.json")
            dst = os.path.join(tmp, "sync.json")
            with open(src, "w", encoding="utf-8") as handle:
                json.dump(sample_export(), handle)
            result = self.run_cli(src, "--format", "sync", "--now", "1700000000000", "-o", dst)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("plaintext", result.stderr.lower())
            with open(dst, encoding="utf-8") as handle:
                payload = json.load(handle)
            self.assertEqual(payload["sentAt"], 1700000000000)
            self.assertEqual(len(payload["items"]), 3)

    def test_cli_otpauth_from_stdin(self):
        result = self.run_cli("-", "--format", "otpauth", stdin=json.dumps(sample_export()))
        self.assertEqual(result.returncode, 0, result.stderr)
        lines = [l for l in result.stdout.splitlines() if l]
        self.assertEqual(len(lines), 3)
        self.assertTrue(all(l.startswith("otpauth://totp/") for l in lines))

    def test_cli_summary_default(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = os.path.join(tmp, "export.json")
            with open(src, "w", encoding="utf-8") as handle:
                json.dump(sample_export(), handle)
            result = self.run_cli(src)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertIn("total=3", result.stdout)
            self.assertNotIn(SECRET_A, result.stdout)

    def test_cli_encrypted_export_fails(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = os.path.join(tmp, "enc.json")
            with open(src, "w", encoding="utf-8") as handle:
                json.dump({"encrypted": True, "items": []}, handle)
            result = self.run_cli(src, "--format", "sync")
            self.assertEqual(result.returncode, 1)
            self.assertIn("encrypted export", result.stderr)

    def test_cli_does_not_write_output_on_error(self):
        with tempfile.TemporaryDirectory() as tmp:
            src = os.path.join(tmp, "bad.json")
            dst = os.path.join(tmp, "out.json")
            with open(src, "w", encoding="utf-8") as handle:
                handle.write("{not json")
            result = self.run_cli(src, "--format", "sync", "-o", dst)
            self.assertEqual(result.returncode, 1)
            self.assertFalse(os.path.exists(dst))


if __name__ == "__main__":
    unittest.main()
