"""Verify the original optional dagger and robe reliefs for JADV-170."""

import json

import detail
import human


def verify():
    """Require both probe item families and a distinct shape at each stable grade."""
    mapping = json.loads((human.MODEL / 'quality-details.json').read_text())
    model, binary = human.unpack((human.MODEL / mapping['file']).read_bytes())
    if model.get('images') or model.get('textures') or any('uri' in b for b in model['buffers']):
        raise ValueError('Grade ornaments contain unexpected media')
    placements = mapping['placements']
    if placements.keys() != {'dagger', 'robe_folded', 'robe_worn'}:
        raise ValueError('Expected dagger and both placements of the same robe')
    nodes = {node['name']: node for node in model['nodes']}
    for key, levels in placements.items():
        shapes = set()
        for number in range(1, 7):
            name = f'{key}_grade_{number}'
            if levels.get(str(number)) != name:
                raise ValueError(f'Grade assignment missing: {name}')
            mesh = model['meshes'][nodes[name]['mesh']]
            shape = tuple(detail.payload(model, binary, part['attributes']['POSITION']) for part in mesh['primitives'])
            shapes.add(shape)
        if len(levels) != 6 or len(shapes) != 6:
            raise ValueError(f'Grade reliefs in {key} are not independently shaped')
    print('Six independent relief shapes for the dagger and both robe placements')


if __name__ == '__main__':
    verify()
