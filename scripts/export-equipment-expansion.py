"""Author the original equipment pack and the three weighted wearable forms in Blender."""

from math import cos, pi, sin
from pathlib import Path
import sys

import bpy
from mathutils import Vector


def material(name, colour, metal=0):
    """Use solid painted materials with no external textures."""
    mat = bpy.data.materials.new(name)
    mat.diffuse_color = (*colour, 1)
    mat.use_nodes = True
    shader = mat.node_tree.nodes.get('Principled BSDF')
    shader.inputs['Base Color'].default_value = mat.diffuse_color
    shader.inputs['Metallic'].default_value = metal
    shader.inputs['Roughness'].default_value = .58
    return mat


class Mesh:
    """Build artwork in game-space metres, then convert the axes to Blender on output."""

    def __init__(self):
        self.vertices = []
        self.faces = []
        self.materials = []
        self.weights = []

    def add(self, vertices, faces, slot, weights=None):
        """Append one surface with optional bone weights in matching vertex order."""
        start = len(self.vertices)
        self.vertices.extend(vertices)
        self.faces.extend(tuple(start + i for i in face) for face in faces)
        self.materials.extend([slot] * len(faces))
        self.weights.extend(weights if weights is not None else [{} for _ in vertices])

    def plate(self, points, slot, thickness=.024):
        """Close both sides of a flat polygon in the game-space X/Y plane."""
        size = len(points)
        front = tuple(range(size))
        back = tuple(range(size, size * 2))
        self.add([*points, *((x, y, z - thickness) for x, y, z in points)],
                 [front, back[::-1], *((front[i - 1], front[i], back[i], back[i - 1]) for i in range(size))], slot)

    def shaft(self, a, b, radius, slot, end=None, sides=8):
        """Add a tapered shaft or string between two points."""
        first, last = Vector(a), Vector(b)
        axis = (last - first).normalized()
        outward = axis.orthogonal().normalized()
        sideways = axis.cross(outward)
        circles = []
        for centre, size in ((first, radius), (last, radius if end is None else end)):
            circles.extend(tuple(centre + size * (cos(2*pi*i/sides)*outward + sin(2*pi*i/sides)*sideways))
                           for i in range(sides))
        faces = [tuple(reversed(range(sides))), tuple(range(sides, sides * 2))]
        faces.extend(((i - 1) % sides, i, i + sides, (i - 1) % sides + sides) for i in range(sides))
        self.add(circles, faces, slot)

    def ring(self, x, y, outer, inner, slot, tips=0):
        """Shape a key bow from relatively broad rings rather than a texture."""
        count = 24
        for i in range(count):
            points = []
            for k, radius in ((i, outer), (i + 1, outer), (i + 1, inner), (i, inner)):
                angle = 2*pi*k/count
                size = radius + (max(0, cos(tips*angle))*.018 if tips and radius == outer else 0)
                points.append((x + size*cos(angle), y + size*sin(angle), .017))
            self.plate(points, slot, .034)

    def garment(self, rings, width, slot, weighting, open_front=False):
        """Use successive elliptical rings with blending weights for the existing joints."""
        vertices, quads, weights = [], [], []
        start = .47 if open_front else 0
        for y, rx, rz, cx, cz in rings:
            for i in range(width):
                angle = start + (2*pi - 2*start)*i/(width - (1 if open_front else 0))
                x = cx + rx*sin(angle)
                vertices.append((x, y, cz + rz*cos(angle)))
                weights.append(weighting(x, y))
        for row in range(len(rings) - 1):
            for i in range(width - int(open_front)):
                j = (i + 1) % width
                quads.append((row*width + i, row*width + j, (row + 1)*width + j, (row + 1)*width + i))
        self.add(vertices, quads, slot, weights)

    def object(self, name, materials):
        """Commit the mesh and material assignments and preserve the original source object."""
        data = bpy.data.meshes.new(name)
        data.from_pydata([(x, -z, y) for x, y, z in self.vertices], [], self.faces)
        data.update()
        for entry in materials:
            data.materials.append(entry)
        for face, assigned in zip(data.polygons, self.materials, strict=True):
            face.material_index = assigned
        obj = bpy.data.objects.new(name, data)
        bpy.context.collection.objects.link(obj)
        bpy.context.view_layer.objects.active = obj
        obj.select_set(True)
        bpy.ops.object.mode_set(mode='EDIT')
        bpy.ops.mesh.select_all(action='SELECT')
        bpy.ops.mesh.normals_make_consistent(inside=False)
        bpy.ops.object.mode_set(mode='OBJECT')
        obj.select_set(False)
        return obj


def named_root(key, mesh, materials, anchors):
    """Export each piece under its stable key and place explicit hand markers."""
    root = bpy.data.objects.new(key, None)
    bpy.context.collection.objects.link(root)
    mesh.object(f'{key}_art', materials).parent = root
    for name, (x, y, z) in anchors.items():
        joint = bpy.data.objects.new(f'{key}_{name}', None)
        bpy.context.collection.objects.link(joint)
        joint.parent = root
        joint.location = (x, -z, y)


def blade():
    """A silver dagger with an inlaid, visibly short grip."""
    mesh = Mesh()
    mesh.shaft((0, -.12, 0), (0, .08, 0), .024, 1)
    mesh.shaft((-.071, .095, 0), (.071, .095, 0), .022, 2)
    mesh.plate([(-.046, .105, .02), (-.036, .34, .018), (0, .52, .005),
                (.044, .24, .017), (.048, .105, .02)], 0, .041)
    mesh.plate([(-.011, .12, .025), (0, .48, .013), (.011, .12, .025)], 2, .008)
    return mesh


def mace():
    """A flanged iron head on a dark haft."""
    mesh = Mesh()
    mesh.shaft((0, -.16, 0), (0, .61, 0), .035, 1)
    mesh.shaft((0, .45, 0), (0, .69, 0), .072, 0, .05)
    for i in range(6):
        angle = pi*i/3
        x, z = .114*cos(angle), .114*sin(angle)
        mesh.shaft((x*.55, .46, z*.55), (x, .55, z), .035, 0)
        mesh.shaft((x, .55, z), (x*.57, .69, z*.57), .035, 0, .012)
    mesh.shaft((0, -.13, 0), (0, .1, 0), .044, 2)
    return mesh


def bow():
    """A bent shortbow with a taut, visible string and room for the draw hand."""
    mesh = Mesh()
    curve = [(0, 0, 0), (0, .2, .035), (0, .43, .23), (0, .55, .31), (0, .65, .25)]
    for side in (-1, 1):
        points = [(x, y*side, z) for x, y, z in curve]
        for i, (start, end) in enumerate(zip(points, points[1:])):
            mesh.shaft(start, end, .044 - .008*i, 1, .037 - .008*i)
        mesh.shaft(points[-1], (0, 0, .31), .009, 2, sides=5)
    mesh.shaft((0, -.095, 0), (0, .095, 0), .051, 0)
    return mesh


def staff():
    """A tall dark staff with a green inset captured in its hooped top."""
    mesh = Mesh()
    mesh.shaft((0, -.68, 0), (0, .62, 0), .034, 1, .044)
    mesh.shaft((0, -.32, 0), (0, .14, 0), .042, 2)
    mesh.ring(0, .71, .127, .08, 2)
    mesh.plate([(-.045, .72, .031), (0, .825, .037), (.049, .72, .031), (0, .622, .025)], 3, .06)
    return mesh


def wand():
    """A slender wand capped by a faceted blue point."""
    mesh = Mesh()
    mesh.shaft((0, -.13, 0), (0, .28, 0), .032, 1, .02)
    mesh.shaft((0, .236, 0), (0, .295, 0), .035, 2, .026)
    mesh.shaft((0, .29, 0), (0, .392, 0), .038, 4, .005, 6)
    return mesh


def key(ornate):
    """Build distinct iron and chased brass key silhouettes."""
    mesh = Mesh()
    material_slot = 2 if ornate else 0
    mesh.ring(0, -.125, .125 if ornate else .093, .05, material_slot, 4 if ornate else 0)
    mesh.plate([(-.033, -.048, .02), (.033, -.048, .02), (.033, .25, .02),
                (.113, .25, .02), (.113, .18, .02), (.077, .18, .02),
                (.077, .13, .02), (.033, .13, .02), (.033, .092, .02),
                (.077, .092, .02), (.077, .042, .02), (-.033, .065, .02)], material_slot, .04)
    if ornate:
        mesh.plate([(-.022, -.052, .029), (.022, -.052, .029), (.022, .20, .029), (-.022, .20, .029)], 3, .012)
    return mesh


def folded(kind):
    """Recognisable folded clothing in the ground view."""
    mesh = Mesh()
    if kind == 'boots':
        for side in (-1, 1):
            mesh.plate([(side*x, y, .06) for x,y in [(.038, -.19), (.157, -.185), (.24, -.09), (.196, .02),
                       (.157, .05), (.157, .19), (.05, .194), (.038, .06)]], 5, .085)
            mesh.plate([(side*x,y,.069) for x,y in [(.05,.12),(.157,.12),(.157,.18),(.05,.186)]], 2)
    else:
        if kind == 'travel-coat':
            mesh.plate([(-.24, -.21, .044), (-.17, .15, .043), (0, .235, .05), (.17, .15, .043),
                        (.24, -.21, .044), (.07, -.15, .067), (-.065, -.16, .067)], 6, .065)
            mesh.plate([(-.17, .156, .07), (0, .09, .084), (.17, .156, .07), (.10, .208, .069),
                        (0, .168, .085), (-.10, .208, .069)], 2, .019)
        else:
            mesh.plate([(-.16, -.25, .048), (-.135, .23, .046), (.135, .23, .046),
                        (.16, -.25, .048), (.06, -.22, .066), (-.06, -.22, .066)], 7, .07)
            mesh.plate([(-.075, .214, .075), (.01, .22, .073), (.104, -.22, .075),
                        (.05, -.239, .077), (-.035, -.012, .075)], 4)
    return mesh


def palette():
    """Shared physical materials keep loose and worn garments recognisable."""
    return [material('exp_iron', (.46, .53, .58), .55), material('exp_wood', (.27, .12, .053)),
            material('exp_brass', (.70, .44, .12), .42), material('exp_jade', (.07, .52, .25)),
            material('exp_aqua', (.12, .59, .87), .14), material('exp_boot', (.32, .12, .077)),
            material('exp_coat', (.13, .34, .19)), material('exp_robe', (.39, .15, .52))]


def rigid():
    """Produce inventory and held poses as a small collection of independent roots."""
    bpy.ops.wm.read_factory_settings(use_empty=True)
    paint = palette()
    for name, create in [('dagger', blade), ('mace', mace), ('shortbow', bow), ('staff', staff), ('wand', wand)]:
        anchors = {'grip': (0, 0, 0)}
        if name == 'shortbow':
            anchors['second'] = (0, .02, .30)
        if name == 'staff':
            anchors['second'] = (0, -.25, 0)
        named_root('bow' if name == 'shortbow' else name, create(), paint, anchors)
    named_root('plain-key', key(False), paint, {})
    named_root('ornate-key', key(True), paint, {})
    for kind in ('boots', 'travel-coat', 'robe'):
        named_root(kind, folded(kind), paint, {})


def weighted():
    """Add wearable panels on the retained original MeadowHuman bind pose."""
    if Path(bpy.data.filepath).stem != 'wardrobe':
        raise ValueError('Load the original wardrobe.blend for the weighted export')
    if bpy.context.mode != 'OBJECT':
        bpy.ops.object.mode_set(mode='OBJECT')
    rig = next(obj for obj in bpy.context.scene.objects if obj.type == 'ARMATURE')
    for obj in list(bpy.context.scene.objects):
        if obj != rig:
            bpy.data.objects.remove(obj, do_unlink=True)
    mesh = Mesh()

    def boot_weights(_x, y, side):
        shin = max(0, min(1, (y - .14)/.16))
        return {f'foot.{side}': 1 - shin, f'shin.{side}': shin}

    for sign, side in ((-1, 'R'), (1, 'L')):
        mesh.garment([(.018, .103, .153, sign*.132, .054), (.10, .11, .16, sign*.131, .053),
                      (.17, .105, .113, sign*.13, .024), (.27, .114, .115, sign*.13, .014),
                      (.315, .12, .113, sign*.13, .012)], 16, 0,
                     lambda x, y: boot_weights(x, y, side))
        mesh.garment([(.258, .119, .12, sign*.13, .012), (.318, .122, .12, sign*.13, .012)], 16, 1,
                     lambda x, y: boot_weights(x, y, side))

    def cloth_weights(x, y):
        if y >= .83:
            chest = min(1, (y - .83)/.18)
            return {'chest': chest, 'pelvis': 1 - chest}
        leg = min(.55, (.83 - y)/.68) * min(1, abs(x)/.18)
        return {'pelvis': 1 - leg, 'thigh.L' if x >= 0 else 'thigh.R': leg}

    mesh.garment([(.53, .37, .255, 0, -.04), (.66, .351, .26, 0, -.031), (.90, .306, .256, 0, -.026),
                  (1.21, .375, .25, 0, -.022), (1.30, .30, .24, 0, -.022)], 20, 2, cloth_weights, True)
    mesh.garment([(1.2, .378, .26, 0, -.025), (1.31, .307, .247, 0, -.025)], 20, 3, cloth_weights, True)
    mesh.garment([(.49, .31, .238, 0, 0), (.67, .30, .235, 0, 0), (.82, .267, .208, 0, 0),
                  (1.19, .311, .221, 0, 0), (1.275, .24, .216, 0, 0)], 20, 4, cloth_weights)
    mesh.garment([(.835, .273, .217, 0, 0), (.91, .271, .218, 0, 0)], 20, 5, cloth_weights)
    materials = [material('boots_leather', (.32, .12, .077)), material('boots_brass', (.70, .44, .12), .42),
                 material('travel_coat', (.13, .34, .19)), material('travel_coat_trim', (.63, .38, .11)),
                 material('robe_violet', (.39, .15, .52)), material('robe_sash', (.12, .59, .87))]
    obj = mesh.object('Wearables', materials)
    obj.parent = rig
    modifier = obj.modifiers.new('MeadowHuman', 'ARMATURE')
    modifier.object = rig
    groups = {bone.name: obj.vertex_groups.new(name=bone.name) for bone in rig.data.bones}
    for i, entries in enumerate(mesh.weights):
        for joint, factor in entries.items():
            if factor > 0:
                groups[joint].add([i], factor, 'REPLACE')


def main():
    """Write editable, texture-free sources and binaries for the selected collection."""
    args = sys.argv[sys.argv.index('--') + 1:] if '--' in sys.argv else []
    if len(args) != 2 or args[0] not in {'rigid', 'weighted'}:
        raise ValueError('Pass rigid or weighted and an output directory')
    kind, path = args
    directory = Path(path).resolve()
    if kind == 'rigid':
        rigid()
        name = 'gear-expansion'
    else:
        weighted()
        name = 'wearables'
    bpy.context.preferences.filepaths.save_version = 0
    bpy.ops.wm.save_as_mainfile(filepath=str(directory / f'{name}.blend'), compress=True)
    bpy.ops.export_scene.gltf(filepath=str(directory / f'{name}.glb'), export_format='GLB', export_animations=False)


if __name__ == '__main__':
    main()
