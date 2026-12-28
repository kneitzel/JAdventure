"""Build the five original torso ornaments in Blender and export a rigid GLB."""

from math import cos, pi, sin
from pathlib import Path
import sys

import bpy


class Ornament:
    """One combined mesh assembled from rigid panels in the game's metre-scale bind pose."""

    def __init__(self):
        self.vertices = []
        self.faces = []
        self.slots = []

    def panel(self, points, material, depth=.028):
        """Make a closed plate from an outline ordered around its outside."""
        start = len(self.vertices)
        size = len(points)
        self.vertices.extend((x, -z, y) for x, y, z in points)
        self.vertices.extend((x, -z + depth, y) for x, y, z in points)
        front = tuple(range(start, start + size))
        back = tuple(point + size for point in front)
        sides = [(front[i - 1], front[i], back[i], back[i - 1]) for i in range(size)]
        faces = [front, back[::-1], *sides]
        self.faces.extend(faces)
        self.slots.extend([material] * len(faces))

    def finish(self, name, materials):
        """Create one named export root with the geometry in its child."""
        mesh = bpy.data.meshes.new(f'{name}_shape')
        mesh.from_pydata(self.vertices, [], self.faces)
        mesh.update()
        for material in materials:
            mesh.materials.append(material)
        for polygon, slot in zip(mesh.polygons, self.slots, strict=True):
            polygon.material_index = slot
        root = bpy.data.objects.new(name, None)
        shape = bpy.data.objects.new(f'{name}_art', mesh)
        bpy.context.collection.objects.link(root)
        bpy.context.collection.objects.link(shape)
        shape.parent = root
        # Correct winding after mirroring the outlines from the opposite shoulder or face.
        bpy.context.view_layer.objects.active = shape
        shape.select_set(True)
        bpy.ops.object.mode_set(mode='EDIT')
        bpy.ops.mesh.select_all(action='SELECT')
        bpy.ops.mesh.normals_make_consistent(inside=False)
        bpy.ops.object.mode_set(mode='OBJECT')
        shape.select_set(False)


def paint(name, colour, metal=0):
    """Assign an original solid material without textures or external media."""
    material = bpy.data.materials.new(name)
    material.diffuse_color = (*colour, 1)
    material.use_nodes = True
    shader = material.node_tree.nodes.get('Principled BSDF')
    shader.inputs['Base Color'].default_value = material.diffuse_color
    shader.inputs['Metallic'].default_value = metal
    shader.inputs['Roughness'].default_value = .58
    return material


def warrior():
    """A low, wide pair of rust-coloured stepped shoulder plates."""
    mesh = Ornament()
    for side in (-1, 1):
        for face in (-1, 1):
            def ridge(points, slot):
                mesh.panel([(side*x, y, face*z) for x, y, z in points], slot)

            ridge([(.18, 1.25, .16), (.22, 1.39, .14), (.39, 1.42, .12),
                   (.53, 1.27, .105), (.44, 1.20, .15), (.31, 1.30, .19)], 0)
            ridge([(.22, 1.39, .166), (.39, 1.42, .146), (.53, 1.27, .131),
                   (.49, 1.25, .15), (.38, 1.37, .174), (.24, 1.35, .18)], 1)
    mesh.finish('warrior', [paint('warrior_red', (.55, .035, .025)), paint('warrior_iron', (.55, .37, .22), .45)])


def mage():
    """A pointed violet mantle with mirrored diamonds on its tall collar."""
    mesh = Ornament()
    for face in (-1, 1):
        for side in (-1, 1):
            mesh.panel([(side*x, y, face*z) for x, y, z in [(.15, 1.43, .22), (.31, 1.66, .16),
                       (.38, 1.32, .20), (.26, 1.16, .235), (.12, 1.29, .26)]], 0)
            mesh.panel([(side*x, y, face*z) for x, y, z in [(.29, 1.56, .198), (.35, 1.37, .235),
                       (.28, 1.28, .255), (.232, 1.40, .245)]], 1)
    mesh.finish('mage', [paint('mage_iris', (.26, .055, .65)), paint('mage_glass', (.62, .40, .92), .15)])


def priest():
    """Twin ivory stole strips with split ends and a bright blue neck band."""
    mesh = Ornament()
    for face in (-1, 1):
        for side in (-1, 1):
            mesh.panel([(side*x, y, face*z) for x, y, z in [(.055, 1.37, .26), (.19, 1.36, .262),
                       (.21, .92, .237), (.14, .99, .25), (.08, .92, .245), (.08, 1.29, .278)]], 0)
        mesh.panel([(-.19, 1.36, face*.286), (.19, 1.36, face*.286), (.14, 1.30, face*.31),
                    (-.14, 1.30, face*.31)], 1)
    mesh.finish('priest', [paint('priest_ivory', (.91, .86, .64)), paint('priest_blue', (.08, .52, .69))])


def rogue():
    """A single diagonally swept teal shoulder cape, with a bright edge."""
    mesh = Ornament()
    for face in (-1, 1):
        mesh.panel([(-.445, 1.22, face*.15), (-.38, 1.41, face*.17), (-.14, 1.44, face*.23),
                    (.14, 1.31, face*.28), (-.02, 1.19, face*.26), (-.34, .94, face*.18)], 0)
        mesh.panel([(-.445, 1.23, face*.182), (-.38, 1.41, face*.202), (-.14, 1.44, face*.262),
                    (-.15, 1.39, face*.275), (-.34, 1.36, face*.228)], 1)
    mesh.finish('rogue', [paint('rogue_teal', (.015, .27, .23)), paint('rogue_trim', (.21, .69, .47))])


def paladin():
    """Front and rear round sunbursts on a short golden mantle."""
    mesh = Ornament()
    for face in (-1, 1):
        mesh.panel([(-.34, 1.32, face*.18), (0, 1.43, face*.21), (.34, 1.32, face*.18),
                    (.20, 1.09, face*.24), (0, 1.02, face*.242), (-.20, 1.09, face*.24)], 0)
        for size, centre, slot in [(.158, .269, 1), (.085, .298, 2)]:
            outline = []
            for i in range(16):
                angle = pi * i / 8
                radius = size if i % 2 == 0 else size * .72
                outline.append((radius*sin(angle), 1.23 + radius*cos(angle), face*centre))
            mesh.panel(outline, slot)
    mesh.finish('paladin', [paint('paladin_ochre', (.4, .18, .025)), paint('paladin_gold', (.92, .58, .08), .45),
                            paint('paladin_light', (.96, .86, .36), .12)])


def export():
    """Create a standalone editable source and its GLB from the geometry above."""
    args = sys.argv[sys.argv.index('--') + 1:] if '--' in sys.argv else []
    if len(args) != 1:
        raise ValueError('Pass the output directory')
    directory = Path(args[0]).resolve()
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.context.preferences.filepaths.save_version = 0
    for create in (warrior, mage, priest, rogue, paladin):
        create()
    bpy.ops.wm.save_as_mainfile(filepath=str(directory / 'class-marks.blend'), compress=True)
    bpy.ops.export_scene.gltf(filepath=str(directory / 'class-marks.glb'), export_format='GLB', export_animations=False)


if __name__ == '__main__':
    export()
