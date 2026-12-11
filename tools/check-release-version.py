import re
import sys
import tomllib
from pathlib import Path


def versions(path):
    with Path(path).open("rb") as source:
        values = tomllib.load(source)["versions"]
    name = values["projectVersionName"]
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", name):
        raise SystemExit(f"Invalid release version: {name}")
    return name, int(values["projectVersionCode"])


tag, previous_path = sys.argv[1:]
name, code = versions("gradle/libs.versions.toml")
previous_name, previous_code = versions(previous_path)
if tag != f"v{name}":
    raise SystemExit(f"Tag {tag} does not match project version {name}")
if tuple(map(int, name.split("."))) <= tuple(map(int, previous_name.split("."))):
    raise SystemExit(f"Release version must exceed {previous_name}")
if code <= previous_code:
    raise SystemExit(f"Android version code must exceed {previous_code}")
