"""Check the five rigid item roots and grab points of the reviewed Blender export."""
import json
import math
import struct
import sys

from human import MODEL, unpack

ANCHORS = {
    "sword": {"main": "sword_grip"},
    "greatsword": {"main": "greatsword_grip", "off": "greatsword_second"},
    "shield": {"off": "shield_grip"},
    "chest": {},
    "legs": {},
}


def validate(model, doc):
    """Check assignments against the scene tree before the private game preview."""
    if (model.get("id"), model.get("file"), model.get("body"), model.get("detail"), model.get("rig")) != (
            "gear", "gear.glb", "human", "full", "MeadowHuman"):
        raise ValueError("Expected gear.glb for MeadowHuman")
    if (len(doc["buffers"]) != 1 or "uri" in doc["buffers"][0]
            or any(doc.get(field) for field in ("animations", "skins", "images", "extensionsUsed"))):
        raise ValueError("Expected embedded rigid meshes with solid colours")
    if (model["items"].keys() != ANCHORS.keys() or len(doc["meshes"]) != len(ANCHORS)
            or len(doc["scenes"]) != 1 or doc["scene"] != 0):
        raise ValueError("Expected one scene with five items")

    nodes = doc["nodes"]

    def group(indices, names):
        if (len(indices) != len(names) or any(not 0 <= i < len(nodes) for i in indices)
                or {nodes[i]["name"] for i in indices} != set(names)):
            raise ValueError(f"Expected exactly these nodes: {sorted(names)}")
        return {nodes[i]["name"]: nodes[i] for i in indices}

    roots = group(doc["scenes"][0]["nodes"], ANCHORS)
    if len(nodes) != sum(2 + len(grips) for grips in ANCHORS.values()):
        raise ValueError("Unexpected node count")
    for name, anchors in ANCHORS.items():
        item = model["items"][name]
        if item["node"] != name or item["anchors"] != anchors:
            raise ValueError(f"Wrong item or anchor mapping for {name}")
        root = roots[name]
        if root.keys() != {"name", "children"}:
            raise ValueError(f"Expected an untransformed parent for {name}")
        art_name = name + "_art"
        children = group(root["children"], [art_name, *anchors.values()])
        for marker in anchors.values():
            child = children[marker]
            expected = (0, -.16 if marker == "greatsword_second" else 0, 0)
            if (child.keys() - {"name", "translation"}
                    or not math.dist(expected, child.get("translation", (0, 0, 0))) < 1e-6):
                raise ValueError(f"Invalid grab point {marker}")
        art = children[art_name]
        if art.keys() != {"name", "mesh"} or not 0 <= art["mesh"] < len(doc["meshes"]):
            raise ValueError(f"Expected an untransformed mesh for {name}")
        mesh = doc["meshes"][art["mesh"]]
        if mesh["name"] != name + "_mesh" or not mesh["primitives"]:
            raise ValueError(f"Missing or mismatched mesh for {name}")
        indices = [p["material"] for p in mesh["primitives"]]
        if (any(not 0 <= i < len(doc["materials"]) for i in indices)
                or sorted(doc["materials"][i]["name"] for i in indices) != sorted(item["materials"])):
            raise ValueError(f"Material assignments do not match {name}")


if __name__ == "__main__":
    try:
        model = json.loads((MODEL / "gear.json").read_text())
        doc, _ = unpack((MODEL / "gear.glb").read_bytes())
        validate(model, doc)
        print("GEAR_OK")
    except (ValueError, KeyError, TypeError, IndexError, struct.error, OSError) as error:
        sys.exit(f"Check gear.glb and gear.json. {error}")
