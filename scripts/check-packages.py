#!/usr/bin/env python3
"""Check production source paths, world isolation and cyclic package dependencies offline."""
import argparse
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
MODULES = {
    "protocol": "org.jadv.protocol", "world": "de.jadventure.world",
    "server": "org.jadv.server", "client": "org.jadv.client",
    "editor": "org.jadv.editor", "terrain-fx": "org.jadv.terrainfx",
}

# Existing directions inside cycles. Delete entries as coupling is removed.
# A new return path must fail even when both packages already belong to a cycle.
ALLOWED = {
    "world": {},
    "server": {
        "account": ("adapter.jdbc character cluster content content.release"
            " inventory operations quest reward social trade travel"),
        "adapter.jdbc": "account cluster content content.release inventory operations quest travel",
        "character": "account content inventory reward travel",
        "cluster": "adapter.jdbc content operations simulation travel",
        "content": "inventory quest simulation",
        "content.release": "account adapter.jdbc character content inventory quest travel",
        "inventory": "character content simulation trade travel",
        "operations": "account adapter.jdbc cluster content reward simulation",
        "quest": ("account character content content.release inventory reward"
            " simulation social trade travel"),
        "reward": "character content inventory quest travel",
        "simulation": ("account character cluster content content.release"
            " inventory operations quest reward social trade travel"),
        "social": "account cluster content inventory reward simulation",
        "trade": "content inventory reward simulation social",
        "travel": ("account character cluster content content.release"
            " inventory reward simulation social trade"),
    },
}

# Inferred types and method descriptors can add edges absent from explicit imports.
INFERRED = {
    "world": {},
    "server": {
        "account": "simulation",
        "character": "quest simulation",
        "reward": "simulation",
    },
}

# Ignore examples in comments, text blocks, ordinary strings and character literals.
LITERALS = re.compile(r'''//[^\n]*|/\*.*?\*/|"""(?:\\.|(?!""").)*"""|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*' ''',
                      re.DOTALL | re.VERBOSE)


def dependencies(module, prefix):
    """Count explicit imports, static imports and fully qualified type references."""
    root = ROOT / module / "src/main/java"
    packages = {}
    references = {}
    name = re.compile(r"\b" + re.escape(prefix) + r"((?:\.[a-z]\w*)*)\.(?:[A-Z]\w*|\*)")
    for path in sorted(root.rglob("*.java")):
        code = LITERALS.sub(" ", path.read_text(encoding="utf-8"))
        package = ".".join(path.parent.relative_to(root).parts)
        declaration = re.search(r"\bpackage\s+([\w.]+)\s*;", code)
        if not declaration or declaration[1] != package or not (package == prefix or package.startswith(prefix + ".")):
            raise SystemExit(f"Wrong package in {path}")
        if path.name == "package-info.java":
            continue
        if module == "world" and re.search(
                r"\b(?:java\.sql|javax\.sql|javafx|io\.quarkus|com\.jme3|org\.lwjgl|org\.jadv\.(?:client|server|editor))\.", code):
            raise SystemExit(f"Forbidden infrastructure dependency in {path}")
        source = package.removeprefix(prefix).lstrip(".") or "."
        packages[source] = packages.get(source, 0) + 1
        for match in name.finditer(code):
            target = match[1].lstrip(".") or "."
            if target != source:
                references.setdefault((source, target), path)
    if not packages:
        raise SystemExit(f"No production sources in {root}")
    return packages, references


def cyclic_edges(packages, references):
    """An edge is cyclic exactly when its target can reach its source."""
    reachable = {name: set() for name in packages}
    for source, target in references:
        if source not in reachable:
            raise SystemExit(f"Unknown package {source} in {references[source, target]}")
        if target not in reachable:
            raise SystemExit(f"Unknown package {target} in {references[source, target]}")
        reachable[source].add(target)
    for via in reachable:
        for targets in reachable.values():
            if via in targets:
                targets.update(reachable[via])
    return {(a, b) for a, b in references if a in reachable[b]}


def check_fields(roots):
    """Check Lombok output and nested types alongside handwritten declarations."""
    files = sorted(path for root in roots for path in root.rglob("*.class")
                   if path.name not in {"module-info.class", "package-info.class"})
    for offset in range(0, len(files), 400):
        result = subprocess.run(["javap", "-public", *files[offset:offset+400]],
                                capture_output=True, text=True, check=True)
        for line in result.stdout.splitlines():
            if line.endswith(" {"):
                owner = line[:-2]
            elif line.startswith("  public ") and line.endswith(";") and "(" not in line and " static " not in line:
                raise SystemExit(f"Public instance field in {owner}: {line.strip()}")


def compiled_dependencies():
    """Include bytecode references such as the inferred return type of a call."""
    roots = [ROOT / module / "target/classes" for module in MODULES]
    if not all(path.is_dir() for path in roots):
        raise SystemExit("Run a clean package build before --bytecode")
    check_fields(roots)
    result = subprocess.run(["jdeps", "-verbose:class", "-filter:none", *roots],
                            capture_output=True, text=True, check=True)
    by_module = {module: {} for module in MODULES}
    for line in result.stdout.splitlines():
        fields = line.split()
        if len(fields) < 4 or fields[1] != "->":
            continue
        for module, prefix in MODULES.items():
            if not all(name.startswith(prefix + ".") for name in (fields[0], fields[2])):
                continue
            a, b = (name[len(prefix)+1:].rpartition(".")[0] or "." for name in (fields[0], fields[2]))
            if a != b:
                by_module[module].setdefault((a, b), Path(fields[0] + ".class"))
            break
    return by_module


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bytecode", action="store_true", help="also check a clean build with the project JDK")
    compiled = compiled_dependencies() if parser.parse_args().bytecode else {}
    errors = []
    for module, prefix in MODULES.items():
        packages, references = dependencies(module, prefix)
        allowed = {(a, b) for a, row in ALLOWED.get(module, {}).items() for b in row.split()}
        if compiled:
            references = compiled[module] | references
            allowed.update((a, b) for a, row in INFERRED.get(module, {}).items() for b in row.split())
        cycles = cyclic_edges(packages, references)
        print(f"{module}: {sum(packages.values())} files, {len(packages)} packages, "
              f"{len({a for a, _ in cycles})} packages in cycles, {len(cycles)} cyclic edges")
        for a, b in sorted(cycles - allowed):
            errors.append(f"{module}: new cyclic dependency {a} -> {b} in {references[a, b].name}")
        for a, b in sorted(allowed - cycles):
            errors.append(f"{module}: remove obsolete exception {a} -> {b}")
    if errors:
        raise SystemExit("\n".join(errors))


if __name__ == "__main__":
    main()
