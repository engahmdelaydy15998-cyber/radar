# -*- coding: utf-8 -*-
"""Sort exported files to the company server and to ACC (through the
Autodesk Desktop Connector folder).

Runs on Python 2.7 (IronPython inside pyRevit) and on Python 3, so the
same code serves the Revit button and the command line.

Nothing is ever deleted. On ACC, copying a file over one with the same
name makes a new version of it, which is what we want.
"""
from __future__ import print_function

import csv
import datetime
import hashlib
import io
import json
import os
import re
import shutil
import sys

REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
DEFAULT_CONFIG = os.path.join(REPO_ROOT, "config.json")

MODES = ("full", "pick")

# acc actions
NEW_FILE = "new file"
NEW_VERSION = "new version"
UNCHANGED = "unchanged"
# server actions
COPY = "copy"
OVERWRITE = "overwrite"
SAME = "same"
KEEP_OLD = "exists, different (kept old)"
# both
ERROR = "error"
SKIPPED = "skipped"


# ---------------------------------------------------------------- config

def load_config(path=None):
    path = os.path.abspath(path or DEFAULT_CONFIG)
    if not os.path.exists(path):
        raise IOError("config.json not found: %s\n"
                      "Copy config.example.json to config.json and edit it." % path)
    with io.open(path, encoding="utf-8") as f:
        cfg = json.load(f)
    cfg["_dir"] = os.path.dirname(path)
    return cfg


def _cfg_path(cfg, value):
    """Paths in config may be relative to the config file."""
    if os.path.isabs(value) or value.startswith("\\\\") or value.startswith("//"):
        return value
    return os.path.join(cfg.get("_dir", REPO_ROOT), value)


def _join(root, rel):
    parts = [p for p in re.split(r"[\\/]+", rel) if p]
    return os.path.join(root, *parts)


def _makedirs(path):
    if not os.path.isdir(path):
        os.makedirs(path)


# ---------------------------------------------------------------- names

def parse_name(stem, cfg):
    """Split a file name (without extension) into its parts, or None."""
    m = re.match(cfg["naming"]["pattern"], stem)
    return m.groupdict() if m else None


INVALID_CHARS = re.compile(r'[<>:"/\\|?*]')


def clean_name(name):
    return INVALID_CHARS.sub("_", name).strip()


def render(template, tokens):
    """str.format that says which token is missing."""
    try:
        return template.format(**tokens)
    except KeyError as e:
        raise ValueError("unknown {%s} in template %r" % (e.args[0], template))


def export_name(cfg, template_key, tokens):
    """File name (no extension) for a Revit export, from config["revit"]."""
    rv = cfg.get("revit", {})
    tokens = dict(tokens)
    rev = (tokens.get("Revision") or "").strip()
    digits = int(rv.get("revision_digits", 0) or 0)
    if rev.isdigit() and digits:
        rev = rev.zfill(digits)
    tokens["Revision"] = rev
    return clean_name(render(rv[template_key], tokens))


# ---------------------------------------------------------------- state

def file_hash(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def _state_path(cfg):
    return _cfg_path(cfg, cfg.get("state_file", "publish_state.json"))


def load_state(cfg):
    p = _state_path(cfg)
    if not os.path.exists(p):
        return {}
    with io.open(p, encoding="utf-8") as f:
        return json.load(f)


def save_state(cfg, state):
    p = _state_path(cfg)
    _makedirs(os.path.dirname(p) or ".")
    data = json.dumps(state, indent=1, sort_keys=True)
    if sys.version_info[0] < 3 and isinstance(data, bytes):
        data = data.decode("utf-8")
    with io.open(p, "w", encoding="utf-8") as f:
        f.write(data)


def _key(path):
    return os.path.normcase(os.path.normpath(path))


# ---------------------------------------------------------------- folders

def latest_export_folder(cfg):
    """The newest dated subfolder the Export button made, or None."""
    root = cfg.get("export_folder")
    if not root or not os.path.isdir(root):
        return None
    subs = [os.path.join(root, d) for d in os.listdir(root)
            if os.path.isdir(os.path.join(root, d))]
    if not subs:
        return root
    return sorted(subs)[-1]


def list_files(cfg, source):
    """Files in source whose extension is one we publish."""
    formats = cfg["formats"]
    out = []
    for fn in sorted(os.listdir(source)):
        full = os.path.join(source, fn)
        ext = os.path.splitext(fn)[1][1:].lower()
        if os.path.isfile(full) and ext in formats:
            out.append(fn)
    return out


# ---------------------------------------------------------------- plan

def build_plan(cfg, source, mode="full", only=None, force=False):
    """Decide, for every file, where it goes and what happens there.

    mode "full": every file in source.
    mode "pick": only the file names in `only`.
    A file identical to the one published last time is skipped on ACC
    (no empty new version) unless force=True.
    """
    if mode not in MODES:
        raise ValueError("mode must be one of %s" % (MODES,))
    if mode == "pick" and not only:
        raise ValueError("mode 'pick' needs a list of files")
    picked = set(n.lower() for n in (only or []))

    formats = cfg["formats"]
    srv, acc = cfg["server"], cfg["acc"]
    state = load_state(cfg)
    items = []

    for fn in list_files(cfg, source):
        if mode == "pick" and fn.lower() not in picked:
            continue
        stem, dotext = os.path.splitext(fn)
        ext = dotext[1:].lower()
        item = {"file": fn, "src": os.path.join(source, fn), "ext": ext,
                "parts": {}, "server_dst": "", "acc_dst": "",
                "server_action": SKIPPED, "acc_action": SKIPPED, "note": ""}
        items.append(item)

        parts = parse_name(stem, cfg)
        if parts is None:
            item["server_action"] = item["acc_action"] = ERROR
            item["note"] = "name does not follow the naming pattern"
            continue
        item["parts"] = parts

        tokens = dict(parts)
        tokens.update(stem=stem, ext=ext, dotext=dotext.lower(), fmt_folder=formats[ext])
        try:
            srv_dir = _join(srv["root"], render(srv.get("folder", ""), tokens))
            acc_dir = _join(acc["root"], render(acc.get("folder", ""), tokens))
            acc_name = clean_name(render(acc.get("file_name", "{stem}{dotext}"), tokens))
        except ValueError as e:
            item["server_action"] = item["acc_action"] = ERROR
            item["note"] = str(e)
            continue

        h = file_hash(item["src"])
        item["hash"] = h

        # company server: an archive, so never overwrite by default
        dst = os.path.join(srv_dir, fn)
        item["server_dst"] = dst
        if os.path.exists(dst):
            if file_hash(dst) == h:
                item["server_action"] = SAME
            elif srv.get("overwrite", False):
                item["server_action"] = OVERWRITE
            else:
                item["server_action"] = KEEP_OLD
        elif not os.path.isdir(srv_dir) and not srv.get("create_folders", True):
            item["server_action"] = ERROR
            item["note"] = "server folder missing: " + srv_dir
        else:
            item["server_action"] = COPY

        # ACC: same name = new version
        dst = os.path.join(acc_dir, acc_name)
        item["acc_dst"] = dst
        if not os.path.isdir(acc_dir) and not acc.get("create_folders", False):
            item["acc_action"] = ERROR
            item["note"] = (item["note"] + "; " if item["note"] else "") + \
                "ACC folder missing (check the name, or sync it in Desktop Connector): " + acc_dir
        elif not force and state.get(_key(dst)) == h:
            item["acc_action"] = UNCHANGED
        elif os.path.exists(dst):
            item["acc_action"] = NEW_VERSION
        else:
            item["acc_action"] = NEW_FILE

    return items


def summary(items):
    counts = {}
    for it in items:
        for side in ("server_action", "acc_action"):
            k = (side.split("_")[0], it[side])
            counts[k] = counts.get(k, 0) + 1
    return counts


# ---------------------------------------------------------------- run

REPORT_COLUMNS = ["file", "format", "project", "discipline", "type", "number", "rev",
                  "server_action", "server_path", "acc_action", "acc_path", "note"]


def execute(cfg, items, log=print):
    """Copy the files. Returns the path of the report CSV."""
    state = load_state(cfg)
    srv_create = cfg["server"].get("create_folders", True)
    acc_create = cfg["acc"].get("create_folders", False)

    for it in items:
        if it["server_action"] in (COPY, OVERWRITE):
            try:
                if srv_create:
                    _makedirs(os.path.dirname(it["server_dst"]))
                shutil.copy2(it["src"], it["server_dst"])
                log("server  %-12s %s" % (it["server_action"], it["server_dst"]))
            except (IOError, OSError) as e:
                it["server_action"] = ERROR
                it["note"] = "server copy failed: %s" % e
                log("server  FAILED       %s (%s)" % (it["server_dst"], e))

        if it["acc_action"] in (NEW_FILE, NEW_VERSION):
            try:
                if acc_create:
                    _makedirs(os.path.dirname(it["acc_dst"]))
                shutil.copy2(it["src"], it["acc_dst"])
                state[_key(it["acc_dst"])] = it["hash"]
                log("ACC     %-12s %s" % (it["acc_action"], it["acc_dst"]))
            except (IOError, OSError) as e:
                it["acc_action"] = ERROR
                it["note"] = "ACC copy failed: %s" % e
                log("ACC     FAILED       %s (%s)" % (it["acc_dst"], e))

    save_state(cfg, state)
    return write_report(cfg, items)


def write_report(cfg, items):
    """CSV that opens in Excel; doubles as the submission metadata sheet."""
    folder = _cfg_path(cfg, cfg.get("reports_folder", "reports"))
    _makedirs(folder)
    stamp = datetime.datetime.now().strftime("%Y-%m-%d_%H%M%S")
    path = os.path.join(folder, "publish_%s.csv" % stamp)
    if sys.version_info[0] < 3:
        f = open(path, "wb")
    else:
        f = io.open(path, "w", newline="", encoding="utf-8-sig")
    with f:
        w = csv.writer(f)
        w.writerow(REPORT_COLUMNS)
        for it in items:
            p = it.get("parts", {})
            w.writerow([it["file"], it["ext"].upper(), p.get("project", ""),
                        p.get("discipline", ""), p.get("type", ""), p.get("number", ""),
                        p.get("rev", ""), it["server_action"], it["server_dst"],
                        it["acc_action"], it["acc_dst"], it["note"]])
    return path
