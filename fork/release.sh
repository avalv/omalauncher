#!/usr/bin/env bash
set -euo pipefail

usage() { echo "usage: fork/release.sh <build number> [notes]" >&2; exit 2; }
[ $# -ge 1 ] && [[ $1 =~ ^[1-9][0-9]?$ ]] || usage
BUILD=$1
NOTES=${2:-}
REPO=avalv/omalauncher
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

[ "$(git branch --show-current)" = avalv ] || { echo "release from the avalv branch" >&2; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "commit or stash your changes first" >&2; exit 1; }

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/java-25-openjdk-amd64}"

UPSTREAM=$(sed -n 's/^ *versionName = "\(.*\)"$/\1/p' app/build.gradle.kts | head -1)
VERSION="$UPSTREAM-avalv.$BUILD"
TAG="$VERSION"
git rev-parse -q --verify "refs/tags/$TAG" >/dev/null && { echo "tag $TAG exists; pick the next build number" >&2; exit 1; }

./gradlew -q :app:assembleFossRelease -PforkBuild="$BUILD"

mkdir -p dist
APK="dist/omalauncher-avalv-$VERSION.apk"
cp app/build/outputs/apk/foss/release/app-foss-release.apk "$APK"
(cd dist && sha256sum "$(basename "$APK")" > "$(basename "$APK").sha256")

BODY=$(mktemp)
trap 'rm -f "$BODY"' EXIT
{
  [ -n "$NOTES" ] && printf '%s\n\n' "$NOTES"
  echo "Omalauncher A $VERSION: upstream $UPSTREAM ($(git rev-parse --short main)) with the fork's changes."
  echo "Package dev.omalauncher.avalv, installs beside the Play version."
  echo
  echo "Fork changes:"
  git log --format='- %s' main..HEAD
} > "$BODY"

git tag -a "$TAG" -m "Omalauncher A $VERSION"
git push -q origin avalv "refs/tags/$TAG"
gh release create "$TAG" -R "$REPO" --title "Omalauncher A $VERSION" --notes-file "$BODY" "$APK" "$APK.sha256"
echo "released $TAG: https://github.com/$REPO/releases/tag/$TAG"
