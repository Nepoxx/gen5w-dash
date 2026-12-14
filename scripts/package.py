#!/usr/bin/env python3
"""Builds NEMESIS package zips for Cherrise and Quiet Start, plus a USB stick folder (a NEMESIS package list)."""
import datetime, glob, os, re, sys, zipfile

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(root)

MODULES = [
    # module dir, apk glob, name inside the zip, zip file id
    ("app", "build/cherrise-*.apk", "Cherrise.apk", "cherrise.dash"),
    ("quietstart", "build/quietstart-*.apk", "QuietStart.apk", "cherrise.quietstart"),
]
only = sys.argv[1:] or [m[0] for m in MODULES]
rows, built = [], []
for module, pattern, inner, pid in MODULES:
    if module not in only:
        continue
    apks = sorted(glob.glob(pattern), key=lambda p: [int(x) for x in re.findall(r"\d+", os.path.basename(p))])
    if not apks:
        sys.exit(f"run scripts/build.sh {module} first")
    apk = apks[-1]
    data = open(f"packaging/{module}/NEMESIS.data").read()
    version = re.search(r"^package-version=(.+)$", data, re.M).group(1)
    name = re.search(r"^name=(.+)$", data, re.M).group(1)
    desc = re.search(r"^short-desc=(.+)$", data, re.M).group(1)
    if f"-{version}.apk" not in apk:
        sys.exit(f"packaging/{module}/NEMESIS.data says {version} but built {apk}")
    pkg = f"build/{pid}-{version}-nemesis-package.zip"
    with zipfile.ZipFile(pkg, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("NEMESIS.data", data)
        z.write(apk, "app/" + inner)
    built.append((pid, version, pkg))
    rows.append((pid, name, desc))
    print(pkg)

usb = "build/nemesis-usb"
os.system(f"rm -rf {usb}")
os.makedirs(usb + "/packages")
for pid, version, pkg in built:
    open(f"{usb}/packages/{pid}.zip", "wb").write(open(pkg, "rb").read())
today = datetime.date.today().isoformat()
if len(rows) == 1:
    descriptor = f"[nemesis]\nversion=1.0\ntype=install\npath=packages/{rows[0][0]}.zip\n"
else:  # several packages: the Package Store lists them from the stick
    descriptor = "[nemesis]\nversion=1.1\ntype=list\n"
    for i, (pid, name, desc) in enumerate(rows):
        descriptor += f"\n[package.{i}]\npath=packages/{pid}.zip\nname={name}\nshort-desc={desc[:64]}\npublished={today}\n"
open(usb + "/NEMESIS.data", "w").write(descriptor)
print(usb + "/   <- copy the contents of this folder to the root of a USB stick")
