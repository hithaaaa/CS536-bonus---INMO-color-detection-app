#!/usr/bin/env bash
# BONUS-PartA
set -euo pipefail

if [[ $# != 3 ]]; then
    echo "Usage: $0 PHONE_ADB_SERIAL GLASSES_ADB_SERIAL PHONE_WIFI_IP" >&2
    exit 2
fi
phone=$1
glasses=$2
phone_ip=$3
if [[ "$phone" == "$glasses" ]]; then
    echo "Use distinct ADB serials for the phone and glasses." >&2
    exit 2
fi
command -v adb >/dev/null
command -v scrcpy >/dev/null

adb -s "$phone" shell am start -W -n org.inmoscenecolors.phone/.MainActivity
adb -s "$glasses" shell am force-stop org.inmoscenecolors.glasses
adb -s "$glasses" shell am start -W -n org.inmoscenecolors.glasses/.MainActivity \
    --es url "ws://$phone_ip:8080/ingest" --ez autostart true \
    --ez outlines "${OUTLINES:-true}"
exec scrcpy --serial "$phone" --no-control --no-audio
