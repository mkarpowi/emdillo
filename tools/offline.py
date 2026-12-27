"""Assemble the Play edition in a clean staging directory, leaving the full app intact."""
from pathlib import Path
import re
import shutil
import sys
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
stage = Path(sys.argv[1])
assets = stage / "assets"
shutil.copytree(root / "assets", assets)
shutil.copyfile(root / "variants/offline/privacy.txt", assets / "privacy.txt")

android = "http://schemas.android.com/apk/res/android"
ET.register_namespace("android", android)
manifest = ET.parse(root / "AndroidManifest.xml")
top = manifest.getroot()
for element in list(top):
    if element.tag in {"uses-permission", "uses-feature", "queries"}:
        top.remove(element)
for activity in top.findall("application/activity"):
    for intent in activity.findall("intent-filter"):
        if any(data.get(f"{{{android}}}scheme") == "mdink" for data in intent.findall("data")):
            activity.remove(intent)
if any(e.tag.startswith("uses-permission") for e in top):
    raise SystemExit("Unexpected permission in the offline manifest")
manifest.write(stage / "AndroidManifest.xml", encoding="utf-8", xml_declaration=True)


def omit(text, pattern, count):
    text, found = re.subn(pattern, "", text, flags=re.DOTALL)
    if found != count:
        raise SystemExit(f"Review the offline variant. Expected {count} matches for {pattern}, found {found}")
    return text


html = omit((assets / "page.html").read_text(), r"<!-- Talk -->.*?<!-- /Talk -->", 2)
html = omit(html, r'<symbol id="i-(?:talk|gpt|wave)"[^>]*>.*?</symbol>', 3)
html = omit(html, r'<button (?:id="b-talk"|data-k="a")[^>]*>.*?</button>', 2)
js = omit((assets / "page.js").read_text(), r"// <Talk>.*?// </Talk>", 3)
if re.search(r"ChatGPT|OpenAI|Claude|Anthropic|App\.(?:listen|speak|signIn|account|ask|talk|mind|key)\(", html + js, re.I):
    raise SystemExit("Unexpected integration in offline assets")
(assets / "page.html").write_text(html)
(assets / "page.js").write_text(js)
notices = assets / "notices.txt"
title, _, licenses = notices.read_text().split("\n", 2)
notices.write_text(title + "\nThe offline edition reads and writes the files you select. See Settings for the privacy policy.\n" + licenses)
