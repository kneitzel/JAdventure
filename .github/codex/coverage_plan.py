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


def load(repo, number, base, head, previous=None):
    """Fetch only from the event repository, including GitHub's fork PR ref."""
    check(re.fullmatch(r"[\w.-]+/[\w.-]+", repo) and number > 0
          and all(re.fullmatch("[0-9a-f]{40}", s) for s in (base, head)), "Invalid Git coordinates")
    check(previous is None or re.fullmatch("[0-9a-f]{40}", previous), "Invalid reviewed revision")
    with tempfile.TemporaryDirectory() as directory:
        git(directory, "init", "-q", "--bare")
        git(directory, "fetch", "-q", "--no-tags", "--no-recurse-submodules",
            f"https://github.com/{repo}.git", base, f"refs/pull/{number}/head:refs/heads/proposal",
            token=os.environ["GH_TOKEN"])
        check(git(directory, "rev-parse", "refs/heads/proposal").decode().strip() == head,
              "PR changed during fetch")
        if previous and previous != head:
            # A force push can leave the reviewed snapshot outside the fetched history.
            try:
                git(directory, "cat-file", "-e", previous + "^{commit}")
            except subprocess.CalledProcessError:
                git(directory, "fetch", "-q", "--no-tags", "--no-recurse-submodules",
                    f"https://github.com/{repo}.git", previous, token=os.environ["GH_TOKEN"])
        return read_diff(directory, base, head, previous)


def read_diff(directory, base, head, previous=None):
    """Pair NUL-delimited paths and stats with patch records in the same Git order."""
    # Compare trees directly even after a rebase. A three-dot diff against
    # the previous review could bring back every earlier commit.
    start = previous or git(directory, "merge-base", base, head).decode().strip()
    args = ("--no-ext-diff", "--no-textconv", "--no-color", "--find-renames",
            "--ignore-submodules=none", start, head, "--")
    def diff(*options):
        return git(directory, f"--attr-source={base}", "diff", *options, *args).decode("utf-8")
    counts, statuses, patch_text = diff("--numstat", "-z"), diff("--name-status", "-z"), diff("--patch", "--unified=8")
    if not (counts or statuses or patch_text):
        return []
    check(counts and statuses and patch_text.startswith("diff --git "), "Incomplete Git outputs")
    stats = iter(counts.rstrip("\0").split("\0"))
    sections = iter(re.split(r"^diff --git ", patch_text, flags=re.M)[1:])
    names = iter(statuses.rstrip("\0").split("\0"))
    files = []
    for kind in names:
        old_name = next(names) if kind.startswith("R") else None
        name = next(names)
        plus, minus, path = next(stats).split("\t", 2)
        if old_name is not None:
            check(not path and old_name == next(stats), "Rename mismatch")
            path = next(stats)
        check(path == name, "Inconsistent Git file order")
        # A type change has one path record but separate deletion and creation patches.
        headers, hunks = [], []
        for _ in range(2 if kind == "T" else 1):
            section = next(sections, None)
            check(section is not None, "Missing Git patch section")
            start = re.search(r"^@@ ", section, re.M)
            if start:
                hunks.append(section[start.start():])
                section = section[:start.start()]
            headers.append(section.split("\n", 1)[1])
        binary = plus == minus == "-"
        # For a type change numstat compares the two blobs to each other (or
        # reports binary). Git emits a full removal and addition instead.
        if kind == "T":
            spans = [HUNK.match(h) for h in hunks]
            minus = sum(int(span[2] or 1) for span in spans)
            plus = sum(int(span[4] or 1) for span in spans)
        elif binary:
            plus = minus = 0
        file = dict(filename=name, status=kind, patch="".join(hunks), binary=binary,
                    additions=int(plus), deletions=int(minus),
                    metadata="".join(headers))
        if old_name is not None:
            file["previous_filename"] = old_name
        locations(file)
        files.append(file)
    check(next(sections, None) is None and next(stats, None) is None, "Unpaired Git output")
    if previous:
        files = exclude_upstream(directory, base, previous, head, files)
    related_calls(directory, head, files)
    return files


def related_calls(directory, head, files):
    """Add bounded examples of qualified calls to edited Java or Python declarations."""
    targets = {}
    for file in files:
        stem, _, ext = file["filename"].rsplit("/", 1)[-1].rpartition(".")
        if ext not in ("java", "py") or not stem.isidentifier():
            continue
        declaration = (r"def\s+(\w+)\s*\(" if ext == "py" else
                       r"(?:public|protected|static)\s+[\w<>, .\[\]]+?\s+(\w+)\s*\(")
        for row in numbered(file)["patch"].split("\n"):
            if row.startswith("@@"):
                signature = row[2:].partition("@@")[2]
            elif row.startswith(("+", "-")) and not row.startswith(("+context|", "-context|")):
                signature = row.partition("|")[2]
            else:
                continue
            if match := re.match(declaration, signature.strip().removeprefix("@Override ")[:500]):
                key = f"{stem}.{match[1]}("
                if len(key) <= 150 and (key in targets or len(targets) < 128):
                    targets.setdefault(key, {})[file["filename"]] = file
    if not targets:
        return
    patterns = [arg for key in targets for arg in ("-e", key)]
    try:
        data = git(directory, "grep", "-n", "-z", "-I", "-m", "4", "-F",
                   *patterns, head, "--", "*.java", "*.py")
    except subprocess.CalledProcessError as error:
        if error.returncode == 1:
            return
        raise
    # Paths may contain newlines. Git -z delimits both path and line number.
    calls = re.compile(r"\b\w+\.\w+\(")
    for found in re.finditer(rb"([^\0]+)\0(\d+)\0([^\n]*)\n", data):
        path = found[1].decode().partition(":")[2]
        text = found[3].decode(errors="replace").strip()
        if len(text) > 240 or text.startswith(("#", "//", "*")):
            continue
        for key in dict.fromkeys(calls.findall(text)):
            for file in targets.get(key, {}).values():
                if path == file["filename"] or not path.endswith("." + file["filename"].rsplit(".", 1)[1]):
                    continue
                context = file.setdefault("related_calls", [])
                entry = dict(path=path, line=int(found[2]), text=text)
                if len(context) < 4 and entry not in context:
                    context.append(entry)


def exclude_upstream(directory, base, previous, head, files):
    """Drop paths changed only on the target branch during a merge or rebase."""
    def fork(commit):
        return git(directory, "merge-base", base, commit).decode().strip()

    before, after = fork(previous), fork(head)
    if before == after:
        return files

    def paths(old, new):
        fields = iter(git(directory, "diff", "--find-renames", "--raw", "-z",
                          old, new, "--").decode().split("\0")[:-1])
        changed, modes = {}, {}
        for record in fields:
            before_mode, after_mode, _, _, status = record[1:].split()
            source = next(fields)
            destination = next(fields) if status.startswith("R") else source
            changed[source] = changed[destination] = source
            if before_mode != after_mode:
                modes[destination] = (before_mode, after_mode)
        return changed, modes

    old, old_modes = paths(before, previous)
    new, new_modes = paths(after, head)
    upstream, _ = paths(before, after)
    result = []
    for file in files:
        name = file["filename"]
        original = file.get("previous_filename", name)
        if original not in old and name not in new:
            continue
        # A proposal can rename a file before or after taking target edits.
        # Recover each snapshot's path in its own merge base first.
        prior = old.get(original, original)
        current = new.get(name, name)
        moved = original != name and upstream.get(name) == original
        if prior in upstream or current in upstream:
            # Text, name and mode can have different origins. In particular,
            # a chmod remains relevant when all text came from the target.
            if file["patch"]:
                file = topic_hunks(directory, base, before, previous, after, head, file, prior, current)
            renamed = original != name and not moved
            mode_changed = old_modes.get(original) != new_modes.get(name)
            if not (file["patch"] or file["binary"] or renamed or mode_changed):
                continue
        result.append(file)
    return result


def topic_hunks(directory, base, before, previous, after, head, file, prior, current):
    """Match separate edits against the old and new PR sides in their own coordinates."""
    old_path = file.get("previous_filename", file["filename"])
    new_path = file["filename"]

    def hunks(left, right, *paths):
        data = git(directory, f"--attr-source={base}", "diff", "--no-ext-diff", "--no-textconv",
                   "--find-renames", "--unified=0", left, right, "--",
                   *(":(literal)" + p for p in dict.fromkeys(paths))).decode()
        return ["@@ " + h for h in re.split(r"^@@ ", data, flags=re.M)[1:]]

    def bounds(hunk, side):
        match = HUNK.match(hunk)
        start, length = int(match[side]), int(match[side+1] or 1)
        # Work with half-open, zero-based intervals. A deletion is an empty range.
        first = start - int(length > 0)
        return first, first + length

    upstream = hunks(before, after, prior, current)

    def inherited(original, snapshot, side, source, path):
        """Map target-only lines to the reviewed tree, excluding lines edited by the PR."""
        positions = iter(i for h in upstream for i in range(*bounds(h, side)))
        pos = next(positions, None)
        shift = 0
        for edit in hunks(original, snapshot, source, path):
            first, end = bounds(edit, 1)
            while pos is not None and pos < first:
                yield pos, pos + shift + 1
                pos = next(positions, None)
            while pos is not None and pos < end:
                pos = next(positions, None)
            start, stop = bounds(edit, 3)
            shift += (stop-start) - (end-first)
        while pos is not None:
            yield pos, pos + shift + 1
            pos = next(positions, None)

    old = dict(inherited(before, previous, 1, prior, old_path))
    new = dict(inherited(after, head, 3, current, new_path))
    left, right = set(old.values()), set(new.values())
    # If the PR removes one side of a target replacement, the opposite
    # line is evidence of a PR deletion or restoration, not a pure rebase.
    for hunk in upstream:
        removed, added = range(*bounds(hunk, 1)), range(*bounds(hunk, 3))
        if not removed or not added:
            continue
        # Git supplies no one-to-one pairing. Associate a replacement's
        # remaining lines with the last line on its shorter side.
        for offset in range(max(len(removed), len(added))):
            i = removed[min(offset, len(removed) - 1)]
            j = added[min(offset, len(added) - 1)]
            if i not in old:
                right.discard(new.get(j))
            if j not in new:
                left.discard(old.get(i))
    # Classify with the zero-context comparisons above, but display the
    # original hunks so adjacent statements remain available for review.
    keep, context = [], []
    additions = deletions = 0
    for part in re.split(r"^@@ ", file["patch"], flags=re.M)[1:]:
        hunk = "@@ " + part
        changed = changed_lines(hunk)
        target = {(side, line) for side, line in changed
                  if line in (left if side == "LEFT" else right)}
        if changed - target:
            keep.append(hunk)
            context.extend(sorted(target))
            additions += sum(side == "RIGHT" for side, _ in changed)
            deletions += sum(side == "LEFT" for side, _ in changed)
    return dict(file, patch="".join(keep), context_only=context,
                additions=additions, deletions=deletions)


def changed_lines(patch):
    changed = set()
    left = right = None
    for row in patch.split("\n"):
        match = HUNK.match(row)
        if match:
            left, right = int(match[1]), int(match[3])
        elif row.startswith(("-", " ", "+")):
            check(left is not None, "Missing hunk")
            if row.startswith("-"):
                changed.add(("LEFT", left))
            elif row.startswith("+"):
                changed.add(("RIGHT", right))
            left += not row.startswith("+")
            right += not row.startswith("-")
    return changed


def locations(file):
    """Preserve both sides of each change, including pure deletions."""
    changed = changed_lines(file["patch"])
    added = sum(side == "RIGHT" for side, _ in changed)
    check(added == file["additions"] and len(changed)-added == file["deletions"], "Incomplete Git patch")
    return changed.difference(map(tuple, file.get("context_only", ())))


def digest(files):
    return hashlib.sha256(encode(files).encode()).hexdigest()


def fragments(file, fits):
    """Split a large hunk at line boundaries. Recompute lengths and zero-count starts."""
    if fits(file):
        yield file
        return

    def split(rows, old, new):
        # The parent advances both offsets over context, including a context
        # line that cannot fit. Only send fragments with actual changes.
        if not any(r.startswith(("+", "-")) for r in rows):
            return
        removed = sum(r.startswith((" ", "-")) for r in rows)
        inserted = sum(r.startswith((" ", "+")) for r in rows)
        left = old - int(removed == 0)
        right = new - int(inserted == 0)
        header = f"@@ -{left},{removed} +{right},{inserted} @@\n"
        piece = dict(file, patch=header + "".join(rows),
                     additions=sum(r.startswith("+") for r in rows),
                     deletions=sum(r.startswith("-") for r in rows))
        if "context_only" in piece:
            piece["context_only"] = [(side, line) for side, line in file["context_only"]
                                     if (old <= line < old + removed if side == "LEFT"
                                         else new <= line < new + inserted)]
            if not locations(piece):
                return
        if fits(piece):
            yield piece
            return
        check(len(rows) > 1, "Single diff line exceeds request budget")
        mid = len(rows) // 2
        first = rows[:mid]
        yield from split(first, old, new)
        yield from split(rows[mid:], old + sum(r.startswith((" ", "-")) for r in first),
                         new + sum(r.startswith((" ", "+")) for r in first))

    rows = []
    old = new = 0
    for raw in file["patch"].split("\n")[:-1]:
        match = HUNK.match(raw)
        if match:
            if rows:
                yield from split(rows, old, new)
                rows = []
            old = int(match[1]) + int(match[2] == "0")
            new = int(match[3]) + int(match[4] == "0")
        elif raw.startswith("\\"):
            check(rows, "Orphan no-newline marker")
            rows[-1] += raw + "\n"
        else:
            rows.append(raw + "\n")
    check(rows, "Missing hunk or oversized metadata")
    yield from split(rows, old, new)


def numbered(file):
    """Only number eligible lines. Adjacent target changes remain context."""
    eligible = locations(file)
    rows = []
    left = right = None
    for row in file["patch"].split("\n"):
        match = HUNK.match(row)
        if match:
            left, right = int(match[1]), int(match[3])
        elif row.startswith(("+", "-", " ")):
            if row.startswith("+"):
                row = (f"+{right}|" if ("RIGHT", right) in eligible else "+context|") + row[1:]
            elif row.startswith("-"):
                row = (f"-{left}|" if ("LEFT", left) in eligible else "-context|") + row[1:]
            left += not row.startswith("+")
            right += not row.startswith("-")
        rows.append(row)
    return dict(file, patch="\n".join(rows))


def requests(files, previous, guidance, serialize=str.encode):
    """Include relevant prior comments in every part. Never truncate the change."""
    def payload(batch):
        paths = {f[key] for f in batch for key in ("filename", "previous_filename") if key in f}
        return encode(dict(repository_guidance=guidance, changes=batch,
                           previous={k: v for k, v in previous.items() if v["path"] in paths}))
    def fits(file):
        return len(serialize(payload([file]))) <= LIMIT

    batch = []
    for file in files:
        file = numbered(file)
        if "related_calls" in file and not fits(file):
            file.pop("related_calls")
        if not fits(file):
            file["partial_file"] = True
        parts = list(fragments(file, fits))
        check(parts and set().union(*(locations(p) for p in parts)) == locations(file), "Lost diff lines")
        for part in parts:
            if batch and len(serialize(payload(batch + [part]))) > TARGET:
                yield payload(batch)
                batch = []
            check(fits(part), "Oversized review request")
            batch.append(part)
    if batch:
        yield payload(batch)
