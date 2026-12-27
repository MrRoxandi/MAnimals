"""Check the editable models used by the pigeon workshop without starting Blockbench."""
import base64
import json
import struct
import unittest
from pathlib import Path


MODELS = Path(__file__).resolve().parents[1] / "docs/models"


def pigeon(colour):
    return json.loads((MODELS / f"pigeon_{colour}.bbmodel").read_text(encoding="utf-8"))


def groups(nodes, parent=None):
    for node in nodes:
        if isinstance(node, dict):
            yield node, parent
            yield from groups(node["children"], node["name"])


class PigeonTest(unittest.TestCase):
    def test_pasted_yaml_matches_the_downloads(self):
        lesson = (MODELS / "README.md").read_text(encoding="utf-8")
        for folder in ("species", "animations"):
            path = f"{folder}/workshop_bird.yml"
            download = MODELS.parent / "examples/first-bird" / path
            snippet = lesson.split(f"[{path}]", 1)[1].split("```yaml\n", 1)[1].split("```", 1)[0]
            self.assertEqual(download.read_text(encoding="utf-8"), snippet)

    def test_first_bird_matches_the_lesson(self):
        model = json.loads((MODELS / "workshop_bird.bbmodel").read_text(encoding="utf-8"))
        bones = {g["name"]: g for g, _ in groups(model["outliner"])}
        self.assertEqual(len(model["elements"]), 6)
        self.assertEqual(bones["head"]["origin"], [0, 8, -3])
        self.assertEqual(bones["neck"]["origin"], [0, 6, -2])
        for clip, bone, end in [("rest", "neck", 1), ("scan", "head", 2)]:
            animation = next(a for a in model["animations"] if a["name"] == clip)
            self.assertEqual(animation["loop"], "loop")
            keys = animation["animators"][bones[bone]["uuid"]]["keyframes"]
            self.assertEqual([k["time"] for k in keys], [n / 2 for n in range(2 * end + 1)])

    def test_texture_swaps_preserve_the_rig_and_uv_layout(self):
        for base, colour in [("rock", "silver"), ("fantail", "pied")]:
            a, b = pigeon(base), pigeon(colour)
            self.assertNotEqual(a["textures"][0]["source"], b["textures"][0]["source"])

            def layout(model):
                cubes = {cube["uuid"]: cube for cube in model["elements"]}
                for group, parent in groups(model["outliner"]):
                    yield group["name"], parent, group["origin"], group["rotation"]
                    for child in group["children"]:
                        if isinstance(child, str):
                            yield {k: v for k, v in cubes.pop(child).items() if k != "uuid"}
                self.assertFalse(cubes)

            self.assertEqual(list(layout(a)), list(layout(b)))

    def test_workshop_bones_clips_and_atlas(self):
        for colour in ("rock", "silver", "fantail", "pied"):
            with self.subTest(colour=colour):
                model = pigeon(colour)
                self.assertLessEqual(len(model["elements"]), 50)
                atlas, = model["textures"]
                png = base64.b64decode(atlas["source"].split(",")[1], validate=True)
                self.assertEqual(struct.unpack(">II", png[16:24]), (128, 128))
                for cube in model["elements"]:
                    for face in cube["faces"].values():
                        self.assertEqual(face["texture"], 0)
                        self.assertTrue(all(0 <= n <= 128 for n in face["uv"]), cube["name"])
                bones = {g["uuid"]: g["name"] for g, _ in groups(model["outliner"])}
                parents = {g["name"]: p for g, p in groups(model["outliner"])}
                origins = {g["name"]: g["origin"] for g, _ in groups(model["outliner"])}
                self.assertEqual(origins["hit#head"], [0, 9.7, -3.7])
                self.assertEqual(origins["hit#body"], [0, 5, 0])
                for name, parent in [
                    ("hit#head", "head"), ("hit#body", "body"), ("cos#neck@small", "neck"),
                    ("part#band/brass", "foot_l"), ("scar#wing", "wing_l"),
                ]:
                    self.assertEqual(parents.get(name), parent, name)
                clips = {a["name"]: a for a in model["animations"]}
                required = "rest display scan blink alert strut peck preen roost launch flap climb glide land"
                self.assertFalse(set(required.split()) - clips.keys())
                for name, clip in clips.items():
                    self.assertTrue(clip["animators"], name)
                    for bone, track in clip["animators"].items():
                        self.assertEqual(bones[bone], track["name"])
                        channels = {}
                        for key in track["keyframes"]:
                            self.assertTrue(0 <= key["time"] <= clip["length"], name)
                            channels.setdefault(key["channel"], []).append(key)
                        if clip["loop"] == "loop":
                            for keys in channels.values():
                                self.assertEqual(keys[0]["data_points"], keys[-1]["data_points"], name)
