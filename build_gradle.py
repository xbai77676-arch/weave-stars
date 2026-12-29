#!/usr/bin/env python3
"""Gradle build entry point for the standalone commercial build."""
import glob
import os
import re
import shutil
import subprocess

ROOT = "D:/AndroidBuild/commercial"
PROJECT = ROOT
GRADLE = "D:/AndroidBuild/gradle-8.7/bin/gradle.bat"
JDK = "D:/AndroidBuild/jdk/jdk-17.0.21.0.2+1"
OUT_APK = PROJECT + "/app/build/outputs/apk/release/weavestars.apk"
FINAL_APK = ROOT + "/weavestars.apk"
HISTORY = ROOT + "/apk_history"


def run(args, label):
    print("== " + label, flush=True)
    env = dict(os.environ, JAVA_HOME=JDK, PYTHONIOENCODING="utf-8")
    proc = subprocess.run(args, stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT, env=env)
    text = proc.stdout.decode("utf-8", "replace")
    if text.strip():
        print(text[-6000:], flush=True)
    if proc.returncode != 0:
        raise SystemExit("FAILED: " + label + " (exit " + str(proc.returncode) + ")")
    return text


def main():
    run([GRADLE, "-p", PROJECT, "assembleRelease", "--offline", "--profile",
         "-x", "lintVitalRelease",
         "-x", "lintVitalAnalyzeRelease",
         "-x", "lintVitalReportRelease"], "gradle assembleRelease")
    if not os.path.isfile(OUT_APK):
        raise SystemExit("MISSING: " + OUT_APK)
    os.makedirs(HISTORY, exist_ok=True)
    if os.path.isfile(FINAL_APK):
        gradle_file = PROJECT + "/app/build.gradle"
        tag = "unknown"
        try:
            text = open(gradle_file, encoding="utf-8").read()
            m = re.search(r"versionName\s+'([^']+)'", text)
            if m:
                tag = m.group(1)
        except OSError:
            pass
        shutil.copy2(FINAL_APK, HISTORY + "/weavestars-" + tag + ".apk")
        backups = sorted(glob.glob(HISTORY + "/weavestars-*.apk"))
        for old in backups[:-30]:
            try:
                os.remove(old)
            except OSError:
                pass
    shutil.copy2(OUT_APK, FINAL_APK)
    print("SUCCESS: " + FINAL_APK, round(os.path.getsize(FINAL_APK) / 1024, 1), "KB", flush=True)


if __name__ == "__main__":
    main()
