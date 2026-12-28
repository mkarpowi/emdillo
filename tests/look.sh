#!/bin/bash
# The page in a real browser with the real core: CHROME=/path/to/chrome-headless-shell tests/look.sh OUT [other page.css] (after run.sh has compiled into OUT)
here=$(cd "$(dirname "$0")/.." && pwd); cp=$(ls "$here"/libs/*.jar | tr '\n' ':'); : "${CHROME:?set CHROME to Chrome or chrome-headless-shell, 105 or later}"
java -Xmx256m -Dsun.net.httpserver.nodelay=true -Dmdink="$here" -cp "$cp:$1/classes" io.github.mkarpowi.mdink.LookTest "$CHROME" ${2:+"$2"}
