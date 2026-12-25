# -*- coding: utf-8 -*-
"""python -m unittest discover tests"""
import csv
import io
import json
import os
import shutil
import sys
import tempfile
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, "RevitACC.extension", "lib"))
import acc_publish as core  # noqa: E402


def write(path, data):
    d = os.path.dirname(path)
    if not os.path.isdir(d):
        os.makedirs(d)
    with open(path, "wb") as f:
        f.write(data)


class Base(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        with io.open(os.path.join(ROOT, "config.example.json"), encoding="utf-8") as f:
            cfg = json.load(f)
        self.src = os.path.join(self.tmp, "export", "2026-12-25_1000")
        self.srv = os.path.join(self.tmp, "server")
        self.acc = os.path.join(self.tmp, "acc")
        cfg["export_folder"] = os.path.join(self.tmp, "export")
        cfg["server"]["root"] = self.srv
        cfg["acc"]["root"] = self.acc
        cfg["_dir"] = self.tmp
        self.cfg = cfg
        # ACC folders exist (synced by Desktop Connector); server ones do not yet
        for sub in ("ARC/PDF", "ARC/CAD", "ARC/NWC"):
            os.makedirs(os.path.join(self.acc, sub))

    def tearDown(self):
        shutil.rmtree(self.tmp)

    def plan(self, **kw):
        return {it["file"]: it for it in core.build_plan(self.cfg, self.src, **kw)}


class TestNames(Base):
    def test_parse(self):
        p = core.parse_name("PRJ-ARC-DWG-001-R02", self.cfg)
        self.assertEqual(p, {"project": "PRJ", "discipline": "ARC", "type": "DWG",
                             "number": "001", "rev": "R02"})
        self.assertIsNone(core.parse_name("PRJ-ARC-001", self.cfg))

    def test_export_name_pads_revision(self):
        n = core.export_name(self.cfg, "sheet_name", {
            "ProjectNumber": "PRJ", "Discipline": "ARC", "SheetNumber": "001",
            "SheetName": "x", "Revision": "2"})
        self.assertEqual(n, "PRJ-ARC-DWG-001-R02")

    def test_bad_template_token(self):
        self.cfg["revit"]["sheet_name"] = "{Nope}"
        with self.assertRaises(ValueError):
            core.export_name(self.cfg, "sheet_name", {})


class TestPublish(Base):
    def test_full_then_unchanged_then_new_version(self):
        write(os.path.join(self.src, "PRJ-ARC-DWG-001-R02.pdf"), b"pdf1")
        write(os.path.join(self.src, "PRJ-ARC-DWG-001-R02.dwg"), b"dwg1")
        write(os.path.join(self.src, "notes.txt"), b"ignored")

        items = self.plan()
        self.assertEqual(sorted(items), ["PRJ-ARC-DWG-001-R02.dwg", "PRJ-ARC-DWG-001-R02.pdf"])
        pdf = items["PRJ-ARC-DWG-001-R02.pdf"]
        self.assertEqual((pdf["server_action"], pdf["acc_action"]), (core.COPY, core.NEW_FILE))
        report = core.execute(self.cfg, list(items.values()), log=lambda s: None)

        self.assertTrue(os.path.exists(os.path.join(self.acc, "ARC", "PDF", "PRJ-ARC-DWG-001-R02.pdf")))
        self.assertTrue(os.path.exists(os.path.join(self.acc, "ARC", "CAD", "PRJ-ARC-DWG-001-R02.dwg")))
        self.assertTrue(os.path.exists(os.path.join(self.srv, "ARC", "PDF", "PRJ-ARC-DWG-001-R02.pdf")))
        with io.open(report, encoding="utf-8-sig") as f:
            rows = list(csv.DictReader(f))
        self.assertEqual(rows[0]["discipline"], "ARC")

        # same files again: nothing new on ACC, server says same
        items = self.plan()
        self.assertEqual(items["PRJ-ARC-DWG-001-R02.pdf"]["acc_action"], core.UNCHANGED)
        self.assertEqual(items["PRJ-ARC-DWG-001-R02.pdf"]["server_action"], core.SAME)
        self.assertEqual(self.plan(force=True)["PRJ-ARC-DWG-001-R02.pdf"]["acc_action"],
                         core.NEW_VERSION)

        # changed PDF, same name: new ACC version, server keeps the old one
        write(os.path.join(self.src, "PRJ-ARC-DWG-001-R02.pdf"), b"pdf2")
        it = self.plan()["PRJ-ARC-DWG-001-R02.pdf"]
        self.assertEqual(it["acc_action"], core.NEW_VERSION)
        self.assertEqual(it["server_action"], core.KEEP_OLD)
        core.execute(self.cfg, [it], log=lambda s: None)
        with open(os.path.join(self.srv, "ARC", "PDF", "PRJ-ARC-DWG-001-R02.pdf"), "rb") as f:
            self.assertEqual(f.read(), b"pdf1")
        with open(os.path.join(self.acc, "ARC", "PDF", "PRJ-ARC-DWG-001-R02.pdf"), "rb") as f:
            self.assertEqual(f.read(), b"pdf2")

    def test_revision_dropped_on_acc_stacks_versions(self):
        self.cfg["acc"]["file_name"] = "{project}-{discipline}-{type}-{number}{dotext}"
        write(os.path.join(self.src, "PRJ-ARC-DWG-001-R02.pdf"), b"r2")
        core.execute(self.cfg, list(self.plan().values()), log=lambda s: None)
        os.remove(os.path.join(self.src, "PRJ-ARC-DWG-001-R02.pdf"))
        write(os.path.join(self.src, "PRJ-ARC-DWG-001-R03.pdf"), b"r3")
        it = self.plan()["PRJ-ARC-DWG-001-R03.pdf"]
        self.assertEqual(it["acc_action"], core.NEW_VERSION)
        self.assertTrue(it["acc_dst"].endswith("PRJ-ARC-DWG-001.pdf"))
        self.assertEqual(it["server_action"], core.COPY)  # new rev = new file on server

    def test_errors(self):
        write(os.path.join(self.src, "bad name.pdf"), b"x")
        write(os.path.join(self.src, "PRJ-STR-DWG-001-R01.pdf"), b"x")  # no STR folder on ACC
        items = self.plan()
        self.assertEqual(items["bad name.pdf"]["acc_action"], core.ERROR)
        it = items["PRJ-STR-DWG-001-R01.pdf"]
        self.assertEqual(it["acc_action"], core.ERROR)
        self.assertIn("ACC folder missing", it["note"])
        core.execute(self.cfg, list(items.values()), log=lambda s: None)
        self.assertFalse(os.path.exists(os.path.join(self.acc, "STR")))

    def test_pick(self):
        write(os.path.join(self.src, "PRJ-ARC-DWG-001-R02.pdf"), b"a")
        write(os.path.join(self.src, "PRJ-ARC-DWG-002-R02.pdf"), b"b")
        items = self.plan(mode="pick", only=["prj-arc-dwg-002-r02.pdf"])
        self.assertEqual(list(items), ["PRJ-ARC-DWG-002-R02.pdf"])
        with self.assertRaises(ValueError):
            self.plan(mode="pick")

    def test_latest_export_folder(self):
        os.makedirs(self.src)
        os.makedirs(os.path.join(self.tmp, "export", "2026-01-01_0900"))
        self.assertEqual(core.latest_export_folder(self.cfg), self.src)

    def test_cli_plan_only(self):
        sys.path.insert(0, ROOT)
        import publish_cli
        write(os.path.join(self.src, "PRJ-ARC-DWG-001-R02.pdf"), b"a")
        cfg_path = os.path.join(self.tmp, "config.json")
        c = dict(self.cfg)
        c.pop("_dir")
        with io.open(cfg_path, "w", encoding="utf-8") as f:
            f.write(json.dumps(c))
        self.assertEqual(publish_cli.main(["--config", cfg_path]), 0)
        self.assertFalse(os.path.exists(os.path.join(self.acc, "ARC", "PDF", "PRJ-ARC-DWG-001-R02.pdf")))
        self.assertEqual(publish_cli.main(["--config", cfg_path, "--go"]), 0)
        self.assertTrue(os.path.exists(os.path.join(self.acc, "ARC", "PDF", "PRJ-ARC-DWG-001-R02.pdf")))


if __name__ == "__main__":
    unittest.main()
