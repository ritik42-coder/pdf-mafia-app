#!/usr/bin/env python3
"""Copies PDF Mafia's native files into the freshly generated android/ project
and switches on fixed signing + an auto-increasing version number."""
import re, shutil, sys, pathlib

root = pathlib.Path(__file__).resolve().parent.parent
android = root / "android"
if not android.exists():
    sys.exit("android/ folder not found - run `npx cap add android` first")

pkg_dir = android / "app/src/main/java/com/pdfmafia/app"
pkg_dir.mkdir(parents=True, exist_ok=True)
shutil.copy(root / "native/MainActivity.java", pkg_dir / "MainActivity.java")
shutil.copy(root / "native/AndroidManifest.xml", android / "app/src/main/AndroidManifest.xml")
shutil.copy(root / "native/file_paths.xml", android / "app/src/main/res/xml/file_paths.xml")

gradle = android / "app/build.gradle"
g = gradle.read_text()

if "signingConfigs" not in g:
    signing = '''
    signingConfigs {
        release {
            storeFile file("../../signing/pdfmafia.jks")
            storePassword "pdfmafia123"
            keyAlias "pdfmafia"
            keyPassword "pdfmafia123"
        }
    }
'''
    g = g.replace("    buildTypes {", signing + "    buildTypes {", 1)
    # add the signingConfig line inside buildTypes { release { ... } } only
    head, tail = g.split("    buildTypes {", 1)
    tail = re.sub(r"(release\s*\{\s*\n)", r"\1            signingConfig signingConfigs.release\n", tail, count=1)
    g = head + "    buildTypes {" + tail

# every GitHub build gets a higher versionCode so a new APK can always update the old one
g = re.sub(r"versionCode\s+\d+", 'versionCode Integer.parseInt(System.getenv("GITHUB_RUN_NUMBER") ?: "1")', g, count=1)
g = re.sub(r'versionName\s+"[^"]*"', 'versionName "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "1")', g, count=1)
gradle.write_text(g)
print("native files applied")
