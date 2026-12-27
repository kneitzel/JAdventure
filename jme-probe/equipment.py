"""Check rigid equipment roots and the shared garment bind data for JADV-168."""

import json
from math import hypot

import detail
import human


def load(name):
    """Use the reviewed local descriptor and matching original binary."""
    mapping = json.loads((human.MODEL / f'{name}.json').read_text())
    model, binary = human.unpack((human.MODEL / mapping['file']).read_bytes())
    if model.get('images') or model.get('textures') or any('uri' in b for b in model['buffers']):
        raise ValueError(f'{name} has unexpected media')
    return mapping, model, binary


def rigid():
    """Check visible ground types, required held sockets and independent ornament geometry."""
    mapping, model, _ = load('gear-expansion')
    names = {node['name']: node for node in model['nodes']}
    expected = {'dagger', 'mace', 'bow', 'staff', 'wand', 'plain-key', 'ornate-key', 'boots', 'travel-coat', 'robe'}
    if mapping['items'].keys() != expected:
        raise ValueError('Missing expansion equipment definitions')
    for key, entry in mapping['items'].items():
        if entry['node'] != key:
            raise ValueError(f'Unexpected model for {key}')
        children = {model['nodes'][i]['name']: model['nodes'][i] for i in names[key]['children']}
        if set(children) != {f'{key}_art', *entry['anchors'].values()} or 'mesh' not in children[f'{key}_art']:
            raise ValueError(f'Bad model root for {key}')
        for anchor in entry['anchors'].values():
            point = children[anchor].get('translation', [0, 0, 0])
            if anchor.endswith('_grip') and hypot(*point) > 1e-6:
                raise ValueError(f'Invalid main grip {anchor}')
            if anchor.endswith('_second') and not .05 < hypot(*point) < .42:
                raise ValueError(f'Invalid secondary grip {anchor}')
    print('10 ground shapes with matching grip or item definitions')


def garments():
    """Compare skin indexing and binding with the original and validate all garment weights."""
    mapping, model, binary = load('wearables')
    original, ref = human.unpack((human.MODEL / 'wardrobe.glb').read_bytes())
    skin, baseline = model['skins'][0], original['skins'][0]
    joint_names = lambda doc, entries: [doc['nodes'][i]['name'] for i in entries]
    if joint_names(model, skin['joints']) != joint_names(original, baseline['joints']):
        raise ValueError('Wearables changed the shared joint order')
    bind = 'inverseBindMatrices'
    if detail.payload(model, binary, skin[bind]) != detail.payload(original, ref, baseline[bind]):
        raise ValueError('Wearables changed the shared bind pose')
    actual = set()
    for part in model['meshes'][0]['primitives']:
        human.check_vertices(model, binary, part['attributes'], skin['joints'])
        actual.add(model['materials'][part['material']]['name'])
    expected = [name for group in mapping['garments'].values() for name in group]
    if actual != set(expected) or len(actual) != len(expected):
        raise ValueError('Unassigned or duplicate garment region')
    print('3 weighted garments with the shared bind matrices and joint indices')


if __name__ == '__main__':
    rigid()
    garments()
