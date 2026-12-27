#!/usr/bin/env python3
"""Check JAdventure's paired Markdown guides and their local examples, offline."""
from collections import Counter
import json
from pathlib import Path
import re
import sys
from uuid import UUID
from urllib.parse import unquote, urlsplit

ROOT = Path(__file__).resolve().parents[1]
DOCS = ROOT / "docs"
INSTRUCTIONS = {ROOT / "AGENTS.md", ROOT / "DOCUMENTATION.md"}
PAGES = {p: p.read_text(encoding="utf-8") for p in
         [*ROOT.glob("*.md"), *DOCS.rglob("*.md")]}
FENCE = re.compile(r"^```(\w*)\n(.*?)^```[ \t]*$", re.M | re.S)
HEADING = re.compile(r"^(#{1,6}) (.+)$", re.M)
IDENTIFIER = re.compile(r"\b(?:JADV-\d+(?:/\w+)?|P\d+|A-\d+)\b")
LINK = re.compile(r"\]\(([^)]+)\)")
REFERENCE = re.compile(r"^ {0,3}\[[^\]]+\]:[ \t]*<?([^>\s]+)", re.M)
HTML_LINK = re.compile(r"""<(?:a|img)\s+[^>]*?\b(?:href|src)=["']([^"']+)["']""", re.I)
EXTERNAL = re.compile(r"\b(?:[a-z][\w+.-]*://|mailto:)|<[^<>\s]+@[^<>\s]+>", re.I)
errors = []


def check(ok, path, detail):
    """Report every broken link in one run."""
    if not ok:
        errors.append(f"{path.relative_to(ROOT)}: {detail}")


def body(text):
    """Ignore navigation and machine annotations when comparing translations."""
    return re.sub(r"<!--.*?-->", "", "\n".join(text.strip().splitlines()[1:-1]), flags=re.S)


def anchors(text):
    """Project headings use plain words and numbers, with no explicit IDs."""
    counts = Counter()
    for _, title in HEADING.findall(FENCE.sub("", text)):
        slug = re.sub(r"[^\w -]", "", title.lower()).replace(" ", "-")
        yield slug if not counts[slug] else f"{slug}-{counts[slug]}"
        counts[slug] += 1


def signature(text):
    """Compare the structure and shared identifiers without translating prose."""
    content = body(text)
    return {
        "heading levels": [h for h, _ in HEADING.findall(content)],
        "rule and check IDs": Counter(IDENTIFIER.findall(content)),
        "examples": FENCE.findall(content),
        "checklist size": content.count("- [ ]"),
        "table rows": [line.count("|") for line in content.splitlines() if line.startswith("|")],
        "link targets": Counter(urlsplit(u).path.replace("_de.md", ".md")
                                for u in LINK.findall(content)),
    }


def check_pair(path, text, en, de):
    """Keep the two instructions English-only and pair all reader pages."""
    if en in INSTRUCTIONS:
        check(path == en, path, "agent instructions are English only")
        check("images/uk.png)" not in text and "images/de.png)" not in text,
              path, "unexpected language switch")
        return
    if en not in PAGES or de not in PAGES:
        check(False, path, "missing translation")
        return
    if path == en:
        a, b = signature(text), signature(PAGES[de])
        for key in a:
            check(a[key] == b[key], path, f"translation differs in {key}")
    lines = text.strip().splitlines()
    for line in (lines[:1] + lines[-1:]):
        for flag, label, page in (("uk", "English", en), ("de", "Deutsch", de)):
            check(f"images/{flag}.png) {label}]({page.name})" in line, path, f"missing {label} switch")


def check_page(path, text):
    """Check examples and local targets, including in the agent instructions."""
    stem = path.stem.removesuffix("_de")
    en = path.with_name(stem + ".md")
    de = path.with_name(stem + "_de.md")
    check(bool(text.strip()), path, "empty page")
    check_pair(path, text, en, de)
    for lang, block in FENCE.findall(text):
        if lang == "json":
            try:
                json.loads(block)
            except ValueError as exc:
                check(False, path, f"invalid JSON example: {exc}")
    prose = re.sub(r"`[^`\n]*`", "", FENCE.sub("", text))
    check(not EXTERNAL.search(prose), path, "external address outside code")
    check(not re.search(r"docs/issues/|\btickets?\s+#?\d+\b", text, re.I),
          path, "remove issue references from project documentation")
    for url in LINK.findall(prose) + REFERENCE.findall(prose) + HTML_LINK.findall(prose):
        url = url.strip().removeprefix("<").removesuffix(">")
        parts = urlsplit(url)
        local = Path(unquote(parts.path))
        if parts.scheme or parts.netloc or local.is_absolute():
            check(False, path, f"expected a project-relative link: {url}")
            continue
        target = (path.parent / local).resolve() if parts.path else path
        check(target.is_relative_to(ROOT) and target.is_file(), path, f"missing or external {url}")
        if parts.fragment and target in PAGES:
            check(unquote(parts.fragment) in set(anchors(PAGES[target])), path, f"unknown heading {url}")
        if target in PAGES and target not in {en, de}:
            check(target.stem.endswith("_de") == (path == de), path, f"wrong edition {url}")


def read_json(path):
    """Load a checked-in game data example."""
    return json.loads(path.read_text(encoding="utf-8"))


def check_rules():
    """Require one implementation row and at least one result per product rule."""
    for suffix in (".md", "_de.md"):
        spec = DOCS / ("SPECIFICATION" + suffix)
        matrix = DOCS / ("VERIFICATION" + suffix)
        row = r"^\| (JADV-\d+) \|"
        expected = re.findall(row, PAGES.get(spec, ""), re.M)
        actual = re.findall(row, PAGES.get(matrix, ""), re.M)
        cases = re.findall(r"^\| (JADV-\d+)/([\w.-]+) \|", PAGES.get(matrix, ""), re.M)
        check(expected and len(expected) == len(set(expected)), spec, "empty or duplicate rule IDs")
        check(Counter(actual) == Counter(expected), matrix, "missing or extra rule mapping")
        check(len(cases) == len(set(cases)), matrix, "duplicate outcome IDs")
        check({key for key, _ in cases} == set(expected), matrix, "missing or extra assessment")

        chapters = [DOCS / (name + suffix) for name in
                    ("ARCHITECTURE", "DEVELOPMENT", "OPERATIONS")]
        acceptance = DOCS / ("ACCEPTANCE" + suffix)
        assumptions = DOCS / ("ASSUMPTIONS" + suffix)
        for number in range(70, 157):
            key = f"JADV-{number}"
            step = f"P{number - 4 if number < 154 else number - 3}"
            check(key in expected, spec, f"missing role-playing rule {key}")
            assumption = {134: 105, 135: 107, 136: 108, 137: 109, 138: 110, 139: 111, 140: 112, 141: 113, 142: 114, 143: 115, 144: 116, 145: 117, 146: 118, 147: 119, 148: 120, 149: 121, 150: 122, 151: 123, 152: 124, 153: 125, 154: 126, 155: 127, 156: 128}.get(number, number - 30)
            check(f"| A-{assumption} |" in PAGES[assumptions], assumptions, f"missing assumption for {key}")
            check(f"### {step} " in PAGES[acceptance], acceptance, f"missing check {step}")
            evidence = [line for line in PAGES[matrix].splitlines() if line.startswith(f"| {key}/")]
            check(any(".java)" in line and f"| {step} |" in line for line in evidence),
                  matrix, f"missing test evidence for {key}")
            for chapter in chapters:
                check(re.search(rf"\b{key}\b", body(PAGES[chapter])), chapter, f"missing {key}")


def check_examples():
    """Detect stale map and item payloads and duplicate item locations."""
    resources = ROOT / "protocol/src/main/resources"
    path = DOCS / "examples/welcome.json"
    hello = read_json(path)["welcome"]
    meadow = read_json(ROOT / "server/src/main/resources/meadow.json")
    check(hello["map"] == meadow, path, "map differs from game")
    items = {key: read_json(resources / "items" / f"{key}.json") for key in read_json(resources / "types.json")}
    check(hello["itemTypes"] == items, path, "catalog differs from game")
    check(hello["version"] == 3 and hello["content"] == "jadventure-3", path, "stale protocol")
    check(hello["mapId"] == "meadow" and hello["levelId"] == "drachenwiese"
          and hello["title"] == "Drachenwiese" and str(UUID(hello["instanceId"])) == hello["instanceId"],
          path, "wrong level or instance")
    path = DOCS / "examples/frame.json"
    frame = read_json(path)["frame"]
    places = list(frame["ground"]) + frame["inventory"]
    for actor in frame["actors"]:
        places.extend(actor["equipped"])
    check(Counter(places) == Counter(frame["types"].keys()), path, "duplicate or missing instance")
    expected = [site["typeId"] for site in read_json(ROOT / "server/src/main/resources/spawns.json").values()]
    check(Counter(frame["types"].values()) == Counter(expected), path, "wrong solo item types")


if __name__ == "__main__":
    for required in ("README", "AGENTS", "DOCUMENTATION", "GLOSSARY", "docs/README",
                     "docs/USER_GUIDE", "docs/RIGHTS", "docs/OPERATIONS", "docs/DEVELOPMENT", "docs/ARCHITECTURE",
                     "docs/SPECIFICATION", "docs/VERIFICATION", "docs/ACCEPTANCE", "docs/ASSUMPTIONS"):
        file = ROOT / (required + ".md")
        check(file in PAGES, file, "missing required guide")
    for file, page in sorted(PAGES.items()):
        check_page(file, page)
    check_rules()
    check_examples()
    if errors:
        sys.exit("\n".join(errors))
    print(f"OK: {len(PAGES.keys() - INSTRUCTIONS)//2} language pairs, "
          f"{len(INSTRUCTIONS)} English instructions, local links, headings, rule IDs and JSON examples")
