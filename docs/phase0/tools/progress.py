"""Record implementation progress in the requirements register (B).

Usage: python3 progress.py <increment-label> <notes.csv>
notes.csv has columns req_id,note. Each listed row gets " | <label>: <note>" appended to `implementation` and moves
to IN_PROGRESS unless it is already further along (VERIFIED) or BLOCKED. Rows stay below VERIFIED until E2E and UAT
evidence exists (J §2).
"""
import csv
import sys

REGISTER = "../B-requirements-register.csv"


def main(label, notes_path):
    notes = {r["req_id"]: r["note"] for r in csv.DictReader(open(notes_path, encoding="utf-8"))}
    with open(REGISTER, encoding="utf-8", newline="") as f:
        reader = csv.DictReader(f)
        fields = reader.fieldnames
        rows = list(reader)
    found = set()
    for r in rows:
        note = notes.get(r["req_id"])
        if note is None:
            continue
        found.add(r["req_id"])
        tag = f"{label}: {note}"
        if tag not in r["implementation"]:
            r["implementation"] = (r["implementation"] + " | " if r["implementation"] else "") + tag
        if r["status"] in ("NOT_STARTED", "DESIGNED"):
            r["status"] = "IN_PROGRESS"
    missing = sorted(set(notes) - found)
    if missing:
        sys.exit("Unknown req_id(s): " + ", ".join(missing))
    with open(REGISTER, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=fields, lineterminator="\n")
        w.writeheader()
        w.writerows(rows)
    print(f"updated {len(found)} rows")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
