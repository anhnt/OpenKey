#!/bin/bash
# Exercises the macOS keystroke rewrite against an offscreen AppKit field.
set -euo pipefail
cd "$(dirname "$0")/../.."

build_dir=$(mktemp -d "${TMPDIR:-/tmp}/vikey-macos.XXXXXX")
trap 'rm -rf "$build_dir"' EXIT
xcrun clang++ -std=c++17 -fobjc-arc -IEngine -IEngine/platforms \
    -framework Cocoa -framework Carbon -framework ApplicationServices \
    Tools/macos/spotlight_replacement.mm App/Core/VikeyCore.mm \
    Engine/Engine.cpp Engine/Vietnamese.cpp Engine/SmartSwitchKey.cpp \
    -o "$build_dir/spotlight_replacement"
"$build_dir/spotlight_replacement"
