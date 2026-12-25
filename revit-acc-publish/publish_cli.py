# -*- coding: utf-8 -*-
"""Same as the Publish button, from the command line (needs Python 3).

  python publish_cli.py                     plan for the last export (copies nothing)
  python publish_cli.py --go                copy
  python publish_cli.py --source D:/out --only A.pdf B.dwg --go
"""
import argparse
import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)),
                                "RevitACC.extension", "lib"))
import acc_publish as core  # noqa: E402


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--config", help="path to config.json")
    ap.add_argument("--source", help="folder with the files (default: last export)")
    ap.add_argument("--only", nargs="+", help="send only these file names")
    ap.add_argument("--force", action="store_true",
                    help="send to ACC even if identical to last time")
    ap.add_argument("--go", action="store_true", help="really copy (default: plan only)")
    a = ap.parse_args(argv)

    cfg = core.load_config(a.config)
    source = a.source or core.latest_export_folder(cfg)
    if not source or not os.path.isdir(source):
        sys.exit("No source folder. Use --source.")

    items = core.build_plan(cfg, source, "pick" if a.only else "full", a.only, a.force)
    print("Source:", source)
    for it in items:
        print("%-40s server: %-28s ACC: %-12s %s" % (
            it["file"], it["server_action"], it["acc_action"], it["note"]))
    if not a.go:
        print("\nPlan only. Add --go to copy.")
        return 0
    report = core.execute(cfg, items)
    print("\nReport:", report)
    return 1 if any(core.ERROR in (i["acc_action"], i["server_action"]) for i in items) else 0


if __name__ == "__main__":
    sys.exit(main())
