"""JADV-51. Exercise the offline report with explicitly synthetic or malformed inputs."""

import csv
import io
import unittest

from presentation_review import DEVICE_FIELDS, FIELDS, NANOSECOND, evaluate, read_trace


def parse(rows):
    """Pass all fixtures through the exact CSV reader used by the command."""
    example = io.StringIO()
    writer = csv.writer(example)
    writer.writerow(FIELDS)
    writer.writerows(rows)
    example.seek(0)
    return read_trace(example)


def present(timestamp, *, source='synthetic', event='presented', focused='yes',
            visible='yes', uncovered='yes', change=''):
    """Build one ordinary trace row, with optional negative evidence."""
    return timestamp, source, event, focused, visible, uncovered, change


class PresentationReviewTest(unittest.TestCase):
    """Use only fabricated timestamps and never launch a renderer."""

    def test_exact_limit_and_statistics(self):
        """Keep exactly 33.3 ms separate and compute FPS from count divided by elapsed time."""
        timestamps = [i * 10_000_000 for i in range(20)] + [223_300_000, 256_600_001]
        report = evaluate(parse([present(timestamp) for timestamp in timestamps]))
        self.assertFalse(report['comparable'])
        self.assertIn('synthetic-only', report['reasons'])
        stats = report['statistics']
        self.assertEqual(21, stats['intervals'])
        self.assertEqual(256_600_001, stats['covered_ns'])
        self.assertAlmostEqual(21 * NANOSECOND / 256_600_001, stats['average_fps'])
        self.assertAlmostEqual(NANOSECOND / 33_300_001, stats['minimum_fps'])
        self.assertEqual([223_300_000, 256_600_001], stats['minimum_fps_interval_ns'])
        self.assertEqual(100, stats['maximum_fps'])
        self.assertEqual(33_300_000, stats['p95_interval_ns'])
        self.assertEqual(1, stats['exactly_33_3_ms'])
        self.assertEqual(1, stats['over_33_3_ms'])
        self.assertAlmostEqual(1 / 21, stats['over_33_3_ms_fraction'])

    def test_unavailable_rows_split_intervals(self):
        """Never bridge missing presentation, occlusion or focus loss."""
        combat = 40 * NANOSECOND
        flight = 80 * NANOSECOND
        report = evaluate(parse([
            present(0), present(16_000_000), present(18_000_000, focused='no', uncovered='no'),
            present(100_000_000), present(110_000_000, event='missing'),
            present(combat, change='animation balanced to simple'), present(combat + 20_000_000),
            present(combat + 22_000_000, uncovered='unknown'), present(combat + 30_000_000, visible='no'),
            present(flight), present(flight + 10_000_000),
        ]))
        self.assertEqual(3, report['statistics']['intervals'])
        self.assertCountEqual(
            ['synthetic-only', 'focus-lost', 'occluded', 'missing-presentation', 'hidden', 'unknown-uncovered'],
            report['reasons'])
        self.assertEqual(['combat'], report['phases_below_60_fps'])
        self.assertEqual('combat', report['changes'][0]['phase'])
        self.assertEqual(16_000_000, report['phases']['movement']['statistics']['p95_interval_ns'])
        self.assertEqual(20_000_000, report['phases']['combat']['statistics']['p95_interval_ns'])
        self.assertEqual(10_000_000, report['phases']['flight']['statistics']['p95_interval_ns'])

    def test_callback_and_metadata_are_distinct(self):
        """Reject conflicting sources and leave callback logs without an FPS result."""
        callback = [present(i * 16_000_000, source='render-callback', event='callback') for i in range(2)]
        report = evaluate(parse(callback))
        self.assertIn('render-callback-only', report['reasons'])
        self.assertIsNone(report['statistics'])
        self.assertFalse(report['comparable'])
        self.assertFalse(evaluate([])['comparable'])
        with self.assertRaisesRegex(ValueError, 'mix'):
            parse([present(0), present(1, source='presentation')])
        with self.assertRaisesRegex(ValueError, 'out-of-order|Out-of-order'):
            parse([present(1), present(1)])
        with self.assertRaisesRegex(ValueError, 'metadata'):
            evaluate(parse([present(0, source='presentation')]))
        with self.assertRaisesRegex(ValueError, 'metadata'):
            evaluate(parse([present(0)]), {})

    def test_prepared_comparison_does_not_accept_incomplete_or_wrong_device(self):
        """Check evidence policy using a fake trace, without making any measurement claim."""
        device = dict.fromkeys(DEVICE_FIELDS, 'fixture')
        device.update(width=1920, height=1080, display_hz=60.0, frame_cap=60,
                      warmup_seconds=30, figures=50, repeat=1, mode='fixed-balanced',
                      feed='reference-states', model_ceiling='BALANCED', animation_ceiling='BALANCED', complete_capture=True)
        existing_trace_shape = parse([present(0, source='presentation'),
                                      present(20_000_000, source='presentation')])
        report = evaluate(existing_trace_shape, device)
        self.assertFalse(report['comparable'])
        self.assertIn('incomplete-window', report['reasons'])
        report = evaluate(existing_trace_shape, dict(device, width=800, model_ceiling='HIGH'))
        self.assertIn('display-outside-reference', report['reasons'])
        self.assertIn('profile-outside-reference', report['reasons'])
        missing = evaluate(existing_trace_shape, dict(device, complete_capture=False))
        self.assertIn('capture-not-complete', missing['reasons'])
        with self.assertRaisesRegex(ValueError, 'finite'):
            evaluate(existing_trace_shape, dict(device, display_hz=float('inf')))


if __name__ == '__main__':
    unittest.main()
