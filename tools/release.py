"""Plan one Android release and publish only a verified APK from the same run."""
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import subprocess
import sys

REPO = "dzsks/Quyuan-Study-Android"
GRADLE = Path("app/build.gradle")
INPUTS = ["app/src/main", str(GRADLE), "build.gradle", "gradle", "gradlew", "settings.gradle"]
VERSION = r"(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)"
CODE_LINE = r"(?m)^(\s*versionCode\s+)([1-9][0-9]*)$"
NAME_LINE = rf'(?m)^(\s*versionName\s+)"({VERSION})"$'


def check(ok, reason):
    if not ok:
        raise SystemExit(reason)


def git(*args):
    return subprocess.check_output(["git", *args], text=True).strip()


def api(path, data=None, method="GET", file=None):
    # Never forward credentials to redirects. Upload by draft ID, never by filename alone.
    headers = {"Authorization": "Bearer " + os.environ["GH_TOKEN"],
               "Accept": "application/vnd.github+json", "User-Agent": "quyuan-release"}
    body = None
    if file is not None:
        headers["Content-Type"] = "application/vnd.android.package-archive"
        body = file.read_bytes()
    elif data is not None:
        headers["Content-Type"] = "application/json"
        body = json.dumps(data).encode()
    conn = http.client.HTTPSConnection("uploads.github.com" if file else "api.github.com", timeout=60)
    try:
        conn.request(method, f"/repos/{REPO}/{path}", body, headers)
        resp = conn.getresponse()
        raw = resp.read()
        check(200 <= resp.status < 300, f"GitHub {method} {path} 返回 {resp.status}，已停止。")
        return json.loads(raw)
    finally:
        conn.close()


def parse(text):
    names, codes = re.findall(NAME_LINE, text), re.findall(CODE_LINE, text)
    check(len(names) == len(codes) == 1, "无法唯一识别 app/build.gradle 中的版本。")
    return names[0][1], int(codes[0][1])


def plan(source, previous, changed):
    name, code = parse(source)
    last, last_code = parse(previous)
    if (name, code) == (last, last_code):
        if not changed:
            return name, code, source, False
        major, minor, patch = name.split(".")
        name = f"{major}.{minor}.{int(patch) + 1}"
        code += 1
        source = re.sub(CODE_LINE, lambda m: m[1] + str(code), source)
        source = re.sub(NAME_LINE, lambda m: m[1] + '"' + name + '"', source)
    check(tuple(map(int, name.split("."))) > tuple(map(int, last.split(".")))
          and last_code < code <= 2100000000, "版本名称和内部版本号必须同时高于上一正式版。")
    return name, code, source, True


def main_head(expected):
    check(api("git/ref/heads/main")["object"]["sha"] == expected,
          "main 已更新，请从最新 main 重新运行。")


def compute():
    head = os.environ["GITHUB_SHA"]
    check(git("rev-parse", "HEAD") == head, "检出的提交不匹配。")
    main_head(head)
    tag = api("releases/latest")["tag_name"]
    check(re.fullmatch("v" + VERSION, tag), "上一正式版标签格式异常。")
    ref = "refs/tags/" + tag
    git("merge-base", "--is-ancestor", ref, head)
    previous = git("show", f"{ref}:{GRADLE}")
    check("v" + parse(previous)[0] == tag, "上一版标签与源码版本不一致。")
    changed = bool(git("diff", "--name-only", ref, head, "--", *INPUTS))
    source = GRADLE.read_text(encoding="utf-8")
    name, code, updated, ready = plan(source, previous, changed)
    if source != updated:
        GRADLE.write_text(updated, encoding="utf-8")
    return name, code, ready


def existing_draft(tag):
    matches = []
    page = 1
    while True:
        releases = api(f"releases?per_page=100&page={page}")
        matches.extend(r for r in releases if r["tag_name"] == tag)
        if len(releases) < 100:
            break
        page += 1
    check(len(matches) <= 1, "同名发布记录不唯一，请检查 Releases。")
    if not matches:
        return None
    r = matches[0]
    check(r["draft"] and not r["prerelease"], "该版本已公开或属于预发布版，禁止覆盖。")
    return r


def no_tag(tag):
    refs = api("git/matching-refs/tags/" + tag)
    check(all(r["ref"] != "refs/tags/" + tag for r in refs), "标签已存在，禁止移动。")


def verify_assets(draft, file, digest):
    assets = draft["assets"]
    check(len(assets) == 1 and assets[0]["name"] == file.name
          and assets[0]["state"] == "uploaded" and assets[0]["digest"] == "sha256:" + digest
          and assets[0]["size"] == file.stat().st_size,
          "草稿已有不匹配的附件或上传未完成。未覆盖文件，请检查草稿。")


def publish(name, code):
    tag = "v" + name
    file = Path("signed") / f"Quyuan-Study-{tag}.apk"
    digest = hashlib.sha256(file.read_bytes()).hexdigest()
    check(digest == os.environ["SIGNED_SHA256"], "签名包摘要不匹配。")
    head = os.environ["GITHUB_SHA"]
    no_tag(tag)
    draft = existing_draft(tag)
    if draft:
        if draft["assets"]:
            verify_assets(draft, file, digest)
            check(draft["target_commitish"] == head, "带附件的草稿目标已变化。")
        elif draft["target_commitish"] != head:
            # An empty draft can follow a workflow-only change after checking the Android inputs.
            old = draft["target_commitish"]
            check(re.fullmatch("[a-f0-9]{40}", old) and
                  not git("diff", "--name-only", old, head, "--", *INPUTS),
                  "旧草稿与当前 Android 源码不同，请先复核草稿目标。")
            git("merge-base", "--is-ancestor", old, head)
    main_head(head)
    if git("diff", "--name-only", "--", str(GRADLE)):
        # Only after successful signing. A competing update makes this non-force push fail.
        git("-c", "user.name=github-actions[bot]", "-c",
            "user.email=41898282+github-actions[bot]@users.noreply.github.com",
            "commit", "-m", f"发布 {tag}，版本号 {code}", "--", str(GRADLE))
        head = git("rev-parse", "HEAD")
        git("push", "origin", "HEAD:refs/heads/main")
    main_head(head)
    if not draft:
        draft = api("releases", {"tag_name": tag, "target_commitish": head, "draft": True,
                    "name": "曲园自习 " + tag, "generate_release_notes": True,
                    "body": f"Android 8.0 及以上。下载 {file.name}，使用原正式签名。"}, "POST")
    path = "releases/" + str(draft["id"])
    if draft["target_commitish"] != head:
        # GitHub can assign an untagged-* name when a draft edit omits tag_name.
        draft = api(path, {"tag_name": tag, "target_commitish": head, "draft": True}, "PATCH")
    for stage in ("upload", "release"):
        d = api(path)
        check(d["draft"] and not d["prerelease"] and d["tag_name"] == tag and
              d["target_commitish"] == head, "草稿已变化，已停止。")
        main_head(head)
        no_tag(tag)
        if stage == "upload" and not d["assets"]:
            api(f"{path}/assets?name={file.name}", method="POST", file=file)
        else:
            verify_assets(d, file, digest)
    api(path, {"tag_name": tag, "target_commitish": head, "draft": False, "make_latest": "true"}, "PATCH")
    live = api(path)
    check(not live["draft"] and live["tag_name"] == tag and
          api("git/ref/tags/" + tag)["object"]["sha"] == head, "请复核公开版本与标签。")
    verify_assets(live, file, digest)
    print(live["html_url"])
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as f:
        print(f"[下载 {file.name}]({live['assets'][0]['browser_download_url']})\n\nSHA-256 `{digest}`", file=f)


if __name__ == "__main__":
    check(os.environ["GITHUB_REPOSITORY"] == REPO and os.environ["GITHUB_REF"] == "refs/heads/main",
          "仅允许在原仓库 main 上运行。")
    name, code, ready = compute()
    if sys.argv[1:] == ["plan"]:
        with open(os.environ["GITHUB_OUTPUT"], "a") as f:
            print(f"version={name}\ncode={code}\nready={str(ready).lower()}", file=f)
        print(f"版本 {name} ({code})" if ready else "应用自上次发布以来没有更新，跳过重复发布。")
    elif sys.argv[1:] == ["publish"]:
        check(os.environ["GITHUB_EVENT_NAME"] == "workflow_dispatch" and ready and
              name == os.environ["VERSION"] and str(code) == os.environ["CODE"], "发布计划已变化。")
        publish(name, code)
    else:
        raise SystemExit("Expected plan or publish")
