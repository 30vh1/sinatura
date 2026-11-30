#!/bin/sh
# Copies files into the booted Simulator's Files app ("On My iPhone"), e.g. a PDF and a .p12.
#   ios/tools/sim-add-files.sh docs/play-review/test-signer.p12 ios/samples/*.pdf
set -e
DIR=$(xcrun simctl get_app_container booted com.apple.DocumentsApp groups | awk '/LocalStorage/ {sub(/^[^\/]*/, ""); print}')
[ -n "$DIR" ] || { echo "Boot a Simulator and open the Files app once first."; exit 1; }
mkdir -p "$DIR/File Provider Storage"
cp "$@" "$DIR/File Provider Storage/"
echo "Copied $# file(s). In the Simulator: Files › On My iPhone."
