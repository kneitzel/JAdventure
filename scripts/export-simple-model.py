"""Export a smaller weighted GLB from one of the reviewed Blender sources."""

from pathlib import Path
import sys

import bpy


def material_names(mesh):
    """Return the names of all nonempty material regions."""
    return {mesh.materials[face.material_index].name for face in mesh.polygons}


def export():
    """Decimate in bind pose and keep the original rig, tracks and material names."""
    source = Path(bpy.data.filepath).stem
    args = sys.argv[sys.argv.index('--') + 1:] if '--' in sys.argv else []
    if source not in ('wardrobe', 'hatchling', 'human-female', 'orc-male', 'orc-female') or len(args) != 1:
        raise ValueError('Load a reviewed weighted Blender source and pass the output GLB after --')
    result = Path(args[0]).resolve()
    if result.name != f'{source}-simple.glb':
        raise ValueError(f'Expected {source}-simple.glb')
    if bpy.context.mode != 'OBJECT':
        bpy.ops.object.mode_set(mode='OBJECT')
    objects = [obj for obj in bpy.context.scene.objects if obj.type == 'MESH']
    if len(objects) != 1:
        raise ValueError('Expected exactly one weighted mesh')
    mesh = objects[0]
    bpy.context.view_layer.objects.active = mesh
    before = material_names(mesh.data)
    reduction = mesh.modifiers.new('Simple detail', 'DECIMATE')
    reduction.ratio = .45
    reduction.use_collapse_triangulate = True
    # Collapse the unposed source before the armature weights are exported.
    mesh.modifiers.move(len(mesh.modifiers) - 1, 0)
    bpy.ops.object.modifier_apply(modifier=reduction.name)
    # Collapse can leave duplicate faces at joints or overlapping garment decorations.
    mesh.data.validate(clean_customdata=False)
    if material_names(mesh.data) != before:
        raise ValueError('A material partition was lost')
    bpy.ops.export_scene.gltf(
        filepath=str(result), export_format='GLB', export_animation_mode='ACTIONS',
        export_force_sampling=True, export_anim_slide_to_zero=True,
        export_optimize_animation_size=False,
    )


if __name__ == '__main__':
    export()
