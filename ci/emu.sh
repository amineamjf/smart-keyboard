#!/bin/sh
# Test sur emulateur: installation, mise a jour par-dessus, lancement, captures, recherche de plantages.
OUT=ci-out; mkdir -p $OUT
APK=$(ls app/build/outputs/apk/debug/*.apk | head -1)
adb wait-for-device
adb logcat -c
adb install -r "$APK" > $OUT/install1.txt 2>&1
adb install -r "$APK" > $OUT/install2.txt 2>&1
# jeu de donnees de test (table.tsv) copie dans les donnees du debug APK, puis ecrans du tableau
adb push ci/table.tsv /data/local/tmp/table.tsv > /dev/null 2>&1
adb shell "run-as com.smartkeyboard.releve sh -c 'mkdir -p files; cp /data/local/tmp/table.tsv files/table.tsv'" > $OUT/seed.txt 2>&1
adb root > /dev/null 2>&1; sleep 3
adb shell am start -n com.smartkeyboard.releve/.MainActivity > $OUT/start.txt 2>&1
sleep 8
adb exec-out screencap -p > $OUT/01-accueil.png
adb shell am start -n com.smartkeyboard.releve/.TableActivity > $OUT/start-table.txt 2>&1
sleep 6
adb exec-out screencap -p > $OUT/02-tableau.png
adb shell dumpsys package com.smartkeyboard.releve | grep -E "versionCode|versionName" > $OUT/version.txt 2>&1
adb logcat -d > $OUT/logcat.txt 2>&1
grep -n "FATAL EXCEPTION" -A12 $OUT/logcat.txt > $OUT/crashes.txt
echo "install1: $(cat $OUT/install1.txt)" > $OUT/summary.txt
echo "install2: $(cat $OUT/install2.txt)" >> $OUT/summary.txt
echo "crashes: $(grep -c 'FATAL EXCEPTION' $OUT/logcat.txt)" >> $OUT/summary.txt
