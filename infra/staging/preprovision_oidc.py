#!/usr/bin/env python3
"""Offline operator-only staging preprovisioning. Reads exact issuer/sub JSON on stdin."""
import argparse
import hashlib
import json
import os
import struct
import subprocess
import sys
import uuid


def principal_for(issuer: str, subject: str) -> str:
    def identity_bytes(value: str, max_bytes: int) -> bytes:
        if not isinstance(value, str) or not value or not value.strip():
            raise ValueError("Exact nonblank issuer and subject required")
        if any(ord(c) <= 31 or 127 <= ord(c) <= 159 for c in value):
            raise ValueError("Control characters not permitted in identity")
        encoded = value.encode("utf-8", errors="strict")
        if len(encoded) > max_bytes:
            raise ValueError("Identity exceeds local provisioning limits")
        return encoded

    # Same acceptance and exact byte encoding as OidcPrincipalIdentity in Java.
    # Do NOT trim, case-fold, Unicode-normalize, email-link, or otherwise transform identity.
    a, b = identity_bytes(issuer, 2048), identity_bytes(subject, 1024)
    payload = struct.pack(">I", len(a)) + a + struct.pack(">I", len(b)) + b
    return "oidc:" + hashlib.sha256(payload).hexdigest()


SQL_PATH = os.path.join(os.path.dirname(os.path.abspath(__file__)), "preprovision.sql")



def main() -> int:
    parser = argparse.ArgumentParser(description="Explicit staging OIDC identity preprovision; stdin JSON {issuer,sub}")
    parser.add_argument("--workspace", required=True, type=uuid.UUID)
    parser.add_argument("--role", required=True, choices=("OWNER", "VIEWER"))
    parser.add_argument("--create-workspace-name", default="", help="Explicit workspace creation only; requires OWNER")
    parser.add_argument("--hash-only", action="store_true", help="Display hashed identity without connecting to a database")
    args = parser.parse_args()
    try:
        identity = json.load(sys.stdin)
        if not isinstance(identity, dict) or set(identity) != {"issuer", "sub"}:
            raise ValueError("Read exactly issuer/sub JSON from stdin")
        p = principal_for(identity["issuer"], identity["sub"])
        if len(args.create_workspace_name) > 120 or (args.create_workspace_name and not args.create_workspace_name.strip()):
            raise ValueError("Invalid workspace name")
        if args.create_workspace_name and args.role != "OWNER":
            raise ValueError("Workspace creation requires OWNER")
        if args.hash_only:
            print(p)
            return 0
        if os.environ.get("PGDATABASE") != "adops_staging" or os.environ.get("PGUSER") != "adops_migrator":
            raise ValueError("Set PGDATABASE=adops_staging and PGUSER=adops_migrator explicitly")
        # Do not pass raw issuer/sub or DB password in argv. Use PGPASSFILE/secure local auth.
        cmd = ["psql", "-X", "-q", "--no-password", "-v", "ON_ERROR_STOP=1",
               "-v", f"workspace_id={args.workspace}", "-v", f"principal={p}",
               "-v", f"role={args.role}", "-v", f"workspace_name={args.create_workspace_name}"]
        with open(SQL_PATH, encoding="utf-8") as sql_file:
            subprocess.run(cmd, stdin=sql_file, text=True, check=True, stdout=subprocess.DEVNULL)
        print(json.dumps({"workspaceId": str(args.workspace), "principal": p, "role": args.role}))
        return 0
    except (ValueError, KeyError, TypeError, UnicodeError, subprocess.CalledProcessError, OSError):
        # Never echo identity input, secret or full subprocess command/error.
        print("Staging preprovision failed; verify exact identity, database and workspace/role", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
