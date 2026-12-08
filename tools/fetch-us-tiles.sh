#!/usr/bin/env bash
# Download the BRouter routing tiles that cover the lower 48 US states (plus a margin) into a folder,
# e.g. a USB stick:   tools/fetch-us-tiles.sh /media/usb/RoadtripGrid/segments
# Resumable: re-run it and finished tiles are skipped, partial ones continue. Tiles that don't exist
# on the server (open ocean) are skipped. Expect several GB; check free space first.
set -u
dest="${1:?usage: $0 <destination folder>}"
base="${SEGMENTS_URL:-https://brouter.de/brouter/segments4}"
mkdir -p "$dest"
for lat in 25 30 35 40 45; do
  for lon in 125 120 115 110 105 100 95 90 85 80 75 70 65; do
    name="W${lon}_N${lat}.rd5"
    [ -f "$dest/$name" ] && { echo "have $name"; continue; }
    echo "get  $name"
    code=$(curl -sS -L -C - -o "$dest/$name.part" -w '%{http_code}' "$base/$name")
    case "$code" in
      200|206) mv "$dest/$name.part" "$dest/$name" ;;
      416) mv "$dest/$name.part" "$dest/$name" ;;   # already complete
      404) echo "  (no data for $name)"; rm -f "$dest/$name.part" ;;
      *) echo "  failed ($code); re-run to retry" ;;
    esac
  done
done
du -sh "$dest"
