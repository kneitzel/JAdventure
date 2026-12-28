"""Check the private hatchling export, its wing rig and timed mouth anchor (JADV-18)."""
import json
import math
import struct
import sys

import human

MODEL = human.ROOT.parent / "models/dragon"
# Frame intervals at 30 Hz, with both endpoints sampled.
FRAMES = {"idle": 72, "walk": 18, "run": 12, "fly": 18, "land": 12, "fire": 90}
MATERIALS = {"scales": ["lagoon", "reef", "abyss", "mint"],
             "plates": ["shell", "apricot", "coral"],
             "details": ["honey", "ivory", "ink", "plum", "rose"]}
PARENTS = {"body": None, "neck": "body", "head": "neck", "jaw": "head", "breath": "head",
           "tail": "body", "tip": "tail"}
for side in (".L", ".R"):
    PARENTS["wing" + side] = "body"
    for finger in range(4):
        PARENTS[f"ray{finger}{side}"] = "wing" + side
    for leg in ("fore", "hind"):
        PARENTS[leg + side] = "body"
        PARENTS[leg + "Shin" + side] = leg + side
        PARENTS[leg + "Paw" + side] = leg + "Shin" + side


def samples(doc, binary, index, kind, count):
    """The sampled Blender export uses tightly packed float accessors."""
    row = struct.Struct({"SCALAR": "<f", "VEC3": "<3f", "VEC4": "<4f"}[kind])
    a = doc["accessors"][index]
    view = doc["bufferViews"][a["bufferView"]]
    if (a["type"] != kind or a["count"] != count or a["componentType"] != 5126
            or a.get("normalized") or "sparse" in a or view["buffer"] != 0
            or view.get("byteStride", row.size) != row.size):
        raise ValueError(f"Unexpected animation samples in accessor {index}")
    start, offset = view.get("byteOffset", 0), a.get("byteOffset", 0)
    if (min(start, offset) < 0 or start + view["byteLength"] > len(binary)
            or offset + row.size * count > view["byteLength"]):
        raise ValueError(f"Incomplete animation in accessor {index}")
    return [row.unpack_from(binary, start + offset + i * row.size) for i in range(count)]


def check_clip(doc, binary, clip, joints):
    """Require complete linear tracks and the characteristic movement of each clip."""
    name = clip["name"]
    count = FRAMES[name] + 1
    expected = {(joint, path) for joint in joints for path in ("translation", "rotation", "scale")}
    moving = set()
    for channel in clip["channels"]:
        node, path = channel["target"]["node"], channel["target"]["path"]
        if (node, path) not in expected:
            raise ValueError(f"Duplicate or unexpected joint channel in {name}")
        expected.remove((node, path))
        sampler = clip["samplers"][channel["sampler"]]
        if sampler.get("interpolation", "LINEAR") != "LINEAR":
            raise ValueError(f"Expected LINEAR animation in {name}")
        times = samples(doc, binary, sampler["input"], "SCALAR", count)
        if any(not math.isclose(t, i / 30, abs_tol=1e-6) for i, (t,) in enumerate(times)):
            raise ValueError(f"Wrong time in {name}")
        kind = "VEC4" if path == "rotation" else "VEC3"
        values = samples(doc, binary, sampler["output"], kind, count)
        if not all(math.isfinite(x) for sample in values for x in sample):
            raise ValueError(f"Nonfinite {path} in {name}")
        if path == "rotation" and any(not math.isclose(math.hypot(*v), 1, abs_tol=1e-5) for v in values):
            raise ValueError(f"Invalid rotation in {name}")
        # A quaternion and its negative represent the same orientation.
        if path == "rotation":
            varies = any(abs(sum(x*y for x, y in zip(v, values[0]))) < .9999 for v in values)
        else:
            varies = any(math.dist(v, values[0]) > .001 for v in values)
        if varies:
            moving.add((doc["nodes"][node]["name"], path))
    if expected:
        raise ValueError(f"Missing joint channel in {name}")
    required = {("tail", "rotation")}
    if name in ("walk", "run"):
        required.update((leg + side, "rotation") for leg in ("fore", "hind") for side in (".L", ".R"))
    if name in ("fly", "land"):
        required.update({("body", "translation"), ("wing.L", "rotation"), ("wing.R", "rotation")})
    if name == "fire":
        required.update({("jaw", "rotation"), ("breath", "translation")})
    if required - moving:
        raise ValueError(f"Stationary tracks in {name}: {sorted(required - moving)}")


def validate(model, doc, binary):
    """Validate the bundled dragon independently of the human wardrobe."""
    if (model.get("id"), model.get("detail"), model.get("file")) != ("hatchling", "full", "hatchling.glb"):
        raise ValueError("Expected hatchling full model in hatchling.glb")
    if (model.get("body") != "dragon" or model.get("rig") != "MeadowDragon"
            or len(doc["skins"]) != 1 or doc["skins"][0]["name"] != "MeadowDragon"):
        raise ValueError("Expected the MeadowDragon rig")
    if len(doc["buffers"]) != 1 or "uri" in doc["buffers"][0] or doc.get("images") or doc.get("textures"):
        raise ValueError("Expected an embedded model with solid colours")
    nodes = doc["nodes"]
    joints = doc["skins"][0]["joints"]
    if any(not 0 <= i < len(nodes) for i in joints):
        raise ValueError("Unknown joint node")
    by_name = {nodes[i]["name"]: i for i in joints}
    if model.get("anchors") != {"mouth": "breath"} or "breath" not in by_name:
        raise ValueError("Missing breath anchor")
    if len(joints) != len(PARENTS) or by_name.keys() != PARENTS.keys():
        raise ValueError(f"Wrong dragon joints. Missing {PARENTS.keys() - by_name.keys()}")
    for name, parent in PARENTS.items():
        parents = [i for i in joints if by_name[name] in nodes[i].get("children", [])]
        if parents != ([by_name[parent]] if parent else []):
            raise ValueError(f"Wrong hierarchy at {name}")
    human.check_bindings(doc, binary, joints, by_name, PARENTS)
    clips = doc.get("animations", [])
    if (model.get("clips") != {state: state for state in FRAMES} or len(clips) != len(FRAMES)
            or {clip.get("name") for clip in clips} != FRAMES.keys()):
        raise ValueError("Missing or unexpected movement clip")
    for clip in clips:
        check_clip(doc, binary, clip, joints)
    instances = [(node["mesh"], node.get("skin")) for node in nodes if "mesh" in node]
    if instances != [(0, 0)] or len(doc["meshes"]) != 1:
        raise ValueError("Expected one skinned mesh")
    parts = doc["meshes"][0]["primitives"]
    materials = [doc["materials"][part["material"]]["name"] for part in parts]
    if model.get("materials") != MATERIALS or sorted(materials) != sorted(m for g in MATERIALS.values() for m in g):
        raise ValueError("Material assignments do not match the mesh")
    used = set()
    for part in parts:
        used.update(human.check_vertices(doc, binary, part["attributes"], joints))
    if used != set(joints) - {by_name["breath"]}:
        raise ValueError("Expected weights on every joint except the breath anchor")


if __name__ == "__main__":
    try:
        validate(json.loads((MODEL / "hatchling.json").read_text()),
                 *human.unpack((MODEL / "hatchling.glb").read_bytes()))
    except (ValueError, KeyError, TypeError, IndexError, struct.error, OSError) as error:
        sys.exit(f"Check hatchling export and mapping. {error}")
    print("HATCHLING_OK")
