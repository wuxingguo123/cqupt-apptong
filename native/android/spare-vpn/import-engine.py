import argparse
import hashlib
import io
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile


SPARE_PREVIEW_HASH = "f50030766f35cf4b84f1be8ab2d265b7d59559b8a6a2b5c58fdb26734f7a2b29"
BINDINGS = "hacker/silverwolf/punklorde/vpnengine/"


def build_aar(apk, converted_jar, output):
    with apk.open("rb") as source:
        if hashlib.file_digest(source, "sha256").hexdigest() != SPARE_PREVIEW_HASH:
            raise ValueError("Use the supplied Spare v1.0.1-preview.123 APK")

    classes = io.BytesIO()
    with ZipFile(converted_jar) as converted, ZipFile(classes, "w", ZIP_DEFLATED) as selected:
        names = converted.namelist()
        if not {f"{BINDINGS}Vpnengine.class", "go/Seq.class"}.issubset(names):
            raise ValueError("The JAR must include all DEX files from the Spare APK")
        for name in names:
            if name.startswith((BINDINGS, "go/")) and name.endswith(".class"):
                selected.writestr(name, converted.read(name))

    with ZipFile(apk) as original, ZipFile(output, "x", ZIP_DEFLATED) as library:
        library.writestr("AndroidManifest.xml", '<manifest package="cn.cqupt.apptong.sparevpn.engine" />')
        library.writestr("classes.jar", classes.getvalue())
        library.writestr("jni/arm64-v8a/libgojni.so", original.read("lib/arm64-v8a/libgojni.so"))
        library.writestr("assets/licenses/spare-vpn/LICENSE", original.read("assets/licenses/punklorde/LICENSE"))
        library.writestr("assets/licenses/spare-vpn/NOTICE", "The VPN engine is based on Spare (Punklorde) by Zrurf. "
                        "The integration is independently maintained and is not endorsed by the original author.\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Prepare the Spare VPN engine for a local non-commercial Android build")
    parser.add_argument("apk", type=Path)
    parser.add_argument("converted_jar", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    build_aar(args.apk, args.converted_jar, args.output)
