import argparse
import plistlib
import shutil
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZipFile


def main():
    parser = argparse.ArgumentParser(description="Package an unsigned BookDock main-app IPA.")
    parser.add_argument("archive", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("version")
    parser.add_argument("build")
    args = parser.parse_args()

    source = args.archive / "Products/Applications/BookDock.app"
    info_path = source / "Info.plist"
    info = plistlib.loads(info_path.read_bytes())
    expected = {
        "CFBundleIdentifier": "local.bookdock.BookDock",
        "CFBundleExecutable": "BookDock",
        "CFBundleShortVersionString": args.version,
        "CFBundleVersion": args.build,
        "BookDockAppGroup": "",
        "DTPlatformName": "iphoneos",
    }
    for key, value in expected.items():
        if info.get(key) != value:
            raise SystemExit(f"Unexpected {key}: {info.get(key)!r}, expected {value!r}")

    subprocess.run(["xcrun", "lipo", str(source / "BookDock"), "-verify_arch", "arm64"], check=True)
    for resource in ("Assets.car", "reader-core.js"):
        if not (source / resource).is_file():
            raise SystemExit(f"Missing archive resource: {resource}")

    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="bookdock-ipa-", dir=args.output.parent) as temp:
        staging = Path(temp)
        payload = staging / "Payload"

        def omit_extensions(directory, names):
            return {"PlugIns"}.intersection(names) if Path(directory) == source else set()

        package = payload / "BookDock.app"
        shutil.copytree(source, package, symlinks=True, ignore=omit_extensions)
        if any(path.name in {"_CodeSignature", "embedded.mobileprovision"} for path in package.rglob("*")):
            raise SystemExit("The IPA must not contain a signature or provisioning profile")

        info["NSSupportsLiveActivities"] = False
        (package / "Info.plist").write_bytes(plistlib.dumps(info, fmt=plistlib.FMT_BINARY))

        ipa = staging / args.output.name
        subprocess.run(["ditto", "-c", "-k", "--norsrc", "--keepParent", str(payload), str(ipa)], check=True)
        with ZipFile(ipa) as bundle:
            corrupt = bundle.testzip()
            if corrupt:
                raise SystemExit(f"Corrupt IPA member: {corrupt}")
            bundle.getinfo("Payload/BookDock.app/BookDock")
        ipa.replace(args.output)


if __name__ == "__main__":
    main()
