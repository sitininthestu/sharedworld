"""Print bounded JUnit failure diagnostics from a Gradle project after CI failures."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

project = Path(sys.argv[1])
reports = sorted((project / "build/test-results/test").glob("*.xml"))
if not reports:
    print(f"No JUnit XML reports were written under {project}.")
printed = 0
for report in reports:
    root = ET.parse(report).getroot()
    for case in root.iter("testcase"):
        failures = list(case.findall("failure")) + list(case.findall("error"))
        for failure in failures:
            print(f"FAIL: {case.get('classname')}.{case.get('name')}")
            print((failure.text or failure.get("message", ""))[:12000])
            printed += 1
            if printed >= 20:
                print("Stopped after 20 failure details; inspect the full JUnit report for more.")
                sys.exit(0)
