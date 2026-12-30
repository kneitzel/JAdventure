"""Offline regression checks for the trusted Sol workflow. No secrets or model calls."""
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
import urllib.error

sys.path.insert(0, str(Path(__file__).resolve().parent))
import coverage_plan as plan
import review


def right_lines(file):
    return {line for side, line in plan.locations(file) if side == "RIGHT"}


def example(lines=4):
    return dict(filename="A.java", status="A", binary=False, additions=lines, deletions=0,
                patch=f"@@ -0,0 +1,{lines} @@\n" + "+Übung\n" * lines)


class CoverageTest(unittest.TestCase):
    def test_isolated_git(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            def run(*args):
                return subprocess.check_output(["git", "-c", "user.email=check@example.invalid",
                    "-c", "user.name=Check", "-c", "core.hooksPath=/dev/null", *args], cwd=root)
            run("init", "-q")
            (root / "type").write_text("foo\nbar\n")
            (root / "mixed").write_bytes(b"foo\x00bar")
            (root / "old").write_text("one\ntwo\n")
            (root / "old name").write_text("rename")
            run("add", ".")
            run("commit", "-qm", "base")
            self.assertEqual(plan.read_diff(work, "HEAD", "HEAD"), [])
            (root / "type").unlink()
            (root / "type").symlink_to("q")
            (root / "mixed").unlink()
            (root / "mixed").symlink_to("q")
            (root / "old").unlink()
            (root / "old name").rename(root / "new name")
            (root / "binary").write_bytes(b"\x00\x01\x02")
            (root / "big").write_text("text\n" * 3274)
            (root / "link").symlink_to("never-read")
            run("add", ".")
            run("commit", "-qm", "proposal")
            files = {f["filename"]: f for f in plan.read_diff(work, "HEAD^", "HEAD")}
            self.assertEqual(len(files), 7)
            self.assertTrue(files["mixed"]["binary"])
            self.assertEqual(right_lines(files["mixed"]), {1})
            self.assertEqual(files["type"]["deletions"], 2)
            self.assertEqual(right_lines(files["type"]), {1})
            self.assertEqual(files["old"]["deletions"], 2)
            self.assertEqual(files["new name"]["previous_filename"], "old name")
            self.assertTrue(files["binary"]["binary"])
            self.assertEqual(right_lines(files["big"]), set(range(1, 3275)))
            self.assertIn("+never-read", files["link"]["patch"])

    def test_attributes_from_trusted_base(self):
        with tempfile.TemporaryDirectory() as work:
            def run(*args):
                subprocess.run(["git", "-c", "user.email=check@example.invalid", "-c", "user.name=Check",
                                "-c", "core.hooksPath=/dev/null", *args], cwd=work, check=True)
            run("init", "-q")
            attr = Path(work) / ".gitattributes"
            attr.write_text("asset -diff\nsource diff\n")
            run("add", ".")
            run("commit", "-qm", "base")
            attr.write_text("asset diff\nsource -diff\n")
            (Path(work) / "asset").write_text("binary by declaration")
            (Path(work) / "source").write_bytes(b"abc\0def")
            run("add", ".")
            run("commit", "-qm", "proposal")
            run("clone", "--bare", "-q", ".", "test.git")
            files = {f["filename"]: f for f in plan.read_diff(Path(work)/"test.git", "HEAD^", "HEAD")}
            self.assertTrue(files["asset"]["binary"])
            self.assertEqual(right_lines(files["source"]), {1})

    def test_large_utf8_patch(self):
        file = example(98000)
        parts = list(plan.requests([file], {}, "guide"))
        self.assertGreater(len(parts), 2)
        self.assertTrue(all(len(p.encode()) <= plan.LIMIT for p in parts))
        slices = [c for p in parts for c in json.loads(p)["changes"]]
        self.assertEqual([r for f in slices for r in f["patch"].splitlines() if r.startswith("+")],
                         [f"+{i}|Übung" for i in range(1, 98001)])
        self.assertEqual(sum(f["additions"] for f in slices), 98000)

    def test_final_http_body(self):
        file = dict(example(2), patch="@@ -0,0 +1,2 @@\n" + ("+" + '\\"' * 36000 + "\n") * 2)
        parts = list(plan.requests([file], {}, "guide", review.request_body))
        self.assertEqual(len(parts), 2)
        self.assertTrue(all(len(review.request_body(p)) <= plan.LIMIT for p in parts))

    def test_oversized_context(self):
        file = dict(example(2), deletions=1,
                    patch="@@ -12,2 +12,3 @@\n+one\n " + "x" * plan.LIMIT + "\n-old\n+new\n")
        chunks = [c for p in plan.requests([file], {}, "", review.request_body)
                  for c in json.loads(p)["changes"]]
        self.assertEqual(set().union(*(plan.locations(c) for c in chunks)),
                         {("RIGHT", 12), ("LEFT", 13), ("RIGHT", 14)})
        self.assertTrue(all("xxx" not in c["patch"] for c in chunks))

    def test_optional_call_never_displaces_a_changed_line(self):
        file = example(1)
        size = len(next(plan.requests([file], {}, "")).encode())
        file["related_calls"] = [dict(path="Caller.java", line=3, text="A.check();")]
        with patch.object(plan, "LIMIT", size):
            part, = plan.requests([file], {}, "")
        self.assertNotIn("related_calls", part)
        self.assertEqual(right_lines(json.loads(part)["changes"][0]), {1})

    def test_exact_byte_limit(self):
        file = dict(example(1), filename="ä" * 100, patch="@@ -0,0 +1 @@\n+x\n")
        used = len(next(plan.requests([file], {}, "")).encode())
        file["patch"] = file["patch"].replace("x", "x" * (plan.LIMIT - used + 1))
        self.assertEqual(len(next(plan.requests([file], {}, "")).encode()), plan.LIMIT)

    def test_split_at_exact_limit(self):
        marker = "\\ No newline at end of file\n"
        single = dict(example(1), partial_file=True, patch="@@ -0,0 +2,1 @@\n+x\n" + marker)
        used = len(next(plan.requests([single], {}, "")).encode())
        line = "x" * (plan.LIMIT - used + 1)
        file = dict(example(2), patch="@@ -0,0 +1,2 @@\n+preceding text long enough to force a split\n+" + line + "\n" + marker)
        parts = list(plan.requests([file], {}, ""))
        self.assertEqual(len(parts), 2)
        self.assertEqual(len(parts[1].encode()), plan.LIMIT)
        self.assertTrue(json.loads(parts[1])["changes"][0]["patch"].endswith(marker))
        with self.assertRaises(ValueError):
            list(plan.requests([file], {}, "x"))

    def test_offsets_and_history(self):
        file = dict(example(2), deletions=1,
                    patch="@@ -2,2 +2,2 @@\n context\n-old\n+new\n@@ -30,0 +31 @@\n+last\n")
        old = {"yes": {"path": "A.java"}, "no": {"path": "B.java"}}
        with patch.object(plan, "TARGET", 1):
            # Directly exercise splitting at hunk boundaries with long preceding context.
            large = dict(file, patch=file["patch"].replace(" context", " " + "x" * 350))
            pieces = list(plan.fragments(large, lambda f: len(plan.encode(f).encode()) <= 600))
            self.assertEqual(set().union(*(right_lines(f) for f in pieces)), {3, 31})
            request = json.loads(next(plan.requests([file], old, "guide")))
            self.assertEqual(set(request["previous"]), {"yes"})
            self.assertIn("+31|last", request["changes"][0]["patch"])

    def test_no_truncation(self):
        with self.assertRaises(ValueError):
            right_lines(dict(example(), deletions=1))
        with self.assertRaises(ValueError):
            list(plan.requests([example()], {}, "g" * plan.LIMIT))
        with self.assertRaises(ValueError):
            list(plan.requests([dict(example(1), patch="@@ -0,0 +1 @@\n+" + "a" * plan.LIMIT + "\n")], {}, ""))


class ScopeTest(unittest.TestCase):
    """SOL-3. Use real Git trees for repeat pushes, rebases, deletions and context."""

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.git("init", "-q", "-b", "main")
        self.base = self.commit({"stable": "base\n"})

    def git(self, *args):
        return subprocess.check_output(["git", "-c", "user.email=check@example.invalid",
                                        "-c", "user.name=Check", "-c", "core.hooksPath=/dev/null",
                                        *args], cwd=self.root).decode().strip()

    def commit(self, files):
        for name, value in files.items():
            (self.root / name).write_text(value)
        self.git("add", ".")
        self.git("commit", "-qm", "snapshot")
        return self.git("rev-parse", "HEAD")

    def test_scoped_context_and_anchors(self):
        self.git("switch", "-q", "-c", "topic")
        initial = "unrelated code\n" + "unchanged\n"*25
        old = self.commit({"Test.java": "Foo.check(3);\nUnrelated.run();\n",
                           "Foo.java": initial + "public static void check(int n) {}\n",
                           "unrelated": "entirely unrelated\n"})
        self.commit({"Foo.java": initial + "public static boolean check(int n) { return true; }\n"})
        head = self.commit({"second": "also unreviewed\n"})
        full = plan.read_diff(self.root, self.base, head)
        self.assertEqual(len(full), 4)
        delta = plan.read_diff(self.root, self.base, head, old)
        self.assertEqual([f["filename"] for f in delta], ["Foo.java", "second"])
        self.assertEqual(plan.locations(delta[0]), {("RIGHT", 27), ("LEFT", 27)})
        self.assertEqual(delta[0]["related_calls"], [dict(path="Test.java", line=1, text="Foo.check(3);")])
        request = next(plan.requests(delta, {}, ""))
        self.assertNotIn("unrelated", request)
        self.assertNotIn("Unrelated.run", request)
        for path, line in [("Test.java", 1), ("Foo.java", 26)]:
            with self.assertRaisesRegex(ValueError, "Invalid inline"):
                review.comments(dict(findings=[dict(path=path, line=line, side="RIGHT", key="x")]), {}, delta)
        self.assertEqual(plan.read_diff(self.root, self.base, head, head), [])

    def test_rewritten_history_and_base_sync(self):
        self.git("switch", "-q", "-c", "old")
        previous = self.commit({"prior": "same feature\n", "removed": "no longer needed\n"})
        self.git("switch", "-q", "main")
        base = self.commit({"stable": "upstream only\n"})
        self.git("switch", "-q", "-c", "new")
        head = self.commit({"prior": "same feature\n", "later": "new\n"})
        files = plan.read_diff(self.root, base, head, previous)
        self.assertEqual([f["filename"] for f in files], ["later", "removed"])
        self.assertEqual(plan.locations(files[1]), {("LEFT", 1)})

    def test_rebase_within_one_file(self):
        def contents(first, middle, last):
            return first + "\n" + "stable\n"*18 + middle + "\n" + "stable\n"*18 + last + "\n"
        self.commit({"shared": contents("a", "m", "z")})
        self.git("switch", "-q", "-c", "prior")
        old = self.commit({"shared": contents("feature", "m", "z")})
        self.git("switch", "-q", "main")
        base = self.commit({"shared": contents("a", "m", "upstream")})
        self.git("switch", "-q", "-c", "updated")
        same = self.commit({"shared": contents("feature", "m", "upstream")})
        self.assertEqual(plan.read_diff(self.root, base, same, old), [])
        new = self.commit({"shared": contents("feature", "edit", "upstream")})
        files = plan.read_diff(self.root, base, new, old)
        self.assertEqual(plan.locations(files[0]), {("LEFT", 20), ("RIGHT", 20)})
        self.assertNotIn("upstream", files[0]["patch"])
        self.assertEqual(files[0]["patch"].splitlines().count(" stable"), 16)

    def test_deletion_beside_rebased_line_in_both_directions(self):
        self.commit({"shared": "old\nguard();\nuse();\n"})
        self.git("switch", "-q", "-c", "prior")
        old = self.commit({"feature": "ready\n"})
        deleted = self.commit({"shared": "old\nuse();\n"})
        self.git("switch", "-q", "main")
        base = self.commit({"shared": "new\nguard();\nuse();\n"})
        self.git("switch", "-q", "-c", "updated")
        restored = self.commit({"feature": "ready\n"})
        new = self.commit({"shared": "new\nuse();\n"})
        for previous, head, side in [(old, new, "LEFT"), (deleted, restored, "RIGHT")]:
            with self.subTest(side=side):
                files = plan.read_diff(self.root, base, head, previous)
                self.assertEqual(len(files), 1)
                self.assertEqual(plan.locations(files[0]), {(side, 2)})
                self.assertIn("+context|new", plan.numbered(files[0])["patch"])
                self.assertIn("-context|old", plan.numbered(files[0])["patch"])
                for version in (files[0], json.loads(next(plan.requests(files, {}, "")))["changes"][0]):
                    with self.assertRaisesRegex(ValueError, "Invalid inline"):
                        review.comments(dict(findings=[dict(path="shared", line=1, side=side, key="x")]), {}, [version])
        self.assertEqual(plan.read_diff(self.root, base, new, deleted), [])

    def test_mixed_hunk_after_shift(self):
        self.commit({"shared": "keep\nold\nsame\n"})
        self.git("switch", "-q", "-c", "prior")
        old = self.commit({"shared": "header\nkeep\nold\nsame\n"})
        self.git("switch", "-q", "main")
        base = self.commit({"shared": "keep\nnew\nsame\n"})
        self.git("switch", "-q", "-c", "updated")
        head = self.commit({"shared": "header\nkeep\nnew\nfeature\n"})
        files = plan.read_diff(self.root, base, head, old)
        self.assertEqual(plan.locations(files[0]), {("LEFT", 4), ("RIGHT", 4)})
        self.assertIn(" keep\n", files[0]["patch"])

    def test_renamed_by_target(self):
        def contents(first, last):
            return first + "\n" + "stable\n"*30 + last + "\n"
        self.commit({"old": contents("original", "before")})
        self.git("switch", "-q", "-c", "prior")
        old = self.commit({"old": contents("feature", "before")})
        self.git("switch", "-q", "main")
        self.git("mv", "old", "new")
        base = self.commit({"new": contents("original", "upstream")})
        self.git("switch", "-q", "-c", "updated")
        same = self.commit({"new": contents("feature", "upstream")})
        self.assertEqual(plan.read_diff(self.root, base, same, old), [])
        head = self.commit({"new": contents("edited", "upstream")})
        files = plan.read_diff(self.root, base, head, old)
        self.assertEqual(plan.locations(files[0]), {("LEFT", 1), ("RIGHT", 1)})

    def test_renamed_by_proposal_after_target_edit(self):
        def contents(first, last):
            return first + "\n" + "stable\n"*30 + last + "\n"
        self.commit({"old": contents("original", "before")})
        self.git("switch", "-q", "-c", "prior")
        old = self.commit({"old": contents("feature", "before")})
        self.git("switch", "-q", "main")
        base = self.commit({"old": contents("original", "upstream")})
        self.git("switch", "-q", "-c", "updated")
        self.git("mv", "old", "new")
        same = self.commit({"new": contents("feature", "upstream")})
        rename, = plan.read_diff(self.root, base, same, old)
        self.assertEqual(rename["previous_filename"], "old")
        self.assertFalse(plan.locations(rename))
        head = self.commit({"new": contents("edited", "upstream")})
        for previous, current in [(old, head), (head, old)]:
            file, = plan.read_diff(self.root, base, current, previous)
            self.assertEqual(plan.locations(file), {("LEFT", 1), ("RIGHT", 1)})
            self.assertNotIn("upstream", file["patch"])

    def test_delete_or_restore_replaced_line(self):
        self.commit({"shared": "start\nguard();\nuse();\n"})
        self.git("switch", "-q", "-c", "prior")
        old = self.commit({"feature": "ready\n"})
        deleted = self.commit({"shared": "start\nuse();\n"})
        self.git("switch", "-q", "main")
        base = self.commit({"shared": "start\nstrongerGuard();\nuse();\n"})
        self.git("switch", "-q", "-c", "updated")
        restored = self.commit({"feature": "ready\n"})
        new = self.commit({"shared": "start\nuse();\n"})
        for previous, head, side in [(old, new, "LEFT"), (deleted, restored, "RIGHT")]:
            files = plan.read_diff(self.root, base, head, previous)
            self.assertEqual([plan.locations(f) for f in files], [{(side, 2)}])

    def test_removal_in_expanded_replacement(self):
        self.commit({"shared": "start\nguard();\nuse();\n"})
        self.git("switch", "-q", "-c", "prior")
        old = self.commit({"feature": "ready\n"})
        self.git("switch", "-q", "main")
        base = self.commit({"shared": "start\nlog();\nstrongerGuard();\nuse();\n"})
        self.git("switch", "-q", "-c", "updated")
        same = self.commit({"feature": "ready\n"})
        self.assertEqual(plan.read_diff(self.root, base, same, old), [])
        new = self.commit({"shared": "start\nlog();\nuse();\n"})
        for previous, head, side in [(old, new, "LEFT"), (new, old, "RIGHT")]:
            files = plan.read_diff(self.root, base, head, previous)
            self.assertEqual([plan.locations(f) for f in files], [{(side, 2)}])
            self.assertIn("context|log();", plan.numbered(files[0])["patch"])

    def test_executable_bit_independent_of_target_text(self):
        script = self.root / "run"
        script.write_text("before\n")
        script.chmod(0o755)
        self.commit({})
        self.git("switch", "-q", "-c", "prior")
        old = self.commit({"feature": "ready\n"})
        self.git("switch", "-q", "main")
        base = self.commit({"run": "after\n"})
        self.git("switch", "-q", "-c", "updated")
        script.chmod(0o644)
        new = self.commit({"feature": "ready\n"})
        for previous, head in [(old, new), (new, old)]:
            file, = plan.read_diff(self.root, base, head, previous)
            self.assertIn("old mode", file["metadata"])
            self.assertFalse(plan.locations(file))
            self.assertEqual(len(list(plan.requests([file], {}, ""))), 1)

    def test_inherited_mode_without_proposal_mode_change(self):
        self.commit({"run": "before\n"})
        self.git("switch", "-q", "-c", "prior")
        old = self.commit({"run": "feature\n"})
        self.git("switch", "-q", "main")
        (self.root / "run").chmod(0o755)
        base = self.commit({})
        self.git("switch", "-q", "-c", "updated")
        new = self.commit({"run": "feature\n"})
        self.assertEqual(plan.read_diff(self.root, base, new, old), [])

    def test_target_changes_file_type(self):
        self.git("switch", "-q", "-c", "prior")
        old = self.commit({"feature": "ready\n"})
        self.git("switch", "-q", "main")
        path = self.root / "stable"
        path.unlink()
        path.symlink_to("target")
        base = self.commit({})
        self.git("switch", "-q", "-c", "updated")
        path.unlink()
        path.symlink_to("proposal")
        new = self.commit({"feature": "ready\n"})
        for previous, head, side in [(old, new, "RIGHT"), (new, old, "LEFT")]:
            file, = plan.read_diff(self.root, base, head, previous)
            self.assertEqual(plan.locations(file), {(side, 1)})
            self.assertNotIn("base", file["patch"])

    def test_inherited_declaration_does_not_expand_context(self):
        self.commit({"Caller.py": "Foo.inherited()\n", "Foo.py": "def prior(): pass\ndef edited(): pass\n"})
        self.git("switch", "-q", "-c", "prior")
        old = self.commit({"feature": "ready\n"})
        self.git("switch", "-q", "main")
        base = self.commit({"Foo.py": "def inherited(): pass\ndef edited(): pass\n"})
        self.git("switch", "-q", "-c", "updated")
        head = self.commit({"Foo.py": "def inherited(): pass\ndef edited(): return 1\n", "feature": "ready\n"})
        file, = plan.read_diff(self.root, base, head, old)
        self.assertNotIn("related_calls", file)
        self.assertEqual(plan.locations(file), {("LEFT", 2), ("RIGHT", 2)})

    def test_large_target_context(self):
        data = "s" * (plan.LIMIT + 1)
        file = dict(filename="mixed", status="M", binary=False, additions=2, deletions=1,
                    patch=f"@@ -1 +1,2 @@\n-{data}\n+{data}\n+edited\n",
                    context_only=[("LEFT", 1), ("RIGHT", 1)])
        parts = [json.loads(p)["changes"][0] for p in plan.requests([file], {}, "")]
        self.assertEqual([plan.locations(p) for p in parts], [{("RIGHT", 2)}])
        self.assertFalse(parts[0].get("context_only"))

    def test_checkpoint_history(self):
        def summary(sha):
            return dict(commit_id=sha, user={"login":"github-actions[bot]"}, state="COMMENTED",
                        body=f"[Sol review](https://github.com/demo/app/actions/runs/8) · `gpt-6.2-sol` · `{sha}`"
                             "\n\nReviewed 326 files in 27 parts. 66 new finding(s).")
        head = "b"*40
        latest = summary(head)
        ignore = [dict(latest, user={"login":"other"}), dict(latest, state="PENDING"),
                  dict(latest, body="[Sol findings](url)"), dict(latest, body="[other](url)")]
        with patch.object(review, "REPO", "demo/app"), patch.object(review, "api") as api:
            api.return_value = ignore
            self.assertIsNone(review.reviewed_head())
            api.side_effect = [[summary(self.base)] + [{}]*99, [latest] + ignore]
            self.assertEqual(review.reviewed_head(), head)
            api.side_effect = [[dict(latest, commit_id=self.base)]]
            with self.assertRaisesRegex(ValueError, "checkpoint"):
                review.reviewed_head()

    def test_first_review_only_checks_total_file_count(self):
        pr = dict(base={"sha": self.base}, changed_files=326)
        with patch.object(plan, "load", return_value=[example()]) as load, \
                patch.object(review, "reviewed_head", side_effect=[None, "a"*40]):
            with self.assertRaisesRegex(ValueError, "file counts"):
                review.changes(pr)
            self.assertEqual(review.changes(pr), ("a"*40, [example()]))
            self.assertEqual(load.call_args.args[-1], "a"*40)


class WorkflowTest(unittest.TestCase):
    def setUp(self):
        self.files = [example()]
        self.finding = dict(side="RIGHT", path="A.java", line=3, key="leak", message="Avoid @mentions")
        self.part = dict(complete=True, findings=[self.finding], fixed=[])
        self.report = dict(head="a"*40, base="b"*40, previous=None, digest=plan.digest(self.files),
                           results=[self.part, self.part], count=2)
        scope = patch.multiple(review, NUMBER=7, HEAD=self.report["head"])
        scope.start()
        self.addCleanup(scope.stop)

    def values(self):
        return {f"REPORT_{i}": value for i, value in enumerate(review.pack(self.report))}

    def test_empty_plan(self):
        pr = dict(base={"sha":"b"*40}, changed_files=0)
        with tempfile.TemporaryDirectory() as work, patch.object(review, "HERE", Path(work)), \
             patch.object(review, "current", return_value=pr), patch.object(plan, "load", return_value=[]), \
             patch.object(review, "threads", return_value={}), patch.object(review, "api", return_value=[]) as api, \
             patch.object(review, "analyze_part") as model, patch.dict(os.environ, GITHUB_EVENT_NAME="test"):
            review.prepare()
            self.report = review.analyze()
            model.assert_not_called()
            with patch.dict(os.environ, self.values()):
                review.publish()
                self.assertIn("No changes", api.call_args.args[1]["body"])
                with self.assertRaises(ValueError):
                    review.unpack(self.files, pr["base"]["sha"])

    def test_roundtrip(self):
        with patch.dict(os.environ, self.values()):
            report = review.unpack(self.files, self.report["base"])
            notes = review.comments(report, {}, self.files)
            self.assertEqual(len(notes), 1)
            self.assertNotIn("@", notes[0]["body"])
            with self.assertRaises(ValueError):
                review.unpack([example(5)], self.report["base"])
            with self.assertRaises(ValueError):
                review.unpack(self.files, "c"*40)

    def test_changed_checkpoint_rejects_even_identical_diff(self):
        with patch.dict(os.environ, self.values()), self.assertRaisesRegex(ValueError, "current diff"):
            review.unpack(self.files, self.report["base"], "c"*40)

    def test_incremental_deletion_never_uses_pr_left(self):
        start = "d"*40
        removed = dict(example(0), status="D", deletions=1, patch="@@ -3 +2,0 @@\n-guard()\n")
        removed.update(status="R089", previous_filename="old.java")
        self.report.update(previous=start, digest=plan.digest([removed]))
        self.finding["side"] = "LEFT"
        with patch.dict(os.environ, self.values()), patch.object(review, "threads", return_value={}), \
             patch.object(review, "current", return_value={"base":{"sha":"b"*40}}), \
             patch.object(review, "changes", return_value=(start, [removed])), \
             patch.object(review, "reviewed_head", return_value=start), \
             patch.object(review, "api", side_effect=[[], {}, {}]) as api:
            review.publish()
            posted = api.call_args_list[1].args[1]
            self.assertNotIn("comments", posted)
            self.assertIn("LEFT refers to " + start, posted["body"])
            self.assertIn('"old.java":3', posted["body"])
            self.assertIn("Compared with " + start, api.call_args.args[1]["body"])

    def test_checkpoint_moves_before_writes(self):
        with patch.dict(os.environ, self.values()), patch.object(review, "threads", return_value={}), \
             patch.object(review, "current", return_value={"base":{"sha":"b"*40}}), \
             patch.object(review, "changes", return_value=(None, self.files)), \
             patch.object(review, "unpublished", side_effect=lambda notes: notes), \
             patch.object(review, "reviewed_head", side_effect=[None, "d"*40]), \
             patch.object(review, "api") as api:
            with self.assertRaisesRegex(ValueError, "checkpoint moved"):
                review.publish()
            api.assert_called_once()
            self.assertIn("comments", api.call_args.args[1])

    def test_partial_and_outdated(self):
        self.report["count"] = 3
        with patch.dict(os.environ, self.values()), self.assertRaises(ValueError):
            review.unpack(self.files, self.report["base"])
        with patch.object(review, "api", return_value={"state":"open", "head":{"sha":"c"*40}}):
            with self.assertRaises(ValueError):
                review.current()

    def test_failure_does_not_publish_success(self):
        self.part["complete"] = False
        with patch.dict(os.environ, {**self.values(), "OUTCOME":"success"}), \
             patch.object(review, "current", return_value={"base":{"sha":"b"*40}}), \
             patch.object(review, "changes", return_value=(None, self.files)), \
             patch.object(review, "status") as status, patch.object(review, "api") as api:
            with self.assertRaises(ValueError):
                review.main("publish")
            status.assert_called_once_with("failure")
            api.assert_not_called()

    def test_removed_guard(self):
        file = dict(example(0), status="D", deletions=1, patch="@@ -3 +2,0 @@\n-guard()\n")
        self.finding["side"] = "LEFT"
        self.assertIn("-3|guard()", plan.numbered(file)["patch"])
        self.assertEqual(review.comments(self.part, {}, [file])[0]["side"], "LEFT")
        self.finding["side"] = "RIGHT"
        with self.assertRaises(ValueError):
            review.comments(self.part, {}, [file])

    def test_retry_invalid_finding(self):
        for bad in (None, [], dict(self.finding, message=None), dict(self.finding, key=1)):
            with self.assertRaises(ValueError):
                review.validate(json.dumps(dict(self.part, findings=[bad])))
        responses = iter([dict(self.part, findings=[dict(self.finding, key=1)]), self.part])
        request = next(plan.requests(self.files, {}, ""))
        with patch.object(review, "analyze_part", side_effect=lambda _: review.validate(json.dumps(next(responses)))), \
             patch.object(review.time, "sleep") as sleep:
            self.assertEqual(review.review_part((1, request)), self.part)
            sleep.assert_called_once()

    def test_retry_escaped_surrogate(self):
        responses = iter([dict(self.part, findings=[dict(self.finding, message="\ud800")]), self.part])
        request = next(plan.requests(self.files, {}, ""))
        with patch.object(review, "analyze_part", side_effect=lambda _: review.validate(json.dumps(next(responses)))), \
             patch.object(review.time, "sleep") as sleep:
            self.assertEqual(review.review_part((1, request)), self.part)
            sleep.assert_called_once()

    def test_invalid_duplicate_location(self):
        for invalid in (dict(self.finding, line=77), dict(self.finding, side="LEFT")):
            with self.assertRaises(ValueError):
                review.comments(dict(findings=[self.finding, invalid]), {}, self.files)

    def test_wrong_line(self):
        self.finding["line"] = 8
        with self.assertRaises(ValueError):
            review.comments(self.part, {}, self.files)

    def test_fallback_body_budget(self):
        findings = [dict(self.finding, message="!" * 2000, path="ü"*240, key=f"issue-{i}") for i in range(15)]
        notes = review.comments(dict(findings=findings), {}, [dict(example(), filename="ü"*240)])
        bodies = list(review.fallback_bodies(notes))
        self.assertGreater(len(bodies), 1)
        self.assertTrue(all(len(body.encode()) <= 60000 for body in bodies))
        self.assertEqual(sum(body.count("RIGHT ") for body in bodies), 15)

    def test_fallback_deduplication(self):
        notes = review.comments(self.part, {}, self.files)
        body = next(review.fallback_bodies(notes))
        other = dict(notes[0], path="other.java")
        other_body = next(review.fallback_bodies([other]))
        page = [dict(body=other_body, user=dict(login="contributor"))] * 100
        last = [dict(body=body, user=dict(login="github-actions[bot]"))]
        with patch.object(review, "api", side_effect=[page, last]):
            self.assertEqual(review.unpublished(notes + [other]), [other])

    def test_publish_unavailable_inline(self):
        self.files[0]["filename"] = self.finding["path"] = "Dörfer/a `` b.java"
        self.report["digest"] = plan.digest(self.files)
        with patch.dict(os.environ, self.values()), patch.object(review, "threads", return_value={}), \
             patch.object(review, "current", return_value={"base":{"sha":"b"*40}}), \
             patch.object(review, "changes", return_value=(None, self.files)), \
             patch.object(review, "reviewed_head", return_value=None), \
             patch.object(review, "api", side_effect=[[], urllib.error.HTTPError("",422,"",{},io.BytesIO()), {}, {}]) as api:
            review.publish()
            self.assertIn('```"Dörfer/a `` b.java":3```', api.call_args_list[2].args[1]["body"])
            self.assertIn("2 parts", api.call_args.args[1]["body"])


class ResolutionTest(unittest.TestCase):
    """SOL-2. Exercise publication, job handoff, all pages, protective skips and retries."""

    def setUp(self):
        self.head = "a"*40
        self.done = set()
        self.attempted = []
        self.pr = dict(id="P", state="OPEN", headRefOid=self.head, baseRefName="main")
        self.root = dict(author=dict(login="github-actions"), body=review.MARKER+"fix -->",
                         originalCommit=dict(oid="b"*40))
        self.node = dict(pullRequest=self.pr, isResolved=False, isOutdated=True,
                         comments=dict(totalCount=1, nodes=[self.root]))
        for context in (patch.multiple(review, NUMBER=7, HEAD=self.head),
                        patch.dict(os.environ, BASE_BRANCH="main"),
                        patch.object(review.time, "sleep")):
            context.start()
            self.addCleanup(context.stop)

    def fake(self, query, *, resolver, id):
        self.assertTrue(resolver)
        if "mutation" in query:
            self.attempted.append(id)
            if id == "T51" and self.attempted.count(id) == 1:
                raise urllib.error.HTTPError("", 403, "", {}, io.BytesIO())
            self.done.add(id)
            return dict(resolveReviewThread=dict(thread=dict(id=id, isResolved=True)))
        return dict(node=dict(self.node, isResolved=id in self.done))

    def test_publish_resolve_and_retry(self):
        import contextlib
        ids = [f"T{i}" for i in range(220)]
        history = {key:dict(path="A.java", key="fix", url="https://example.invalid/"+key, resolved=False, outdated=True,
                            commit="b"*40) for key in ids}
        for field, value in (("commit", self.head), ("outdated", False), ("resolved", True), ("commit", None)):
            history[f"skip{len(history)}"] = dict(history["T0"], **{field:value})
        report = dict(count=2, fixed=set(history), findings=[])
        pr = dict(node_id="P", base=dict(sha="c"*40))
        log = io.StringIO()
        with tempfile.TemporaryDirectory() as work, patch.object(review, "current", return_value=pr), \
             patch.object(review, "changes", return_value=(None, [example()])), patch.object(review, "threads", return_value=history), \
             patch.object(review, "unpack", return_value=report), patch.object(review, "api"), \
             patch.object(review, "reviewed_head", return_value=None), \
             patch.object(review, "graphql", side_effect=self.fake), patch.object(review, "analyze_part") as model, \
             patch.dict(os.environ, GITHUB_OUTPUT=work+"/result", OUTCOME="success"):
            review.main("publish")
            outputs = dict(line.split("=", 1) for line in Path(work, "result").read_text().splitlines())
            self.assertEqual(set(outputs), {"candidate_count", "candidates_0", "candidates_1",
                                            "candidates_2", "candidates_3", "batches"})
            self.assertEqual(outputs.pop("batches"), "[0]")
            with patch.dict(os.environ, {k.upper(): v for k, v in outputs.items()}, clear=True,
                            BATCH_START="0", BASE_BRANCH="main"):
                self.assertEqual(ids, review.read_candidates())
                with contextlib.redirect_stdout(log):
                    with self.assertRaisesRegex(ValueError, "Re-run only"):
                        review.main("resolve")
                    self.assertEqual(self.attempted, ids)
                    review.main("resolve")
                self.assertIn("Resolved 219, skipped 0, failed 1", log.getvalue())
                self.assertIn("Resolved 1, skipped 219, failed 0", log.getvalue())
                self.assertEqual(self.attempted, ids+["T51"])
            model.assert_not_called()

    def test_over_budget_does_not_post_any_review(self):
        history = {"T":dict(path="A.java", key="fix", url="u", resolved=False, outdated=True, commit="b"*40)}
        report = dict(count=1, fixed={"T"}, findings=[])
        with patch.object(review, "current", return_value=dict(base=dict(sha="c"*40))), \
             patch.object(review, "changes", return_value=(None, [example()])), patch.object(review, "threads", return_value=history), \
             patch.object(review, "unpack", return_value=report), patch.object(review, "api") as api, \
             patch.object(review, "pack", side_effect=ValueError("budget")):
            with self.assertRaisesRegex(ValueError, "budget"):
                review.publish()
            api.assert_not_called()
        self.assertEqual(review.candidate_outputs([]), {})
        with self.assertRaisesRegex(ValueError, "matrix"):
            review.candidate_outputs(["T"]*(256*review.BATCH_SIZE+1))

    def test_retry_last_batch_without_revisiting_earlier_batches(self):
        import json
        ids = [f"T{i}" for i in range(6001)]
        outputs = review.candidate_outputs(ids)
        offsets = json.loads(outputs.pop("batches"))
        self.assertEqual([i for k in offsets for i in ids[k:k+review.BATCH_SIZE]], ids)
        with patch.dict(os.environ, {k.upper(): v for k, v in outputs.items()}, clear=True,
                        BASE_BRANCH="main", BATCH_START=str(offsets[-1])), \
             patch.object(review, "current", return_value=dict(node_id="P")), \
             patch.object(review, "graphql", side_effect=self.fake) as call:
            review.main("resolve")
            review.main("resolve")
            self.assertEqual(self.attempted, ["T6000"])
            self.assertEqual(call.call_count, 3)
            for offset in ["-250", "1", "6250"]:
                os.environ["BATCH_START"] = offset
                with self.assertRaises(ValueError):
                    review.main("resolve")
            self.assertEqual(call.call_count, 3)

    def test_large_output_and_truncation(self):
        import random
        rng = random.Random(7)
        ids = [rng.randbytes(16).hex() for _ in range(6000)]
        blocks = review.pack(dict(pr=7, head=self.head, ids=ids))
        self.assertTrue(blocks[1])
        with patch.dict(os.environ, {f"CANDIDATES_{i}": part for i, part in enumerate(blocks)},
                        CANDIDATE_COUNT=str(len(ids))):
            self.assertEqual(review.read_candidates(), ids)
            os.environ["CANDIDATES_1"] = ""
            with self.assertRaises((ValueError, review.zlib.error)):
                review.read_candidates()

    def test_protect_conversations(self):
        cases = [None, dict(self.node, isResolved=True), dict(self.node, isOutdated=False),
                 dict(self.node, pullRequest=dict(self.pr, id="other")),
                 dict(self.node, comments=dict(totalCount=2, nodes=[self.root]))]
        for changes in (dict(author=None), dict(author=dict(login="reader")), dict(body="hello"),
                        dict(originalCommit=None), dict(originalCommit=dict(oid=self.head))):
            cases.append(dict(self.node, comments=dict(totalCount=1, nodes=[dict(self.root, **changes)])))
        for node in cases:
            with self.subTest(node=node), patch.object(review, "graphql", return_value=dict(node=node)) as call:
                review.resolve(["T"], "P")
                call.assert_called_once()
                self.assertNotIn("mutation", call.call_args.args[0])

    def test_global_rate_limit_stops_following_requests(self):
        for code, headers, delay in [(200, {"X-RateLimit-Remaining":"0", "X-RateLimit-Reset":"400"}, 301),
                                     (403, {"X-RateLimit-Remaining":"0"}, 3601), (429, {}, 60),
                                     (403, {"Retry-After":"120"}, 120), (403, {}, 60)]:
            if code == 200:
                response = io.BytesIO(b'{"errors":[{"type":"RATE_LIMITED"}]}')
                response.headers = headers
            else:
                response = urllib.error.HTTPError("", code, "", headers, io.BytesIO(b"secondary rate limit"))
            with patch.dict(os.environ, GH_TOKEN="test", CANDIDATE_COUNT="6001"), \
                 patch.object(review.time, "time", return_value=100), \
                 patch.object(review.urllib.request, "urlopen", side_effect=[response]) as api:
                review.time.sleep.reset_mock()
                with self.assertRaisesRegex(RuntimeError, "rate limit"):
                    review.resolve(["T", "U"], "P")
                api.assert_called_once()
                review.time.sleep.assert_called_once_with(delay)

    def test_one_slice_stops_immediately_on_rate_limit(self):
        with patch.dict(os.environ, CANDIDATE_COUNT="1"):
            with self.assertRaisesRegex(RuntimeError, "rate limit"):
                review.rate_limit({})
            review.time.sleep.assert_not_called()

    def test_partial_read_does_not_skip_next_thread(self):
        with patch.object(review, "graphql", side_effect=[review.http.client.IncompleteRead(b""),
                          dict(node=self.node), dict(resolveReviewThread=dict(thread=dict(id="U", isResolved=True)))]) as call:
            with self.assertRaisesRegex(ValueError, "Re-run only"):
                review.resolve(["T", "U"], "P")
            self.assertEqual(call.call_args.kwargs["id"], "U")
            self.assertIn("mutation", call.call_args.args[0])

    def test_pr_changes_stop_writes(self):
        for changes in (dict(headRefOid="d"*40), dict(baseRefName="release"), dict(state="CLOSED")):
            node = dict(self.node, pullRequest=dict(self.pr, **changes))
            with patch.object(review, "graphql", return_value=dict(node=node)) as call:
                with self.assertRaises(RuntimeError):
                    review.resolve(["T", "U"], "P")
                call.assert_called_once()


if __name__ == "__main__":
    unittest.main()
