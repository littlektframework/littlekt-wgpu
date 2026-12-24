#!/usr/bin/env python3
"""Commits the next wgpu update to a new branch, if there is one.

1. A new wgpu-packer release is merged, since its C layer is already ported to that wgpu version.
2. Otherwise a new wgpu release on crates.io is pinned. Patch releases usually build as they are. The C layer
   needs changes for most major ones, so expect the build to fail until wgpu-packer or we have ported it.

Prints `branch` & `title`, or `problem` & `title` when it needs a hand, as GitHub Actions outputs.
"""
import json
import os
import pathlib
import re
import subprocess
import sys
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[1]
UPSTREAM = "https://github.com/Graphiks-org/wgpu-packer.git"
CRATES = ["wgpu-core", "wgpu-types", "wgpu-hal", "naga"]
# Files we replaced or removed. Ours win when both sides changed them.
OURS = (".github/", "README.md", "tests/test_ci.py", ".gitignore")


def git(*args, check=True):
    result = subprocess.run(["git", *args], cwd=ROOT, text=True, capture_output=True)
    if check and result.returncode != 0:
        sys.exit(f"git {' '.join(args)}\n{result.stdout}{result.stderr}")
    return result


def output(**values):
    path = os.environ.get("GITHUB_OUTPUT")
    for key, value in values.items():
        print(f"{key}: {value}")
        if path:
            with open(path, "a", encoding="utf-8") as file:
                file.write(f"{key}<<__END__\n{value}\n__END__\n")


def parse(version):
    return tuple(int(part) for part in version.split("."))


def pinned():
    return re.search(r"^WGPU_VERSION=(\S+)", (ROOT / "wgpu-pin.env").read_text(encoding="utf-8"), re.M).group(1)


def set_revision(change):
    path = ROOT / "gradle.properties"
    text = path.read_text(encoding="utf-8")
    path.write_text(re.sub(r"^revision=(\d+)", lambda m: f"revision={change(int(m.group(1)))}", text, flags=re.M),
                    encoding="utf-8", newline="\n")


def regenerate():
    subprocess.run(["uv", "run", "--no-project", "--with", "libclang==18.1.1", "bindings/generator/generate.py"],
                   cwd=ROOT, check=True)


def branch_exists(branch):
    return bool(git("ls-remote", "--heads", "origin", branch).stdout.strip())


def newest_upstream_tag():
    tags = []
    for line in git("ls-remote", "--tags", "--refs", UPSTREAM).stdout.splitlines():
        match = re.search(r"refs/tags/v(\d+(?:\.\d+){3})$", line)
        if match:
            tags.append(match.group(1))
    return max(tags, key=parse) if tags else None


def merge_upstream(tag):
    git("fetch", "--no-tags", UPSTREAM, f"refs/tags/v{tag}")
    commit = git("rev-parse", "FETCH_HEAD^{commit}").stdout.strip()
    if git("merge-base", "--is-ancestor", commit, "HEAD", check=False).returncode == 0:
        return False
    branch, title = f"update/wgpu-packer-{tag}", f"wgpu: merge wgpu-packer {tag}"
    if branch_exists(branch):
        return True
    before = pinned()
    git("switch", "-c", branch)
    if git("merge", "--no-ff", "--no-commit", commit, check=False).returncode != 0:
        for path in git("diff", "--name-only", "--diff-filter=U").stdout.splitlines():
            if path.startswith(OURS):
                if git("checkout", "--ours", "--", path, check=False).returncode == 0:
                    git("add", "--", path)
                else:
                    git("rm", "-q", "--", path)
        conflicts = git("diff", "--name-only", "--diff-filter=U").stdout.strip()
        if conflicts:
            git("merge", "--abort")
            output(title=title, problem=f"wgpu-packer {tag} conflicts with our changes in:\n\n{conflicts}")
            return True
    # New upstream workflows aren't ours to run.
    for path in git("diff", "--cached", "--name-only", "--diff-filter=A", "--", ".github").stdout.splitlines():
        git("rm", "-qf", "--", path)
    set_revision((lambda _: 0) if pinned() != before else (lambda revision: revision + 1))
    regenerate()
    git("add", "-A")
    git("commit", "-m", title)
    output(branch=branch, title=title)
    return True


def newest_wgpu():
    request = urllib.request.Request("https://crates.io/api/v1/crates/wgpu-core", headers={"User-Agent": "wgpu-update"})
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.load(response)["crate"]["max_stable_version"]


def bump_wgpu():
    current, newest = pinned(), newest_wgpu()
    if parse(newest) <= parse(current):
        return
    branch, title = f"update/wgpu-{newest}", f"wgpu: update to {newest}"
    if branch_exists(branch):
        return
    git("switch", "-c", branch)
    for name in ["wgpu-pin.env", "Cargo.toml", "ffi/Cargo.toml"]:
        path = ROOT / name
        path.write_text(path.read_text(encoding="utf-8").replace(current, newest), encoding="utf-8", newline="\n")
    set_revision(lambda _: 0)
    result = subprocess.run(["cargo", "update", *[a for c in CRATES for a in ("-p", c)]], cwd=ROOT, text=True,
                            capture_output=True)
    if result.returncode != 0:
        output(title=title, problem=f"cargo could not resolve wgpu {newest}:\n\n```\n{result.stderr}\n```")
        return
    regenerate()
    git("add", "-A")
    git("commit", "-m", title)
    output(branch=branch, title=title)


if __name__ == "__main__":
    tag = newest_upstream_tag()
    if tag is None or not merge_upstream(tag):
        bump_wgpu()
