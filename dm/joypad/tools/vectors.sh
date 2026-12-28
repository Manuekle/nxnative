#!/bin/sh
# Writes dm/joypad/profiles/vectors.json from the iPhone app's own code (vectors.swift): the Android app's tests check against it.
# With --check it writes nothing and fails when the file is out of date.
set -e
cd "$(dirname "$0")/.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cp tools/vectors.swift "$work/main.swift"
s=Sources
xcrun swiftc -O -swift-version 5 -o "$work/vectors" "$work/main.swift" $s/Model/Pad.swift $s/Model/Profiles.swift $s/Layout/PadLayout.swift \
    $s/Input/KeyMapper.swift $s/Input/RumbleMixer.swift $s/Input/MotionFrame.swift $s/Link/Wire.swift
if [ "$1" = "--check" ]; then
    "$work/vectors" profiles/games.json "$work/vectors.json" >/dev/null
    cmp "$work/vectors.json" profiles/vectors.json || { echo "profiles/vectors.json is out of date: run dm/joypad/tools/vectors.sh"; exit 1; }
    echo "vectors: up to date"
else
    "$work/vectors" profiles/games.json profiles/vectors.json
fi
