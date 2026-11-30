#!/usr/bin/env bash
# Checks the four release jars after `./gradlew build` and `./gradlew -p neoforge build`:
# the files each one must carry, the ones it must not, and that the version in its metadata is the one in gradle.properties.
# Usage: bash scripts/check_jars.sh
set -u
cd "$(dirname "$0")/.."

version=$(sed -n 's/^version=//p' gradle.properties | tr -d '\r')
[ -n "$version" ] || { echo "no version in gradle.properties"; exit 1; }
fail=0
err() { echo "FAIL: $*"; fail=1; }

# find <dir> <name> -> the jar (not -sources, -dev, -javadoc) for the current version
jar_of() {
  local f="$1/skinset-$2-$version.jar"
  [ -f "$f" ] && echo "$f"
}

has() { grep -qxF -- "$2" <<<"$1"; }

# check <label> <jar> <metadata file> <required entries...> -- <forbidden prefixes...>
check() {
  local label="$1" jar="$2" meta="$3"; shift 3
  local listing; listing=$(unzip -Z1 "$jar") || { err "$label: cannot read $jar"; return; }
  local mode=need
  for e in "$@"; do
    if [ "$e" = "--" ]; then mode=deny; continue; fi
    if [ "$mode" = need ]; then
      has "$listing" "$e" || err "$label: missing $e"
    else
      if grep -q -- "^$e" <<<"$listing"; then err "$label: must not contain $e"; fi
    fi
  done
  if grep -q -- '/\.omc/\|^\.omc/' <<<"$listing"; then err "$label: tool state (.omc/) got packed into the jar"; fi
  unzip -p "$jar" "$meta" 2>/dev/null | grep -qF -- "$version" || err "$label: $meta does not carry version $version"
  echo "checked $label: $jar"
}

fabric=$(jar_of build/libs fabric) || err "fabric jar for $version not found in build/libs"
paper=$(jar_of paper/build/libs paper) || err "paper jar for $version not found in paper/build/libs"
velocity=$(jar_of velocity/build/libs velocity) || err "velocity jar for $version not found in velocity/build/libs"
neoforge=$(jar_of neoforge/build/libs neoforge) || err "neoforge jar for $version not found in neoforge/build/libs"

[ -n "${fabric:-}" ] && check fabric "$fabric" fabric.mod.json \
  fabric.mod.json skinset.mixins.json skinset.client.mixins.json skinset.client.refresh.mixins.json \
  dev/skinset/protocol/Frames.class dev/skinset/refresh/RefreshService.class LICENSE_skinset \
  -- dev/skinset/gametest
[ -n "${paper:-}" ] && check paper "$paper" plugin.yml \
  plugin.yml dev/skinset/protocol/Frames.class dev/skinset/refresh/RefreshService.class \
  -- net/minecraft dev/skinset/client
[ -n "${velocity:-}" ] && check velocity "$velocity" velocity-plugin.json \
  velocity-plugin.json config.properties dev/skinset/protocol/Frames.class dev/skinset/refresh/RefreshService.class \
  -- dev/skinset/client net/minecraft
[ -n "${neoforge:-}" ] && check neoforge "$neoforge" META-INF/neoforge.mods.toml \
  META-INF/neoforge.mods.toml skinset.mixins.json skinset.client.mixins.json skinset.client.refresh.mixins.json skinset.neoforge.mixins.json \
  assets/skinset/icon.png dev/skinset/refresh/RefreshService.class dev/skinset/refresh/RefreshJobs.class \
  -- fabric.mod.json

if [ "$fail" -ne 0 ]; then echo "check_jars: FAILED"; exit 1; fi
echo "check_jars: OK ($version)"
