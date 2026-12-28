"""Check the restricted Blender export used by the human preview (JADV-18)."""
import json
import math
import struct
import subprocess
import sys

import check

ROOT = check.ROOT
MODEL = ROOT.parent / "models/human"
# The skeleton contract is independent of the artist's assignment file.
PARENTS = {"pelvis": None, "chest": "pelvis", "head": "chest"}
for side in (".L", ".R"):
    for chain in (("chest", "arm", "forearm", "hand", "grip"), ("pelvis", "thigh", "shin", "foot")):
        parent = chain[0]
        for joint in chain[1:]:
            PARENTS[joint + side] = parent
            parent = joint + side


def unpack(data):
    """Read exactly one JSON and one binary chunk from a GLB 2.0 file."""
    magic, version, length, size, kind = struct.unpack_from("<4sIII4s", data)
    if (magic, version, length, kind) != (b"glTF", 2, len(data), b"JSON"):
        raise ValueError("Invalid GLB 2.0 header")
    size_bin, kind_bin = struct.unpack_from("<I4s", data, 20 + size)
    if kind_bin != b"BIN\0" or size + 28 + size_bin != len(data):
        raise ValueError("Missing or incomplete binary chunk")
    return json.loads(data[20:20 + size]), data[28 + size:]


def vectors(doc, binary, index, weights):
    """Only accept dense four-component vectors from the bundled binary buffer."""
    a = doc["accessors"][index]
    view = doc["bufferViews"][a["bufferView"]]
    code = ({5126: "f"} if weights else {5121: "B", 5123: "H"}).get(a["componentType"])
    if (not code or a["type"] != "VEC4" or "sparse" in a or view["buffer"] != 0
            or a.get("normalized") or a["count"] < 1):
        raise ValueError(f"Unsupported joint or weight accessor {index}")
    fmt = struct.Struct("<4" + code)
    stride = view.get("byteStride", fmt.size)
    start = view.get("byteOffset", 0)
    offset = a.get("byteOffset", 0)
    if (min(start, offset) < 0 or stride < fmt.size or start + view["byteLength"] > len(binary)
            or offset + (a["count"] - 1) * stride + fmt.size > view["byteLength"]):
        raise ValueError(f"Truncated joint or weight accessor {index}")
    for i in range(a["count"]):
        yield fmt.unpack_from(binary, start + offset + i * stride)


def check_vertices(doc, binary, attrs, joints):
    """Reject invalid references, non-unit sums and excess influences before the loader."""
    if any(k.startswith(("WEIGHTS_", "JOINTS_")) and k not in ("WEIGHTS_0", "JOINTS_0") for k in attrs):
        raise ValueError("Only four weights per vertex are supported. Remove extra influence sets.")
    count = doc["accessors"][attrs["POSITION"]]["count"]
    for field in ("WEIGHTS_0", "JOINTS_0"):
        if field not in attrs or doc["accessors"][attrs[field]]["count"] != count:
            raise ValueError(f"Missing or incomplete {field}")
    ids = vectors(doc, binary, attrs["JOINTS_0"], False)
    weights = vectors(doc, binary, attrs["WEIGHTS_0"], True)
    used = set()
    for vertex, (bones, values) in enumerate(zip(ids, weights, strict=True)):
        if max(bones) >= len(joints):
            raise ValueError(f"Unknown joint at vertex {vertex}")
        if not all(0 <= v <= 1 for v in values) or not math.isclose(sum(values), 1, abs_tol=1e-5):
            raise ValueError(f"Weights not normalized at vertex {vertex}")
        used.update(joints[i] for i, weight in zip(bones, values) if weight > 0)
    return used


def bind_pose(node):
    """Build the node's local rest transform. The exporter uses TRS, not matrix nodes."""
    if "matrix" in node:
        raise ValueError("Expected separate translation, rotation and scale")
    x, y, z, w = node.get("rotation", [0, 0, 0, 1])
    scale = node.get("scale", [1, 1, 1])
    shift = node.get("translation", [0, 0, 0])
    rows = ((1-2*(y*y+z*z), 2*(x*y-z*w), 2*(x*z+y*w)),
            (2*(x*y+z*w), 1-2*(x*x+z*z), 2*(y*z-x*w)),
            (2*(x*z-y*w), 2*(y*z+x*w), 1-2*(x*x+y*y)))
    return [[v * scale[j] for j, v in enumerate(row)] + [shift[i]]
            for i, row in enumerate(rows)] + [[0, 0, 0, 1]]


def check_bindings(doc, binary, joints, by_name, parents=PARENTS):
    """A local bind transform times its inverse global bind must equal the parent's inverse."""
    index = doc["skins"][0].get("inverseBindMatrices", -1)
    if not 0 <= index < len(doc["accessors"]):
        raise ValueError("Missing inverse bind matrices")
    a = doc["accessors"][index]
    if (a["type"] != "MAT4" or a["count"] != len(joints) or a["componentType"] != 5126
            or a.get("normalized") or "sparse" in a):
        raise ValueError("Expected one float inverse bind matrix per joint")
    view = doc["bufferViews"][a["bufferView"]]
    start, offset = view.get("byteOffset", 0), a.get("byteOffset", 0)
    if (view["buffer"] != 0 or min(start, offset) < 0 or view.get("byteStride", 64) != 64
            or start + view["byteLength"] > len(binary) or offset + 64 * len(joints) > view["byteLength"]):
        raise ValueError("Invalid inverse bind matrix buffer")
    inverse = {j: struct.unpack_from("<16f", binary, start + offset + 64*i) for i, j in enumerate(joints)}
    identity = [int(i % 5 == 0) for i in range(16)]
    for name, parent in parents.items():
        joint = by_name[name]
        rows = bind_pose(doc["nodes"][joint])
        expected = inverse[by_name[parent]] if parent else identity
        for i, value in enumerate(expected):
            column = 4 * (i // 4)
            actual = sum(v * inverse[joint][column+k] for k, v in enumerate(rows[i % 4]))
            if not math.isclose(value, actual, abs_tol=1e-5):
                raise ValueError(f"Incompatible inverse bind matrix at {name}")


def validate_rig(model, doc, binary):
    """Check the shared rig and return the effective joint names for each primitive."""
    if (model["body"] != "human" or model["rig"] != "MeadowHuman" or len(doc["skins"]) != 1
            or doc["skins"][0]["name"] != model["rig"]):
        raise ValueError("Expected the MeadowHuman rig")
    if len(doc["buffers"]) != 1 or "uri" in doc["buffers"][0] or doc.get("images"):
        raise ValueError("Expected an embedded model with solid colours")
    joints = doc["skins"][0]["joints"]
    if any(not 0 <= i < len(doc["nodes"]) for i in joints):
        raise ValueError("Missing joint node")
    nodes = doc["nodes"]
    by_name = {nodes[i].get("name"): i for i in joints}
    if model.get("anchors") != {"main": "grip.R", "off": "grip.L"} or not set(model["anchors"].values()) <= by_name.keys():
        raise ValueError("Missing grip anchor on the human rig")
    if len(joints) != len(PARENTS) or by_name.keys() != PARENTS.keys():
        raise ValueError(f"Wrong joint set. Missing {PARENTS.keys() - by_name.keys()}")
    for joint, parent in PARENTS.items():
        parents = [i for i in joints if by_name[joint] in nodes[i].get("children", [])]
        if parents != ([by_name[parent]] if parent else []):
            raise ValueError(f"Wrong rig hierarchy at {joint}")
    check_bindings(doc, binary, joints, by_name)
    clips = model.get("clips", {})
    if (set(clips) != {"idle", "walk", "run", "attack", "block"}
            or len(doc.get("animations", [])) != 5 or any(k != v for k, v in clips.items())
            or set(clips.values()) != {c.get("name") for c in doc["animations"]}):
        raise ValueError("Missing or unexpected movement clip")
    for clip in doc["animations"]:
        expected = {(i, path) for i in joints for path in ("translation", "rotation", "scale")}
        targets = {(c["target"]["node"], c["target"]["path"]) for c in clip["channels"]}
        if targets != expected or len(clip["channels"]) != len(expected):
            raise ValueError(f"Missing, duplicate or unexpected joint channel in {clip['name']}")
        for channel in clip["channels"]:
            if clip["samplers"][channel["sampler"]].get("interpolation", "LINEAR") != "LINEAR":
                raise ValueError(f"Expected LINEAR animation in {clip['name']}")
    instances = [(n["mesh"], n.get("skin")) for n in nodes if "mesh" in n]
    if instances != [(0, 0)] or len(doc["meshes"]) != 1:
        raise ValueError("Expected one skinned mesh")
    return [{nodes[i]["name"] for i in check_vertices(doc, binary, part["attributes"], joints)}
            for part in doc["meshes"][0]["primitives"]]


def validate(model, doc, binary):
    """Validate the one human rig, its mapped actions and the actual skinned primitives."""
    if (model.get("id"), model.get("detail"), model.get("file")) != ("rover", "full", "rover.glb"):
        raise ValueError("Expected rover full model in rover.glb")
    validate_rig(model, doc, binary)
    parts = doc["meshes"][0]["primitives"]
    materials = {doc["materials"][p["material"]]["name"] for p in parts}
    groups = {"chest": {"tunic", "scarf", "gold"}, "leathers": {"leather", "glove", "sole"},
              "trousers": {"pants"}, "sleeve": {"linen"}, "body": {"skin", "shadow", "eyes", "hair", "fringe"}}
    assigned = model.get("materials", {})
    if (groups.keys() != assigned.keys() or any(sorted(assigned[k]) != sorted(g) for k, g in groups.items())
            or materials != set.union(*groups.values())):
        raise ValueError("Material assignments do not match the mesh")


def preview():
    """Only pass the reviewed project model to the private jME runtime."""
    model = json.loads((MODEL / "rover.json").read_text())
    validate(model, *unpack((MODEL / "rover.glb").read_bytes()))
    libs = check.build()
    args = check.jvm(libs, check.TARGET)
    clips = [model["clips"][state] for state in ("walk", "idle", "run", "attack", "block")]
    result = subprocess.run([*args, "org.jadv.probe.HumanProbe", MODEL, *clips],
                            cwd=check.TARGET, timeout=45, check=True, stdout=subprocess.PIPE,
                            text=True, errors="replace")
    print(result.stdout)
    if "HUMAN_OK" not in result.stdout.splitlines():
        sys.exit("Preview closed before both motions were checked")


if __name__ == "__main__":
    try:
        preview()
    except (ValueError, KeyError, TypeError, IndexError, struct.error, OSError) as error:
        sys.exit(f"Cannot preview rover. Check model and assignment. {error}")
