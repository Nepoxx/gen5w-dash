#!/usr/bin/env python3
"""Builds the NEMESIS package zip and a USB-stick bundle from build/cherrise-<version>.apk."""
import glob, os, re, sys, zipfile

root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(root)
apks = sorted(glob.glob("build/cherrise-*.apk"))
if not apks:
    sys.exit("run scripts/build.sh first")
apk = apks[-1]
data = open("packaging/NEMESIS.data").read()
version = re.search(r"^package-version=(.+)$", data, re.M).group(1)
if version not in apk:
    sys.exit(f"packaging/NEMESIS.data says {version} but built {apk}")

pkg = f"build/cherrise.dash-{version}-nemesis-package.zip"
with zipfile.ZipFile(pkg, "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("NEMESIS.data", data)
    z.write(apk, "app/Cherrise.apk")

usb = f"build/cherrise.dash-{version}-nemesis-usb"
os.makedirs(usb + "/packages", exist_ok=True)
open(usb + "/packages/cherrise.dash.zip", "wb").write(open(pkg, "rb").read())
open(usb + "/NEMESIS.data", "w").write("[nemesis]\nversion=1.0\ntype=install\npath=packages/cherrise.dash.zip\n")
print(pkg)
print(usb + "/   <- copy the contents of this folder to the root of a USB stick")
