#!/usr/bin/env python3
"""Sign an unsigned Kia release. The private key and its password stay outside Git."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import ssl
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PIN = hashlib.sha256(ssl.PEM_cert_to_DER_cert((ROOT / "signing/kia-release-cert.pem").read_text())).hexdigest()
cli = argparse.ArgumentParser(description=__doc__)
cli.add_argument("unsigned", type=Path)
cli.add_argument("output", type=Path)
args = cli.parse_args()
source, dest = args.unsigned.resolve(), args.output.resolve()
if source == dest or dest.exists():
    sys.exit("Choose a new output file; refusing to overwrite")
key = Path(os.environ.get("KIA_RELEASE_KEYSTORE", "~/.local/share/kia-app-signing/kia-release.p12")).expanduser().resolve()
if ROOT in key.parents or not key.is_file():
    sys.exit("Private release keystore must exist outside the repository")
listing = subprocess.check_output(["aapt", "dump", "badging", str(source)], text=True)
if not re.search(r"^package: name='kia\.app'", listing, re.M) or "application-debuggable" in listing or not re.search(r"^sdkVersion:'29'$", listing, re.M):
    sys.exit("Unexpected package, minimum SDK or debug flag")
with zipfile.ZipFile(source) as z:
    if not any(b"Lkia/app/navigation/capture/MviteReleaseDecoder;" in z.read(n) for n in z.namelist() if re.fullmatch(r"classes(\d+)?\.dex", n)):
        sys.exit("Private integration missing from release")
if subprocess.run(["apksigner", "verify", str(source)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0:
    sys.exit("Expecting an unsigned Gradle output")
env = os.environ.copy()
if not env.get("KIA_RELEASE_STORE_PASS"):
    if sys.platform != "darwin":
        sys.exit("Set KIA_RELEASE_STORE_PASS in the signing environment")
    env["KIA_RELEASE_STORE_PASS"] = subprocess.check_output([
        "security", "find-generic-password", "-a", "kia.app", "-s", "Kia Android Release 2026", "-w"
    ], text=True).strip()
dest.parent.mkdir(parents=True, exist_ok=True)
with tempfile.TemporaryDirectory(dir=dest.parent) as temp:
    out = Path(temp) / "signed.apk"
    subprocess.run(["apksigner", "sign", "--ks", str(key), "--ks-type", "PKCS12",
                    "--ks-key-alias", "kia-release", "--ks-pass", "env:KIA_RELEASE_STORE_PASS",
                    "--v1-signing-enabled", "false", "--v2-signing-enabled", "false",
                    "--v3-signing-enabled", "true", "--v4-signing-enabled", "false",
                    "--rotation-min-sdk-version", "28", "--lineage", str(ROOT / "signing/kia-release.lineage"),
                    "--debuggable-apk-permitted", "false", "--out", str(out), str(source)], check=True, env=env)
    # Check the current certificate Android actually selects across supported versions.
    for api in (29, 30, 32, 33, 34, 35, 36):
        report = subprocess.check_output(["apksigner", "verify", "--verbose", "--print-certs", "--min-sdk-version", str(api), "--max-sdk-version", str(api), str(out)], text=True)
        fingerprints = re.findall(r"^[^\n]*?certificate SHA-256 digest: ([0-9a-fA-F]{64})$", report, re.M)
        if fingerprints != [PIN] or "Number of signers: 1" not in report:
            sys.exit(f"Unexpected current signer on API {api}")
    subprocess.run(["zipalign", "-c", "-P", "16", "4", str(out)], check=True)
    os.link(out, dest)
print(f"Android certificate SHA-256  {PIN}")
print(f"APK SHA-256                  {hashlib.sha256(dest.read_bytes()).hexdigest()}")
