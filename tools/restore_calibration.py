"""Puts back the right-eye alignment from before the failed standing fit on 2026-11-28
(rms 0.233), with right nudge 0 and left nudge -0.370,-0.023. Phone on USB (PHONE, default
ZT4228FMNW); closes the app."""
import os
import re
import subprocess
from pathlib import Path

PKG, PREFS = "com.goeum.bonusglass", "shared_prefs/glasses_calibration.xml"
PHONE = os.environ.get("PHONE", "ZT4228FMNW")
RIGHT = ("0.1934048917,-5.566958466,3.171679417,11.90594298,0.2326675263,-7.645701867,"
         "0.000000000,0.000000000,1.000000000")
NUDGES = {
    "right_sensor_dx": "0.0", "right_sensor_dy": "0.0", "left_sensor_dx": "-0.36991638",
    "left_sensor_dy": "-0.023453832"
}


def adb(*args, **kw):
    return subprocess.run(["adb", "-s", PHONE, *args], check=True, capture_output=True, text=True, **kw).stdout


adb("shell", "am", "force-stop", PKG)
xml = adb("exec-out", "run-as", PKG, "cat", PREFS)
backup = Path(__file__).resolve().parent.parent / "Bonus-PartC/raw/site-logs"
backup.mkdir(parents=True, exist_ok=True)
(backup / "calibration-before-restore.xml").write_text(xml)

xml = re.sub(r'<string name="right_sensor">[^<]*</string>',
             f'<string name="right_sensor">{RIGHT}</string>', xml)

for name, value in NUDGES.items():
    xml = re.sub(rf'<float name="{name}" value="[^"]*" />',
                 f'<float name="{name}" value="{value}" />', xml)

# run-as can write the app's own files; the shell user cannot.
adb("exec-in", "run-as", PKG, "sh", "-c", f"cat > {PREFS}", input=xml)
print(adb("exec-out", "run-as", PKG, "cat", PREFS))
