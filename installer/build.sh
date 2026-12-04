#!/usr/bin/env bash
# Builds dist/DonutClientInstaller.exe — a single Windows program that
# installs Donut Client, Fabric API and Fabric Loader, with no downloads at
# install time. Runs on Linux, macOS or Windows (Git Bash / WSL).
#
# Needs: JDK 25, Go 1.24+, curl, and the MinGW resource compiler
#        (Debian/Ubuntu: apt install binutils-mingw-w64-x86-64).
#
#   installer/build.sh               build the mod, then the installer
#   SKIP_GRADLE=1 installer/build.sh reuse the jar already in build/libs
set -euo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
root=$(dirname "$here")
prop() { sed -n "s/^$1=//p" "$root/gradle.properties" | tr -d '\r'; }

mod_version=$(prop version)
mc_version=$(prop minecraft_version)
api_version=$(prop fabric_api_version)
loader_version=$(prop installer_loader_version)
windres=${WINDRES:-x86_64-w64-mingw32-windres}
command -v "$windres" >/dev/null || { echo "error: $windres not found (apt install binutils-mingw-w64-x86-64)" >&2; exit 1; }

echo "==> Donut Client $mod_version for Minecraft $mc_version (Fabric Loader $loader_version, Fabric API $api_version)"

# 1. The mod itself.
if [ -z "${SKIP_GRADLE:-}" ]; then
  (cd "$root" && ./gradlew build)
fi
mod_jar="donutclient-$mod_version.jar"
[ -f "$root/build/libs/$mod_jar" ] || { echo "error: build/libs/$mod_jar is missing" >&2; exit 1; }

# 2. Everything the installer carries. Fabric API is checked against the
#    checksum Fabric publishes next to it.
payload="$here/payload"
find "$payload" -mindepth 1 ! -name README.txt -delete
cp "$root/build/libs/$mod_jar" "$payload/"
api_jar="fabric-api-$api_version.jar"
api_url="https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/$api_version/$api_jar"
echo "==> Downloading $api_jar"
curl -fsSL --retry 3 -o "$payload/$api_jar" "$api_url"
echo "$(curl -fsSL --retry 3 "$api_url.sha512")  $payload/$api_jar" | sha512sum -c - >/dev/null
echo "==> Downloading the Fabric Loader launcher profile"
curl -fsSL --retry 3 -o "$payload/fabric-profile.json" \
  "https://meta.fabricmc.net/v2/versions/loader/$mc_version/$loader_version/profile/json"

cd "$here"
go run ./tools/mkassets -ico winres/icon.ico -png payload/profile-icon.png:128
cat > payload/manifest.json <<JSON
{
  "modVersion": "$mod_version",
  "minecraftVersion": "$mc_version",
  "loaderVersion": "$loader_version",
  "fabricApiVersion": "$api_version",
  "modJar": "$mod_jar",
  "fabricApiJar": "$api_jar",
  "fabricProfile": "fabric-profile.json",
  "profileIcon": "profile-icon.png"
}
JSON

# 3. Windows resources: icon, manifest and the version shown in Properties.
numeric=${mod_version%%[!0-9.]*}
IFS=. read -r v1 v2 v3 _ <<<"$numeric"
file_version="${v1:-0},${v2:-0},${v3:-0},0"
cat > winres/installer.rc <<RC
1 ICON "icon.ico"
1 24 "app.manifest"
1 VERSIONINFO
FILEVERSION $file_version
PRODUCTVERSION $file_version
FILEOS 0x40004
FILETYPE 0x1
BEGIN
  BLOCK "StringFileInfo"
  BEGIN
    BLOCK "040904b0"
    BEGIN
      VALUE "FileDescription", "Donut Client Installer"
      VALUE "ProductName", "Donut Client"
      VALUE "FileVersion", "$mod_version"
      VALUE "ProductVersion", "$mod_version"
      VALUE "InternalName", "DonutClientInstaller"
      VALUE "OriginalFilename", "DonutClientInstaller.exe"
    END
  END
  BLOCK "VarFileInfo"
  BEGIN
    VALUE "Translation", 0x409, 1200
  END
END
RC
# The .rc uses no macros, so skip the C preprocessor (which would need gcc).
(cd winres && "$windres" --preprocessor=cat -O coff -i installer.rc -o ../rsrc_windows_amd64.syso)

# 4. Test, then build.
go vet ./...
go test ./...
mkdir -p "$root/dist"
out="$root/dist/DonutClientInstaller.exe"
GOOS=windows GOARCH=amd64 CGO_ENABLED=0 \
  go build -trimpath -ldflags "-s -w -H windowsgui" -o "$out" .
echo "==> Built $out ($(du -h "$out" | cut -f1))"
