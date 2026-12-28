"""Author six small grade details for the project's dagger and robe."""

from math import cos, pi, sin
from pathlib import Path
import sys

import bpy


COLOURS = (0x929292, 0xFFFFFF, 0x68D66B, 0x529AFF, 0xC7D4E4, 0xFFCC47)


def linear(octet):
    """Convert the released sRGB display colour to Blender's linear factors."""
    value = octet / 255
    return value / 12.92 if value <= .04045 else ((value + .055) / 1.055) ** 2.4


def paint(number, rgb):
    """Create one solid accent for both probe models at this grade."""
    material = bpy.data.materials.new(f'grade_{number}')
    material.diffuse_color = (*(linear((rgb >> shift) & 255) for shift in (16, 8, 0)), 1)
    material.use_nodes = True
    shader = material.node_tree.nodes.get('Principled BSDF')
    shader.inputs['Base Color'].default_value = material.diffuse_color
    shader.inputs['Metallic'].default_value = .18 if number >= 5 else .02
    shader.inputs['Roughness'].default_value = .55
    return material


def lozenge(x, y, width, height):
    """A four-sided insert used for the rare and paired silver motifs."""
    return [(x - width, y), (x, y - height), (x + width, y), (x, y + height)]


def grade_patch(number):
    """Six independently readable patch outlines at the same nominal size."""
    if number == 1:
        return [[(-.93, -.51), (.93, -.51), (.93, .51), (-.93, .51)]]
    if number == 2:
        return [[(-.73, -.58), (.73, -.58), (.73, .58), (-.73, .58), (-.92, 0)]]
    if number == 3:
        return [[(.86*cos(pi*i/5), .70*sin(pi*i/5)) for i in range(10)]]
    if number == 4:
        return [lozenge(0, 0, 1, .83)]
    if number == 5:
        return [lozenge(x, 0, .39, .73) for x in (-.43, .43)]
    return [[((1 if i % 2 == 0 else .59)*cos(pi*i/6), (.87 if i % 2 == 0 else .55)*sin(pi*i/6))
             for i in range(12)]]


def create(name, outlines, centre, scale, material, mirrored=False):
    """Anchor closed reliefs on an original item without cutting into its own mesh."""
    vertices, faces = [], []
    cx, cy, cz = centre
    sx, sy = scale
    for outline in outlines:
        size = len(outline)
        for side in (-1, 1) if mirrored else (1,):
            start = len(vertices)
            vertices.extend((cx+x*sx, -(cz+.007)*side, cy+y*sy) for x,y in outline)
            vertices.extend((cx+x*sx, -(cz-.009)*side, cy+y*sy) for x,y in outline)
            a = tuple(start+i for i in range(size))
            b = tuple(start+i+size for i in range(size))
            faces.extend((a, b[::-1]))
            faces.extend((a[i-1], a[i], b[i], b[i-1]) for i in range(size))
    mesh = bpy.data.meshes.new(f'{name}_relief')
    mesh.from_pydata(vertices, [], faces)
    mesh.materials.append(material)
    obj = bpy.data.objects.new(name, mesh)
    bpy.context.collection.objects.link(obj)
    bpy.context.view_layer.objects.active = obj
    obj.select_set(True)
    bpy.ops.object.mode_set(mode='EDIT')
    bpy.ops.mesh.select_all(action='SELECT')
    bpy.ops.mesh.normals_make_consistent(inside=False)
    bpy.ops.object.mode_set(mode='OBJECT')
    obj.select_set(False)


def export():
    """Build the two original ornament families and their independent placements."""
    args = sys.argv[sys.argv.index('--') + 1:] if '--' in sys.argv else []
    if len(args) != 1:
        raise ValueError('Pass the output directory')
    directory = Path(args[0]).resolve()
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.context.preferences.filepaths.save_version = 0
    for number, rgb in enumerate(COLOURS, 1):
        surface = paint(number, rgb)
        patch = grade_patch(number)
        # Hilt wrapping becomes an inset near the start of the blade in higher grades.
        centre, width, height = ((-.053, .033, .031), (-.011, .046, .033), (.092, .059, .037),
                                 (.172, .043, .072), (.102, .076, .042), (.083, .069, .059))[number - 1]
        create(f'dagger_grade_{number}', patch, (0, centre, .036), (width, height), surface, True)
        create(f'robe_folded_grade_{number}', patch, (-.021, -.073, .095), (.095, .097), surface)
        create(f'robe_worn_grade_{number}', patch, (0, .925, .254), (.13, .091), surface)
    bpy.ops.wm.save_as_mainfile(filepath=str(directory / 'quality-details.blend'), compress=True)
    bpy.ops.export_scene.gltf(filepath=str(directory / 'quality-details.glb'), export_format='GLB', export_animations=False)


if __name__ == '__main__':
    export()
