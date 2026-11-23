#!/usr/bin/env python3
"""Software composition analysis (MP §16; C "SCA in the build"): checks every Maven and npm dependency of the FAS,
direct and transitive, against the OSV vulnerability database (https://osv.dev), which aggregates the GitHub
advisories, the NVD-linked Maven and npm advisories and others.

    python3 scripts/sca.py            # all dependencies, including test and dev tools
    python3 scripts/sca.py --runtime  # only what ships (Maven compile/runtime scope, npm non-dev)

Exits 1 when a known vulnerability is not covered by an unexpired, reasoned entry in scripts/sca-allowlist.json,
2 when the check itself could not run (no network, no dependency list). A JSON report is written to
backend/target/sca-report.json. Uses only the Python standard library.
"""
import argparse
import datetime
import json
import pathlib
import re
import subprocess
import sys
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
OSV = "https://api.osv.dev/v1"
ANSI = re.compile(r"\x1b\[[0-9;]*m")


def maven(runtime_only):
    out = ROOT / "backend" / "target" / "sca-deps.txt"
    out.parent.mkdir(parents=True, exist_ok=True)
    cmd = ["./mvnw", "-o", "-q", "-B", "-Dstyle.color=never", "dependency:list", f"-DoutputFile={out}", "-DexcludeTransitive=false"]
    result = subprocess.run(cmd, cwd=ROOT / "backend", capture_output=True, text=True)
    if result.returncode != 0 or not out.exists():
        # offline resolution can fail on a fresh machine: retry online
        result = subprocess.run([c for c in cmd if c != "-o"], cwd=ROOT / "backend", capture_output=True, text=True)
        if result.returncode != 0:
            sys.exit("Could not list Maven dependencies:\n" + result.stdout[-2000:] + result.stderr[-2000:])
    deps = []
    for line in out.read_text().splitlines():
        line = ANSI.sub("", line).strip().split(" -- ")[0]
        parts = line.split(":")
        if len(parts) < 5:
            continue
        group, artifact, version, scope = parts[0], parts[1], parts[-2], parts[-1]
        if runtime_only and scope not in ("compile", "runtime"):
            continue
        deps.append({"ecosystem": "Maven", "name": f"{group}:{artifact}", "version": version, "scope": scope})
    return deps


def npm(runtime_only):
    lock = json.loads((ROOT / "frontend" / "package-lock.json").read_text())
    deps = []
    for path, info in lock.get("packages", {}).items():
        if not path or "version" not in info or info.get("link"):
            continue
        if runtime_only and info.get("dev"):
            continue
        name = info.get("name") or path.split("node_modules/")[-1]
        deps.append({"ecosystem": "npm", "name": name, "version": info["version"], "scope": "dev" if info.get("dev") else "prod"})
    return deps


def post(url, body):
    req = urllib.request.Request(url, data=json.dumps(body).encode(), headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return json.loads(r.read())


def get(url):
    with urllib.request.urlopen(url, timeout=60) as r:
        return json.loads(r.read())


def query(deps):
    found = {}
    for i in range(0, len(deps), 500):
        chunk = deps[i:i + 500]
        answer = post(OSV + "/querybatch", {"queries": [
            {"package": {"name": d["name"], "ecosystem": d["ecosystem"]}, "version": d["version"]} for d in chunk]})
        for d, res in zip(chunk, answer.get("results", [])):
            for v in res.get("vulns", []):
                found.setdefault(v["id"], []).append(d)
    return found


def severity(vuln):
    sev = (vuln.get("database_specific") or {}).get("severity")
    if sev:
        return sev.upper()
    for s in vuln.get("severity", []):
        return s.get("score", "UNKNOWN")
    return "UNKNOWN"


def fixed_versions(vuln, name):
    fixes = []
    for a in vuln.get("affected", []):
        if a.get("package", {}).get("name") != name:
            continue
        for r in a.get("ranges", []):
            fixes += [e["fixed"] for e in r.get("events", []) if "fixed" in e]
    return sorted(set(fixes))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--runtime", action="store_true", help="only dependencies that ship")
    args = ap.parse_args()

    allow = json.loads((ROOT / "scripts" / "sca-allowlist.json").read_text())
    today = datetime.date.today()
    deps = maven(args.runtime) + npm(args.runtime)
    if not deps:
        print("No dependencies found", file=sys.stderr)
        sys.exit(2)
    try:
        found = query(deps)
    except OSError as e:
        print(f"OSV could not be reached ({e}); the check did not run", file=sys.stderr)
        sys.exit(2)

    findings, waived, problems = [], [], []
    for entry in allow:
        if not entry.get("reason") or not entry.get("expires"):
            problems.append(f"Allowlist entry {entry.get('id')} needs a reason and an expiry date")
        elif datetime.date.fromisoformat(entry["expires"]) < today:
            problems.append(f"Allowlist entry {entry['id']} expired on {entry['expires']}: review it again")
    allowed = {(e["id"], e.get("package")) for e in allow
               if e.get("reason") and e.get("expires") and datetime.date.fromisoformat(e["expires"]) >= today}

    for vid, affected in sorted(found.items()):
        vuln = get(f"{OSV}/vulns/{vid}")
        for d in affected:
            item = {"id": vid, "aliases": vuln.get("aliases", []), "summary": vuln.get("summary", ""), "severity": severity(vuln),
                    "package": d["name"], "version": d["version"], "ecosystem": d["ecosystem"], "scope": d["scope"],
                    "fixedIn": fixed_versions(vuln, d["name"])}
            (waived if (vid, d["name"]) in allowed or (vid, None) in allowed else findings).append(item)

    report = {"checkedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(), "source": "OSV (api.osv.dev)",
              "runtimeOnly": args.runtime, "dependencies": {"maven": sum(d["ecosystem"] == "Maven" for d in deps),
                                                            "npm": sum(d["ecosystem"] == "npm" for d in deps)},
              "findings": findings, "allowlisted": waived, "allowlistProblems": problems}
    out = ROOT / "backend" / "target" / "sca-report.json"
    out.write_text(json.dumps(report, indent=2))

    print(f"Checked {report['dependencies']['maven']} Maven and {report['dependencies']['npm']} npm packages against OSV.")
    for f in findings:
        fix = f" (fixed in {', '.join(f['fixedIn'])})" if f["fixedIn"] else ""
        print(f"  VULNERABLE {f['ecosystem']} {f['package']} {f['version']} [{f['scope']}]: {f['id']} {f['severity']} {f['summary']}{fix}")
    for w in waived:
        print(f"  allowlisted {w['package']} {w['version']}: {w['id']}")
    for p in problems:
        print(f"  ALLOWLIST {p}")
    print(f"Report: {out.relative_to(ROOT)}")
    sys.exit(1 if findings or problems else 0)


if __name__ == "__main__":
    main()
