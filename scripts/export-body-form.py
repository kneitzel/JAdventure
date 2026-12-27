"""Derive one original body form from wardrobe.blend and export its full GLB."""

from pathlib import Path
import sys

import bmesh
import bpy


def ease(value):
    """Clamp and soften a transition between adjoining sculpt regions."""
    value = max(0, min(1, value))
    return value * value * (3 - 2 * value)


def sculpt(mesh, feminine, orc):
    """Shape the bind mesh while keeping the original joints and grip positions."""
    for vertex in mesh.vertices:
        x, y, z = vertex.co
        torso = ease((z - .83) / .16) * ease((1.38 - z) / .11)
        waist = max(0, 1 - abs(z - .88) / .22)
        hips = max(0, 1 - abs(z - .71) / .23)
        head = ease((z - 1.32) / .10)
        jaw = head * max(0, 1 - abs(z - 1.48) / .19)
        hand_clearance = ease((z - .79) / .18) if abs(x) > .295 else 1
        if feminine:
            x *= 1 + hand_clearance * (-.125 * torso - .1 * waist + .105 * hips) - .13 * jaw
            y *= 1 - .075 * torso - .09 * jaw
        if orc:
            x *= 1 + hand_clearance * (.20 * torso + .065 * hips) + .13 * head + .18 * jaw
            y *= 1 + .13 * torso + .20 * jaw
            z += .035 * head
        vertex.co = (x, y, z)


def features(obj, feminine, orc):
    """Add head-weighted silhouettes and use only existing material partitions."""
    mesh = bmesh.new()
    mesh.from_mesh(obj.data)
    weights = mesh.verts.layers.deform.verify()
    head = obj.vertex_groups['head'].index
    materials = {material.name: i for i, material in enumerate(obj.data.materials)}
    added = []

    def shape(material, points, faces):
        """Create a small closed head accessory with the original joint binding."""
        vertices = [mesh.verts.new(point) for point in points]
        for vertex in vertices:
            vertex[weights][head] = 1
        for indices in faces:
            face = mesh.faces.new(tuple(vertices[i] for i in indices))
            face.material_index = materials[material]
            face.smooth = True
            added.append(face)

    pyramid = [(0, 1, 2), (0, 3, 1), (1, 3, 2), (2, 3, 0)]
    if feminine:
        # A visible tied lock below the short brim remains readable from above.
        shape('body_hair', [(-.09, .18, 1.71), (.09, .18, 1.71), (.06, .33, 1.50),
                            (-.10, .31, 1.30), (-.12, .23, 1.56)],
              [(0, 1, 2), (0, 2, 4), (2, 1, 3), (2, 3, 4), (1, 0, 3), (0, 4, 3)])
    if orc:
        for side in (-1, 1):
            # Pointed ears, pronounced cheek line and two lower tusks.
            shape('body_skin', [(side * .19, -.04, 1.59), (side * .232, .05, 1.72),
                                (side * .19, .10, 1.55), (side * .37, .094, 1.77)], pyramid)
            shape('body_linen', [(side * .069, -.219, 1.414), (side * .103, -.218, 1.425),
                                 (side * .083, -.254, 1.416), (side * .122, -.249, 1.502)], pyramid)
    if added:
        bmesh.ops.recalc_face_normals(mesh, faces=added)
    mesh.to_mesh(obj.data)
    mesh.free()


def export():
    """Load the retained originals and emit reproducible variant source and binary names."""
    args = sys.argv[sys.argv.index('--') + 1:] if '--' in sys.argv else []
    forms = {'human-female': (True, False), 'orc-male': (False, True), 'orc-female': (True, True)}
    if Path(bpy.data.filepath).stem != 'wardrobe' or len(args) != 2 or args[0] not in forms:
        raise ValueError('Load wardrobe.blend and pass a variant ID and output directory')
    name, directory = args[0], Path(args[1]).resolve()
    feminine, orc = forms[name]
    if bpy.context.mode != 'OBJECT':
        bpy.ops.object.mode_set(mode='OBJECT')
    obj = bpy.data.objects['Wardrobe']
    sculpt(obj.data, feminine, orc)
    features(obj, feminine, orc)
    if orc:
        tint = (.12, .27, .075, 1) if feminine else (.15, .235, .056, 1)
        material = obj.data.materials['body_skin']
        material.diffuse_color = tint
        shader = next(node for node in material.node_tree.nodes if node.type == 'BSDF_PRINCIPLED')
        shader.inputs['Base Color'].default_value = tint
    bpy.context.preferences.filepaths.save_version = 0
    bpy.ops.wm.save_as_mainfile(filepath=str(directory / f'{name}.blend'), compress=True)
    bpy.ops.export_scene.gltf(
        filepath=str(directory / f'{name}.glb'), export_format='GLB', export_animation_mode='ACTIONS',
        export_force_sampling=True, export_anim_slide_to_zero=True, export_optimize_animation_size=False,
    )


if __name__ == '__main__':
    export()
