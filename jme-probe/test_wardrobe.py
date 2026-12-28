"""Regression cases for the interchangeable human pieces in the game."""
import json
import struct
import unittest

from human import MODEL, unpack
from wardrobe import validate


class WardrobeExportTest(unittest.TestCase):
    def setUp(self):
        self.model = json.loads((MODEL / "wardrobe.json").read_text())
        self.doc, data = unpack((MODEL / "wardrobe.glb").read_bytes())
        self.binary = bytearray(data)
        self.parts = self.doc["meshes"][0]["primitives"]

    def reject(self, reason):
        with self.assertRaisesRegex(ValueError, reason):
            validate(self.model, self.doc, self.binary)

    def test_bundled_wardrobe(self):
        validate(self.model, self.doc, self.binary)

    def test_distinct_shapes_per_region(self):
        # Compare actual positions independent of colour, face order and duplicated normals.
        points = {}
        for part in self.parts:
            name = self.doc["materials"][part["material"]]["name"]
            a = self.doc["accessors"][part["attributes"]["POSITION"]]
            view = self.doc["bufferViews"][a["bufferView"]]
            start = view.get("byteOffset", 0) + a.get("byteOffset", 0)
            stride = view.get("byteStride", 12)
            points[name] = {struct.unpack_from("<3f", self.binary, start + i * stride)
                            for i in range(a["count"])}
        for region in self.model["styles"]["base"]:
            choices = [style[region] for style in self.model["styles"].values()]
            if region in self.model["armor"]:
                choices.append(self.model["armor"][region])
            shapes = {frozenset(p for k in piece for p in points[k]) for piece in choices}
            self.assertEqual(len(shapes), len(choices), region)

    def test_missing_region(self):
        del self.model["styles"]["ranger"]["head"]
        self.reject("ranger")

    def test_missing_armor(self):
        del self.model["armor"]["legs"]
        self.reject("armor")

    def test_crossed_groups(self):
        style = self.model["styles"]["base"]
        style["boots"], style["hands"] = style["hands"], style["boots"]
        self.reject("base_")

    def test_body_overlap(self):
        self.model["bodyMaterials"].extend(self.model["styles"]["knight"]["head"])
        self.reject("body")

    def test_wrong_dye_target(self):
        self.model["styles"]["ranger"]["chest"].reverse()
        self.reject("tunic")

    def test_duplicated_material(self):
        self.model["armor"]["legs"].append(self.model["armor"]["legs"][0])
        self.reject("duplicate")

    def test_unassigned_material(self):
        self.model["styles"]["knight"]["hands"].pop()
        self.reject("assignment")

    def test_repeated_primitive(self):
        self.parts.append(self.parts[0])
        self.reject("primitive")

    def test_wrong_joint_despite_normal_weights(self):
        for part in self.parts:
            if self.doc["materials"][part["material"]]["name"] == "knight_hands_fist":
                a = self.doc["accessors"][part["attributes"]["JOINTS_0"]]
                view = self.doc["bufferViews"][a["bufferView"]]
                offset = view.get("byteOffset", 0) + a.get("byteOffset", 0)
                # The root joint is valid on the rig and invalid on a glove.
                self.binary[offset:offset + 4] = bytes(4)
                break
        self.reject("knight_hands")

    def test_missing_anchor(self):
        self.model["anchors"].pop("main")
        self.reject("anchor")

    def test_missing_clip(self):
        self.doc["animations"].pop()
        self.reject("clip")

    def test_wrong_file(self):
        self.model["file"] = "rover.glb"
        self.reject("wardrobe.glb")


if __name__ == "__main__":
    unittest.main()
