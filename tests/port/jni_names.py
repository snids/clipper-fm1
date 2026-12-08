#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
# The Android app's Kotlin bridge (ClipperBridge.kt) and its JNI functions (native-lib.cpp) name the same calls: a
# mismatch builds fine and only fails on the tablet (UnsatisfiedLinkError). Also: each call into the core that the
# C++ makes exists in clipper_core.h.
import re, sys, pathlib
root = pathlib.Path(__file__).resolve().parents[2]
app = root / "android/app/src/main"
kt = (app / "java/com/example/clipper/ClipperBridge.kt").read_text()
cpp = (app / "cpp/native-lib.cpp").read_text()
hdr = (root / "firmware/port/clipper_core.h").read_text()
ext = set(re.findall(r"external fun (\w+)\(", kt))
jni = set(re.findall(r"^JNI\([^,]+,\s*(\w+)\)", cpp, re.M))
core = set(re.findall(r"\b(cl_\w+)\(", hdr))
used = set(re.findall(r"\b(cl_\w+)\(", cpp)) - {"cl_param_info_t"}
bad = 0
for n in sorted(ext - jni):
    print(f"jni: Kotlin declares {n} but native-lib.cpp has no JNI({n})"); bad = 1
for n in sorted(jni - ext):
    print(f"jni: native-lib.cpp defines {n} but ClipperBridge.kt does not declare it"); bad = 1
for n in sorted(used - core):
    print(f"jni: native-lib.cpp calls {n}, not in clipper_core.h"); bad = 1
if 'System.loadLibrary("clipper")' not in kt or 'project("clipper"' not in (app / "cpp/CMakeLists.txt").read_text():
    print("jni: the library name differs between ClipperBridge.kt and CMakeLists.txt"); bad = 1
if "Java_com_example_clipper_ClipperBridge_" not in cpp or "package com.example.clipper" not in kt:
    print("jni: the package differs"); bad = 1
print(f"jni: {len(ext)} calls, {len(used)} core functions used: " + ("MISMATCH" if bad else "all match"))
sys.exit(bad)
