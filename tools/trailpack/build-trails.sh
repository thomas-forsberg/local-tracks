#!/usr/bin/env bash
# Builds the trail files from Geofabrik's Norway extract of OpenStreetMap, into a folder to publish.
# Needs osmium (osmium-tool) and Java 21. Usage: tools/trailpack/build-trails.sh [output dir]
set -euo pipefail
OUT="${1:-build/trails-site}"
mkdir -p "$OUT" && OUT="$(cd "$OUT" && pwd)"
cd "$(dirname "$0")/../.."
WORK="$PWD/build/trailpack"
mkdir -p "$WORK" "$OUT/trails"

if [ ! -f "$WORK/norway.osm.pbf" ]; then
  curl -fsSL -A "Sporlos/1 github.com/thomas-forsberg/local-tracks" -o "$WORK/norway.osm.pbf" \
    https://download.geofabrik.de/europe/norway-latest.osm.pbf
fi
OSM_DATE=$(osmium fileinfo -g header.option.osmosis_replication_timestamp "$WORK/norway.osm.pbf")

osmium tags-filter --overwrite -o "$WORK/trails.osm.pbf" "$WORK/norway.osm.pbf" w/highway=path,track,bridleway,footway
osmium add-locations-to-ways --overwrite -f opl,add_metadata=false -o "$WORK/trails.opl" "$WORK/trails.osm.pbf"
./gradlew -q :trailpack:run --args="$WORK/trails.opl $OUT/trails $OSM_DATE"

cat > "$OUT/index.html" <<HTML
<!DOCTYPE html>
<html lang="en"><meta charset="utf-8"><title>Sporløs trail data</title>
<p>Trail files for the <a href="https://github.com/thomas-forsberg/local-tracks">Sporløs</a> app, built from
OpenStreetMap data of $OSM_DATE.</p>
<p>Data © <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>, available under the
<a href="https://opendatacommons.org/licenses/odbl/">Open Database License</a>.</p>
</html>
HTML
