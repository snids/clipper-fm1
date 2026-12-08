#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-only
# The generated headers the Android port's core needs (firmware/port/gen, committed: Android Studio runs no Python).
#   tools/port_gen.sh          regenerate firmware/port/gen
#   tools/port_gen.sh DIR      generate into DIR (tests/run_tests.sh compares it with firmware/port/gen)
# Needs Python 3 with Pillow (the font and icons of the panel code, compiled but never drawn).
set -e
cd "$(dirname "$0")/.."
OUT="${1:-firmware/port/gen}"
mkdir -p "$OUT"
for g in tables:felucca_tables fm6_patches:felucca_fm6 wavetables:felucca_wavetables samples:felucca_samples \
         drumkits:felucca_drumkits font:felucca_font icons:felucca_icons; do
    python3 "tools/gen_${g%%:*}.py" "$OUT/${g#*:}.h" >/dev/null
done
rm -f "$OUT"/*.key                     # (gen_wavetables.py's cache key: not part of the headers)
