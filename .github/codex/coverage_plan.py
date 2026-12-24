"""Read Git objects as data and plan complete, byte-bounded Sol requests."""
import base64
import hashlib
import json
import os
import re
import subprocess
import tempfile

LIMIT = 500_000
TARGET = 200_000
HUNK = re.compile(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@")


def check(ok, error):
    if not ok:
        raise ValueError(error)


def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def git(directory, *args, token=None):
    """Use no checkout, credential helper, hooks, global config or inherited job secrets."""
    env = dict(PATH=os.environ["PATH"], LC_ALL="C", GIT_CONFIG_NOSYSTEM="1",
               GIT_CONFIG_GLOBAL=os.devnull, GIT_ATTR_NOSYSTEM="1", GIT_TERMINAL_PROMPT="0")
    if token:
        auth = base64.b64encode(("x-access-token:" + token).encode()).decode()
        env.update(GIT_CONFIG_COUNT="1", GIT_CONFIG_KEY_0="http.https://github.com/.extraheader",
                   GIT_CONFIG_VALUE_0="Authorization: Basic " + auth)
    return subprocess.check_output(["git", "-c", "core.hooksPath=/dev/null", *args],
                                   cwd=directory, env=env, timeout=180)


def load(repo, number, base, head):
    """Fetch only from the event repository, including GitHub's fork PR ref."""
    check(re.fullmatch(r"[\w.-]+/[\w.-]+", repo) and number > 0
          and all(re.fullmatch("[0-9a-f]{40}", s) for s in (base, head)), "Invalid Git coordinates")
    with tempfile.TemporaryDirectory() as directory:
        git(directory, "init", "-q", "--bare")
        git(directory, "fetch", "-q", "--no-tags", "--no-recurse-submodules",
            f"https://github.com/{repo}.git", base, f"refs/pull/{number}/head:refs/heads/proposal",
            token=os.environ["GH_TOKEN"])
        check(git(directory, "rev-parse", "refs/heads/proposal").decode().strip() == head,
              "PR changed during fetch")
        return read_diff(directory, base, head)


def read_diff(directory, base, head):
    """Pair NUL-delimited paths and stats with patch records in the same Git order."""
    merge_base = git(directory, "merge-base", base, head).decode().strip()
    args = ("--no-ext-diff", "--no-textconv", "--no-color", "--find-renames",
            "--ignore-submodules=none", merge_base, head, "--")
    def diff(*options):
        return git(directory, "diff", *options, *args).decode("utf-8")
    stats = iter(diff("--numstat", "-z").rstrip("\0").split("\0"))
    names = iter(diff("--name-status", "-z").rstrip("\0").split("\0"))
    sections = re.split(r"^diff --git ", diff("--patch"), flags=re.M)
    check(not sections[0] and len(sections) > 1, "Missing Git patch")
    files = []
    for section in sections[1:]:
        kind = next(names)
        previous = next(names) if kind.startswith("R") else None
        name = next(names)
        plus, minus, path = next(stats).split("\t", 2)
        if previous is not None:
            check(not path and previous == next(stats), "Rename mismatch")
            path = next(stats)
        check(path == name, "Inconsistent Git file order")
        start = re.search(r"^@@ ", section, re.M)
        patch = section[start.start():] if start else ""
        header = section[:start.start()] if start else section
        binary = plus == minus == "-"
        file = dict(filename=name, status=kind, patch=patch, binary=binary,
                    additions=0 if binary else int(plus), deletions=0 if binary else int(minus),
                    metadata=header.split("\n", 1)[1])
        if previous is not None:
            file["previous_filename"] = previous
        added_lines(file)
        files.append(file)
    check(next(names, None) is None and next(stats, None) is None, "Missing file section")
    return files


def added_lines(file):
    """Count both sides independently of Git numstat, preserving absolute right lines."""
    added = set()
    deleted = 0
    right = None
    for row in file["patch"].split("\n"):
        match = HUNK.match(row)
        if match:
            right = int(match[3])
        elif row.startswith("-"):
            deleted += 1
        elif row.startswith((" ", "+")):
            check(right is not None, "Missing hunk")
            if row.startswith("+"):
                added.add(right)
            right += 1
    check(len(added) == file["additions"] and deleted == file["deletions"], "Incomplete Git patch")
    return added


def digest(files):
    return hashlib.sha256(encode(files).encode()).hexdigest()


def fragments(file, budget):
    """Split a large hunk at line boundaries. Recompute lengths and zero-count starts."""
    if len(encode(file).encode()) <= budget:
        yield file
        return
    meta = dict(file, patch="")
    room = budget - len(encode(meta).encode()) - 100
    check(room > 0, "File metadata exceeds request budget")
    rows = []
    old = new = used = removed = inserted = 0
    def piece():
        left = old - int(removed == 0)
        right = new - int(inserted == 0)
        header = f"@@ -{left},{removed} +{right},{inserted} @@\n"
        return dict(meta, patch=header + "".join(rows),
                    additions=sum(r.startswith("+") for r in rows),
                    deletions=sum(r.startswith("-") for r in rows))
    for raw in file["patch"].split("\n")[:-1]:
        match = HUNK.match(raw)
        cost = len(encode(raw + "\n").encode())
        if rows and (match or (used + cost > room and not raw.startswith("\\"))):
            yield piece()
            old += removed
            new += inserted
            rows = []
            used = removed = inserted = 0
        if match:
            old = int(match[1]) + int(match[2] == "0")
            new = int(match[3]) + int(match[4] == "0")
            continue
        check(cost <= room, "Single diff line exceeds request budget")
        rows.append(raw + "\n")
        used += cost
        removed += raw.startswith((" ", "-"))
        inserted += raw.startswith((" ", "+"))
    if rows:
        yield piece()


def numbered(file):
    """Show explicit right lines so the model need not count a large hunk."""
    rows = []
    line = None
    for row in file["patch"].split("\n"):
        match = HUNK.match(row)
        if match:
            line = int(match[3])
        elif row.startswith(("+", " ")):
            if row.startswith("+"):
                row = f"+{line}|" + row[1:]
            line += 1
        rows.append(row)
    return dict(file, patch="\n".join(rows))


def requests(files, previous, guidance):
    """Include relevant prior comments in every part. Never truncate the change."""
    def payload(batch):
        paths = {f[key] for f in batch for key in ("filename", "previous_filename") if key in f}
        return encode(dict(repository_guidance=guidance, changes=batch,
                           previous={k: v for k, v in previous.items() if v["path"] in paths}))
    batch = []
    for file in files:
        file = numbered(file)
        overhead = len(payload([dict(file, patch="")]).encode())
        check(overhead < LIMIT, "Too much review history for one file")
        # A long individual line may exceed the preferred batch size.
        budget = min(LIMIT - overhead, max(TARGET, max(
            (len(encode(r).encode()) for r in file["patch"].split("\n")), default=0) + 2048))
        parts = list(fragments(file, budget))
        check(parts and sum(p["deletions"] for p in parts) == file["deletions"]
              and set().union(*(added_lines(p) for p in parts)) == added_lines(file), "Lost diff lines")
        for part in parts:
            if len(parts) > 1:
                part["partial_file"] = True
            if batch and len(payload(batch + [part]).encode()) > TARGET:
                yield payload(batch)
                batch = []
            check(len(payload([part]).encode()) <= LIMIT, "Oversized review request")
            batch.append(part)
    if batch:
        yield payload(batch)
