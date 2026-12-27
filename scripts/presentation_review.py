"""JADV-51. Evaluate existing presentation records without starting a renderer or server."""

import argparse
import csv
from dataclasses import dataclass
import json
import math
from pathlib import Path
import re
import sys


NANOSECOND = 1_000_000_000
PHASE_NS = 40 * NANOSECOND
LONG_NS = 33_300_000
PHASES = ('movement', 'combat', 'flight')
FIELDS = ('timestamp_ns', 'source', 'event', 'focused', 'visible', 'uncovered', 'change')
FLAG_VALUES = {'yes', 'no', 'unknown'}
SOURCES = {'synthetic', 'presentation', 'render-callback'}
EVENTS = {'presented', 'missing', 'callback', 'window'}
DEVICE_FIELDS = (
    'device', 'os', 'cpu', 'gpu', 'ram', 'driver', 'graphics_path', 'application_version',
    'build', 'monitor', 'vsync', 'capture_tool', 'presentation_clock', 'scene_revision',
    'model_ceiling', 'animation_ceiling',
)


@dataclass(frozen=True)
class Event:
    """One timestamp and its directly observed conditions."""

    timestamp: int
    source: str
    event: str
    focused: str
    visible: str
    uncovered: str
    change: str

    def problems(self):
        """Return every reason this row cannot contribute a presentation timestamp."""
        result = []
        if self.event == 'missing':
            result.append('missing-presentation')
        elif self.event == 'callback':
            result.append('render-callback-only')
        for field in ('focused', 'visible', 'uncovered'):
            state = getattr(self, field)
            if state == 'unknown':
                result.append(f'unknown-{field}')
            elif state == 'no':
                result.append({'focused': 'focus-lost', 'visible': 'hidden', 'uncovered': 'occluded'}[field])
        return result


def read_trace(stream):
    """Read one ordered trace with a single provenance and relative times in nanoseconds."""
    reader = csv.DictReader(stream)
    if tuple(reader.fieldnames or ()) != FIELDS:
        raise ValueError('Expected columns: ' + ', '.join(FIELDS))
    result = []
    previous = -1
    for line, row in enumerate(reader, 2):
        text = row['timestamp_ns']
        if None in row or not text or not re.fullmatch(r'0|[1-9][0-9]{0,11}', text):
            raise ValueError(f'Invalid timestamp or columns at line {line}')
        timestamp = int(text)
        if previous >= timestamp or timestamp > len(PHASES) * PHASE_NS:
            raise ValueError(f'Out-of-order timestamp or timestamp beyond the scene at line {line}')
        source = row['source']
        event = row['event']
        flags = tuple(row[name] for name in ('focused', 'visible', 'uncovered'))
        change = row['change']
        if (source not in SOURCES or event not in EVENTS or any(flag not in FLAG_VALUES for flag in flags)
                or change is None or len(change) > 160):
            raise ValueError(f'Invalid source, event or visibility at line {line}')
        if result and result[0].source != source:
            raise ValueError('A trace cannot mix timing sources')
        if (event == 'presented' and source == 'render-callback'
                or event == 'callback' and source != 'render-callback'):
            raise ValueError(f'Event and timing source disagree at line {line}')
        result.append(Event(timestamp, source, event, *flags, change))
        previous = timestamp
    return result


def metrics(intervals):
    """Calculate interval statistics from adjacent, eligible presentation timestamps."""
    if not intervals:
        return None
    ranked = sorted((end - start, start, end) for start, end in intervals)
    count = len(ranked)
    elapsed = sum(row[0] for row in ranked)
    shortest, longest = ranked[0], ranked[-1]
    exact = sum(length == LONG_NS for length, _, _ in ranked)
    above = sum(length > LONG_NS for length, _, _ in ranked)
    return {
        'intervals': count,
        'covered_ns': elapsed,
        'average_fps': count * NANOSECOND / elapsed,
        'minimum_fps': NANOSECOND / longest[0],
        'minimum_fps_interval_ns': list(longest[1:]),
        'maximum_fps': NANOSECOND / shortest[0],
        'maximum_fps_interval_ns': list(shortest[1:]),
        'p95_interval_ns': ranked[(95 * count + 99) // 100 - 1][0],
        'exactly_33_3_ms': exact,
        'over_33_3_ms': above,
        'over_33_3_ms_fraction': above / count,
    }


def phase_at(timestamp):
    """Attribute an event on a boundary to the next phase; the end belongs to flight."""
    return PHASES[min(timestamp // PHASE_NS, len(PHASES) - 1)]


def validate_device(device):
    """Validate metadata for one previously captured physical presentation trace."""
    if not isinstance(device, dict) or any(
            not isinstance(device.get(field), str) or not device[field].strip() for field in DEVICE_FIELDS):
        raise ValueError('Recorded presentation needs complete device and capture metadata')
    for field in ('width', 'height', 'frame_cap', 'figures', 'warmup_seconds', 'repeat'):
        if type(device.get(field)) is not int or device[field] <= 0:
            raise ValueError(f'Expected a positive whole number for {field}')
    hz = device.get('display_hz')
    if type(hz) not in (int, float) or type(hz) is float and not math.isfinite(hz) or hz <= 0:
        raise ValueError('Expected positive finite display_hz')
    if (device['figures'] not in (10, 50, 100) or device['repeat'] not in (1, 2, 3)
            or device.get('mode') not in ('fixed-balanced', 'automatic-balanced')):
        raise ValueError('Invalid figure count, run number or graphics mode')
    if type(device.get('complete_capture')) is not bool:
        raise ValueError('Record whether the capture contains every presentation event')
    if device.get('feed') not in ('reference-states', 'live-server'):
        raise ValueError('Declare the source of the confirmed scene states')
    if device['feed'] == 'live-server' and any(
            not isinstance(device.get(field), str) or not device[field].strip()
            for field in ('server_location', 'server_revision', 'network_conditions')):
        raise ValueError('Live-server traces need separate server and network metadata')


def evaluate(events, device=None):
    """Report one trace, splitting invalid intervals and keeping synthetic evidence explicit."""
    source = events[0].source if events else 'absent'
    if source == 'presentation':
        validate_device(device)
    elif device is not None:
        raise ValueError('Device metadata is only valid for a presentation trace')

    invalid = []
    changes = []
    intervals = []
    previous = None
    for row in events:
        problems = row.problems()
        if row.change:
            changes.append({'timestamp_ns': row.timestamp, 'phase': phase_at(row.timestamp), 'reason': row.change})
        if problems:
            invalid.append({'timestamp_ns': row.timestamp, 'reasons': problems})
            previous = None
        elif row.event == 'presented':
            if previous is not None:
                intervals.append((previous, row.timestamp))
            previous = row.timestamp

    phases = {}
    below_target = []
    for index, name in enumerate(PHASES):
        start, end = index * PHASE_NS, (index + 1) * PHASE_NS
        selected = [(first, last) for first, last in intervals if start <= first and last <= end]
        phase = metrics(selected)
        phases[name] = {'range_ns': [start, end], 'statistics': phase}
        if phase is not None and phase['intervals'] * NANOSECOND < 60 * phase['covered_ns']:
            below_target.append(name)

    reasons = sorted({problem for row in invalid for problem in row['reasons']})
    if not intervals:
        reasons.append('no-presentation-intervals')
    if source == 'synthetic':
        reasons.append('synthetic-only')
    if source == 'presentation':
        if not device['complete_capture']:
            reasons.append('capture-not-complete')
        if (device['width'], device['height']) != (1920, 1080) or device['display_hz'] < 60:
            reasons.append('display-outside-reference')
        if device['warmup_seconds'] < 30 or device['frame_cap'] != 60:
            reasons.append('warmup-or-cap-outside-reference')
        if (device['model_ceiling'], device['animation_ceiling']) != ('BALANCED', 'BALANCED'):
            reasons.append('profile-outside-reference')
        end = len(PHASES) * PHASE_NS
        if not intervals or intervals[0][0] > NANOSECOND // 60 or intervals[-1][1] < end - NANOSECOND // 60:
            reasons.append('incomplete-window')
    return {
        'source': source,
        'comparable': source == 'presentation' and not reasons,
        'reasons': reasons,
        'device': device,
        'invalid_events': invalid,
        'changes': changes,
        'statistics': metrics(intervals),
        'phases': phases,
        'phases_below_60_fps': below_target,
    }


def main():
    """Evaluate an explicitly supplied local file and print only the report."""
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    parser.add_argument('trace', type=Path, help='existing CSV with relative nanosecond timestamps')
    parser.add_argument('--device', type=Path, help='JSON metadata for an existing physical presentation trace')
    args = parser.parse_args()
    try:
        device = json.loads(args.device.read_text(encoding='utf-8')) if args.device else None
        with args.trace.open(encoding='utf-8', newline='') as stream:
            report = evaluate(read_trace(stream), device)
    except (OSError, ValueError, csv.Error) as error:
        parser.exit(2, f'{error}\n')
    print(json.dumps(report, ensure_ascii=False, indent=2, allow_nan=False))


if __name__ == '__main__':
    main()
