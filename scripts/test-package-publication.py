"""Exercise coherent package outputs with disposable fake images and forced failures."""

from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import runpy
import tempfile
import unittest
from unittest.mock import patch


PACKAGE = runpy.run_path(str(Path(__file__).with_name('package-game.py')))
PUBLISH = PACKAGE['publish_package']
PATHS = PACKAGE['publication_paths']
RECOVER = PACKAGE['recover_publication']
LOCK = PACKAGE['publication_lock']
TARGET = 'macos-arm64'


def stage(directory, value):
    paths = (directory/'JAdventure.app', directory/'archive.zip', directory/'manifest.json')
    paths[0].mkdir(parents=True)
    (paths[0]/'version').write_text(value)
    for path in paths[1:]:
        path.write_text(value)
    return paths


def published(root):
    image, archive, report = PATHS(root, TARGET)
    return (image/'version').read_text(), archive.read_text(), report.read_text()


class PublicationTest(unittest.TestCase):
    def test_refused_inventory_update_restores_running_set(self):
        with tempfile.TemporaryDirectory() as directory:
            work = Path(directory)
            root = work/'output'
            root.mkdir()
            PUBLISH(root, TARGET, stage(work/'first', 'old'))
            sources = stage(work/'second', 'new')
            move = Path.replace

            def deny(path, destination):
                if path == sources[-1]:
                    raise PermissionError('synthetic final rename failure')
                return move(path, destination)

            with patch.object(Path, 'replace', deny), self.assertRaises(PermissionError):
                PUBLISH(root, TARGET, sources)
            self.assertEqual(published(root), ('old', 'old', 'old'))
            self.assertFalse((root/f'.package-{TARGET}.pending').exists())

    def test_refused_first_update_leaves_no_partial_release(self):
        with tempfile.TemporaryDirectory() as directory:
            work = Path(directory)
            sources = stage(work/'first', 'new')
            move = Path.replace

            def deny(path, destination):
                if path == sources[-1]:
                    raise PermissionError('synthetic final rename failure')
                return move(path, destination)

            with patch.object(Path, 'replace', deny), self.assertRaises(PermissionError):
                PUBLISH(work, TARGET, sources)
            self.assertFalse(any(path.exists() for path in PATHS(work, TARGET)))

    def test_interrupted_publication_is_recovered(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            PUBLISH(root, TARGET, stage(root/'first', 'old'))
            destinations = PATHS(root, TARGET)
            source = stage(root/'second', 'new')
            pending = root/f'.package-{TARGET}.pending'
            pending.mkdir()
            (pending/'previous').write_text('111', encoding='ascii')
            destinations[0].replace(pending/'previous-0')
            destinations[1].replace(pending/'previous-1')
            source[0].replace(destinations[0])
            with LOCK(root):
                RECOVER(pending, destinations)
            self.assertEqual(published(root), ('old', 'old', 'old'))
            self.assertFalse(pending.exists())

    def test_completed_but_uncollected_backup_preserves_new_set(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            PUBLISH(root, TARGET, stage(root/'first', 'new'))
            pending = root/f'.package-{TARGET}.pending'
            pending.mkdir()
            (pending/'previous').write_text('111', encoding='ascii')
            (pending/'previous-1').write_text('old')
            (pending/'committed').touch()
            with LOCK(root):
                RECOVER(pending, PATHS(root, TARGET))
            self.assertEqual(published(root), ('new', 'new', 'new'))
            self.assertFalse(pending.exists())

    def test_two_publishers_keep_the_same_generation(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            first = stage(root/'first', 'one')
            second = stage(root/'second', 'two')
            with ThreadPoolExecutor(max_workers=2) as workers:
                left = workers.submit(PUBLISH, root, TARGET, first)
                right = workers.submit(PUBLISH, root, TARGET, second)
                left.result(timeout=15)
                right.result(timeout=15)
            self.assertIn(published(root), [('one', 'one', 'one'), ('two', 'two', 'two')])


if __name__ == '__main__':
    unittest.main()
