#!/usr/bin/env python3
"""Gradle build entry point for the standalone commercial build."""
import glob
import os
import re
import shutil
import subprocess
import time

ROOT = os.path.dirname(os.path.abspath(__file__))
PROJECT = ROOT
GRADLE = os.environ.get("GRADLE_BIN", ROOT + "/../gradle-8.7/bin/gradle.bat")
JDK = os.environ.get("JAVA_HOME", ROOT + "/../jdk/jdk-17.0.21.0.2+1")
OUT_APK = PROJECT + "/app/build/outputs/apk/release/weavestars.apk"
FINAL_APK = ROOT + "/weavestars.apk"
HISTORY = ROOT + "/apk_history"


def build_env():
    """Pass signing passwords from env or the untracked local.properties."""
    env = dict(os.environ)
    props = {}
    local_file = os.path.join(ROOT, "local.properties")
    if os.path.isfile(local_file):
        for line in open(local_file, encoding="utf-8"):
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                props[k] = v.replace("\\:", ":")
    for key, prop in (("WEAVESTARS_STORE_PASSWORD", "weavestars.storePassword"),
                      ("WEAVESTARS_KEY_PASSWORD", "weavestars.keyPassword")):
        if not env.get(key):
            env[key] = props.get(prop, "")
    env["JAVA_HOME"] = JDK
    env["PYTHONIOENCODING"] = "utf-8"
    return env


def run(args, label):
    print("== " + label, flush=True)
    env = build_env()
    # Stream output line by line: long javac/dex steps stay visible instead of
    # looking like a frozen build while stdout sits in a pipe buffer.
    proc = subprocess.Popen(args, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, env=env)
    for line in proc.stdout:
        print(line.decode("utf-8", "replace"), end="", flush=True)
    proc.wait()
    if proc.returncode != 0:
        raise SystemExit("FAILED: " + label + " (exit " + str(proc.returncode) + ")")


def clean_stash():
    """AGP leaves hundreds of .uniqueId entries in javac's stash-dir on every
    build; a stale stash makes the next incremental snapshot crawl."""
    stash = (PROJECT + "/app/build/tmp/compileReleaseJavaWithJavac/"
             "compileTransaction/stash-dir")
    if not os.path.isdir(stash):
        return
    entries = os.listdir(stash)
    if not entries:
        return
    # Unlinking ~600 .uniqueId files one by one took ~7 minutes on this
    # Windows volume. A single directory rename moves the whole stash out of
    # AGP's scan path instantly, with no deletion at all.
    trash = PROJECT + "/app/build/tmp/javac_stash_archives"
    os.makedirs(trash, exist_ok=True)
    target = os.path.join(trash, "stash-%d" % int(time.time()))
    os.rename(stash, target)
    print("== archived %d stale javac stash entries" % len(entries), flush=True)


def main():
    clean_stash()
    run([GRADLE, "-p", PROJECT, "assembleRelease", "--offline",
         "-x", "lintVitalRelease",
         "-x", "lintVitalAnalyzeRelease",
         "-x", "lintVitalReportRelease"], "gradle assembleRelease")
    if not os.path.isfile(OUT_APK):
        raise SystemExit("MISSING: " + OUT_APK)
    # Copy the fresh build first, then archive under its own version name:
    # archiving FINAL_APK before copying used to save the PREVIOUS build under
    # the current version's filename.
    shutil.copy2(OUT_APK, FINAL_APK)
    gradle_file = PROJECT + "/app/build.gradle"
    tag, code = "unknown", "?"
    try:
        text = open(gradle_file, encoding="utf-8").read()
        m = re.search(r"versionName\s+'([^']+)'", text)
        c = re.search(r"versionCode\s+(\d+)", text)
        if m:
            tag = m.group(1)
        if c:
            code = c.group(1)
    except OSError:
        pass
    verify(tag, code)
    os.makedirs(HISTORY, exist_ok=True)
    shutil.copy2(FINAL_APK, HISTORY + "/weavestars-" + tag + ".apk")
    backups = sorted(glob.glob(HISTORY + "/weavestars-*.apk"))
    for old in backups[:-30]:
        try:
            os.remove(old)
        except OSError:
            pass
    print("SUCCESS: " + FINAL_APK, round(os.path.getsize(FINAL_APK) / 1024, 1), "KB", flush=True)


def verify(tag, code):
    """Self-check the built APK's version against app/build.gradle."""
    aapt = os.environ.get("AAPT")
    if not aapt:
        tools = sorted(glob.glob(ROOT + "/../sdk/build-tools/*/aapt.exe"))
        aapt = tools[-1] if tools else "aapt"
    out = subprocess.check_output([aapt, "dump", "badging", FINAL_APK],
                                  stderr=subprocess.STDOUT).decode("utf-8", "replace")
    if ("versionCode='" + code + "'") not in out or ("versionName='" + tag + "'") not in out:
        raise SystemExit("VERSION MISMATCH: expected " + code + " / " + tag)


if __name__ == "__main__":
    main()
