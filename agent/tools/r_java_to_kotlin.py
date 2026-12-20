#!/usr/bin/env python3
"""Generate the small Kotlin R facade needed by the dependency-free local build.

AGP generates R.java normally. The local build uses aapt2, whose R.java is converted
here because the available JDK is a runtime-only JDK without javac.
"""
import re
import sys
from pathlib import Path

if len(sys.argv) != 3:
    raise SystemExit("usage: r_java_to_kotlin.py R.java R.kt")
source = Path(sys.argv[1]).read_text(encoding="utf-8")
package = re.search(r"package\s+([\w.]+);", source).group(1)
lines = [f"package {package}", "", "object R {"]
for class_match in re.finditer(r"public static final class (\w+)\s*\{(.*?)\}", source, re.S):
    class_name, body = class_match.group(1), class_match.group(2)
    fields = list(re.finditer(r"public static final int (\w+)\s*=\s*([^;]+);", body))
    if not fields:
        continue
    lines.append(f"    object {class_name} {{")
    for field in fields:
        lines.append(f"        const val {field.group(1)} = {field.group(2).strip()}")
    lines.append("    }")
lines.append("}")
Path(sys.argv[2]).write_text("\n".join(lines) + "\n", encoding="utf-8")
