"""Regression cases for the Blender authoring contract, using the real rover mesh."""
import json
import struct
import unittest

from human import MODEL, unpack, validate


class HumanExportTest(unittest.TestCase):
    def setUp(self):
        self.model = json.loads((MODEL / "rover.json").read_text())
        self.doc, data = unpack((MODEL / "rover.glb").read_bytes())
        self.binary = bytearray(data)
        self.attrs = self.doc["meshes"][0]["primitives"][0]["attributes"]
        self.skin = self.doc["skins"][0]

    def reject(self, reason):
        with self.assertRaisesRegex(ValueError, reason):
            validate(self.model, self.doc, self.binary)

    def test_bundled_human(self):
        validate(self.model, self.doc, self.binary)

    def test_short_bind_list(self):
        self.doc["accessors"][self.skin["inverseBindMatrices"]]["count"] = 1
        self.reject("bind matrix")

    def test_wrong_binding(self):
        self.skin["joints"].reverse()
        self.reject("bind matrix")

    def test_swapped_actions(self):
        self.model["clips"].update(walk="attack", attack="walk")
        self.reject("clip")

    def test_wrong_material_group(self):
        self.model["materials"]["feet"] = self.model["materials"].pop("chest")
        self.reject("Material")

    def test_variant(self):
        del self.model["detail"]
        self.reject("full")

    def test_missing_channel(self):
        self.doc["animations"][1]["channels"].pop()
        self.reject("joint channel")

    def test_curve(self):
        self.doc["animations"][0]["samplers"][0]["interpolation"] = "CUBICSPLINE"
        self.reject("LINEAR")

    def test_extra_weights(self):
        self.attrs.update(WEIGHTS_1=self.attrs["WEIGHTS_0"], JOINTS_1=self.attrs["JOINTS_0"])
        self.reject("four weights")

    def test_weight_sum(self):
        a = self.doc["accessors"][self.attrs["WEIGHTS_0"]]
        view = self.doc["bufferViews"][a["bufferView"]]
        struct.pack_into("<4f", self.binary, view["byteOffset"] + a.get("byteOffset", 0), .1, .2, .3, .1)
        self.reject("not normalized")

    def test_missing_joint(self):
        self.skin["joints"].remove(next(i for i, n in enumerate(self.doc["nodes"]) if n["name"] == "head"))
        self.reject("head")

    def test_wrong_rig(self):
        self.skin["name"] = "Hatchling"
        self.reject("MeadowHuman")

    def test_wrong_parent(self):
        next(n for n in self.doc["nodes"] if n["name"] == "hand.R")["children"].clear()
        self.reject("hierarchy")

    def test_grip(self):
        next(n for n in self.doc["nodes"] if n["name"] == "grip.R")["name"] = "old-grip"
        self.reject("anchor")

    def test_missing_action(self):
        self.model["clips"].pop("attack")
        self.reject("clip")


if __name__ == "__main__":
    unittest.main()
