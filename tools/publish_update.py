#!/usr/bin/env python3
"""发布一个新版本到 Auralore 的公开仓：算校验值、传安装包、写更新清单。

app 里��「应用更新」读的就是这个仓里的两份东西：
    auralore/latest.json        更新清单：新版本号、更新说明、校验值
    auralore/apk/auralore.apk   要装的那个安装包

用法（要往仓库里传东西就得有令牌）：
    GITHUB_TOKEN=ghp_xxx python tools/publish_update.py \
        --apk android/app/build/outputs/apk/debug/app-debug.apk \
        --notes "讨论模式修好了"

没有令牌也能跑：文件会写到本地目录里，并打印提交与推送的命令，
在有凭据的环境里推上去就行。

注意：
- 安装包必须和手机上装的那一份**同一个签名密钥**，否则系统不让覆盖安装；
- 版本号要在 android/app/build.gradle.kts 里先改好，脚本会拿安装包里的真值来核对；
- 仓里放二进制会占空间：每发布一版就多一份历史记录。
"""

import argparse
import base64
import hashlib
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

DEFAULT_REPO = "QianMoweiguang/Auralore"
DEFAULT_BRANCH = "main"
MANIFEST_PATH = "auralore/latest.json"
APK_PATH = "auralore/apk/auralore.apk"
API = "https://api.github.com"
API_VERSION = "2022-11-28"


def die(message):
    print("✗ " + message, file=sys.stderr)
    sys.exit(1)


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def sdk_roots():
    """可能装着 Android SDK 的地方。"""
    roots = []
    for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        value = os.environ.get(env)
        if value:
            roots.append(Path(value))
    # 项目里的 local.properties 记着 sdk.dir
    local = Path(__file__).resolve().parent.parent / "android/local.properties"
    if local.exists():
        match = re.search(r"sdk\.dir\s*=\s*(.+)", local.read_text(encoding="utf-8", errors="replace"))
        if match:
            value = match.group(1).strip().replace("\\\\", "\\").replace("\\:", ":")
            roots.append(Path(value))
    roots.append(Path.home() / "AppData/Local/Android/Sdk")
    roots.append(Path("C:/Android/Sdk"))
    return roots


def find_aapt2():
    """找 build-tools 里的 aapt2：它能读出安装包真正的包名与版本号。"""
    for root in sdk_roots():
        tools = root / "build-tools"
        if not tools.is_dir():
            continue
        versions = sorted((p for p in tools.iterdir() if p.is_dir()), key=lambda p: p.name, reverse=True)
        for version in versions:
            for name in ("aapt2.exe", "aapt2"):
                candidate = version / name
                if candidate.exists():
                    return candidate
    return None


def read_apk_info(apk_path):
    """用 aapt2 读安装包：包名、versionCode、versionName。读不到就返回 None。"""
    aapt2 = find_aapt2()
    if aapt2 is None:
        return None
    try:
        output = subprocess.run(
            [str(aapt2), "dump", "badging", str(apk_path)],
            capture_output=True,
            text=True,
            timeout=120,
        ).stdout
    except Exception:
        return None
    match = re.search(r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']*)'", output)
    if not match:
        return None
    return match.group(1), int(match.group(2)), match.group(3)


def gradle_version():
    """从 build.gradle.kts 里读版本号，读不到就返回 (None, None)。"""
    path = Path(__file__).resolve().parent.parent / "android/app/build.gradle.kts"
    if not path.exists():
        return None, None
    text = path.read_text(encoding="utf-8", errors="replace")
    # 注释里也会出现版本号，先把注释去掉，免得把注释里的那个当成真的
    text = re.sub(r"//[^\n]*", "", text)
    code = re.search(r"versionCode\s*=\s*(\d+)", text)
    name = re.search(r'versionName\s*=\s*"([^"]*)"', text)
    if name is None:
        # 版本名写成了「取不到就用默认」的样子：把默认那个抓出来
        name = re.search(r'versionName\s*=.*?:\s*"([^"]*)"', text)
    return (int(code.group(1)) if code else None, name.group(1) if name else None)


def github(method, url, token, payload=None, allow404=False):
    data = None
    headers = {
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": API_VERSION,
        "User-Agent": "Auralore-publish",
    }
    if token:
        headers["Authorization"] = "Bearer " + token
    if payload is not None:
        data = json.dumps(payload).encode("utf-8")
        headers["Content-Type"] = "application/json"
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=600) as response:
            body = response.read()
            return json.loads(body) if body else {}
    except urllib.error.HTTPError as error:
        detail = error.read().decode("utf-8", "replace")
        try:
            detail = json.loads(detail).get("message", detail)
        except Exception:
            pass
        if allow404 and error.code == 404:
            return None
        die("GitHub 返回 HTTP %s：%s" % (error.code, detail))
    except urllib.error.URLError as error:
        die("连不上 GitHub：%s" % error.reason)


def file_sha(token, owner, repo, path, branch):
    """文件现在这一版的 sha；文件还不存在就是 None（第一次发布就是这样）。"""
    url = "%s/repos/%s/%s/contents/%s?ref=%s" % (API, owner, repo, path, branch)
    result = github("GET", url, token, allow404=True)
    return result.get("sha") if result else None


def put_file(token, owner, repo, path, branch, content, message):
    sha = file_sha(token, owner, repo, path, branch)
    payload = {
        "message": message,
        "content": base64.b64encode(content).decode("ascii"),
        "branch": branch,
    }
    if sha:
        payload["sha"] = sha
    url = "%s/repos/%s/%s/contents/%s" % (API, owner, repo, path)
    github("PUT", url, token, payload)
    return sha is not None


def main():
    parser = argparse.ArgumentParser(description="发布 Auralore 的新版本")
    parser.add_argument("--apk", required=True, help="要发布的安装包")
    parser.add_argument("--notes", default="", help="更新说明")
    parser.add_argument("--repo", default=DEFAULT_REPO, help="owner/repo")
    parser.add_argument("--branch", default=DEFAULT_BRANCH, help="分支")
    parser.add_argument("--version-code", type=int, default=None, help="版本号（默认取安装包里的真值）")
    parser.add_argument("--version-name", default=None, help="版本名（默认取安装包里的真值）")
    parser.add_argument("--out", default=None, help="不带令牌时把文件写到这个目录")
    parser.add_argument("--dry-run", action="store_true", help="只写本地文件，不上传")
    args = parser.parse_args()

    apk = Path(args.apk)
    if not apk.exists():
        die("找不到安装包：%s" % apk)

    owner, _, repo = args.repo.partition("/")
    if not owner or not repo:
        die("仓库地址要写成 owner/repo")

    size = apk.stat().st_size
    digest = sha256_file(apk)
    info = read_apk_info(apk)
    gradle_code, gradle_name = gradle_version()

    version_code = args.version_code
    version_name = args.version_name
    if info:
        package, real_code, real_name = info
        print("安装包：%s（包名 %s）" % (apk.name, package))
        if version_code is None:
            version_code = real_code
        if version_name is None:
            version_name = real_name
        if package != "com.novel.demo":
            print("! 这个包的包名是 %s，跟本应用（com.novel.demo）不是一个东西" % package)
    else:
        print("! 没找到 aapt2，版本号只能按命令行给的来")
    if version_code is None:
        version_code = gradle_code
    if version_name is None:
        version_name = gradle_name
    if version_code is None:
        die("定不下版本号：加 --version-code")
    if not version_name:
        # 版本名不能空：清单里写 null 会让 app 那边整个清单读不出来
        version_name = "V%d" % version_code

    if gradle_code is not None and gradle_code != version_code:
        print("! build.gradle.kts 里写的是 %s，安装包里是 %s，对不上" % (gradle_code, version_code))
    print("版本：%s（%s）" % (version_name, version_code))
    print("大小：%.1f MB" % (size / (1024 * 1024)))
    print("校验值：%s" % digest)

    manifest = {
        "versionCode": version_code,
        "versionName": version_name,
        "notes": args.notes,
        "apkPath": APK_PATH,
        "sha256": digest,
        "size": size,
        "publishedAt": subprocess.run(
            ["powershell", "-NoProfile", "-Command", "Get-Date -Format o"],
            capture_output=True, text=True,
        ).stdout.strip(),
    }
    manifest_bytes = json.dumps(manifest, ensure_ascii=False, indent=2).encode("utf-8")

    token = os.environ.get("GITHUB_TOKEN", "").strip()
    if args.dry_run or not token:
        out = Path(args.out) if args.out else Path(__file__).resolve().parent.parent / "release-out"
        (out / "auralore").mkdir(parents=True, exist_ok=True)
        (out / APK_PATH).parent.mkdir(parents=True, exist_ok=True)
        (out / MANIFEST_PATH).write_bytes(manifest_bytes)
        (out / APK_PATH).write_bytes(apk.read_bytes())
        print("\n文件已经写到：%s" % out)
        print("接下来自己提交推送：")
        print("  cd %s" % out)
        print("  git add %s %s" % (MANIFEST_PATH, APK_PATH))
        print("  git commit -m \"发布 %s\"" % version_name)
        print("  git push origin %s" % args.branch)
        return

    put_file(token, owner, repo, APK_PATH, args.branch, apk.read_bytes(),
             "发布 %s 的安装包" % version_name)
    print("✓ 安装包已上传：%s" % APK_PATH)
    put_file(token, owner, repo, MANIFEST_PATH, args.branch, manifest_bytes,
             "发布 %s 的更新清单" % version_name)
    print("✓ 更新清单已上传：%s" % MANIFEST_PATH)
    print("\n手机上的 app 现在点「检查更新」就能看见这个版本了。")


if __name__ == "__main__":
    main()
