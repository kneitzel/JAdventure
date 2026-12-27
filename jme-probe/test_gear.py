"""Regressions for the packaged rigid pieces and their local grip transforms."""
import json
import unittest

from gear import MODEL, unpack, validate


class GearExportTest(unittest.TestCase):
    def setUp(self):
        self.model = json.loads((MODEL / "gear.json").read_text())
        self.doc, _ = unpack((MODEL / "gear.glb").read_bytes())
        self.nodes = {node["name"]: node for node in self.doc["nodes"]}

    def reject(self, reason):
        with self.assertRaisesRegex(ValueError, reason):
            validate(self.model, self.doc)

    def test_bundled_gear(self):
        validate(self.model, self.doc)

    def test_wrong_rig(self):
        self.model["rig"] = "Hatchling"
        self.reject("MeadowHuman")

    def test_external_buffer(self):
        self.doc["buffers"][0]["uri"] = "gear.bin"
        self.reject("embedded")

    def test_missing_piece(self):
        self.doc["scenes"][0]["nodes"].pop()
        self.reject("nodes")

    def test_wrong_material(self):
        self.model["items"]["chest"]["materials"].pop()
        self.reject("Material")

    def test_swapped_mesh(self):
        self.nodes["sword_art"]["mesh"] = self.nodes["greatsword_art"]["mesh"]
        self.reject("mesh")

    def test_moved_blade(self):
        self.nodes["sword_art"]["translation"] = [0, .1, 0]
        self.reject("untransformed")

    def test_scaled_parent(self):
        self.nodes["shield"]["scale"] = [2, 2, 2]
        self.reject("untransformed")

    def test_missing_marker(self):
        self.nodes["shield_grip"]["name"] = "missing"
        self.reject("shield_grip")

    def test_same_grip(self):
        self.model["items"]["greatsword"]["anchors"]["off"] = "greatsword_grip"
        self.reject("anchor")

    def test_second_grip_too_close(self):
        self.nodes["greatsword_second"]["translation"] = [0, -.08, 0]
        self.reject("greatsword_second")


if __name__ == "__main__":
    unittest.main()
