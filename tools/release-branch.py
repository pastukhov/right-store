"""Submit a feature branch. GitHub Actions owns merging, versioning and publication."""

import json
import subprocess

REPO = "pastukhov/right-store"


def run(*args):
    return subprocess.check_output(args, text=True).strip()


def main():
    branch = run("git", "branch", "--show-current")
    if not branch or branch == "main" or run("git", "status", "--porcelain"):
        raise SystemExit("Start on a clean, committed feature branch")
    if run("git", "remote", "get-url", "origin").removesuffix(".git") not in (
        f"https://github.com/{REPO}", f"git@github.com:{REPO}"
    ):
        raise SystemExit("Wrong repository")
    run("git", "fetch", "origin", "main")
    run("git", "merge-base", "--is-ancestor", "FETCH_HEAD", "HEAD")
    if run("git", "rev-parse", "HEAD") == run("git", "rev-parse", "FETCH_HEAD"):
        raise SystemExit("No feature commits")
    sha = run("git", "rev-parse", "HEAD")
    run("git", "push", "origin", f"HEAD:refs/heads/{branch}")
    args = ("--repo", REPO, "--head", branch, "--base", "main")
    prs = json.loads(run("gh", "pr", "list", *args, "--state", "all", "--json",
                         "url,state,headRefOid,isCrossRepository"))
    for pr in prs:
        if not pr["isCrossRepository"] and (pr["state"] == "OPEN" or
                (pr["state"] == "MERGED" and pr["headRefOid"] == sha)):
            print(pr["url"])
            return
    print(run("gh", "pr", "create", *args, "--fill"))


if __name__ == "__main__":
    main()
