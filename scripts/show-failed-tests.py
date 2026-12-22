#!/usr/bin/env python3
"""Prints every failed test below a folder, because Gradle only names a report in its log."""

import sys
from pathlib import Path
from xml.etree import ElementTree

for path in sorted(Path(sys.argv[1]).glob("**/build/**/TEST-*.xml")):
    for case in ElementTree.parse(path).iter("testcase"):
        for failure in case.findall("failure") + case.findall("error"):
            lines = (failure.text or failure.get("message") or "").strip().splitlines()
            own = [line for line in lines[8:] if "com.host39" in line]
            print(f"\n{case.get('classname')}.{case.get('name')}")
            print("\n".join(lines[:8] + own))
