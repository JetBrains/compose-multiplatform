#!/usr/bin/env python3
import json
import os
import re
import urllib.request
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path
from typing import Optional, Tuple


MAVEN_CENTRAL = "https://repo.maven.apache.org/maven2"
COMPOSE = ("org.jetbrains.compose", "compose-gradle-plugin")
KOTLIN = ("org.jetbrains.kotlin", "kotlin-gradle-plugin")
VERSION_PATTERN = re.compile(
    r"(\d+)\.(\d+)\.(\d+)(?:-(alpha|beta|rc)(\d*))?(?:\+dev(\d+))?", re.I
)
STAGE_RANK = {"alpha": 0, "beta": 1, "rc": 2, None: 3}


@dataclass(frozen=True)
class Version:
    text: str
    number: Tuple[int, int, int]
    stage: Optional[str]
    stage_number: int
    dev_build: Optional[int]

    @property
    def sort_key(self):
        # Dev builds precede the corresponding release; compare build numbers numerically.
        return (
            *self.number,
            STAGE_RANK[self.stage],
            self.stage_number,
            self.dev_build is None,
            self.dev_build or 0,
        )


def parse_version(text):
    """Return a supported release/dev version, ignoring custom Maven suffixes."""
    match = VERSION_PATTERN.fullmatch(text or "")
    if not match:
        return None
    major, minor, patch, stage, number, build = match.groups()
    return Version(
        text=text,
        number=(int(major), int(minor), int(patch)),
        stage=stage.lower() if stage else None,
        stage_number=int(number or 0),
        dev_build=int(build) if build is not None else None,
    )


def metadata(repository, group, artifact):
    url = f"{repository.rstrip('/')}/{group.replace('.', '/')}/{artifact}/maven-metadata.xml"
    with urllib.request.urlopen(url, timeout=60) as response:
        data = ET.parse(response)
    return [
        version for node in data.findall("./versioning/versions/version")
        if (version := parse_version(node.text)) is not None
    ]


def select_releases(versions, artifact):
    # Deduplicate metadata entries while preserving the original version spelling.
    releases = {version for version in versions if version.dev_build is None}
    stable = sorted(
        (version for version in releases if version.stage is None),
        key=lambda version: (version.sort_key, version.text),
        reverse=True,
    )
    if not stable:
        raise RuntimeError(f"Missing stable version for {artifact}")
    latest_stable = stable[0]
    prerelease = max(
        (version for version in releases if version.stage is not None),
        key=lambda version: (version.sort_key, version.text), default=None,
    )
    # A final release also supersedes prereleases with the same numeric version.
    if prerelease is not None and prerelease.number > latest_stable.number:
        return {"stable": latest_stable.text, "prerelease": prerelease.text}
    if len(stable) < 2:
        raise RuntimeError(f"Missing second stable version for {artifact}")
    return {"stable": latest_stable.text, "previous_stable": stable[1].text}


def select_dev(versions):
    # Compare the Compose version first, not the global dev build number.
    latest = max(
        (version for version in versions if version.dev_build is not None),
        key=lambda version: (version.sort_key, version.text), default=None,
    )
    if latest is None:
        raise RuntimeError("No Compose dev versions with a +dev<number> suffix in metadata")
    return latest.text


def version_sort_key(text):
    if text == "local":
        return (1,)
    version = parse_version(text)
    if version is None:
        raise ValueError(f"Invalid benchmark version: {text!r}")
    return (0, *version.sort_key)


def resolve_versions(environ):
    compose = select_releases(metadata(MAVEN_CENTRAL, *COMPOSE), COMPOSE[1])
    kotlin = select_releases(metadata(MAVEN_CENTRAL, *KOTLIN), KOTLIN[1])
    # A finish-triggered run pins Dev; standalone manual runs include local.
    dev = environ.get("SOURCE_DEV_VERSION", "").strip()
    if dev:
        version = parse_version(dev)
        if version is None or version.dev_build is None:
            raise ValueError(f"Invalid source Dev version: {dev!r}")
        compose["dev"] = dev
    else:
        compose["dev"] = select_dev(metadata(environ["COMPOSE_REPO_URL"], *COMPOSE))
        compose["local"] = "local"
    # Keep report metadata and launcher arguments in the same numeric version order.
    return {
        name: dict(sorted(values.items(), key=lambda item: version_sort_key(item[1])))
        for name, values in (("compose", compose), ("kotlin", kotlin))
    }


def main():
    versions = resolve_versions(os.environ)
    results = Path(os.environ["BENCHMARK_RESULTS"])
    results.mkdir(parents=True, exist_ok=True)
    payload = json.dumps(versions, indent=2)
    (results / "versions.json").write_text(payload + "\n", encoding="utf-8")
    print(payload)
    for name, values in versions.items():
        value = ",".join(dict.fromkeys(values.values()))
        print(f"##teamcity[setParameter name='env.{name.upper()}_VERSIONS' value='{value}']")


if __name__ == "__main__":
    main()
