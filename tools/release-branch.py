"""Prepare and ship the current Right Store feature branch through GitHub checks."""

import json
import re
import subprocess
import time
import tomllib
from pathlib import Path

REPO = "pastukhov/right-store"
CATALOG = Path("gradle/libs.versions.toml")


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def gh(*args):
    return run("gh", *args, "--repo", REPO)


def version(source):
    values = tomllib.loads(source)["versions"]
    return values["projectVersionName"], int(values["projectVersionCode"])


def prepare(base, current):
    name, code = version(base)
    major, minor, patch = map(int, name.split("."))
    target = f"{major}.{minor}.{patch + 1}"
    if version(current) == (target, code + 1):
        return target, current
    if version(current) != (name, code):
        raise SystemExit("Unexpected version changes in the feature branch")
    for key, value in (("projectVersionName", target), ("projectVersionCode", code + 1)):
        current = re.sub(rf'^{key} = "[^"]+"$', f'{key} = "{value}"', current, flags=re.M)
    if version(current) != (target, code + 1):
        raise SystemExit("Could not update the version catalog")
    return target, current


def release_pr(branch, sha):
    # Auto-merge may have finished before the first lookup. Track the PR by number
    # so a deleted or reused head branch cannot change which checks we inspect.
    prs = json.loads(gh("pr", "list", "--head", branch, "--base", "main", "--state", "all",
                        "--json", "number,state,headRefOid,isCrossRepository"))
    local = [pr for pr in prs if not pr["isCrossRepository"]]
    for pr in local:
        if pr["state"] in ("OPEN", "MERGED") and pr["headRefOid"] == sha:
            return str(pr["number"])
    for pr in local:
        if pr["state"] == "OPEN":
            return str(pr["number"])  # wait_for_checks handles a stale head after push.
    url = gh("pr", "create", "--head", branch, "--base", "main", "--fill")
    print(url, flush=True)
    return url


def wait_for_checks(pr_ref, sha):
    for attempt in range(600):
        pr = json.loads(gh("pr", "view", pr_ref, "--json",
                           "number,headRefOid,baseRefName,isDraft,state,statusCheckRollup,mergeStateStatus"))
        # GitHub can briefly return the old PR head immediately after a push.
        if pr["headRefOid"] != sha and attempt < 3:
            time.sleep(5)
            continue
        if (pr["headRefOid"] != sha or pr["baseRefName"] != "main"
                or pr["isDraft"] or pr["state"] not in ("OPEN", "MERGED")):
            raise SystemExit("PR changed or is not ready for release")
        checks = pr["statusCheckRollup"]
        workflows = {check.get("workflowName") for check in checks}
        results = [check.get("conclusion") or check.get("state") for check in checks]
        if any(result in ("FAILURE", "ERROR", "TIMED_OUT", "CANCELLED") for result in results):
            raise SystemExit("CI failed. Fix the branch and run again.")
        if ({"PR checks", "CodeQL"} <= workflows
                and (pr["state"] == "MERGED" or pr["mergeStateStatus"] == "CLEAN")
                and all(result == "SUCCESS" for result in results)):
            return str(pr["number"])
        time.sleep(15)
    raise SystemExit("Timed out waiting for green checks")


def merge_checked_pr(number, sha, base):
    # GitHub auto-merge can finish between the checks, the ref lookup and the merge request.
    if run("git", "ls-remote", "origin", "refs/heads/main").split()[0] == base:
        try:
            gh("pr", "merge", number, "--merge", "--match-head-commit", sha)
        except subprocess.CalledProcessError:
            if gh("pr", "view", number, "--json", "state", "--jq", ".state") != "MERGED":
                raise
    pr = json.loads(gh("pr", "view", number, "--json", "state,headRefOid,baseRefName,mergeCommit"))
    if pr["state"] != "MERGED" or pr["headRefOid"] != sha or pr["baseRefName"] != "main":
        raise SystemExit("Verify the PR before tagging")
    return pr["mergeCommit"]["oid"]


def main():
    branch = run("git", "branch", "--show-current")
    if not branch or branch == "main" or run("git", "status", "--porcelain"):
        raise SystemExit("Start on a clean, committed feature branch")
    if run("git", "remote", "get-url", "origin").removesuffix(".git") not in (f"https://github.com/{REPO}", f"git@github.com:{REPO}"):
        raise SystemExit("Wrong repository")
    run("git", "fetch", "origin", "main")
    base = run("git", "rev-parse", "FETCH_HEAD")
    run("git", "merge-base", "--is-ancestor", base, "HEAD")
    if run("git", "rev-parse", "HEAD") == base:
        raise SystemExit("No feature commits")
    previous = run("git", "show", f"{base}:{CATALOG}")
    if gh("release", "view", "--json", "tagName", "--jq", ".tagName") != "v" + version(previous)[0]:
        raise SystemExit("Reconcile main with the latest release first")
    current = CATALOG.read_text()
    target, updated = prepare(previous, current)
    tag = "v" + target
    if run("git", "ls-remote", "origin", "refs/tags/" + tag):
        raise SystemExit(f"Inspect existing release {tag}")
    if current != updated:
        CATALOG.write_text(updated)
        run("git", "commit", "-m", f"Prepare Right Store {target}", "--", str(CATALOG))
    sha = run("git", "rev-parse", "HEAD")
    run("git", "push", "origin", f"HEAD:refs/heads/{branch}")
    number = wait_for_checks(release_pr(branch, sha), sha)
    merge = merge_checked_pr(number, sha, base)
    run("git", "fetch", "origin", "main")
    if run("git", "rev-parse", "FETCH_HEAD") != merge or run("git", "rev-parse", merge + "^1") != base:
        raise SystemExit("Verify the merge before tagging")
    run("git", "diff", "--exit-code", sha, merge)
    run("git", "push", "origin", f"{merge}:refs/tags/{tag}")
    print(f"Release build started for {tag}")


if __name__ == "__main__":
    main()
