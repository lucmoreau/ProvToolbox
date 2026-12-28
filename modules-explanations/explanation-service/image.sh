#!/usr/bin/env bash
# image.sh <image>: the explanation service as an image, of no catalogue: a catalogue's jars are given to the container
# (README.md). ProvToolbox must be built and installed (mvn install); MAVEN_ARGS: further options of Maven. The lexicon is
# copied into the image: every container has a copy of its own. With "-" for <image>, target/image is made, and no image.
set -euo pipefail
[ $# = 1 ] || { sed -n '2,4p' "$0" | sed 's/^# //' >&2; exit 2; }
here="$(cd "$(dirname "$0")" && pwd)"; stage="$here/target/image"
jar="$(find "$here/target" -maxdepth 1 -name 'explanation-service-*.jar' ! -name '*-sources.jar' ! -name '*-javadoc.jar' 2>/dev/null)"
[ -f "$jar" ] || { echo "no jar, or several, of the explanation service in $here/target: mvn clean install in ProvToolbox first" >&2; exit 1; }
rm -rf "$stage"; mkdir -p "$stage"
( cd "$here" && mvn -q dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory="$stage/lib" )
cp "$jar" "$stage/lib/"
"$here/ownCopy.sh" "$here/../nlg-wrapper/dictionary" "$stage/lexicon"
chmod -R a+rX "$stage"
java="$(python3 - "$stage/lib" <<'PY'
import glob, sys, zipfile
most = 17
for jar in glob.glob(sys.argv[1] + "/*.jar"):
    with zipfile.ZipFile(jar) as z:
        for name in z.namelist():       # the classes that any Java loads, not those kept apart for later ones
            if name.endswith(".class") and not name.startswith("META-INF/") and name != "module-info.class":
                with z.open(name) as c: most = max(most, c.read(8)[7] - 44)
print(next(v for v in (17, 21, 25, 29) if v >= most))
PY
)"
echo "the libraries ask for Java $java"
[ "$1" != - ] || exit 0
docker build -f "$here/Dockerfile" --build-arg JAVA="$java" --build-arg COMMIT="$(git -C "$here" rev-parse --short HEAD)" -t "$1" "$stage"
