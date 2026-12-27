"""Regression cases for the weighted hatchling export, without a display or Blender."""
import json
import struct
import unittest

from dragon import MODEL, validate
from human import unpack


class DragonExportTest(unittest.TestCase):
    def setUp(self):
        self.model = json.loads((MODEL / "hatchling.json").read_text())
        self.doc, data = unpack((MODEL / "hatchling.glb").read_bytes())
        self.binary = bytearray(data)
        self.skin = self.doc["skins"][0]
        self.attrs = self.doc["meshes"][0]["primitives"][0]["attributes"]
        self.clips = {a["name"]: a for a in self.doc["animations"]}
        self.nodes = {node["name"]: i for i, node in enumerate(self.doc["nodes"])}

    def offset(self, index):
        a = self.doc["accessors"][index]
        view = self.doc["bufferViews"][a["bufferView"]]
        return view.get("byteOffset", 0) + a.get("byteOffset", 0)

    def reject(self, reason):
        with self.assertRaisesRegex(ValueError, reason):
            validate(self.model, self.doc, self.binary)

    def test_bundled_hatchling(self):
        validate(self.model, self.doc, self.binary)

    def test_human_rig(self):
        self.skin["name"] = "MeadowHuman"
        self.reject("MeadowDragon")

    def test_missing_finger(self):
        self.skin["joints"].remove(self.nodes["ray2.L"])
        self.reject("ray2.L")

    def test_wrong_binding(self):
        self.skin["joints"].reverse()
        self.reject("bind matrix")

    def test_wrong_mouth(self):
        self.model["anchors"]["mouth"] = "jaw"
        self.reject("anchor")

    def test_detached_anchor(self):
        self.doc["nodes"][self.nodes["head"]]["children"].remove(self.nodes["breath"])
        self.reject("hierarchy at breath")

    def test_wrong_material(self):
        self.model["materials"]["plates"].remove("shell")
        self.reject("Material")

    def test_external_image(self):
        self.doc["images"] = [{"uri": "image.png"}]
        self.reject("solid colours")

    def test_extra_weights(self):
        self.attrs["WEIGHTS_1"] = self.attrs["WEIGHTS_0"]
        self.reject("four weights")

    def test_weight_sum(self):
        struct.pack_into("<4f", self.binary, self.offset(self.attrs["WEIGHTS_0"]), .1, .2, .3, .1)
        self.reject("not normalized")

    def test_missing_landing(self):
        self.doc["animations"].remove(self.clips["land"])
        self.reject("clip")

    def test_swapped_actions(self):
        self.model["clips"].update(fly="fire", fire="fly")
        self.reject("clip")

    def test_missing_channel(self):
        self.clips["walk"]["channels"].pop()
        self.reject("channel in walk")

    def test_stepped_motion(self):
        self.clips["fly"]["samplers"][0]["interpolation"] = "STEP"
        self.reject("LINEAR")

    def test_wrong_fire_duration(self):
        times = self.clips["fire"]["samplers"][0]["input"]
        struct.pack_into("<f", self.binary, self.offset(times) + 90 * 4, 3.1)
        self.reject("time in fire")

    def test_stationary_anchor(self):
        fire = self.clips["fire"]
        target = {"node": self.nodes["breath"], "path": "translation"}
        channel = next(c for c in fire["channels"] if c["target"] == target)
        offset = self.offset(fire["samplers"][channel["sampler"]]["output"])
        self.binary[offset:offset + 91 * 12] = self.binary[offset:offset + 12] * 91
        self.reject("Stationary.*breath")


if __name__ == "__main__":
    unittest.main()
