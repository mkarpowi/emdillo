#!/bin/bash
# APK with Talk by default. PLAY=1 produces the offline Play bundle and its universal APK.
exec bash "$(dirname "$0")/tools/package.sh"
