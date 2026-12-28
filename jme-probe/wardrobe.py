"""Check the game wardrobe against the human rig and the removable regions (JADV-18/19)."""
import json
import struct
import sys

from human import MODEL, unpack, validate_rig


def both(*bones):
    return {bone + side for bone in bones for side in (".L", ".R")}


# A glove weighted to a foot is a valid skin but breaks a mixed outfit.
JOINTS = {
    "body": {"head", "chest"},
    "boots": both("foot", "shin"),
    "legs": both("thigh", "shin") | {"pelvis"},
    "chest": {"pelvis", "chest"},
    "shoulders": both("arm", "forearm"),
    "arms": both("forearm"),
    "hands": both("hand"),
    "head": {"head"},
}


def groups(model):
    """Map one material list per interchangeable region, plus the permanent face and neck."""
    yield "body_", "body", model.get("bodyMaterials")
    styles = model.get("styles", {})
    if styles.keys() != {"base", "ranger", "knight"}:
        raise ValueError("Expected base, ranger and knight styles")
    for style, pieces in [*styles.items(), ("armor", model.get("armor", {}))]:
        required = {"chest", "legs"} if style == "armor" else JOINTS.keys() - {"body"}
        if pieces.keys() != required:
            raise ValueError(f"Incorrect regions for {style}")
        for region, materials in pieces.items():
            yield f"{style}_{region}_", region, materials


def validate(model, doc, binary):
    """Each named primitive must have exactly one owner and move with its region."""
    name = model.get("id")
    if name not in {"wardrobe", "human-female", "orc-male", "orc-female"}:
        raise ValueError("Expected a reviewed wardrobe model ID")
    filename = f"{name}.glb"
    if (model.get("detail"), model.get("file")) != ("full", filename):
        raise ValueError(f"Expected full wardrobe detail and file {filename}")
    joints = validate_rig(model, doc, binary)
    names = [material["name"] for material in doc["materials"]]
    parts = doc["meshes"][0]["primitives"]
    if (len(names) != len(set(names))
            or sorted(part["material"] for part in parts) != list(range(len(names)))):
        raise ValueError("Expected one primitive per unique material")
    available = {names[part["material"]]: used for part, used in zip(parts, joints, strict=True)}
    for prefix, region, materials in groups(model):
        if not isinstance(materials, list) or not materials:
            raise ValueError(f"Missing material list for {prefix}")
        if region == "chest" and materials[0] != prefix + "tunic":
            raise ValueError(f"Expected {prefix}tunic first")
        used = set()
        for name in materials:
            if not isinstance(name, str) or not name.startswith(prefix) or name == prefix:
                raise ValueError(f"Expected {prefix} material")
            if name not in available:
                raise ValueError(f"Unknown or duplicate assignment for {name}")
            used.update(available.pop(name))
        if used != JOINTS[region]:
            raise ValueError(f"Incompatible joint weights for {prefix}")
    if available:
        raise ValueError(f"Missing assignment for {sorted(available)}")


if __name__ == "__main__":
    try:
        validate(json.loads((MODEL / "wardrobe.json").read_text()),
                 *unpack((MODEL / "wardrobe.glb").read_bytes()))
    except (ValueError, KeyError, TypeError, IndexError, AttributeError, struct.error, OSError) as error:
        sys.exit(f"Cannot use wardrobe. Check model and assignment. {error}")
    print("WARDROBE_OK")
