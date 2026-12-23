"""Offline tests for the GitHub -> GitCode release workflow."""

import contextlib
import hashlib
import io
import os
import unittest
from unittest.mock import patch
from urllib.error import HTTPError
from urllib.parse import parse_qs, unquote, urlsplit

import gitcode_release as sync


REPO = "brandonRong/XTLink"
SHA = "a" * 40
TAG = "v8.2"


def asset(index, name, data):
    return {"id": index, "state": "uploaded", "name": name, "size": len(data),
            "digest": "sha256:" + hashlib.sha256(data).hexdigest()}


class Behavior(unittest.TestCase):
    def setUp(self):
        self.mirror = sync.Mirror(REPO, TAG, "sync", "source-only", "target-only", "28")
        self.release = {"id": 28, "tag_name": TAG, "published_at": "2026-01-01", "draft": False,
                        "updated_at": "2026-01-01", "name": "Version 8.2", "prerelease": False,
                        "body": "[APK](" + self.mirror.github_files + "app.apk) [other](https://example.org)"}
        self.files = {"app.apk": b"\x00\xff", "guide-v8.html": b"<p>Guide</p>", "notes + 1.bin": b"abc"}
        self.dest = None
        self.copies = {}
        self.calls = []
        self.lose_reply = False
        self.stack = contextlib.ExitStack()
        self.addCleanup(self.stack.close)
        self.stack.enter_context(contextlib.redirect_stdout(io.StringIO()))
        self.stack.enter_context(patch.dict(os.environ, {"GITHUB_STEP_SUMMARY": ""}))
        self.stack.enter_context(patch.object(sync.time, "sleep"))
        self.stack.enter_context(patch.object(sync, "remote_commit", return_value=SHA))
        self.stack.enter_context(patch.object(sync, "api", side_effect=self.api))
        self.stack.enter_context(patch.object(sync.FILES, "open", side_effect=self.get))
        self.stack.enter_context(patch.object(sync.API, "open", side_effect=self.put))

    def api(self, url, token, method="GET", data=None, **kwargs):
        self.calls.append((method, url))
        root, current = self.mirror.gh, self.mirror.release_url
        if url.startswith(root):
            self.assertEqual(token, "source-only")
            self.assertEqual(method, "GET")
            if "/assets?" in url:
                page = int(parse_qs(urlsplit(url).query)["page"][0])
                listing = [asset(i, name, value) for i, (name, value) in enumerate(self.files.items())]
                return listing[(page - 1) * 100:page * 100]
            if url in (root + "/latest", root + "/tags/" + TAG):
                return self.release.copy()
        self.assertIn(token, ("target-only", ""))
        if url == self.mirror.gc and method == "POST":
            self.assertIsNone(self.dest)
            self.assertEqual(data["target_commitish"], SHA)
            self.dest = dict(data, assets=[{"type": "source", "name": "v8.2.zip"}])
            return self.dest
        if url == current and method == "PATCH":
            self.dest.update(data)
            return self.dest
        if url == current and method == "GET":
            return self.dest
        if url.startswith(current + "/upload_url?") and method == "GET":
            self.assertEqual(token, "target-only")
            filename = parse_qs(urlsplit(url).query)["file_name"][0]
            return {"url": "https://storage.example.org/" + sync.quote_part(filename) + "?signed=yes",
                    "headers": {"Content-Type": "application/octet-stream", "x-obs-callback": "callback"}}
        self.fail("Unexpected API call")

    def get(self, req, **kwargs):
        self.assertIsNone(req.get_header("Authorization"))
        name = unquote(urlsplit(req.full_url).path.rsplit("/", 1)[1])
        mapping = self.files if req.host == "github.com" else self.copies
        return io.BytesIO(mapping[name])

    def put(self, req, **kwargs):
        self.assertEqual(req.host, "storage.example.org")
        self.assertIsNone(req.get_header("Authorization"))
        self.assertEqual(req.get_header("X-obs-callback"), "callback")
        self.assertEqual(req.get_method(), "PUT")
        name = unquote(urlsplit(req.full_url).path[1:])
        self.assertNotIn(name, self.copies)
        content = req.data.read()
        self.assertEqual(int(req.get_header("Content-length")), len(content))
        self.copies[name] = content
        self.dest["assets"].append({"type": "attach", "name": name, "size": len(content)})
        if self.lose_reply:
            raise ConnectionResetError()
        return io.BytesIO()

    def test_publish_edit_replay_and_recover_after_lost_upload_response(self):
        self.lose_reply = True
        self.mirror.run()
        self.assertEqual(self.files, self.copies)
        self.assertIn(self.mirror.gitcode_files + "app.apk", self.dest["body"])
        self.assertIn("https://example.org", self.dest["body"])
        self.assertEqual(self.dest["release_status"], "latest")
        self.mirror.run()
        self.assertEqual([m for m, _ in self.calls if m != "GET"], ["POST"])
        self.files["new.data"] = b"new"
        self.release["body"] = "Edited"
        self.mirror.run()
        self.assertEqual(self.files, self.copies)
        self.assertEqual(self.dest["body"], "Edited")
        self.assertEqual([m for m, _ in self.calls if m != "GET"], ["POST", "PATCH"])

    def test_pagination_and_arbitrary_extensions(self):
        self.files = {f"test {i}.custom": bytes([i]) for i in range(101)}
        self.mirror.run()
        self.assertEqual(self.files, self.copies)

    def test_draft_or_replaced_event_never_publishes(self):
        for change in [{"draft": True}, {"draft": False, "id": 123}]:
            self.release.update(change)
            with self.assertRaises(sync.SyncError):
                self.mirror.run()
        self.assertIsNone(self.dest)

    def test_prerelease_and_empty_notes(self):
        self.release.update(prerelease=True, name=None, body=None)
        self.mirror.run()
        self.assertEqual(self.dest["release_status"], "pre")
        self.assertEqual(self.dest["name"], TAG)
        self.assertTrue(self.dest["body"])

    def test_refuse_conflicts_and_corruption(self):
        self.mirror.run()
        self.copies["app.apk"] = b"xx"
        with self.assertRaisesRegex(sync.SyncError, "SHA-256"):
            self.mirror.run()
        self.assertEqual(self.copies["app.apk"], b"xx")
        bad = asset(15, "app.apk", b"yy")
        with self.assertRaisesRegex(sync.SyncError, "GitHub download"):
            self.mirror.transfer(bad, {})

    def test_readonly_modes_do_not_modify_release(self):
        self.mirror.run()
        self.calls.clear()
        self.release["body"] = "Do not publish"
        for mode in ("verify", "check-access"):
            sync.Mirror(REPO, TAG, mode, "source-only", "target-only").run()
        self.assertTrue(all(m == "GET" for m, _ in self.calls))
        self.assertEqual(len([u for _, u in self.calls if "upload_url" in u]), 1)
        self.assertNotEqual(self.dest["body"], self.release["body"])

    def test_latest_download_links_use_the_released_version(self):
        self.release["body"] = f"https://github.com/{REPO}/releases/latest/download/app.apk"
        self.mirror.run()
        self.assertEqual(self.dest["body"], self.mirror.gitcode_files + "app.apk")

    def test_missing_token_and_wrong_repo(self):
        for repo, token in [(REPO, ""), ("someone/else", "target-only")]:
            with self.assertRaises(sync.SyncError):
                sync.Mirror(repo, TAG, "sync", "source-only", token)

    def test_tag_lag_and_divergence(self):
        with patch.object(sync, "remote_commit", side_effect=[SHA, None, SHA, SHA]):
            self.assertEqual(sync.wait_for_mirror(REPO, TAG, wait=True), SHA)
        with patch.object(sync, "remote_commit", side_effect=[SHA, SHA, "b" * 40]):
            with self.assertRaisesRegex(sync.SyncError, "moved"):
                sync.wait_for_mirror(REPO, TAG, wait=True)
        for other in (None, "b" * 40):
            with patch.object(sync, "remote_commit", side_effect=[SHA, other]):
                with self.assertRaises(sync.SyncError):
                    sync.wait_for_mirror(REPO, TAG, wait=False)

    def test_stale_starter_does_not_block_successful_files(self):
        items = [asset(1, "app.apk", b"ok"), {"state": "starter", "id": 2,
                 "updated_at": "2020-01-01T01:02:03Z", "name": "broken.zip", "size": 1}]
        with patch.object(sync, "api", return_value=items):
            self.assertEqual(self.mirror.assets(self.release), items[:1])

    def test_late_asset_is_included_before_success(self):
        with patch.object(sync.time, "sleep", side_effect=lambda _: self.files.update({"late": b"ok"})):
            self.mirror.run()
        self.assertEqual(self.copies["late"], b"ok")


class Transport(unittest.TestCase):
    def test_api_redirect_not_followed(self):
        self.assertIsNone(sync.NoRedirect().redirect_request(None, None, 302, "", {}, "https://example.org"))

    def test_retry_temporary_failure_not_permission_error(self):
        for code, attempts in [(503, 4), (403, 1)]:
            with (patch.object(sync.time, "sleep"), patch.object(sync.API, "open") as op,
                  contextlib.redirect_stdout(io.StringIO())):
                op.side_effect = HTTPError("https://example.org", code, "details", {}, None)
                with self.assertRaisesRegex(sync.SyncError, f"HTTP {code}"):
                    sync.api("https://example.org", "fake")
                self.assertEqual(op.call_count, attempts)


if __name__ == "__main__":
    unittest.main()
