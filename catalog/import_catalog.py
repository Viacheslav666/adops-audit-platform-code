#!/usr/bin/env python3
"""Deterministically normalize the catalog schema. Public default is synthetic CI only."""
import argparse
from collections import Counter
import csv
import json
from pathlib import Path
import re
import sys

BASE = Path(__file__).resolve().parent
VERSION = "2026-12-23-v1"
HEADER = ["", "Пункт", "Уровень", "Ежемес.", "Откуда берём", "Почему именно этот сервис",
          "Какие настройки сделать в сервисе", "API или MCP", "Документация API",
          "Документация именно этого пункта (ссылка из сервиса если есть)", "Автоматизация", "Пример ответа"]
MODES = {"Авто": "AUTO", "Частично": "PARTIAL", "Вручную": "MANUAL", "": "UNCLASSIFIED"}
EXPECTED_COUNTS = Counter(AUTO=55, PARTIAL=112, MANUAL=1, UNCLASSIFIED=16)
ID = r"[MFSNAX]-[A-Z]?\d+[a-z]?"
PREFIX = re.compile(rf"^({ID})\.")
SUFFIX = re.compile(rf"(?<![\w-])({ID})$")


def normalize(source: Path) -> dict:
    rules = []
    seen = set()
    section = None
    with source.open(encoding="utf-8-sig", newline="") as file:
        reader = csv.reader(file, strict=True)
        if next(reader, None) != HEADER:
            raise ValueError("Audit matrix header does not match the pinned schema")
        for record_number, row in enumerate(reader, 2):
            if len(row) != len(HEADER):
                raise ValueError(f"CSV record {record_number}: invalid width {len(row)}")
            _, title, level, cadence, source_name, why, method, api, api_doc, check_doc, mode, example = row
            if title == "НОВЫЕ ПУНКТЫ":
                if level != title or any(row[3:]):
                    raise ValueError(f"Record {record_number}: banner contains rule data")
                continue
            if not level and not any(row[3:]):
                if not title.strip():
                    raise ValueError(f"Record {record_number}: empty section")
                section = title
                continue
            # An explicit prefix takes precedence over a references suffix.
            matched_id = PREFIX.match(title) or SUFFIX.search(title)
            if not matched_id or not section:
                raise ValueError(f"Record {record_number}: missing parent ID or section: {title}")
            rule_id = matched_id.group(1)
            if rule_id in seen:
                raise ValueError(f"Duplicate parent ID: {rule_id}")
            if mode not in MODES or not level or not source_name.strip() or not example.strip():
                raise ValueError(f"Invalid source metadata for {rule_id}")
            seen.add(rule_id)
            if level == "ежемесячно":
                # Monthly fixture rows carry an explicit tick.
                if cadence != "✔":
                    raise ValueError(f"Ambiguous cadence for {rule_id}: {cadence}")
                level, cadence = "", "ежемесячно"
            rules.append(dict(id=rule_id, section=section, title=title, level=level,
                              cadence=cadence, source=source_name, mode=MODES[mode],
                              readiness="UNIMPLEMENTED", why=why, method=method, api=api,
                              apiDoc=api_doc, checkDoc=check_doc, example=example))
    counts = Counter(rule["mode"] for rule in rules)
    if len(rules) != 184 or counts != EXPECTED_COUNTS:
        raise ValueError(f"Pinned catalog counts differ: {len(rules)} rules; {counts}")
    return {"version": VERSION, "rules": rules}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=BASE / "ci-fixture.csv")
    parser.add_argument("--output", type=Path, default=BASE / "rules.json")
    parser.add_argument("--check", action="store_true", help="Compare byte-for-byte; never modify output")
    args = parser.parse_args()
    try:
        # Fixed source order, key order, newline, indentation and UTF-8 bytes.
        data = (json.dumps(normalize(args.source), ensure_ascii=False, indent=2) + "\n").encode("utf-8")
        if args.check:
            if args.output.read_bytes() != data:
                raise ValueError(f"{args.output} differs from deterministic import")
        else:
            args.output.write_bytes(data)
        print(f"Synthetic CI compatibility catalog {VERSION}: 184 fixture rows, 55 AUTO / 112 PARTIAL / 1 MANUAL / 16 UNCLASSIFIED")
        return 0
    except (ValueError, OSError, csv.Error) as exc:
        print(f"Import failed: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
