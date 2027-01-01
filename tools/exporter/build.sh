#!/bin/bash
# Fordítás Linuxon (mono-devel, libnewtonsoft-json5.0-cil, dotnet-sdk-8.0). Használat: ./build.sh <kimeneti mappa>
set -e
OUT=$(realpath -m "${1:?kimeneti mappa}")
HERE=$(dirname "$(realpath "$0")")
WORK=$(mktemp -d)
git clone -q --recurse-submodules https://github.com/dariowouters/ts-map.git "$WORK/tsmap"
git -C "$WORK/tsmap" checkout -q ae8b4c0
# A térképen rejtett utak is járhatók lehetnek, az útvonaltervezéshez kellenek.
sed -i -E 's/if \(item\.Valid && !item\.Hidden\) Mapper\.(Roads|Prefabs)\.Add/if (item.Valid \&\& (!item.Hidden || EuroNavExport.Program.KeepHidden)) Mapper.\1.Add/' "$WORK/tsmap/TsMap/TsSector.cs"
# A cégikonokat az alkalmazás rajzolja, a térképképekre nem kellenek.
sed -i 's/if (b == null || /if (b == null || mapOverlay.OverlayType == OverlayType.Company || /' "$WORK/tsmap/TsMap/TsMapRenderer.cs"
# A képek nagyobb darabokban készülnek, a betűméret mégis egyetlen kép méretéhez igazodjon.
sed -i 's/GetZoomIndex(clip, scale)/GetZoomIndex(EuroNavExport.TileImages.ZoomClip(clip), scale)/' "$WORK/tsmap/TsMap/TsMapRenderer.cs"
grep -q 'TileImages.ZoomClip' "$WORK/tsmap/TsMap/TsMapRenderer.cs"
grep -q 'OverlayType.Company ||' "$WORK/tsmap/TsMap/TsMapRenderer.cs"
grep -q 'Program.KeepHidden' "$WORK/tsmap/TsMap/TsSector.cs"
mkdir -p "$OUT"
CSC=$(find /usr/lib/dotnet /usr/share/dotnet -name csc.dll 2>/dev/null | sort | tail -1)
A=/usr/lib/mono/4.7.2-api
JSON=/usr/lib/cli/Newtonsoft.Json-5.0/Newtonsoft.Json.dll
REFS=$(for r in mscorlib System System.Core System.Drawing System.Windows.Forms System.Xml System.Xml.Linq Microsoft.CSharp System.Data System.IO.Compression System.IO.Compression.FileSystem System.Net.Http; do echo -r:$A/$r.dll; done)
dotnet "$CSC" -nologo -nostdlib -noconfig -langversion:7.3 -unsafe -platform:x64 -optimize -target:exe -out:"$OUT/EuroNavExport.exe" \
  $REFS -r:$JSON -nowarn:0168,0169,0414,0649 "$HERE"/*.cs $(find "$WORK/tsmap/TsMap" -name '*.cs' ! -path '*/Properties/*')
cp $JSON "$WORK/tsmap/libs/libdeflate.dll" "$WORK/tsmap/docs/custom_resources.zip" "$OUT/"
cp "$WORK/tsmap/LICENSE" "$OUT/LICENSE-ts-map.txt"
rm -rf "$WORK"
