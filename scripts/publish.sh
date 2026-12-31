set -euo pipefail
cd stable-out
code=$(python3 -c 'import json; print(json.load(open("stable-update.json"))["versionCode"])')
tag="sona-stable-$code"
apk="SONA-$code.apk"
if gh release view "$tag" >/dev/null 2>&1; then
  echo "Immutable release already exists; refusing overwrite"; exit 1
fi
# Never move a previously published channel backwards.
mkdir -p old verify
if gh release view sona-stable-channel >/dev/null 2>&1; then
  gh release download sona-stable-channel -p stable-update.json --dir old
  python3 -c 'import json; a=json.load(open("old/stable-update.json")); b=json.load(open("stable-update.json")); assert a["versionCode"]<b["versionCode"] and a["certificateSha256"]==b["certificateSha256"]'
fi
gh release create "$tag" "$apk" --target "$GITHUB_SHA" --title "SONA $code Stable" --notes-file ../RELEASE_NOTES.md
gh release download "$tag" -p "$apk" --dir verify
cmp "$apk" "verify/$apk"
if gh release view sona-stable-channel >/dev/null 2>&1; then
  gh release upload sona-stable-channel stable-update.json --clobber
else
  gh release create sona-stable-channel stable-update.json --target "$GITHUB_SHA" --title 'SONA Stable update channel' --notes 'Fixed SONA update manifest'
fi
gh release download sona-stable-channel -p stable-update.json --dir verify
cmp stable-update.json verify/stable-update.json
