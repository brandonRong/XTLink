"""Publish one public GitHub release to the matching public GitCode repository."""

from datetime import datetime
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode, urlsplit
from urllib.request import build_opener, HTTPRedirectHandler, Request


class SyncError(Exception):
    pass


class NoRedirect(HTTPRedirectHandler):
    # Neither API bearer tokens nor signed upload headers may follow a redirect.
    def redirect_request(self, *args):
        return None


class PublicDownloads(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if urlsplit(newurl).scheme != "https":
            raise SyncError("Non-HTTPS file redirect")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


API = build_opener(NoRedirect)
FILES = build_opener(PublicDownloads)
NETWORK = (URLError, OSError, http.client.HTTPException)
TEMPORARY = (408, 425, 429, 500, 502, 503, 504)
CHUNK = 1024 * 1024


def retry(operation, label, *, transient=TEMPORARY, attempts=4):
    for attempt in range(attempts):
        try:
            return operation()
        except HTTPError as exc:
            exc.close()
            reason = f"HTTP {exc.code}"
            if exc.code not in transient:
                raise SyncError(f"{label}: {reason}") from None
        except NETWORK:
            reason = "network or incomplete transfer"
        if attempt + 1 < attempts:
            print(f"{label}: {reason}, retrying", flush=True)
            time.sleep(3 * 2**attempt)
    raise SyncError(f"{label}: {reason}")


def api(url, token, method="GET", data=None, *, missing_ok=False):
    headers = {"Accept": "application/json", "User-Agent": "GitHub-to-GitCode-releases"}
    if token:
        headers["Authorization"] = "Bearer " + token
    payload = None
    if data is not None:
        headers["Content-Type"] = "application/json"
        payload = json.dumps(data, ensure_ascii=False).encode()
    request = Request(url, data=payload, method=method, headers=headers)

    def send():
        try:
            with API.open(request, timeout=90) as response:
                raw = response.read()
                return json.loads(raw) if raw else {}
        except HTTPError as exc:
            if exc.code == 404 and method == "GET" and missing_ok:
                exc.close()
                return None
            raise

    label = f"{urlsplit(url).hostname} {method}"
    return retry(send, label, attempts=1 if method == "POST" else 4)


def download(url, size, output=None, *, after_upload=False):
    """Stream to disk or just hash. Public download requests carry no API token."""
    def read():
        if output is not None:
            output.seek(0)
            output.truncate()
        digest = hashlib.sha256()
        count = 0
        with FILES.open(Request(url, headers={"Accept-Encoding": "identity"}), timeout=180) as src:
            while block := src.read(CHUNK):
                count += len(block)
                if count > size:
                    raise OSError("unexpected size")
                digest.update(block)
                if output is not None:
                    output.write(block)
        if count != size:
            raise OSError("incomplete file")
        return digest.hexdigest()

    transient = TEMPORARY + ((404,) if after_upload else ())
    return retry(read, f"Download from {urlsplit(url).hostname}", transient=transient)


def remote_commit(host, repo, tag):
    ref = "refs/tags/" + tag
    # Both mirrors are public. Do not pass credentials to git or match short tag names.
    env = {k: v for k, v in os.environ.items() if k not in ("GH_TOKEN", "GITCODE_TOKEN")}
    env["GIT_TERMINAL_PROMPT"] = "0"
    result = subprocess.run(
        ["git", "-c", "credential.helper=", "ls-remote", "--tags",
         f"https://{host}/{repo}.git", ref, ref + "^{}"],
        capture_output=True, text=True, timeout=60, env=env,
    )
    if result.returncode:
        raise OSError("git ls-remote failed")
    refs = {key: sha for sha, key in (line.split("\t") for line in result.stdout.splitlines())}
    return refs.get(ref + "^{}", refs.get(ref))


def wait_for_mirror(repo, tag, *, wait):
    source = retry(lambda: remote_commit("github.com", repo, tag), "GitHub tag")
    if not source:
        raise SyncError("The source tag is missing")
    deadline = time.monotonic() + (3 * 3600 if wait else 0)
    delay = 20
    while True:
        dest = retry(lambda: remote_commit("gitcode.com", repo, tag), "GitCode tag")
        if dest == source:
            if wait and retry(lambda: remote_commit("github.com", repo, tag), "GitHub tag") != source:
                raise SyncError("GitHub tag moved while the mirror was catching up")
            print(f"Matching release commit: {source}", flush=True)
            return source
        if dest:
            raise SyncError("Same tag points to a different commit. Check both repositories.")
        if time.monotonic() >= deadline:
            raise SyncError("Tag missing on GitCode. Pull the mirror, then dispatch sync again.")
        print("Waiting for the GitCode Pull mirror to import this tag", flush=True)
        time.sleep(delay)
        delay = min(delay * 2, 180)


def quote_part(value):
    return quote(value, safe="")


def signature(assets):
    return sorted((a["id"], a["name"], a["size"], a.get("digest"), a["state"]) for a in assets)


class Mirror:
    def __init__(self, repo, tag, mode, gh_token, gc_token, release_id=""):
        if repo != "brandonRong/XTLink":
            raise SyncError("Unexpected repository")
        if mode not in ("sync", "verify", "check-access"):
            raise SyncError("Invalid mode")
        if mode != "verify" and not gc_token:
            raise SyncError("Set the GITCODE_TOKEN repository secret in Settings > Secrets and variables > Actions")
        if not tag or any(c in tag for c in "*?[\\") or any(
            p in ("", ".", "..") for p in tag.split("/")
        ) or re.search(r"[\x00-\x20\x7f]", tag):
            raise SyncError("Invalid tag")
        self.repo, self.tag, self.mode = repo, tag, mode
        self.gh_token = gh_token
        self.gc_token = gc_token if mode != "verify" else ""
        self.release_id = release_id
        self.warned = set()
        self.gh = f"https://api.github.com/repos/{repo}/releases"
        self.gc = f"https://api.gitcode.com/api/v5/repos/{repo}/releases"
        self.release_url = f"{self.gc}/{quote_part(tag)}"
        self.github_files = f"https://github.com/{repo}/releases/download/{quote_part(tag)}/"
        self.gitcode_files = f"https://gitcode.com/{repo}/releases/download/{quote_part(tag)}/"

    def source(self):
        release = api(f"{self.gh}/tags/{quote_part(self.tag)}", self.gh_token)
        if release["tag_name"] != self.tag or release["draft"] or not release["published_at"]:
            raise SyncError("Only published releases can be mirrored")
        if self.release_id and str(release["id"]) != self.release_id:
            raise SyncError("GitHub release changed since the event")
        return release

    def assets(self, release):
        assets = []
        page = 1
        while True:
            url = f"{self.gh}/{release['id']}/assets?per_page=100&page={page}"
            batch = api(url, self.gh_token)
            if not isinstance(batch, list):
                raise SyncError("Invalid GitHub asset listing")
            assets.extend(batch)
            if len(batch) < 100:
                break
            page += 1
        seen, files = set(), []
        for item in assets:
            # GitHub may retain a failed upload as a starter in the paginated API.
            # Give new uploads time to settle. Old placeholders are not downloadable.
            if item["state"] == "starter":
                updated = datetime.fromisoformat(item["updated_at"].replace("Z", "+00:00"))
                if time.time() - updated.timestamp() >= 600:
                    if item["id"] not in self.warned:
                        print(f"::warning::Ignoring stale GitHub starter asset ID {int(item['id'])}")
                        self.warned.add(item["id"])
                    continue
            name = item["name"]
            if (name in seen or name in ("", ".", "..") or re.search(r"[/\\\x00-\x1f\x7f]", name)
                    or item["size"] < 0):
                raise SyncError("Invalid or duplicate GitHub asset")
            seen.add(name)
            files.append(item)
        return files

    def metadata(self, release):
        # Preserve Markdown and unrelated links. Point this release's downloads to GitCode.
        body = (release["body"] or "").replace(self.github_files, self.gitcode_files)
        body = body.replace(f"https://github.com/{self.repo}/releases/latest/download/", self.gitcode_files)
        if not body.strip():
            body = f"[GitHub Release](https://github.com/{self.repo}/releases/tag/{quote_part(self.tag)})"
        data = {"name": release["name"] or self.tag, "body": body}
        if release["prerelease"]:
            data["release_status"] = "pre"
        else:
            latest = api(self.gh + "/latest", self.gh_token, missing_ok=True)
            if latest and latest["id"] == release["id"]:
                data["release_status"] = "latest"
        return data

    def target(self, commit):
        release = api(self.release_url, self.gc_token, missing_ok=True)
        if release is not None:
            if release["tag_name"] != self.tag:
                raise SyncError("GitCode returned a different tag")
            target = release.get("target_commitish") or ""
            if re.fullmatch(r"[0-9a-fA-F]{40}", target) and target.lower() != commit:
                raise SyncError("GitCode release targets a different commit")
        return release

    def upload_ticket(self, name):
        endpoint = self.release_url + "/upload_url?" + urlencode({"file_name": name})
        ticket = api(endpoint, self.gc_token)
        dest = urlsplit(ticket.get("url", ""))
        if (dest.scheme != "https" or not dest.hostname or dest.username is not None
                or not isinstance(ticket.get("headers"), dict)):
            raise SyncError("GitCode did not return a signed HTTPS upload URL and headers")
        return ticket

    def upload(self, name, size, file, digest):
        # The server issues a temporary URL and object-storage callback headers.
        # Never send GitHub or GitCode bearer credentials to object storage.
        for attempt in range(3):
            ticket = self.upload_ticket(name)
            headers = dict(ticket["headers"])
            headers["Content-Length"] = str(size)
            file.seek(0)
            req = Request(ticket["url"], data=file, headers=headers, method="PUT")
            try:
                with API.open(req, timeout=300) as response:
                    response.read()
                break
            except NETWORK as exc:
                if isinstance(exc, HTTPError):
                    exc.close()
                # A failed PUT response may still have committed the attachment.
                time.sleep(5 * (attempt + 1))
                current = api(self.release_url, self.gc_token)
                if name in self.attachments(current):
                    break
                if attempt == 2 or (isinstance(exc, HTTPError) and exc.code not in TEMPORARY):
                    raise SyncError("GitCode upload failed. Check upload access and rerun sync.") from None
        self.verify_file(name, size, digest, after_upload=True)

    @staticmethod
    def attachments(release):
        # GitCode also lists generated archives with type=source.
        return {a["name"]: a for a in release["assets"] if a.get("type") != "source"}

    def verify_file(self, name, size, digest, *, after_upload=False):
        url = self.gitcode_files + quote_part(name)
        actual = download(url, size, after_upload=after_upload)
        if actual != digest:
            raise SyncError("GitCode SHA-256 differs. Existing files are never deleted or overwritten.")

    def transfer(self, asset, existing):
        name, size = asset["name"], asset["size"]
        print(f"Checking {json.dumps(name, ensure_ascii=False)} ({size} bytes)", flush=True)
        if name not in existing and self.mode != "sync":
            raise SyncError("Expected attachment missing on GitCode")
        with tempfile.TemporaryFile() as file:
            digest = download(self.github_files + quote_part(name), size, file)
            if asset.get("digest") and asset["digest"].lower() != "sha256:" + digest:
                raise SyncError("GitHub download failed its published digest check")
            if name in existing:
                if existing[name].get("size") not in (None, size):
                    raise SyncError("Same filename with different size. Refusing to replace an attachment.")
                self.verify_file(name, size, digest)
            else:
                self.upload(name, size, file, digest)
        print(f"Verified SHA-256 {digest}", flush=True)

    def reconcile(self, release, assets, commit):
        dest = self.target(commit)
        if dest is None:
            if self.mode != "sync":
                raise SyncError("No corresponding GitCode release")
            data = self.metadata(release)
            # Only use a tag after the two remote commits match. Do not create a tag on main.
            try:
                api(self.gc, self.gc_token, "POST", dict(data, tag_name=self.tag, target_commitish=commit))
            except SyncError:
                # Re-read after a lost response or a concurrent creation before deciding to fail.
                if self.target(commit) is None:
                    raise
            dest = self.target(commit)
            if dest is None:
                raise SyncError("GitCode release was not created")
        if self.mode == "check-access":
            # Request permission for a placeholder name only. No PUT and no asset created.
            self.upload_ticket("gitcode-release-access-check.txt")
            print("GitCode issued an upload ticket. No data was uploaded.")
        existing = self.attachments(dest)
        for item in assets:
            self.transfer(item, existing)

        # A GitHub edit or late upload during transfer must not be reported as success.
        latest = self.source()
        if (latest["id"] != release["id"] or latest["updated_at"] != release["updated_at"]
                or signature(self.assets(latest)) != signature(assets)):
            return False
        if self.mode == "sync":
            data = self.metadata(latest)
            if any(dest.get(key) != value for key, value in data.items()):
                api(self.release_url, self.gc_token, "PATCH", data)
        final = self.target(commit)
        if not final or not {a["name"] for a in assets} <= self.attachments(final).keys():
            raise SyncError("GitCode attachment list incomplete. Rerun sync.")
        if self.mode == "sync" and any(
            (final.get(k) or "").replace("\r\n", "\n").strip() != v.replace("\r\n", "\n").strip()
            for k, v in data.items()
        ):
            raise SyncError("GitCode release metadata did not match after publishing")
        return True

    def run(self):
        self.source()  # Fail before waiting on a missing or unpublished tag.
        commit = wait_for_mirror(self.repo, self.tag, wait=self.mode == "sync")
        for _ in range(22):
            release = self.source()
            files = self.assets(release)
            if self.mode == "sync":
                # Some clients publish first, then attach files. Wait for a stable listing.
                time.sleep(30 if files else 60)
                if signature(self.assets(release)) != signature(files):
                    continue
            if not all(f["state"] == "uploaded" for f in files):
                if self.mode == "sync":
                    continue
                raise SyncError("GitHub is still receiving an attachment")
            if self.reconcile(release, files, commit):
                link = f"https://gitcode.com/{self.repo}/releases/{quote_part(self.tag)}"
                result = f"{self.mode}: {len(files)} GitHub asset(s) verified on [GitCode]({link})"
                print(result)
                if os.environ.get("GITHUB_STEP_SUMMARY"):
                    with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as out:
                        print(result, file=out)
                return
        raise SyncError("GitHub release kept changing. Dispatch sync when all assets are uploaded.")


def main():
    try:
        Mirror(os.environ["GITHUB_REPOSITORY"], os.environ["RELEASE_TAG"], os.environ["SYNC_MODE"],
               os.environ["GH_TOKEN"], os.environ.get("GITCODE_TOKEN", ""),
               os.environ.get("RELEASE_ID", "")).run()
    except SyncError as exc:
        print(f"::error::{exc}", file=sys.stderr)
        return 1
    except Exception as exc:
        # API response text, request headers and signed storage URLs must stay out of logs.
        print(f"::error::Unexpected {type(exc).__name__} during release sync", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
