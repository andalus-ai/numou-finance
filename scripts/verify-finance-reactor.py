#!/usr/bin/env python3
"""Validate the Finance Maven reactor and same-release BOM coordinates.

Uses only the Python standard library so it can run before Maven resolution.
"""
from __future__ import annotations

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}
POM = "{http://maven.apache.org/POM/4.0.0}project"


def child_text(node: ET.Element, name: str, default: str = "") -> str:
    value = node.find(f"m:{name}", NS)
    return (value.text or "").strip() if value is not None else default


def read_pom(path: Path) -> ET.Element:
    try:
        return ET.parse(path).getroot()
    except (ET.ParseError, OSError) as exc:
        raise ValueError(f"{path.relative_to(ROOT)}: cannot parse POM: {exc}") from exc


def parent_group(node: ET.Element) -> str:
    group = child_text(node, "groupId")
    if group:
        return group
    parent = node.find("m:parent", NS)
    return child_text(parent, "groupId") if parent is not None else ""


def main() -> int:
    errors: list[str] = []
    visited: set[Path] = set()
    coordinates: dict[tuple[str, str], Path] = {}
    declared_internal_group_dependencies: set[tuple[str, str]] = set()
    queue = [ROOT / "pom.xml"]

    while queue:
        pom_path = queue.pop()
        pom_path = pom_path.resolve()
        if pom_path in visited:
            continue
        if not pom_path.is_file():
            errors.append(f"Missing module POM: {pom_path}")
            continue
        visited.add(pom_path)

        try:
            project = read_pom(pom_path)
        except ValueError as exc:
            errors.append(str(exc))
            continue

        # Record direct dependencies from this active reactor module. Any
        # tech.kayys.numou coordinate not produced by Finance is an external
        # capability/Core artifact and must be supplied by the build pipeline.
        dependencies = project.find("m:dependencies", NS)
        if dependencies is not None:
            for dependency in dependencies.findall("m:dependency", NS):
                dependency_group = child_text(dependency, "groupId")
                dependency_artifact = child_text(dependency, "artifactId")
                if dependency_group == "tech.kayys.numou" and dependency_artifact:
                    declared_internal_group_dependencies.add(
                        (dependency_group, dependency_artifact)
                    )

        group_id = parent_group(project)
        artifact_id = child_text(project, "artifactId")
        packaging = child_text(project, "packaging", "jar")
        if group_id and artifact_id and packaging != "pom":
            coordinate = (group_id, artifact_id)
            previous = coordinates.get(coordinate)
            if previous and previous != pom_path:
                errors.append(
                    f"Duplicate artifact {group_id}:{artifact_id}: "
                    f"{previous.relative_to(ROOT)} and {pom_path.relative_to(ROOT)}"
                )
            coordinates[coordinate] = pom_path

        parent = project.find("m:parent", NS)
        if parent is not None:
            relative = parent.find("m:relativePath", NS)
            if relative is not None and not (relative.text or "").strip():
                parent_path = None
            else:
                relative_value = (
                    (relative.text or "").strip()
                    if relative is not None
                    else "../pom.xml"
                )
                parent_path = (pom_path.parent / relative_value).resolve()
            if parent_path is not None and not parent_path.is_file():
                errors.append(
                    f"Unresolved relative parent for {pom_path.relative_to(ROOT)}: "
                    f"{parent_path}"
                )

        modules = project.find("m:modules", NS)
        if modules is not None:
            for module in modules.findall("m:module", NS):
                module_name = (module.text or "").strip()
                if not module_name:
                    errors.append(f"Empty module entry in {pom_path.relative_to(ROOT)}")
                    continue
                module_path = (pom_path.parent / module_name).resolve()
                module_pom = module_path if module_path.name == "pom.xml" else module_path / "pom.xml"
                if not module_pom.is_file():
                    errors.append(
                        f"Missing module '{module_name}' declared by "
                        f"{pom_path.relative_to(ROOT)} (expected {module_pom})"
                    )
                else:
                    queue.append(module_pom)

    # POMs retained in this repository but owned by other bounded contexts or
    # awaiting a separate migration must be explicitly parked, never built as
    # part of the Finance reactor or advertised by the Finance BOM.
    parked_poms = {
        "common/numou-finance-reporting/pom.xml":
            "legacy Billing API imports; intentionally excluded until its API migration is complete",
        "payment/numou-payment-fnb/pom.xml":
            "legacy payment model, tenant and transaction API imports; Java 25 properties also exceed the JDK 21 repository baseline",
        "payment/numou-payment-util/pom.xml":
            "legacy payment model, tenant and transaction API imports; Java 25 properties also exceed the JDK 21 repository baseline",
        "accounting/numou-accounting-local-integrations/pom.xml":
            "depends on unpublished Project, Budget and Inventory application/adapter artifacts; retained as opt-in composition source until stable public contracts are available",
        "subscription/pom.xml":
            "Commerce-owned subscription capability with numou-commerce parent; retained pending extraction to the Commerce repository",
        "subscription/numou-subscription-adapter/pom.xml":
            "Commerce-owned subscription adapter; retained pending extraction to the Commerce repository",
        "subscription/numou-subscription-application/pom.xml":
            "Commerce-owned subscription application; retained pending extraction to the Commerce repository",
        "subscription/numou-subscription-core/pom.xml":
            "legacy subscription core artifact outside the current Commerce subscription reactor; retained pending consolidation and extraction",
        "subscription/numou-subscription-domain/pom.xml":
            "Commerce-owned subscription domain; retained pending extraction to the Commerce repository",
        "subscription/numou-subscription-spi/pom.xml":
            "Commerce-owned subscription SPI; retained pending extraction to the Commerce repository",
    }
    for candidate in ROOT.rglob("pom.xml"):
        if ".git" in candidate.parts or candidate.resolve() in visited:
            continue
        relative = candidate.relative_to(ROOT).as_posix()
        if relative in parked_poms:
            print(f"INFO: parked POM {relative}: {parked_poms[relative]}")
        else:
            errors.append(f"Orphan POM is not part of the root reactor: {relative}")

    bom_path = ROOT / "bom" / "pom.xml"
    if bom_path.is_file():
        bom = read_pom(bom_path)
        managed = bom.find("m:dependencyManagement/m:dependencies", NS)
        if managed is not None:
            for dependency in managed.findall("m:dependency", NS):
                group = child_text(dependency, "groupId")
                artifact = child_text(dependency, "artifactId")
                version = child_text(dependency, "version")
                if group == "tech.kayys.numou" and version == "${project.version}":
                    if (group, artifact) not in coordinates:
                        errors.append(
                            f"Finance BOM advertises missing same-release artifact: "
                            f"{group}:{artifact}"
                        )

    if errors:
        print("Finance Maven audit FAILED:")
        for error in errors:
            print(f" - {error}")
        return 1

    external_dependencies = sorted(
        declared_internal_group_dependencies - set(coordinates),
        key=lambda item: item[1],
    )
    print(
        f"Finance Maven audit passed: {len(visited)} reactor POMs, "
        f"{len(coordinates)} packaged coordinates, BOM references resolved."
    )
    if external_dependencies:
        print("External tech.kayys.numou dependencies (must be bootstrapped or published):")
        for group, artifact in external_dependencies:
            print(f" - {group}:{artifact}")
    else:
        print("No external tech.kayys.numou dependencies declared by active Finance modules.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
