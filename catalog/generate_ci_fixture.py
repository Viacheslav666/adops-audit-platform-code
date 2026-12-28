#!/usr/bin/env python3
"""Build a synthetic public CI fixture. No private inputs, URLs or real audit rules."""
import argparse
import csv
import io
import json
from import_catalog import BASE, HEADER, normalize

# IDs are obtained from already-visible code/test references, not from an audit matrix.
# Other IDs are fabricated; ordinal, mode and cadence are arbitrary fixtures.
CODE_IDS = ["A-10","A-16","F-01","F-03","F-06","F-07","F-08","F-12","F-17","M-01","M-02","M-03","M-04","M-05","M-06","M-07","M-08","M-10","M-12","M-13","M-14","M-15","M-16","M-17","M-18","M-19","M-21","M-22","M-23","M-25","M-26","M-27","M-28","M-29","M-30","M-31","M-32","M-33","M-34","M-35","M-36","M-37","M-38","M-39","M-40","M-41","M-42","M-43","M-44","M-45","M-46","M-48a","M-48b","M-49","M-54","M-55","M-56","M-61","M-62","M-63","M-65","M-66","M-67","M-68","M-70","M-71","M-72","M-73","M-76","M-77","M-V1","M-V2","M-V3","M-V4","M-V7","M-X1","M-X2","M-X7","M-X8","N-05","N-07","N-10","N-11","N-12","N-17","N-26","N-36","N-40","N-42","N-43","N-44","N-45","N-46","N-47","N-49","S-01","S-02","S-04","S-09","S-12","X-01","X-02"]
FILLER_IDS = [f"X-{90000+i}" for i in range(184-len(CODE_IDS))]
IDS = CODE_IDS + FILLER_IDS
MARKER = "PUBLIC CI SYNTHETIC FIXTURE - NOT AN AUDIT CATALOG"

def csv_text():
    output = io.StringIO(newline="")
    writer = csv.writer(output, lineterminator="\n")
    writer.writerow(HEADER)
    writer.writerow(["0", MARKER] + [""] * (len(HEADER)-2))
    for i, rid in enumerate(IDS):
        title = f"{MARKER} {rid}"
        if rid == "X-90000":
            title = f"{rid}. {MARKER} X-90001"
        level, cadence = ("ежемесячно", "✔") if rid in FILLER_IDS[:6] else ("CI", "")
        mode = "Авто" if i < 55 else "Частично" if i < 167 else "Вручную" if i == 167 else ""
        writer.writerow([str(i+1), title, level, cadence, MARKER, "", "", "", "", "", mode, MARKER])
    return output.getvalue()

def json_text():
    # Feed the exact production parser without accessing private source.
    class Source:
        def open(self, **kwargs):
            return io.StringIO(csv_text(), newline="")
    return json.dumps(normalize(Source()), ensure_ascii=False, indent=2) + "\n"

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    outputs = {"ci-fixture.csv": csv_text(), "rules.json": json_text()}
    for name, value in outputs.items():
        path = BASE / name
        raw = value.encode("utf-8")
        if args.check:
            if path.read_bytes() != raw:
                raise SystemExit(f"{name} differs from synthetic CI generation")
        else:
            path.write_bytes(raw)
    print("Synthetic CI fixture only, 184 rows; no private catalog.")

if __name__ == "__main__":
    main()
