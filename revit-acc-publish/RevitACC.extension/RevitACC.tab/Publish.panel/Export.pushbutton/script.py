# -*- coding: utf-8 -*-
"""Export sheets to PDF / DWG and the model to IFC / NWC,
named with the templates in config.json."""
__title__ = "1. Export"
__author__ = "revit-acc-publish"

import datetime
import os

from pyrevit import revit, forms, script
from System.Collections.Generic import List
from Autodesk.Revit.DB import (BuiltInParameter, DWGExportOptions, ElementId,
                               FilteredElementCollector, IFCExportOptions,
                               NavisworksExportOptions, NavisworksExportScope,
                               OptionalFunctionalityUtils, Transaction,
                               ViewSheet, ViewSheetSet)
try:  # Revit 2022 and later
    from Autodesk.Revit.DB import PDFExportOptions
except ImportError:
    PDFExportOptions = None

import acc_publish as core

out = script.get_output()
doc = revit.doc

try:
    cfg = core.load_config()
except Exception as e:
    forms.alert(str(e), exitscript=True)
rv = cfg.get("revit", {})

# ---- which sheets
ALL = "<All sheets>"
sets = list(FilteredElementCollector(doc).OfClass(ViewSheetSet))
pick = forms.SelectFromList.show([ALL] + sorted(s.Name for s in sets),
                                 title="Sheet set", button_name="Next")
if not pick:
    script.exit()
if pick == ALL:
    sheets = [s for s in FilteredElementCollector(doc).OfClass(ViewSheet)
              if not s.IsPlaceholder]
else:
    vs = [s for s in sets if s.Name == pick][0]
    sheets = [v for v in vs.Views if isinstance(v, ViewSheet)]

# ---- which formats
formats = forms.SelectFromList.show(["PDF", "DWG", "IFC", "NWC"], multiselect=True,
                                    title="Formats", button_name="Export")
if not formats:
    script.exit()
if "PDF" in formats and PDFExportOptions is None:
    forms.alert("PDF export needs Revit 2022 or later.", exitscript=True)

model_rev = ""
if "IFC" in formats or "NWC" in formats:
    model_rev = forms.ask_for_string(prompt="Revision for the IFC / NWC files",
                                     default="", title="Model revision")
    if model_rev is None:
        script.exit()

# ---- output folder
root = cfg.get("export_folder") or os.path.join(os.path.expanduser("~"), "RevitExport")
folder = os.path.join(root, datetime.datetime.now().strftime("%Y-%m-%d_%H%M"))
if not os.path.isdir(folder):
    os.makedirs(folder)

project_number = doc.ProjectInformation.Number or ""


def sheet_tokens(sheet):
    p = sheet.get_Parameter(BuiltInParameter.SHEET_CURRENT_REVISION)
    t = {"ProjectNumber": project_number, "SheetNumber": sheet.SheetNumber,
         "SheetName": sheet.Name, "Revision": p.AsString() if p else ""}
    for token, param_name in rv.get("sheet_params", {}).items():
        prm = sheet.LookupParameter(param_name) or \
            doc.ProjectInformation.LookupParameter(param_name)
        t[token] = (prm.AsString() or prm.AsValueString() or "") if prm else ""
    return t


def fix_double_ext(name, ext):
    """Some Revit versions add the extension again."""
    twice = os.path.join(folder, name + ext + ext)
    once = os.path.join(folder, name + ext)
    if os.path.exists(twice) and not os.path.exists(once):
        os.rename(twice, once)


done, failed = [], []

with forms.ProgressBar(title="Exporting {value} of {max_value}") as pb:
    total = len(sheets) * len([f for f in formats if f in ("PDF", "DWG")]) + \
        len([f for f in formats if f in ("IFC", "NWC")])
    n = 0
    for sheet in sheets:
        try:
            name = core.export_name(cfg, "sheet_name", sheet_tokens(sheet))
        except Exception as e:
            failed.append((sheet.SheetNumber, str(e)))
            continue
        ids = List[ElementId]([sheet.Id])
        if "PDF" in formats:
            try:
                o = PDFExportOptions()
                o.Combine = True
                o.FileName = name
                doc.Export(folder, ids, o)
                done.append(name + ".pdf")
            except Exception as e:
                failed.append((name + ".pdf", str(e)))
            n += 1
            pb.update_progress(n, total)
        if "DWG" in formats:
            try:
                o = None
                if rv.get("dwg_setup"):
                    o = DWGExportOptions.GetPredefinedOptions(doc, rv["dwg_setup"])
                o = o or DWGExportOptions()
                o.MergedViews = True  # one DWG per sheet, no xref files
                doc.Export(folder, name, ids, o)
                fix_double_ext(name, ".dwg")
                done.append(name + ".dwg")
            except Exception as e:
                failed.append((name + ".dwg", str(e)))
            n += 1
            pb.update_progress(n, total)

    model_name = None
    if "IFC" in formats or "NWC" in formats:
        model_name = core.export_name(cfg, "model_name", {
            "ProjectNumber": project_number, "Revision": model_rev})

    if "IFC" in formats:
        t = Transaction(doc, "IFC export")
        t.Start()
        try:
            doc.Export(folder, model_name + ".ifc", IFCExportOptions())
            fix_double_ext(model_name, ".ifc")
            done.append(model_name + ".ifc")
        except Exception as e:
            failed.append((model_name + ".ifc", str(e)))
        finally:
            t.RollBack()
        n += 1
        pb.update_progress(n, total)

    if "NWC" in formats:
        if not OptionalFunctionalityUtils.IsNavisworksExporterAvailable():
            failed.append((model_name + ".nwc", "Navisworks exporter for Revit is not installed"))
        else:
            try:
                o = NavisworksExportOptions()
                o.ExportScope = NavisworksExportScope.Model
                doc.Export(folder, model_name + ".nwc", o)
                fix_double_ext(model_name, ".nwc")
                done.append(model_name + ".nwc")
            except Exception as e:
                failed.append((model_name + ".nwc", str(e)))
        n += 1
        pb.update_progress(n, total)

# ---- check names against the naming pattern before anyone uploads them
bad = [f for f in done if core.parse_name(os.path.splitext(f)[0], cfg) is None]

out.print_md("## Export done")
out.print_md("**Folder:** `%s`" % folder)
out.print_md("**Exported:** %d files" % len(done))
if bad:
    out.print_md("### Names that do not follow the naming pattern (%d)" % len(bad))
    for f in bad:
        out.print_md("- `%s`" % f)
    out.print_md("Fix `revit.sheet_name` / `revit.model_name` in config.json.")
if failed:
    out.print_md("### Failed (%d)" % len(failed))
    for f, why in failed:
        out.print_md("- `%s`: %s" % (f, why))
out.print_md("Next: press **2. Publish**.")
try:
    from System.Diagnostics import Process
    Process.Start(folder)
except Exception:
    pass
