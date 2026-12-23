#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Generate the catalog from the same production images used by Android, and
# take the text font with all its weights: bold needs more than one.
set -euo pipefail
cd "$(dirname "$0")/.."
catalog=ios/build/Assets.xcassets
mkdir -p "$catalog/AppIcon.appiconset" "$catalog/Paper.colorset"
meta='"info":{"author":"xcode","version":1}'
echo "{$meta}" > "$catalog/Contents.json"
sips -z 1024 1024 media-sources/icon.png --out "$catalog/AppIcon.appiconset/Icon.png" >/dev/null
cat > "$catalog/AppIcon.appiconset/Contents.json" <<JSON
{$meta,"images":[{"idiom":"universal","platform":"ios","size":"1024x1024","filename":"Icon.png"}]}
JSON
cat > "$catalog/Paper.colorset/Contents.json" <<JSON
{$meta,"colors":[
{"idiom":"universal","color":{"color-space":"srgb","components":{"red":"0xFB","green":"0xF6","blue":"0xEF","alpha":"1.0"}}},
{"idiom":"universal","appearances":[{"appearance":"luminosity","value":"dark"}],"color":{"color-space":"srgb","components":{"red":"0x17","green":"0x11","blue":"0x0E","alpha":"1.0"}}}
]}
JSON
cp "media-sources/fonts/AtkinsonHyperlegibleNext[wght].ttf" ios/build/atkinson.ttf
for source in app/src/main/res/drawable-nodpi/*.webp media-sources/pieces/*.svg; do
    name=$(basename "$source")
    dir="$catalog/${name%.*}.imageset"
    mkdir -p "$dir"
    if [[ "$name" = *.svg ]]; then
        cp "$source" "$dir/$name"
    else
        name="${name%.*}.png"
        sips -s format png "$source" --out "$dir/$name" >/dev/null
    fi
    echo "{$meta,\"images\":[{\"idiom\":\"universal\",\"filename\":\"$name\"}],\"properties\":{\"preserves-vector-representation\":true}}" > "$dir/Contents.json"
done
