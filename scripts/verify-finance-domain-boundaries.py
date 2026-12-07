#!/usr/bin/env python3
"""Enforce the Finance domain-layer dependency boundary from Maven POMs.

This deliberately checks declared compile/runtime dependencies only. Test
fixtures may depend on adapters, but production domain code may not.
"""
from __future__ import annotations

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
FORBIDDEN_GROUPS = {
    "io.quarkus",
    "org.hibernate",
    "org.jboss.resteasy",
    "org.apache.kafka",
    "io.smallrye.reactive.messaging",
}
FORBIDDEN_ARTIFACT_PARTS = (
    "adapter", "postgres", "jdbc", "hibernate", "quarkus",
    "resteasy", "rest-client", "grpc", "kafka",
)


def text(node: ET.Element, tag: str, default: str = "") -> str:
    found = node.find(f"m:{tag}", NS)
    return (found.text or "").strip() if found is not None else default


def main() -> int:
    errors: list[str] = []
    visited: set[Path] = set()
    queue = [ROOT / "pom.xml"]

    while queue:
        path = queue.pop().resolve()
        if path in visited or not path.is_file():
            continue
        visited.add(path)
        try:
            project = ET.parse(path).getroot()
        except ET.ParseError as exc:
            errors.append(f"{path.relative_to(ROOT)}: invalid XML: {exc}")
            continue

        artifact = text(project, "artifactId")
        if "domain" in artifact.lower():
            dependencies = project.find("m:dependencies", NS)
            if dependencies is not None:
                for dep in dependencies.findall("m:dependency", NS):
                    scope = text(dep, "scope", "compile")
                    if scope in {"test", "provided"}:
                        continue
                    group = text(dep, "groupId")
                    name = text(dep, "artifactId").lower()
                    forbidden = (
                        group in FORBIDDEN_GROUPS
                        or any(part in name for part in FORBIDDEN_ARTIFACT_PARTS)
                    )
                    if forbidden:
                        errors.append(
                            f"{path.relative_to(ROOT)} ({artifact}) has "
                            f"production dependency {group}:{name} (scope={scope})"
                        )

        modules = project.find("m:modules", NS)
        if modules is not None:
            for module in modules.findall("m:module", NS):
                value = (module.text or "").strip()
                if not value:
                    continue
                child = (path.parent / value).resolve()
                child_pom = child if child.name == "pom.xml" else child / "pom.xml"
                if child_pom.is_file():
                    queue.append(child_pom)

    if errors:
        print("Finance domain dependency audit FAILED:")
        for error in errors:
            print(f" - {error}")
        return 1

    print(f"Finance domain dependency audit passed: {len(visited)} reactor POMs inspected.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
