#!/bin/sh
# Draws the figures of HETEROGENEOUS-COMPOSITES-DESIGN.md from their PROV-N sources, with provconvert (Java 21) and Graphviz.
# Usage: render.sh <path to provconvert>
cd "$(dirname "$0")" || exit 1
for f in *.provn; do "$1" -infile "$f" -outfile "${f%.provn}.svg" || exit 1; done
