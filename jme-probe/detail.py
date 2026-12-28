"""Verify matching full and reduced exports for JADV-18, JADV-19 and JADV-97."""
import json
import math
import struct
import sys

import dragon
import human
import wardrobe


def materials(doc):
    """Count triangles per material, excluding props from the body totals."""
    return {doc['materials'][part['material']]['name']:
            doc['accessors'][part['indices']]['count'] // 3
            for part in doc['meshes'][0]['primitives']}


def payload(doc, binary, index):
    """Return one grouped accessor payload independent of its position in the file."""
    accessor = doc['accessors'][index]
    view = doc['bufferViews'][accessor['bufferView']]
    start = view.get('byteOffset', 0)
    return binary[start:start + view['byteLength']]


def motions(doc, binary):
    """Map each clip and target to its sample ticks and values."""
    result = {}
    for clip in doc['animations']:
        for channel in clip['channels']:
            target = channel['target']
            sampler = clip['samplers'][channel['sampler']]
            key = (clip['name'], target['node'], target['path'], sampler.get('interpolation', 'LINEAR'))
            result[key] = (payload(doc, binary, sampler['input']), payload(doc, binary, sampler['output']))
    return result


def same_motion(full, simple):
    """Compare float samples with tolerance for exporter rounding."""
    if full.keys() != simple.keys():
        return False
    for key in full:
        for i in range(2):
            first, second = full[key][i], simple[key][i]
            if len(first) != len(second) or not all(
                    math.isclose(a[0], b[0], abs_tol=1e-6)
                    for a, b in zip(struct.iter_unpack('<f', first), struct.iter_unpack('<f', second), strict=True)):
                return False
    return True


def verify(folder, name, validate):
    """Verify both stages independently and compare their rig, material and clip data."""
    expected = json.loads((folder / f'{name}.json').read_text())
    reduced = json.loads((folder / f'{name}-simple.json').read_text())
    if reduced != {**expected, 'id': f'{name}-simple', 'file': f'{name}-simple.glb', 'detail': 'simple'}:
        raise ValueError(f'{name} descriptor changed shared assignments')
    full, full_bytes = human.unpack((folder / f'{name}.glb').read_bytes())
    simple, simple_bytes = human.unpack((folder / f'{name}-simple.glb').read_bytes())
    validate(expected, full, full_bytes)
    validate(expected, simple, simple_bytes)
    full_joint, simple_joint = full['skins'][0], simple['skins'][0]
    bind = 'inverseBindMatrices'
    if (full['nodes'] != simple['nodes'] or full_joint['joints'] != simple_joint['joints']
            or payload(full, full_bytes, full_joint[bind]) != payload(simple, simple_bytes, simple_joint[bind])):
        raise ValueError(f'{name} changed joint and model transforms')
    colours = lambda content: {m['name']: m for m in content['materials']}
    if colours(full) != colours(simple) or not same_motion(motions(full, full_bytes), motions(simple, simple_bytes)):
        raise ValueError(f'{name} changed materials or sampled clips')
    before, after = materials(full), materials(simple)
    triangles = sum(before.values()), sum(after.values())
    if before.keys() != after.keys() or not 0 < triangles[1] < triangles[0] * .6:
        raise ValueError(f'{name} failed to retain materials while reducing triangles')
    print(f'{name}: triangles {triangles[0]} -> {triangles[1]}, material regions {len(before)} -> {len(after)}')


def bodies():
    """Compare all named forms with the original's bind pose and animation samples."""
    reference, reference_bytes = human.unpack((human.MODEL / 'wardrobe.glb').read_bytes())
    original_motion = motions(reference, reference_bytes)
    bind = 'inverseBindMatrices'
    first_skin = reference['skins'][0]
    for name in ('human-female', 'orc-male', 'orc-female'):
        verify(human.MODEL, name, wardrobe.validate)
        model, binary = human.unpack((human.MODEL / f'{name}.glb').read_bytes())
        skin = model['skins'][0]
        if (model['nodes'] != reference['nodes'] or skin['joints'] != first_skin['joints']
                or payload(model, binary, skin[bind]) != payload(reference, reference_bytes, first_skin[bind])
                or not same_motion(motions(model, binary), original_motion)):
            raise ValueError(f'{name} changed the shared human rig or motion')


if __name__ == '__main__':
    try:
        verify(human.MODEL, 'wardrobe', wardrobe.validate)
        bodies()
        verify(dragon.MODEL, 'hatchling', dragon.validate)
    except (ValueError, KeyError, TypeError, IndexError, AttributeError, struct.error, OSError) as error:
        sys.exit(f'Check the two paired exports. {error}')
