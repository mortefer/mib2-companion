#!/usr/bin/env python3
"""Build the "Add SSH key" SD card package.

    python3 build.py [--out DIR] [key.pub ...]

Writes out/sdcard/ (the card's contents) and out/add-ssh-key.zip, or to DIR. The keys
given are put in AddSSHKey/keys. Without any, the package is the template the
phone app adds its own key to: metainfo2.txt does not list the keys, so it is
the same for everyone.

metainfo2.txt follows MIB Cluster Map's tools/make_metainfo.py (GPL-3.0): the
MIB2 Toolbox's signed header (MIT, thirdparty/), then a second [common]
section that names the final script.
"""
import hashlib, pathlib, shutil, sys, zipfile

HERE = pathlib.Path(__file__).resolve().parent
ARGS = sys.argv[1:]
OUT = pathlib.Path(ARGS.pop(0) and ARGS.pop(0)).resolve() if ARGS[:1] == ["--out"] else HERE / "out"
CARD = OUT / "sdcard"
PKG = CARD / "AddSSHKey"


def sha1(path):
    return hashlib.sha1(path.read_bytes()).hexdigest()


def metainfo():
    final = PKG / "final"
    note = PKG / "GEM" / "AddSSHKey.txt"  # Source is relative to GEM/0/default
    scripts = sorted(final.glob("*.sh"))
    for p in scripts + [note]:
        data = p.read_bytes()
        if b"\r" in data or any(c > 127 for c in data):
            sys.exit(f"{p}: must be LF and ASCII")
    hashes = final / "hashes.txt"
    hashes.write_bytes("".join(
        f'FileName = "{p.name}"\nFileSize = "{p.stat().st_size}"\nCheckSum = "{sha1(p)}"\n\n'
        for p in scripts).encode())
    size = sum(p.stat().st_size for p in scripts + [hashes])
    body = f'''[common]
skipSaveTrainName = "true"
vendor = "MQB.Coding"
skipCheckSignatureAndVariant = "true"
region = "Europe"
region2 = "RoW"
region3 = "USA"
region4 = "Japan"
region5 = "China"
region6 = "Taiwan"
region7 = "Korea"
variant = "FM?-*-*-*-*"
release = "Add SSH key"
skipMetaCRC = "true"
skipFileCopyCrc = "true"
skipCheckVariant = "true"
skipCheckRegion = "true"
FinalScript = "./AddSSHKey/final/finalScript.sh"
FinalScriptChecksum = "{sha1(final / 'finalScript.sh')}"
FinalScriptMaxTime = "120"
FinalScriptName = "Final Script"

[AddSSHKey\\final\\Dir]
FileSize = "{size}"
CheckSum = "{sha1(hashes).upper()}"

[AddSSHKey]
VendorInfo = "MQB.Coding"
DeviceDescription = "Add SSH key"
DownloadGroup = "AddSSHKey"

[AddSSHKey\\GEM\\0\\default\\File]
checkUpdate = "true"
CheckSumSize = "524288"
CheckSum = "{sha1(note)}"
FileSize = "{note.stat().st_size}"
Version = "1"
Source = "../../AddSSHKey.txt"
Destination = "/net/mmx/mnt/app/eso/hmi/engdefs/AddSSHKey.txt"
DisplayName = "Add SSH key"
DeleteDestinationDirBeforeCopy = "false"
UpdateOnlyExisting = "false"
'''
    header = (HERE / "thirdparty/metainfo2_signed_header.bin").read_bytes()
    (CARD / "metainfo2.txt").write_bytes(header + body.replace("\n", "\r\n").encode("ascii"))


def main():
    keys = [pathlib.Path(a) for a in ARGS]
    for k in keys:
        if k.suffix != ".pub" or not k.read_text().startswith("ssh-rsa "):
            sys.exit(f"{k}: not an RSA public key (.pub)")
    shutil.rmtree(OUT, ignore_errors=True)
    shutil.copytree(HERE / "card", CARD, ignore=shutil.ignore_patterns(".DS_Store", "._*"))
    metainfo()
    for k in keys:
        shutil.copy(k, PKG / "keys" / k.name)
    (CARD / "Swdlautorun.txt").touch()
    with zipfile.ZipFile(OUT / "add-ssh-key.zip", "w", zipfile.ZIP_DEFLATED) as z:
        for p in sorted(CARD.rglob("*")):
            if p.is_file():
                z.write(p, p.relative_to(CARD))
    print(f"{OUT / 'add-ssh-key.zip'}: {len(keys)} key(s)")


if __name__ == "__main__":
    main()
