"""Check the signed bundle's merged manifest, bytecode and universal test APK before release."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET
from zipfile import ZipFile


def require(condition, message):
    if not condition:
        raise SystemExit(message)


a = "{http://schemas.android.com/apk/res/android}"
stage = Path(sys.argv[1])
manifest = ET.parse(stage / "merged.xml").getroot()
source = ET.parse("AndroidManifest.xml").getroot()
for field in ("package", a + "versionCode", a + "versionName"):
    require(manifest.get(field) == source.get(field), f"Merged {field} changed")
require(manifest.get("package") == "io.github.mkarpowi.mdink", "Unexpected package ID")
require(not any(e.tag.startswith("uses-permission") for e in manifest), "Unexpected permission")
require(manifest.find("queries") is None, "Unexpected service queries")
require(all(e.get(a + "scheme") in (None, "content") for e in manifest.iter("data")), "Unexpected intent scheme")
sdk = manifest.find("uses-sdk")
require(sdk.get(a + "minSdkVersion") == "33" and int(sdk.get(a + "targetSdkVersion")) >= 36, "Check Android SDK levels")
app = manifest.find("application")
for attr in ("debuggable", "testOnly", "allowBackup", "usesCleartextTraffic"):
    require(app.get(a + attr, "false" if attr in ("debuggable", "testOnly") else None) == "false", f"Check {attr}")
require(app.get(a + "label") == "Emdillo", "Check app name")
require((stage / "assets/privacy.txt").read_bytes() == Path("variants/offline/privacy.txt").read_bytes(), "Check privacy text")
require(manifest.get(a + "versionName") in (stage / "assets/notices.txt").read_text().splitlines()[0], "Stale About text")

with ZipFile(stage / "emdillo.aab") as bundle, ZipFile(stage / "emdillo.apk") as apk:
    require(bundle.testzip() is None and apk.testzip() is None, "Archive corruption")
    for archive in (bundle, apk):
        require(not any(f.endswith(".so") for f in archive.namelist()), "Review native library ABI and page alignment")
    dex = [f for f in bundle.namelist() if f.endswith(".dex")]
    require(dex == ["base/dex/classes.dex"], "Unexpected bytecode layout")
    code = bundle.read(dex[0])
    require(code == apk.read("classes.dex"), "Different code in the universal APK")
    for feature in (b"/Gpt;", b"/Talk;", b"/Account;", b"/Voice;", b"/Voices;", b"android/speech/", b"openai.com",
                    b"/Chat;", b"/Claude;", b"/Minds;", b"/Vault;", b"anthropic.com"):
        require(feature not in code, f"Unexpected Play integration {feature!r}")
    assets = {p.relative_to(stage).as_posix() for p in (stage / "assets").rglob("*") if p.is_file()}
    require(assets == {n for n in apk.namelist() if n.startswith("assets/")}, "Unexpected or missing APK assets")
    require(assets == {n[5:] for n in bundle.namelist() if n.startswith("base/assets/")}, "Unexpected or missing bundle assets")
    for name in assets:
        require((stage / name).read_bytes() == bundle.read("base/" + name) == apk.read(name), f"Asset changed: {name}")
    print(f"Checked the offline manifest, DEX and {len(assets)} assets in the bundle and APK.")
