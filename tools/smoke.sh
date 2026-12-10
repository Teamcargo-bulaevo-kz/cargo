#!/usr/bin/env bash
# Проверка в эмуляторе Android 10: клавиатура включается, камера работает прямо в клавиатуре,
# ML Kit читает штрихкод, код вставляется в поле и нажимается Enter. Скриншоты — в smoke-out/shots.
set -u
PKG=kz.bulaevo.cargo
IME="$PKG/.CargoKeyboard"
OUT=smoke-out
mkdir -p "$OUT/shots"
: > "$OUT/results.txt"

pass() { echo "PASS $1" | tee -a "$OUT/results.txt"; }
fail() { echo "FAIL $1" | tee -a "$OUT/results.txt"; }
shot() { adb exec-out screencap -p </dev/null > "$OUT/shots/$1.png"; }
dbg() { adb shell am broadcast -a kz.bulaevo.cargo.DEBUG -p "$PKG" "$@" </dev/null >> "$OUT/broadcast.log" 2>&1; }
wait_log() {
  local pat="$1" t="${2:-15}" i=0
  while [ "$i" -lt "$t" ]; do
    if adb logcat -d 2>/dev/null | grep -q -- "$pat"; then return 0; fi
    sleep 1
    i=$((i + 1))
  done
  return 1
}
check() { if wait_log "$2" "${3:-15}"; then pass "$1"; else fail "$1"; fi; }

adb install -r out/CargoKey.apk 2>&1 | tee "$OUT/install.log"
adb shell pm grant "$PKG" android.permission.CAMERA 2>&1 | tee -a "$OUT/install.log"
adb shell ime enable "$IME" 2>&1 | tee -a "$OUT/install.log"
adb shell ime set "$IME" 2>&1 | tee -a "$OUT/install.log"
adb logcat -c

adb shell am start -n "$PKG/.MainActivity" --ez test true </dev/null
sleep 10
shot 01_keyboard_ru
if adb shell dumpsys input_method </dev/null | grep -q "mInputShown=true"; then pass "keyboard shown"; else fail "keyboard shown"; fi

dbg --es cmd inject --es code TEST0000000001
check "insert + Enter into field" "CargoTest: received: TEST0000000001" 10
sleep 1
shot 02_after_insert

dbg --es cmd lang
sleep 2
shot 03_keyboard_en
dbg --es cmd lang
sleep 1

dbg --es cmd scan_open
check "camera inside keyboard" "CargoKey: camera started" 25
sleep 4
shot 04_scanner

dbg --es cmd decode_test
check "ML Kit reads barcode" "selftest decoded: CARGO-SELFTEST-42" 25
check "decoded code -> field + Enter" "CargoTest: received: CARGO-SELFTEST-42" 10
sleep 1
shot 05_after_decode

# Режим «Один»: после скана камера закрывается и открываются крупные цифры (вес)
dbg --es cmd scan_close
sleep 1
dbg --es cmd series --ez on false
dbg --es cmd scan_open
sleep 6
dbg --es cmd decode_test
check "single scan -> numpad" "numpad shown after single scan" 25
sleep 2
shot 06_numpad_after_single
dbg --es cmd series --ez on true

# Кнопка-ссылка открывает страницу (и система не блокирует запуск из клавиатуры)
dbg --es cmd set_link --ei n 1 --es name Priem --es url "https://example.com/"
sleep 1
shot 07_link_buttons
dbg --es cmd link --ei n 1
check "link button opens page" "link opened: 1 https://example.com/" 10
sleep 4
shot 08_after_link
if adb logcat -d 2>/dev/null | grep -q "Abort background activity starts"; then fail "link not blocked by system"; else pass "link not blocked by system"; fi

adb shell am start -n "$PKG/.MainActivity" </dev/null
sleep 3
shot 09_settings_screen
adb logcat -d > "$OUT/logcat.txt"
grep -E "CargoKey|CargoTest|AndroidRuntime|CameraX|Camera2" "$OUT/logcat.txt" > "$OUT/app-log.txt" || true
if grep -A 3 "FATAL EXCEPTION" "$OUT/logcat.txt" | grep -q "Process: $PKG"; then
  fail "no crash"
  grep -A 40 "FATAL EXCEPTION" "$OUT/logcat.txt" | head -120 > "$OUT/crash.txt"
  cat "$OUT/crash.txt"
else
  pass "no crash"
fi
echo "-----"
cat "$OUT/results.txt"
if grep -q '^FAIL' "$OUT/results.txt"; then exit 1; fi
exit 0
