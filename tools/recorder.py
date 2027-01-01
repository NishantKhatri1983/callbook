"""Read Callbook over authorized ADB or directly over a paired Tailscale connection."""
import argparse
import ctypes as ct
import datetime as dt
import hashlib
import hmac
import http.client
import ipaddress
import json
import os
from pathlib import Path
import re
import socket
import ssl
import subprocess
import sys

PORT = 43793
VIEWS = ("status", "logs", "diagnostics")
TAIL = ipaddress.ip_network("100.64.0.0/10")


def adb(serial, qa, method, argument=None):
    if not serial:
        raise ValueError("Specify the authorized device with --serial")
    pkg = "local.callbook.diagnosticsqa" if qa else "local.teamsnote"
    command = ["adb", "-s", serial, "shell", "content", "call", "--user", "0",
               "--uri", "content://" + pkg + ".capture", "--method", method]
    if argument is not None:
        command.extend(["--arg", argument])
    result = subprocess.run(command, capture_output=True, timeout=18, check=True)
    line = result.stdout.decode("utf-8").strip().removeprefix("Result:").lstrip()
    if method == "pair-reader":
        hit = re.fullmatch(r"Bundle\[\{server=([a-f0-9]{64})\}\]", line)
        if hit:
            return hit[1]
    elif line.startswith("Bundle[{json=") and line.endswith("}]"):
        return json.loads(line[len("Bundle[{json="):-2])
    raise RuntimeError("No valid response. Check package, user, shell authorization and existing pairing.")


def protect(data, encrypt):
    """Use Windows DPAPI for this user. Never pass a secret to a child process."""
    class Blob(ct.Structure):
        _fields_ = [("length", ct.c_uint32), ("data", ct.c_void_p)]
    buf = ct.create_string_buffer(data)
    src, dst = Blob(len(data), ct.addressof(buf)), Blob()
    func = ct.windll.crypt32.CryptProtectData if encrypt else ct.windll.crypt32.CryptUnprotectData
    if not func(ct.byref(src), None, None, None, None, 1, ct.byref(dst)):
        raise ct.WinError()
    try:
        return ct.string_at(dst.data, dst.length)
    finally:
        ct.windll.kernel32.LocalFree(ct.c_void_p(dst.data))


def restrict(folder):
    if folder.is_symlink() or getattr(folder, "is_junction", lambda: False)():
        raise ValueError("Use a private, non-linked directory")
    # Apply a protected ACL to a new, dedicated folder before writing any material.
    script = r"""
    $ErrorActionPreference='Stop'
    $sid=[System.Security.Principal.WindowsIdentity]::GetCurrent().User
    $acl=New-Object System.Security.AccessControl.DirectorySecurity
    $acl.SetOwner($sid)
    $acl.SetAccessRuleProtection($true,$false)
    $rule=[System.Security.AccessControl.FileSystemAccessRule]::new($sid,'FullControl','ContainerInherit,ObjectInherit','None','Allow')
    $acl.AddAccessRule($rule)
    Set-Acl -LiteralPath $env:CB_READER_DIR -AclObject $acl
    $check=Get-Acl -LiteralPath $env:CB_READER_DIR
    if (!$check.AreAccessRulesProtected -or $check.Access.Count -ne 1) {throw 'Private ACL required'}
    """
    subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script],
                   env={**os.environ, "CB_READER_DIR": str(folder)}, check=True, timeout=10)


def credential(folder):
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization as enc
    from cryptography.hazmat.primitives.asymmetric import ec
    path = folder / "reader.pem"
    if not path.exists():
        password = os.urandom(32).hex().encode("ascii")
        key = ec.generate_private_key(ec.SECP256R1())
        name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "Callbook reader")])
        now = dt.datetime.now(dt.timezone.utc)
        cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name)
                .serial_number(x509.random_serial_number()).public_key(key.public_key())
                .not_valid_before(now - dt.timedelta(minutes=10))
                .not_valid_after(now + dt.timedelta(days=730))
                .add_extension(x509.ExtendedKeyUsage([x509.ExtendedKeyUsageOID.CLIENT_AUTH]), False)
                .sign(key, hashes.SHA256()))
        try:
            sealed = protect(password, True)
        except PermissionError:
            # Some managed Windows sessions deny DPAPI. Fall back only inside the locked folder.
            if (folder / "protected.bin").exists():
                raise
            print("DPAPI unavailable. Using current-user NTFS permissions only.", file=sys.stderr)
            password = None
        else:
            (folder / "protected.bin").write_bytes(sealed)
        with path.open("xb") as handle:
            handle.write(cert.public_bytes(enc.Encoding.PEM))
            handle.write(key.private_bytes(enc.Encoding.PEM, enc.PrivateFormat.PKCS8,
                                           enc.BestAvailableEncryption(password) if password else enc.NoEncryption()))
    return x509.load_pem_x509_certificate(path.read_bytes()).fingerprint(hashes.SHA256()).hex()


def pair(folder, args):
    phone = ipaddress.ip_address(args.phone)
    laptop = ipaddress.ip_address(subprocess.check_output(["tailscale", "ip", "-4"], text=True).strip())
    if phone not in TAIL or laptop not in TAIL or phone == laptop:
        raise ValueError("Both peers must have distinct Tailscale IPv4 addresses")
    folder.mkdir(parents=True, exist_ok=True)
    restrict(folder)
    config = folder / "paired.json"
    previous = json.loads(config.read_text()) if config.exists() else None
    if previous and previous["phone"] != str(phone):
        raise ValueError("Another phone is already pinned")
    pin = credential(folder)
    server = adb(args.serial, args.qa, "pair-reader", f"{phone},{laptop},{pin}")
    if previous and previous["server"] != server:
        raise ValueError("Phone identity changed. Review the device and remove the stale pin manually.")
    config.write_text(json.dumps({"phone": str(phone), "server": server}), encoding="ascii")
    return {"paired": True, "transport": "Tailscale", "access": "read-only"}


def read(folder, view, *, anonymous=False, wrong_pin=False):
    config = json.loads((folder / "paired.json").read_text())
    phone = ipaddress.ip_address(config["phone"])
    if phone not in TAIL:
        raise ValueError("Invalid phone address")
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    tls.minimum_version = ssl.TLSVersion.TLSv1_3
    # Trust only the exact device certificate enrolled over authorized ADB, no public CAs.
    tls.check_hostname = False
    tls.verify_mode = ssl.CERT_NONE
    if not anonymous:
        sealed = folder / "protected.bin"
        tls.load_cert_chain(folder / "reader.pem", password=protect(sealed.read_bytes(), False) if sealed.exists() else b"")
    with socket.create_connection((str(phone), PORT), timeout=7) as raw, tls.wrap_socket(raw) as conn:
        actual = hashlib.sha256(conn.getpeercert(binary_form=True)).hexdigest()
        expected = "0" * 64 if wrong_pin else config["server"]
        if not hmac.compare_digest(actual, expected):
            raise ssl.CertificateError("Phone certificate mismatch")
        conn.sendall(f"GET /v1/{view} HTTP/1.1\r\nHost: callbook\r\nConnection: close\r\n\r\n".encode("ascii"))
        response = http.client.HTTPResponse(conn)
        response.begin()
        if response.status != 200:
            raise ValueError(f"HTTP {response.status}")
        if response.length is None or response.length > 131072:
            raise ValueError("Invalid response size")
        result = json.loads(response.read())
        if result.get("schema") != 1:
            raise ValueError("Unsupported schema")
        return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=(*VIEWS, "pair", "verify"), default="diagnostics", nargs="?")
    parser.add_argument("--serial", help="ADB serial, required for pairing or local reads")
    parser.add_argument("--phone", help="Phone Tailscale IPv4 address during pairing")
    parser.add_argument("--qa", action="store_true", help="Separate isolated test identity")
    args = parser.parse_args()
    if args.serial and args.action in VIEWS:
        return adb(args.serial, args.qa, args.action)
    folder = Path(os.environ["LOCALAPPDATA"]) / ("CallbookReaderQA" if args.qa else "CallbookReader")
    if args.action == "pair":
        if not args.phone or not args.serial:
            parser.error("pair requires --phone and --serial")
        return pair(folder, args)
    if args.action == "verify":
        for view in VIEWS:
            read(folder, view)
        for flag in ("anonymous", "wrong_pin"):
            try:
                read(folder, "status", **{flag: True})
            except ssl.CertificateError:
                if flag == "wrong_pin":
                    continue
                raise
            except (ssl.SSLError, ConnectionResetError, http.client.RemoteDisconnected):
                if flag == "anonymous":
                    continue
                raise
            raise RuntimeError("Negative authentication test failed")
        try:
            read(folder, "invalid")
        except ValueError as error:
            if str(error) == "HTTP 404":
                return {"views": 3, "anonymous": "denied", "wrong_pin": "denied", "invalid_route": "denied"}
            raise
        raise RuntimeError("Unknown route accepted")
    return read(folder, args.action)


if __name__ == "__main__":
    try:
        print(json.dumps(main(), indent=2))
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError, http.client.HTTPException) as error:
        sys.exit(f"Callbook diagnostics unavailable: {error}")
