"""Select the oldest unreleased application change on the protected main branch."""

import os
import re
import subprocess
import tomllib
from pathlib import Path

CATALOG = Path("gradle/libs.versions.toml")
# The last automatically unversioned main commit. v1.9.11 was left as a draft.
ROLLOUT = "04e1ac887b3182f0e2722f922e0433d241a3bd61"
APP_PATHS = (
    "androidApp", "composeApp", "core", "feature", "build-logic", "gradle",
    "gradlew", "gradlew.bat", "gradle.properties", "*.gradle.kts", "packaging",
)


def git(*args):
    return subprocess.check_output(["git", *map(str, args)], text=True).strip()


def version(ref):
    values = tomllib.loads(git("show", f"{ref}:{CATALOG}"))["versions"]
    name = values["projectVersionName"]
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", name):
        raise ValueError(f"Invalid version {name}")
    return name, int(values["projectVersionCode"])


def next_change(base, head):
    git("merge-base", "--is-ancestor", base, head)
    changes = git("rev-list", "--first-parent", "--reverse", f"{base}..{head}", "--", *APP_PATHS)
    return changes.splitlines()[0] if changes else None


def prepare(latest, head):
    if not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", latest):
        raise ValueError("Invalid latest release tag")
    previous = "v1.9.11" if latest == "v1.9.10" else latest
    name, code = version(previous)
    if previous != f"v{name}":
        raise ValueError("Release tag does not match the catalog")
    base = ROLLOUT if previous == "v1.9.11" else git("merge-base", previous, head)
    change = next_change(base, head)
    if not change:
        return None

    major, minor, patch = map(int, name.split("."))
    target = f"{major}.{minor}.{patch + 1}"
    tag = f"v{target}"
    git("checkout", "--detach", change)
    source = CATALOG.read_text()
    for key, value in (("projectVersionName", target), ("projectVersionCode", code + 1)):
        source = re.sub(rf'^{key} = "[^"]+"$', f'{key} = "{value}"', source, flags=re.M)
    CATALOG.write_text(source)
    git("add", CATALOG)
    # Keep main protected. A version-only commit on the tag makes source builds reproducible.
    if git("write-tree") != git("rev-parse", "HEAD^{tree}"):
        git("-c", "user.name=github-actions[bot]", "-c",
            "user.email=41898282+github-actions[bot]@users.noreply.github.com",
            "commit", "-m", f"Prepare Right Store {target}", "--", CATALOG)
    if version("HEAD") != (target, code + 1):
        raise ValueError("Version update failed")
    if git("tag", "--list", tag):
        if (git("rev-parse", f"{tag}^{{tree}}") != git("rev-parse", "HEAD^{tree}")
                or git("merge-base", tag, head) != change):
            raise ValueError(f"Conflicting release tag {tag}")
        if os.environ.get("GITHUB_EVENT_NAME") == "schedule":
            print(f"{tag} already prepared. Re-run the failed build to retry.")
            return None
    else:
        git("push", "origin", f"HEAD:refs/tags/{tag}")
        return target, git("rev-parse", "HEAD")
    return target, git("rev-parse", f"{tag}^{{commit}}")


if __name__ == "__main__":
    latest = subprocess.check_output(["gh", "release", "view", "--json", "tagName", "--jq", ".tagName"],
                                     text=True).strip()
    result = prepare(latest, git("rev-parse", "HEAD"))
    if result:
        with open(os.environ["GITHUB_OUTPUT"], "a") as output:
            print(f"version={result[0]}", f"commit={result[1]}", f"previous={latest}", sep="\n", file=output)
