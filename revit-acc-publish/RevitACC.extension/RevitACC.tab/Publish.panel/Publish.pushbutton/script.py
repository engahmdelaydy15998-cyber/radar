# -*- coding: utf-8 -*-
"""Copy exported files to the company server and to ACC (Desktop Connector).
Shows the plan first and copies nothing until you confirm."""
__title__ = "2. Publish"
__author__ = "revit-acc-publish"

import os

from pyrevit import forms, script

import acc_publish as core

out = script.get_output()

try:
    cfg = core.load_config()
except Exception as e:
    forms.alert(str(e), exitscript=True)

# ---- source folder
latest = core.latest_export_folder(cfg)
LATEST = "Last export: %s" % latest if latest else None
OTHER = "Choose another folder..."
choice = forms.CommandSwitchWindow.show([c for c in (LATEST, OTHER) if c],
                                        message="Which files?")
if not choice:
    script.exit()
source = latest if choice == LATEST else forms.pick_folder(title="Folder with the files")
if not source:
    script.exit()

# ---- mode
FULL = "Full submission (all files)"
PICK = "Small update (pick files)"
mode = forms.CommandSwitchWindow.show([FULL, PICK], message="What are you sending?")
if not mode:
    script.exit()

only = None
if mode == PICK:
    only = forms.SelectFromList.show(core.list_files(cfg, source), multiselect=True,
                                     title="Files to send", button_name="Next")
    if not only:
        script.exit()

items = core.build_plan(cfg, source, "pick" if mode == PICK else "full", only)
if not items:
    forms.alert("No PDF / DWG / NWC / IFC files in:\n" + source, exitscript=True)

# ---- show the plan
out.print_md("## Plan: `%s`" % source)
rows = [[it["file"], it["server_action"], it["acc_action"], it["note"]] for it in items]
out.print_table(rows, columns=["File", "Server", "ACC", "Note"])

to_copy = [it for it in items
           if it["acc_action"] in (core.NEW_FILE, core.NEW_VERSION)
           or it["server_action"] in (core.COPY, core.OVERWRITE)]
errors = [it for it in items if core.ERROR in (it["acc_action"], it["server_action"])]

if not to_copy:
    forms.alert("Nothing to copy (see the table).", exitscript=True)

msg = "%d files will be copied." % len(to_copy)
if errors:
    msg += "\n%d files have problems and will be skipped (see the table)." % len(errors)
msg += "\n\nGo?"
if not forms.alert(msg, yes=True, no=True):
    script.exit()

# ---- copy
report = core.execute(cfg, items, log=lambda s: out.print_md("`%s`" % s))
out.print_md("## Done")
out.print_md("**Report / metadata sheet:** `%s`" % report)
out.print_md("Wait for Desktop Connector to finish syncing, then create the review in ACC.")
