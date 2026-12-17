#!/usr/bin/env python3
"""Extract the CHANGELOG.md section for a version as release notes.

Usage: python scripts/extract_release_notes.py 1.0.0
"""

import re
import sys
from pathlib import Path


def main() -> int:
    version = sys.argv[1] if len(sys.argv) > 1 else "1.0.0"
    changelog = Path(__file__).resolve().parent.parent / "CHANGELOG.md"
    if not changelog.exists():
        print(f"See CHANGELOG.md for release notes (version {version}).")
        return 0
    text = changelog.read_text()
    pattern = rf"## \[{re.escape(version)}\].*?(?=\n## \[|\Z)"
    m = re.search(pattern, text, re.DOTALL)
    if m:
        print(m.group(0).strip())
        return 0
    print(f"See CHANGELOG.md for release notes (version {version}).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
