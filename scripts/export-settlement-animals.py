"""Model and export JAdventure's original settlement wildlife with Blender.

Run with Blender in background mode. The script starts from an empty scene for each
animal and takes all geometry, materials and timing from the definitions below.
"""
from pathlib import Path
import json
import math
import sys

import bpy
from mathutils import Vector


PROJECT = Path(__file__).resolve().parents[1]
ASSETS = PROJECT / "content" / "JAdventure" / "Assets"
EDITABLE = ASSETS / "Sources" / "Animals"
RUNTIME = ASSETS / "Animals"
DESCRIPTORS = PROJECT / "models" / "animals"
FPS = 30
ATTACK_CONTACT = .5625
CLIPS = {
    "idle": (37, [0, .25, .5, .75, 1]),
    "walk": (25, [0, .25, .5, .75, 1]),
    "run": (13, [0, .25, .5, .75, 1]),
    "attack": (17, [0, .25, ATTACK_CONTACT, .75, 1]),
    "hit": (10, [0, .24, .60, 1]),
    "death": (23, [0, .25, .55, .82, 1]),
    "dead": (3, [0, 1]),
}
ANIMALS = {
    "hare": {
        "scale": 1.0, "body": (0.18, 0.26, 0.17), "head": (0.12, 0.13, 0.11),
        "chest": 0.27, "neck_y": 0.17, "head_z": 0.38, "front_y": 0.15,
        "back_y": -0.19, "hip_x": 0.125, "hip_z": 0.20, "leg": 0.041,
        "tail": 0.11, "ear_height": 0.29, "ear_width": 0.043,
        "pal": ("9a7761", "ded0a7", "705043", "cb8a81", "302a2a", "171719"),
    },
    "rat": {
        "scale": 1.0, "body": (0.125, 0.25, 0.115), "head": (0.091, 0.12, 0.085),
        "chest": 0.17, "neck_y": 0.19, "head_z": 0.19, "front_y": 0.16,
        "back_y": -0.18, "hip_x": 0.085, "hip_z": 0.135, "leg": 0.026,
        "tail": 0.42, "ear_height": 0.086, "ear_width": 0.043,
        "pal": ("61576a", "ad9e98", "44394c", "b98481", "342130", "17181d"),
    },
    "wolf": {
        "scale": 1.0, "body": (0.19, 0.38, 0.20), "head": (0.14, 0.185, 0.135),
        "chest": 0.48, "neck_y": 0.32, "head_z": 0.65, "front_y": 0.25,
        "back_y": -0.26, "hip_x": 0.142, "hip_z": 0.40, "leg": 0.048,
        "tail": 0.37, "ear_height": 0.145, "ear_width": 0.059,
        "pal": ("657080", "c6c6b7", "424e55", "987e7b", "d5a159", "161d26"),
    },
    "alpha": {
        "scale": 1.24, "body": (0.21, 0.39, 0.22), "head": (0.152, 0.185, 0.14),
        "chest": 0.49, "neck_y": 0.32, "head_z": 0.66, "front_y": 0.25,
        "back_y": -0.26, "hip_x": 0.152, "hip_z": 0.41, "leg": 0.052,
        "tail": 0.39, "ear_height": 0.155, "ear_width": 0.068,
        "pal": ("353d49", "dddfd7", "586671", "8e6770", "e1b46a", "101622"),
    },
}


def material(name, hex_colour):
    rgb = [int(hex_colour[i:i+2], 16) / 255 for i in (0, 2, 4)]
    linear = tuple(value / 12.92 if value < .04045 else ((value + .055) / 1.055) ** 2.4
                   for value in rgb)
    result = bpy.data.materials.new(name)
    result.diffuse_color = (*linear, 1)
    result.use_nodes = True
    shader = result.node_tree.nodes.get("Principled BSDF")
    shader.inputs["Base Color"].default_value = (*linear, 1)
    shader.inputs["Roughness"].default_value = .86
    return result


class Animal:
    def __init__(self, species, measures):
        self.species = species
        self.scale = measures["scale"]
        self.data = measures
        self.canine = species in ("wolf", "alpha")
        self.materials = {key: material(key, colour) for key, colour in zip(
            ("fur", "underside", "markings", "inner", "iris", "nose"), measures["pal"])}
        self.skeleton = "Settlement_" + species
        armature = bpy.data.armatures.new(self.skeleton)
        self.rig = bpy.data.objects.new(self.skeleton, armature)
        bpy.context.collection.objects.link(self.rig)
        bpy.context.view_layer.objects.active = self.rig
        self.rig.select_set(True)
        self.rig.show_in_front = True
        self.legs = []

    def vector(self, xyz):
        return Vector(xyz) * self.scale

    def bone(self, name, head, tail, parent=None):
        bone = self.rig.data.edit_bones.new(name)
        bone.head, bone.tail = self.vector(head), self.vector(tail)
        if parent:
            bone.parent = self.rig.data.edit_bones[parent]
        return bone

    def skeleton_parts(self):
        m = self.data
        bpy.ops.object.mode_set(mode="EDIT")
        self.bone("root", (0,0,0), (0,0,.18))
        self.bone("torso", (0,0,m["chest"]), (0,.18,m["chest"]), "root")
        self.bone("head", (0,m["neck_y"]-.06,m["head_z"]-.06),
                  (0,m["neck_y"]+.16,m["head_z"]-.06), "torso")
        for side, sign in (("l",-1), ("r",1)):
            for pair, y in (("front",m["front_y"]), ("back",m["back_y"])):
                key = pair + "_" + side
                x = sign*m["hip_x"]
                top = (x,y,m["hip_z"])
                joint = (x,y-(.07 if pair=="back" else .02),m["hip_z"]*.48)
                paw = (x,y+.035,m["leg"]*.66)
                self.bone(key, top, joint, "torso")
                self.bone(key+"_lower", joint, paw, key)
                self.legs.append((key, top, joint, paw))
            x = sign*(.09 if self.canine else .064)
            y = m["neck_y"]-.035
            z = m["head_z"]+m["head"][2]*.67
            self.bone("ear_"+side, (x,y,z), (x+sign*.026,y-.018,z+m["ear_height"]), "head")
        ty = -m["body"][1]*.83
        tz = m["chest"]+(.036 if self.canine else 0)
        points = [(0,ty,tz), (0,ty-m["tail"]*.48,max(.065,tz-.07)),
                  (0,ty-m["tail"],max(.031,tz-.11))]
        self.bone("tail", points[0], points[1], "torso")
        self.bone("tail_end", points[1], points[2], "tail")
        bpy.ops.object.mode_set(mode="OBJECT")

    def ellipse(self, name, centre, axes, skin, bone, direction=None, smooth=False):
        bpy.ops.mesh.primitive_ico_sphere_add(subdivisions=2, radius=1, location=self.vector(centre))
        part = bpy.context.object
        part.name = name
        part.scale = self.vector(axes)
        if direction is not None:
            part.rotation_euler = Vector(direction).to_track_quat("Z", "Y").to_euler()
        bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
        part.data.materials.append(self.materials[skin])
        for polygon in part.data.polygons:
            polygon.use_smooth = smooth
        weights = part.vertex_groups.new(name=bone)
        weights.add(list(range(len(part.data.vertices))), 1, "REPLACE")
        deform = part.modifiers.new("Wildlife skin", "ARMATURE")
        deform.object = self.rig
        part.parent = self.rig

    def segment(self, name, start, end, width, second, skin, bone):
        start, end = Vector(start), Vector(end)
        centre = (start + end) / 2
        self.ellipse(name, centre, (width, second, (end-start).length*.65), skin, bone, end-start)

    def geometry(self):
        m = self.data
        chest, y, z = (m[k] for k in ("chest","neck_y","head_z"))
        body_x, body_y, body_z = m["body"]
        hx, hy, hz = m["head"]
        self.ellipse("Back", (0,-.055,chest), m["body"], "fur", "torso", smooth=True)
        self.ellipse("Chest", (0,.14,chest+.025), (body_x*.91,body_y*.55,body_z*.88), "fur", "torso", smooth=True)
        self.ellipse("Belly", (0,-.028,chest-body_z*.48), (body_x*.8,body_y*.88,body_z*.54), "underside", "torso")
        self.segment("Neck", (0,.12,chest+.03), (0,y+.045,z+.025), hx*.95,hx*.82,"fur","torso")
        self.ellipse("Head", (0,y+.036,z), m["head"], "fur", "head", smooth=True)
        muzzle = y+hy*(1.12 if self.canine else 1.25)
        self.ellipse("Muzzle", (0,muzzle,z-hz*.35), (hx*.74,hy*.56,hz*.57), "underside", "head")
        self.ellipse("Nose", (0,muzzle+hy*.51,z-hz*.26), (hx*.32,hy*.19,hz*.21), "nose", "head")
        for side, sign in (("l",-1),("r",1)):
            eye = (sign*hx*.81,y+hy*.47,z+hz*.24)
            self.ellipse("Eye_"+side, eye, (hx*.17,hx*.19,hx*.18), "iris", "head")
            self.ellipse("Pupil_"+side, (eye[0]+sign*hx*.083,eye[1]+hx*.075,eye[2]),
                         (hx*.105,hx*.105,hx*.12), "nose", "head")
            x = sign*(.09 if self.canine else .064)
            start = (x,y-.035,z+hz*.64)
            end = (x+sign*.027,y-.052,start[2]+m["ear_height"])
            self.segment("Ear_"+side, start,end,m["ear_width"],m["ear_width"]*.47,"markings","ear_"+side)
            inside_a = (start[0],start[1]+m["ear_width"]*.37,start[2]+m["ear_height"]*.15)
            inside_b = (end[0],end[1]+m["ear_width"]*.32,end[2]-m["ear_height"]*.14)
            self.segment("Inner_ear_"+side,inside_a,inside_b,m["ear_width"]*.56,m["ear_width"]*.22,"inner","ear_"+side)
            if self.canine:
                self.ellipse("Cheek_"+side,(sign*hx*.69,y+.07,z-hz*.45),(hx*.47,hy*.38,hz*.54),
                             "underside","head")
            if self.species=="alpha":
                self.segment("Ruff_"+side,(sign*.07,.235,.63),(sign*.22,.09,.43),.084,.059,"markings","torso")
        for key, top, joint, paw in self.legs:
            width = m["leg"]
            self.segment(key,top,joint,width*1.35,width*1.31,"fur",key)
            self.segment(key+"_lower",joint,paw,width*.77,width*.71,"markings",key+"_lower")
            self.ellipse("Paw_"+key,(paw[0],paw[1]+width*.41,paw[2]),(width*.88,width*1.43,paw[2]),"markings",key+"_lower")
        ty = -m["body"][1]*.83
        tz = chest+(.036 if self.canine else 0)
        mid = (0,ty-m["tail"]*.48,max(.065,tz-.07))
        tip = (0,ty-m["tail"],max(.031,tz-.11))
        thick = .072 if self.canine else .022 if self.species=="rat" else .061
        colour = "inner" if self.species=="rat" else "markings"
        self.segment("Tail", (0,ty,tz),mid,thick,thick,colour,"tail")
        self.segment("Tail_tip", mid,tip,thick*.68,thick*.68,"underside" if self.species=="hare" else colour,"tail_end")

    def pose(self, state, time):
        phase = 2 * math.pi * time
        swing = math.sin(phase)
        root = self.rig.pose.bones["root"]
        head = self.rig.pose.bones["head"]
        travel = state in ("walk","run")
        fast = state=="run"
        if travel:
            bob = (abs(swing)*(.082 if fast else .054) if self.species=="hare"
                   else abs(swing)*(.031 if fast else .018))
            root.location.y = bob*self.scale
            head.rotation_euler.x = swing*.085
            for key, *_ in self.legs:
                pair, side = key.split("_")
                sign = (1 if pair=="front" else -1)*(1 if side=="r" else -1)
                if self.species=="hare":
                    sign = 1 if pair=="front" else -1
                self.rig.pose.bones[key].rotation_euler.x = swing*sign*(.54 if fast else .33)
                self.rig.pose.bones[key+"_lower"].rotation_euler.x = max(0,swing*sign)*(.61 if fast else .35)
        elif state=="idle":
            root.location.y = math.sin(phase)*.007*self.scale
            head.rotation_euler.z = math.sin(phase)*.074
        elif state=="attack":
            distance = (time / ATTACK_CONTACT if time <= ATTACK_CONTACT
                        else (1 - time) / (1 - ATTACK_CONTACT))
            strike = math.sin(math.pi * distance / 2)
            head.rotation_euler.x = -.52*strike
            root.location.z = -.086*strike*self.scale
            root.location.y = -.032*strike*self.scale
            for key, *_ in self.legs:
                if key.startswith("front"):
                    self.rig.pose.bones[key].rotation_euler.x = .27*strike
        elif state=="hit":
            flinch = math.sin(math.pi*time)*(1-time)
            root.rotation_euler.x = .34*flinch
            head.rotation_euler.x = .6*flinch
        elif state in ("death","dead"):
            fall = min(1,time/.82) if state=="death" else 1
            root.rotation_euler.z = 1.52*fall
            root.location.y = .14*self.scale*fall
            head.rotation_euler.x = .25*fall
            for key, *_ in self.legs:
                self.rig.pose.bones[key].rotation_euler.x = .44*fall
                self.rig.pose.bones[key+"_lower"].rotation_euler.x = .49*fall
        if travel or state=="idle":
            self.rig.pose.bones["tail"].rotation_euler.z = swing*(.52 if self.species=="rat" else .23)
            self.rig.pose.bones["tail_end"].rotation_euler.z = swing*.22
            for side, sign in (("l",-1),("r",1)):
                self.rig.pose.bones["ear_"+side].rotation_euler.x = .16*sign*swing

    def ground_contact(self, state, time):
        bpy.context.view_layer.update()
        graph = bpy.context.evaluated_depsgraph_get()
        lowest = min((skinned.matrix_world @ vertex.co).z
                     for part in self.rig.children if part.type == "MESH"
                     for skinned in [part.evaluated_get(graph)]
                     for vertex in skinned.data.vertices)
        hop = 0
        if self.species == "hare" and state in ("walk", "run"):
            hop = abs(math.sin(2*math.pi*time)) * (.082 if state == "run" else .054)
        self.rig.pose.bones["root"].location.y += hop*self.scale - lowest

    def animations(self):
        self.rig.animation_data_create()
        for state, (frames, keys) in CLIPS.items():
            action = bpy.data.actions.new(state)
            action.use_fake_user = True
            self.rig.animation_data.action = action
            for step in keys:
                frame = 1+round((frames-1)*step)
                bpy.context.scene.frame_set(frame)
                for bone in self.rig.pose.bones:
                    bone.rotation_mode = "XYZ"
                    bone.rotation_euler = (0,0,0)
                    bone.location = (0,0,0)
                self.pose(state,step)
                for bone in self.rig.pose.bones:
                    bone.keyframe_insert(data_path="rotation_euler",frame=frame,group=bone.name)
                root = self.rig.pose.bones["root"]
                root.keyframe_insert(data_path="location", frame=frame, group=root.name)
            # Evaluate the finished rotation curves before correcting vertical contact.
            # Collect the heights first so inserting a key cannot change a later sample.
            heights = []
            for frame in range(1, frames + 1):
                bpy.context.scene.frame_set(frame)
                self.ground_contact(state, (frame - 1) / (frames - 1))
                heights.append(root.location.y)
            for frame, height in enumerate(heights, 1):
                bpy.context.scene.frame_set(frame)
                root.location.y = height
                root.keyframe_insert(data_path="location", index=1, frame=frame, group=root.name)
        self.rig.animation_data.action = bpy.data.actions["idle"]


def export(species):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.context.scene.render.fps = FPS
    animal = Animal(species,ANIMALS[species])
    animal.skeleton_parts()
    animal.geometry()
    animal.animations()
    bpy.context.scene.frame_set(1)
    bpy.context.view_layer.objects.active = animal.rig
    bpy.context.preferences.filepaths.save_version = 0
    bpy.ops.wm.save_as_mainfile(filepath=str(EDITABLE/(species+".blend")))
    bpy.ops.export_scene.gltf(filepath=str(RUNTIME/(species+".glb")),export_format="GLB",
                             export_animations=True,export_animation_mode="ACTIONS",
                             export_force_sampling=True,export_anim_single_armature=True)
    mapping = {"id":species,"body":"animals","detail":"full","rig":animal.skeleton,
               "file":species+".glb","forward":"-Z","groundOffset":0,
               "clips":{clip:clip for clip in CLIPS},"attackContact":ATTACK_CONTACT}
    (DESCRIPTORS/(species+".json")).write_text(json.dumps(mapping,indent=2)+"\n",encoding="utf-8")


if __name__ == "__main__":
    EDITABLE.mkdir(parents=True,exist_ok=True)
    RUNTIME.mkdir(parents=True,exist_ok=True)
    DESCRIPTORS.mkdir(parents=True,exist_ok=True)
    requested = sys.argv[sys.argv.index("--")+1:] if "--" in sys.argv else tuple(ANIMALS)
    for species in requested:
        export(species)
