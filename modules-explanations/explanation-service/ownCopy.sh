#!/bin/sh
# ownCopy.sh <archive folder> <folder>: a copy of the English lexicon for ONE explanation service (or one build's tests).
# <archive folder> is ProvToolbox's modules-explanations/nlg-wrapper/dictionary: it is only read. The copy is checked by its
# digest and marked read-only. Never point a program that writes at it (README.md, The lexicon).
set -eu
[ $# = 2 ] || { echo "usage: $0 <archive folder> <folder>" >&2; exit 2; }
from="$1"; to="$2"; name=lexAccess2013
DATA=4f4f9663b9728e27937a79816bf8add139c878259e043d5668f344b62562d45a
SCRIPT=f6a6d42f98d8248fd9e330f1b079c521f3a2bb1eb52619b8f17258ceb2491989
digest() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }
if [ -f "$to/$name.properties" ]; then echo "there is a copy in $to"; exit 0; fi   # written last: the copy is whole
for f in "$name.data.zip" "$name.script"; do [ -f "$from/$f" ] || { echo "no $from/$f (the build of nlg-wrapper fetches it)" >&2; exit 1; }; done
mkdir -p "$to"
unzip -q -o "$from/$name.data.zip" -d "$to"
cp "$from/$name.script" "$to/$name.script"
# (the database, not the archive: each machine makes its own archive of it)
for f in "$name.data:$DATA" "$name.script:$SCRIPT"; do
  [ "$(digest "$to/${f%%:*}")" = "${f##*:}" ] || { echo "$to/${f%%:*} is not the lexicon expected (its digest differs)" >&2; exit 1; }
done
printf 'version=2.2.8\nmodified=no\nreadonly=true\n' > "$to/$name.properties"
echo "lexicon copied to $to"
