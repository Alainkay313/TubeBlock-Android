#!/usr/bin/env python3
"""Run host tests with the same pinned classpath as the standalone builder."""
import argparse
import os
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.tubeblock.app"


def run(*args):
    subprocess.run(args, cwd=ROOT, check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fetch", action="store_true", help="fetch missing pinned dependencies")
    args = parser.parse_args()
    command = [sys.executable, "tools/dependencies.py"]
    if args.fetch:
        command.append("--fetch")
    jars = subprocess.check_output(command, cwd=ROOT, text=True).splitlines()
    tests = sorted((ROOT / "tests").glob("*Test.java"))
    if not jars or not tests:
        raise SystemExit("Missing Java dependencies or tests")
    with tempfile.TemporaryDirectory(dir=ROOT / "build") as output:
        # Let javac pull in the tested non-Android classes from the production tree.
        run("javac", "--release", "17", "-encoding", "UTF-8", "-proc:none",
            "-sourcepath", "app/src/main/java", "-classpath", os.pathsep.join(jars),
            "-d", output, *tests)
        for test in tests:
            if test.stem == "RhinoCompatibilityTest":
                run("java", "-cp", output, test.stem, *jars)
            else:
                run("java", "-ea", "-cp", os.pathsep.join([output, *jars]),
                    f"{PACKAGE}.{test.stem}")
    for script in sorted((ROOT / "app/src/main/assets").glob("*.js")):
        run("node", "--check", script)
    for test in sorted((ROOT / "tests").glob("*.test.cjs")):
        run("node", test)


if __name__ == "__main__":
    main()
