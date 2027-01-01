#!/usr/bin/env bash
# Run only against a disposable hosted Android emulator; no real music.
set -euo pipefail
test -e /dev/kvm
sudo chmod a+rw /dev/kvm
export ANDROID_AVD_HOME="$RUNNER_TEMP/sona-signed-avd"
mkdir -p "$ANDROID_AVD_HOME/sonaqa.avd"
printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-36\n' "$ANDROID_AVD_HOME/sonaqa.avd" > "$ANDROID_AVD_HOME/sonaqa.ini"
cat > "$ANDROID_AVD_HOME/sonaqa.avd/config.ini" <<'AVD'
AvdId=sonaqa
avd.ini.displayname=SONA signed upgrade
abi.type=x86_64
hw.cpu.arch=x86_64
hw.cpu.ncore=2
hw.ramSize=2048
hw.lcd.width=720
hw.lcd.height=1600
hw.lcd.density=320
hw.keyboard=yes
image.sysdir.1=system-images/android-36/default/x86_64/
tag.id=default
disk.dataPartition.size=4G
AVD
"$ANDROID_HOME/emulator/emulator" -avd sonaqa -no-window -no-audio -no-snapshot -no-boot-anim -no-metrics -gpu swangle -port 5554 > stable-out/upgrade-emulator.log 2>&1 &
emu=$!
trap 'kill "$emu" 2>/dev/null || true' EXIT
timeout 120 adb wait-for-device
for i in $(seq 1 150); do
  boot="$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
  [[ "$boot" == 1 ]] && break
  sleep 2
done
[[ "$boot" == 1 ]]
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard || true
sleep 20
adb install "$1"
adb install "$3"
adb shell am instrument -w -e phase write dev.sona.music.test/dev.sona.music.qa.LearningInstrumentation | tee stable-out/signed-learning-write.txt
grep -q SONA_LEARNING_PASS_write stable-out/signed-learning-write.txt
adb shell am force-stop dev.sona.music
sleep 3
adb install -r "$2"
adb shell dumpsys package dev.sona.music | grep -m1 'versionCode=' | tee stable-out/signed-installed-version.txt
grep -q "versionCode=$4 " stable-out/signed-installed-version.txt
adb shell am instrument -w -e phase read dev.sona.music.test/dev.sona.music.qa.LearningInstrumentation | tee stable-out/signed-learning-upgrade.txt
grep -q SONA_LEARNING_PASS_read stable-out/signed-learning-upgrade.txt
echo 'PASS: fixed-signed install/override + route evidence survived process restart and package upgrade'
