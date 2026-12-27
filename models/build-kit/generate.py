"""Produce the original courtyard tiles and Blender-authored GLB pieces."""

import math
from pathlib import Path
import random
import struct
import zlib

import bpy


ROOT = Path(__file__).resolve().parents[2] / "protocol/src/main/resources/build-kit"
SIDE = 32


def png_chunk(tag, data):
    """Make one standard PNG chunk."""
    payload = tag + data
    return struct.pack(">I", len(data)) + payload + struct.pack(">I", zlib.crc32(payload))


def field(name, x, y, random_value):
    """Keep texture seams on a repeatable, tile-local grid."""
    if name == "earth":
        return -24 if (x + 2 * y) % 17 < 2 else random_value // 2
    if name == "gravel":
        centre_x, centre_y = x % 5 - 2, y % 6 - 2
        return random_value + (21 if centre_x * centre_x + centre_y * centre_y < 4 else -21)
    if name == "paving":
        edge = y % 8 == 0 or (x + (y // 8) * 4) % 8 == 0
        return -40 if edge else random_value // 2 + (8 if y % 8 == 1 else 0)
    if name == "rock":
        seam = (x + y // 2) % 16 == 0
        return -28 if seam else random_value + ((x + y * 2) % 9)
    if name == "mud":
        pool = (x - 12) ** 2 + (y - 19) ** 2
        return 16 if 32 < pool < 49 else random_value + (-11 if pool < 33 else 0)
    if name == "shore":
        return random_value // 2 + round(21 * math.cos(2 * math.pi * (y / SIDE + .09 * math.sin(x * math.pi / 8))))
    if name == "flagstones":
        edge = y % 16 == 0 or (x + (y // 16) * 8) % 16 == 0
        return -46 if edge else random_value // 2 + (((x + (y // 16) * 8) // 16) % 2) * 14
    if name == "planks":
        edge = y % 8 == 0 or (y % 8 == 1 and x % 18 == 2)
        return -43 if edge else random_value // 3 + (17 if (5 * y + x // 5) % 11 < 2 else 0)
    raise ValueError(f"Unknown tile: {name}")


def tiles():
    """Write opaque 32 px tiles from original geometric patterns."""
    folder = ROOT / "ground"
    folder.mkdir(parents=True, exist_ok=True)
    colors = {
        "earth": (130, 97, 73), "gravel": (197, 185, 155), "paving": (164, 137, 114),
        "rock": (119, 126, 137), "mud": (80, 59, 55), "shore": (165, 156, 120),
        "flagstones": (144, 154, 140), "planks": (128, 85, 54),
    }
    for name, rgb in colors.items():
        noise = random.Random(name)
        pixels = bytearray()
        for y in range(SIDE):
            pixels.append(0)
            for x in range(SIDE):
                light = field(name, x, y, noise.randint(-12, 12))
                pixels.extend(min(255, max(0, channel + light)) for channel in rgb)
        header = struct.pack(">IIBBBBB", SIDE, SIDE, 8, 2, 0, 0, 0)
        data = (b"\x89PNG\r\n\x1a\n" + png_chunk(b"IHDR", header)
                + png_chunk(b"IDAT", zlib.compress(pixels, 9)) + png_chunk(b"IEND", b""))
        (folder / f"{name}.png").write_bytes(data)


def material(name, color, metallic=0.0, luminous=False):
    """Create one original material with no external image or library."""
    mat = bpy.data.materials.new(name)
    mat.diffuse_color = (*color, 1)
    mat.use_nodes = True
    shader = mat.node_tree.nodes.get("Principled BSDF")
    shader.inputs["Base Color"].default_value = (*color, 1)
    shader.inputs["Roughness"].default_value = .79
    shader.inputs["Metallic"].default_value = metallic
    if luminous:
        shader.inputs["Emission Color"].default_value = (*color, 1)
        shader.inputs["Emission Strength"].default_value = 1.4
    return mat


def style():
    """The courtyard's sandstone, timber and ornamental metal materials."""
    return {
        "mortar": material("Mortar", (.23, .19, .16)),
        "stone": [material(f"Sandstone {i + 1}", color) for i, color in enumerate((
            (.49, .39, .29), (.57, .46, .33), (.43, .35, .29), (.62, .53, .42)))],
        "wood": material("Weathered oak", (.24, .12, .053)),
        "iron": material("Worked iron", (.09, .12, .14), .68),
        "brass": material("Brass trim", (.57, .31, .088), .5),
        "cloth": material("Russet cloth", (.36, .054, .061)),
        "gold": material("Ochre embroidery", (.69, .38, .11)),
        "flame": material("Torch flame", (1, .32, .04), luminous=True),
    }


def box(name, x, front, bottom, width, thickness, height, paint, quarter=False):
    """Build a centred component. Blender Y points away from the exported +Z front."""
    position = (front, x, bottom + height / 2) if quarter else (x, -front, bottom + height / 2)
    dimensions = (thickness, width, height) if quarter else (width, thickness, height)
    bpy.ops.mesh.primitive_cube_add(size=1, location=position)
    piece = bpy.context.object
    piece.name = name
    piece.dimensions = dimensions
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
    piece.data.materials.append(paint)
    return piece


def wall(colors, left=-.5, width=1., quarter=False):
    """One stone run with alternating staggered courses."""
    mid = left + width / 2
    box("Mortar field", mid, 0, 0, width - .023, .16, 2.26, colors["mortar"], quarter)
    for row in range(7):
        fractions = (0, .38, .78, 1) if row % 2 else (0, .27, .61, 1)
        for i, (start, end) in enumerate(zip(fractions, fractions[1:])):
            size = (end - start) * width
            box("Masonry", left + (start + end) * width / 2, 0, .08 + row * .31, size - .018, .19,
                .292, colors["stone"][(i + 2 * row) % 4], quarter)
    box("Base course", mid, 0, 0, width, .235, .09, colors["stone"][0], quarter)
    box("Coping", mid, 0, 2.24, width, .25, .085, colors["stone"][3], quarter)


def corner(colors):
    """Two half-length runs meet at the model origin."""
    wall(colors, -.5, .5)
    wall(colors, 0, .5, quarter=True)
    box("Corner pier", 0, 0, 0, .23, .23, 2.32, colors["stone"][2])


def opening(colors, frame=False):
    """Build a portal with thin jambs and a lintel above the game-height opening."""
    stone = colors["wood"] if frame else colors["stone"][0]
    for x in (-.475, .475):
        box("Jamb", x, 0, 0, .062, .19, 2.18, stone)
        if not frame:
            for row in range(6):
                box("Jamb quoin", x, 0, .042 + row * .345, .083, .215, .315, colors["stone"][row % 4])
    box("Lintel", 0, 0, 2.15, 1, .24, .17, stone)


def door(colors):
    """A closed leaf. Its presence does not define whether an edge blocks."""
    for i in range(5):
        box("Oak board", (i - 2) * .172, 0, .02, .167, .083, 2.09, colors["wood"])
    for z in (.35, 1.7):
        box("Iron band", 0, .051, z, .85, .025, .078, colors["iron"])
        for x in (-.36, -.16, .04, .24):
            box("Band pin", x, .068, z + .02, .027, .015, .027, colors["brass"])
    box("Latch", .3, .075, 1.05, .13, .045, .05, colors["brass"])


def banner(colors):
    """A tapered cloth pennant with an original geometric embroidered pattern."""
    mesh = bpy.data.meshes.new("Pennant")
    mesh.from_pydata([(-.27, -.19, 2.06), (-.27, -.2, 1.27), (0, -.223, 1.07),
                      (.27, -.2, 1.27), (.27, -.19, 2.06)], [], [(0, 1, 2, 3, 4)])
    obj = bpy.data.objects.new("Pennant", mesh)
    bpy.context.collection.objects.link(obj)
    obj.data.materials.append(colors["cloth"])
    for x in (-.23, .23):
        box("Embroidered edging", x, .204, 1.29, .022, .012, .74, colors["gold"])
    diamond = box("Emblem", 0, .215, 1.63, .16, .012, .16, colors["gold"])
    diamond.rotation_euler.y = math.pi / 4
    box("Hanging rod", 0, .18, 2.059, .66, .037, .04, colors["brass"])


def torch(colors):
    """Simple brass bracket and an angular flame for the courtyard."""
    box("Back plate", 0, .133, 1.08, .14, .027, .34, colors["brass"])
    box("Bracket arm", 0, .23, 1.16, .07, .19, .063, colors["iron"])
    box("Torch haft", 0, .313, 1.14, .078, .078, .35, colors["wood"])
    bpy.ops.mesh.primitive_cone_add(vertices=6, radius1=.086, radius2=.119, depth=.12,
                                   location=(0, -.313, 1.48))
    bpy.context.object.data.materials.append(colors["brass"])
    bpy.ops.mesh.primitive_cone_add(vertices=5, radius1=.09, depth=.27, location=(0, -.313, 1.65))
    bpy.context.object.rotation_euler.y = -.22
    bpy.context.object.data.materials.append(colors["flame"])


def niche(colors):
    """Recess-like frame with its own darker back."""
    box("Niche back", 0, .112, .96, .41, .02, .72, colors["mortar"])
    for x in (-.222, .222):
        box("Niche jamb", x, .154, .92, .075, .113, .76, colors["stone"][1])
    for z in (.89, 1.67):
        box("Niche sill", 0, .154, z, .56, .123, .072, colors["stone"][3])


def reset():
    """Clear generated data without reading anything beyond this script."""
    bpy.ops.object.select_all(action="SELECT")
    bpy.ops.object.delete(use_global=False)
    for datablocks in (bpy.data.meshes, bpy.data.materials):
        for data in tuple(datablocks):
            if data.users == 0:
                datablocks.remove(data)


def pieces():
    """Produce self-contained edge and ornament models with a common floor pivot."""
    folder = ROOT / "pieces"
    folder.mkdir(parents=True, exist_ok=True)
    builders = {
        "straight-wall": wall, "wall-corner": corner, "passage": opening,
        "doorframe": lambda colors: opening(colors, True), "door": door,
        "banner": banner, "torch-holder": torch, "niche": niche,
    }
    for name, build in builders.items():
        reset()
        build(style())
        bpy.ops.export_scene.gltf(
            filepath=str(folder / f"{name}.glb"), export_format="GLB",
            export_cameras=False, export_lights=False, export_animations=False)


tiles()
pieces()
