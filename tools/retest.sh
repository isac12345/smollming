#!/system/bin/sh
# One-command retest of the remaining phone checks. Run as root:
#   su -c "sh retest.sh [package-to-record]"      (default: the launcher, swiped to make frames)
#   su -c "sh retest.sh notif"                    (only hold-to-hide + the notification "Show" button, < 1 min)
# Takes about 4 minutes. Screen must be on and unlocked; do not touch it until "DENGARKAN" appears.
# Results: /sdcard/laporan/smollming/retest/ (hasil.txt, screenshots, window positions, CSV).
# It changes settings for the test and puts them back at the end. Only the fake record it creates is deleted.

P=com.smollming.monitor
D=/data/data/$P
XML=$D/shared_prefs/smollming.xml
REC=$D/files/records
OUT=/sdcard/laporan/smollming/retest
[ "$1" = notif ] && OUT=$OUT-notif      # keep the results of the full run
T=/data/local/tmp/smoll_retest
FAKE=uji-80c

[ "$(id -u)" = 0 ] || { echo "Jalankan sebagai root"; exit 2; }
[ -f "$XML" ] || { echo "Prefs tidak ada: buka Smollming sekali dulu"; exit 2; }
rm -rf "$OUT" "$T"; mkdir -p "$OUT" "$T" "$REC"
cp "$XML" "$T/prefs.bak"
OWNER=$(stat -c %u:%g "$D")

say() { echo "$*" | tee -a "$OUT/hasil.txt"; }
ok() { say "LULUS  $*"; }
bad() { say "GAGAL  $*"; }
shot() { screencap -p "$OUT/$1.png"; }

restore() {
    wm user-rotation free >/dev/null 2>&1
    wm fixed-to-user-rotation default >/dev/null 2>&1
    am force-stop $P
    cat "$T/prefs.bak" > "$XML"          # cat keeps owner and SELinux label
    rm -f "$REC/$FAKE.json"
}
trap restore EXIT INT TERM

# pref <type boolean|int|string> <name> <value>   (app must be stopped)
pref() {
    sed "/name=\"$2\"/d" "$XML" > "$T/p.xml"
    if [ "$1" = string ]; then line="    <string name=\"$2\">$3</string>"
    else line="    <$1 name=\"$2\" value=\"$3\" />"; fi
    { grep -v '</map>' "$T/p.xml"; echo "$line"; echo '</map>'; } > "$XML"
}

open_app() { am start -n $P/.MainActivity >/dev/null 2>&1; sleep 3; }
go_home() { input keyevent HOME; sleep 2; }

dump_ui() {
    for i in 1 2 3; do
        rm -f "$T/ui.xml"
        uiautomator dump "$T/ui.xml" >/dev/null 2>&1
        [ -s "$T/ui.xml" ] && return 0
        sleep 1
    done
    return 1
}
PICK=head
# the bottom tab bar is last in the tree (screen titles and chips can carry the same word)
tab() { PICK=tail; tap_text "$1"; r=$?; PICK=head; return $r; }
# tap_text <extended regex of the whole visible text> [swipes to try]
tap_text() {
    n=${2:-0}
    while :; do
        dump_ui
        b=$(tr '>' '\n' 2>/dev/null < "$T/ui.xml" | grep -E "text=\"($1)\"" | $PICK -n 1 |
            sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')
        if [ -n "$b" ]; then
            set -- $b
            input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 1
            return 0
        fi
        [ "$n" -gt 0 ] || return 1
        n=$((n - 1))
        input swipe 270 900 270 350 300; sleep 1
    done
}

# Overlay windows of the app, one per line: "x1 y1 x2 y2 viewVisibility(0=visible,8=gone)"
windows() {
    in=0; vis=""; fr=""
    dumpsys window windows > "$T/win.txt"
    echo "  Window #end" >> "$T/win.txt"
    while IFS= read -r l; do
        case "$l" in
            *"Window #"*)
                [ $in = 1 ] && [ -n "$fr" ] && echo "$fr ${vis:-?}"
                in=0; vis=""; fr=""
                case "$l" in *" $P}"*) in=1 ;; esac ;;
        esac
        [ $in = 1 ] || continue
        case "$l" in *mViewVisibility=0x*) v=${l##*mViewVisibility=0x}; vis=${v%% *} ;; esac
        case "$l" in *" frame=["* | *mFrame=\[*)
            [ -n "$fr" ] || fr=$(echo "$l" | sed -n 's/.*[ m][fF]rame=\[\(-*[0-9]*\),\(-*[0-9]*\)\]\[\(-*[0-9]*\),\(-*[0-9]*\)\].*/\1 \2 \3 \4/p') ;;
        esac
    done < "$T/win.txt"
}
# Visible panels only (the invisible full-screen measuring window is left out). $1 = screen width, $2 = height
panels() {
    windows | while read -r x1 y1 x2 y2 v; do
        [ "$v" = 0 ] || continue
        [ $((x2 - x1)) -ge $(($1 * 8 / 10)) ] && [ $((y2 - y1)) -ge $(($2 * 7 / 10)) ] && continue
        echo "$x1 $y1 $x2 $y2"
    done
}
# Every panel inside the screen and no two overlapping
check_layout() {
    name=$1; W=$2; H=$3
    panels "$W" "$H" > "$T/pan.txt"
    cp "$T/pan.txt" "$OUT/$name-posisi.txt"
    n=$(grep -c . "$T/pan.txt")
    out=0; over=0; i=0
    while read -r a b c d; do
        i=$((i + 1)); j=0
        { [ "$a" -ge 0 ] && [ "$b" -ge 0 ] && [ "$c" -le "$W" ] && [ "$d" -le "$H" ]; } || out=1
        while read -r e f g h; do
            j=$((j + 1)); [ $j -gt $i ] || continue
            [ "$a" -lt "$g" ] && [ "$e" -lt "$c" ] && [ "$b" -lt "$h" ] && [ "$f" -lt "$d" ] && over=1
        done < "$OUT/$name-posisi.txt"
    done < "$T/pan.txt"
    if [ "$n" -ge 3 ] && [ $out = 0 ] && [ $over = 0 ]; then ok "$name: $n panel di dalam layar, tidak tumpang tindih"
    else bad "$name: panel=$n (harus 3) keluar_layar=$out tumpang_tindih=$over"; fi
}

# "x1 y1 x2 y2" of the first node in the last UI dump that matches the extended regex
bounds_of() {
    tr '>' '\n' 2>/dev/null < "$T/ui.xml" | grep -E "$1" |
        sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p'
}
# Open a collapsed notification: tap the expand arrow on the same row as the Smollming text
expand_notif() {
    dump_ui
    set -- $(bounds_of 'text="(Smollming|Pemantau melayang[^"]*|Floating monitor[^"]*)"' | head -n 1)
    [ $# = 4 ] || return 1
    row=$((($2 + $4) / 2))
    set -- $(bounds_of 'resource-id="[^"]*expand_button[^"]*"|content-desc="(Expand|Luaskan|Perluas)[^"]*"' |
        while read -r a b c d; do
            dy=$((((b + d) / 2) - row)); [ $dy -lt 0 ] && dy=$((0 - dy))
            [ $dy -le 90 ] && echo "$dy $a $b $c $d"
        done | sort -n | head -n 1)
    [ $# = 5 ] || return 1
    input tap $((($2 + $4) / 2)) $((($3 + $5) / 2)); sleep 1
}
# Hold the panel at "x1 y1 x2 y2" until everything hides, then bring it back from the notification
hold_and_show() {
    x=$((($1 + $3) / 2)); y=$((($2 + $4) / 2))
    input swipe $x $y $x $y 1200; sleep 3
    n=$(panels 540 1200 | grep -c .)
    [ "$n" = 0 ] && ok "tahan: semua panel hilang" || { bad "tahan: masih ada $n panel"; shot 5-tahan; }
    cmd statusbar expand-notifications; sleep 2
    found=0
    if tap_text "Show|SHOW|Tampilkan|TAMPILKAN"; then found=1
    elif expand_notif && tap_text "Show|SHOW|Tampilkan|TAMPILKAN"; then found=1
    fi
    if [ $found = 1 ]; then
        cmd statusbar collapse; sleep 4
        n=$(panels 540 1200 | grep -c .)
        [ "$n" -ge 1 ] && ok "notifikasi Tampilkan: panel kembali ($n)" || bad "notifikasi Tampilkan ditekan tapi panel tidak kembali"
    else
        shot 5-notifikasi; dump_ui; cp "$T/ui.xml" "$OUT/5-notifikasi.xml"
        bad "tombol Tampilkan tidak ketemu di notifikasi (lihat 5-notifikasi.png dan .xml)"
    fi
    cmd statusbar collapse
}

if [ "$1" = notif ]; then
    appops set $P SYSTEM_ALERT_WINDOW allow
    pm grant $P android.permission.POST_NOTIFICATIONS >/dev/null 2>&1
    am force-stop $P
    pref boolean ov_panel true
    open_app; go_home; sleep 3
    set -- $(panels 540 1200 | head -n 1)
    if [ $# = 4 ]; then hold_and_show "$@"; else bad "tidak ada panel terlihat"; fi
    say "Selesai. Lulus=$(grep -c '^LULUS' "$OUT/hasil.txt")  Gagal=$(grep -c '^GAGAL' "$OUT/hasil.txt")  Folder: $OUT"
    exit 0
fi

say "Retest Smollming $(date '+%F %T')  versi=$(dumpsys package $P | grep -m1 versionName | tr -d ' ')"
logcat -c
appops set $P SYSTEM_ALERT_WINDOW allow
pm grant $P android.permission.POST_NOTIFICATIONS >/dev/null 2>&1

am force-stop $P
for k in ov_panel sfx; do pref boolean $k true; done
for k in ov_thread ov_temp ov_proc; do pref boolean $k false; done
pref string access root
pref string ov_style list
pref string sfx_pack mix
pref int rec_sec 0
# Panel at a known spot; forget old positions
sed '/name="[xy]_/d' "$XML" > "$T/p.xml"; cat "$T/p.xml" > "$XML"

# ---- 0. overlay hidden while the app is open is by design ----
open_app
tab "Home|Beranda"
a=$(panels 540 1200 | grep -c .)
go_home
b=$(panels 540 1200 | grep -c .)
if [ "$a" = 0 ] && [ "$b" -ge 1 ]; then ok "overlay: tersembunyi saat app dibuka, tampil di layar utama"
else bad "overlay: saat app dibuka=$a (harus 0), di layar utama=$b (harus >=1)"; windows > "$OUT/0-semua-window.txt"; cp "$T/win.txt" "$OUT/0-dumpsys-window.txt"; fi

# ---- 1. record > 20 s ----
TARGET=$1
if [ -n "$TARGET" ]; then monkey -p "$TARGET" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 8; fi
before=$(ls "$REC" 2>/dev/null)
sleep 3
set -- $(panels 540 1200 | head -n 1)
if [ $# = 4 ]; then
    input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 2        # pill -> info
    set -- $(panels 540 1200 | head -n 1); shot 1-panel-info
    input tap $((($1 + $3) / 2)) $(($4 - 34)); sleep 1              # Record button at the bottom
    shot 1-merekam
    end=$(($(date +%s) + 40))
    while [ "$(date +%s)" -lt $end ]; do
        input swipe 470 700 70 700 350
        input swipe 70 700 470 700 350
    done
    set -- $(panels 540 1200 | head -n 1)
    input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 3        # stop
fi
new=""
for f in $(ls "$REC" 2>/dev/null); do case " $(echo $before) " in *" $f "*) ;; *) new=$f ;; esac; done
if [ -n "$new" ]; then
    cp "$REC/$new" "$OUT/1-rekaman.json"
    s=$(grep -o '"sess":{[^}]*}' "$REC/$new")
    case "$s" in
        *'"l01"'*) ok "rekaman: $s" ;;
        *) bad "rekaman tersimpan tapi 0.1% low kosong (frame < 1000?): sess=${s:-tidak ada}" ;;
    esac
else
    bad "rekaman tidak tersimpan (cek akses root Smollming di KernelSU, lihat 1-*.png)"
fi

# ---- 2. rotation with temperature and busiest-apps panels ----
am force-stop $P
pref boolean ov_temp true
pref boolean ov_proc true
open_app; go_home; sleep 5
check_layout 2-portrait 540 1200; shot 2-portrait
wm fixed-to-user-rotation enabled; wm user-rotation lock 1; sleep 5
check_layout 2-landscape 1200 540; shot 2-landscape
wm user-rotation lock 0; sleep 4
check_layout 2-portrait-lagi 540 1200; shot 2-portrait-lagi
wm fixed-to-user-rotation default; wm user-rotation free

# ---- 5. drag, then hold to hide ----
# the highest text panel (taller than the FPS pill); "x1 y1 x2 y2"
text_panel() { panels 540 1200 | while read -r a b c d; do [ $((d - b)) -gt 100 ] && echo "$a $b $c $d"; done | sort -n -k 2 | head -n 1; }
set -- $(text_panel)
if [ $# = 4 ]; then
    x=$((($1 + $3) / 2)); y=$((($2 + $4) / 2)); ox=$1
    # target stays inside the screen
    input swipe $x $y $((x + 200)) $((y + 100)) 800; sleep 3
    moved=$(panels 540 1200 | while read -r a b c d; do [ $((a - ox)) -ge 120 ] && echo "$a $b $c $d"; done | head -n 1)
    if [ -n "$moved" ] && grep -qE 'name="x_(temp|proc)P"' "$XML"; then
        ok "drag: panel pindah ke $moved dan posisi tersimpan"; set -- $moved
    else
        bad "drag: panel tidak pindah atau posisi tidak tersimpan"; shot 5-drag; set -- $(text_panel)
    fi
    hold_and_show "$@"
else
    bad "drag/tahan: tidak ada panel terlihat"
fi

# ---- 6. processes & threads screen ----
am force-stop $P
pref boolean ov_temp false
pref boolean ov_proc false
open_app
if tap_text "Processes &amp; threads|Proses &amp; thread" 4; then
    sleep 5; shot 6-proses; dump_ui
    n=$(tr '>' '\n' < "$T/ui.xml" | grep -cE 'text="[^"]*%')
    [ "$n" -ge 3 ] && ok "proses & thread: $n baris berpersen" || bad "proses & thread: hanya $n angka persen (lihat 6-proses.png)"
    input keyevent BACK; sleep 1
else
    bad "baris Proses & thread tidak ketemu di Home"
fi

# ---- 3 + 4. warning >= 80 C and CSV export, using a FAKE record (tests the display, not the sensor) ----
am force-stop $P
now=$(($(date +%s) * 1000))
s=""
for t in 1 2 3 4 5; do s="$s${s:+,}[$t,60,16.7,0,40,2000,97,600,3.0,80,85.0]"; done
echo "{\"id\":\"$FAKE\",\"pkg\":\"uji\",\"label\":\"UJI-80C\",\"start\":$now,\"iv\":1000,\"samples\":[$s]}" > "$REC/$FAKE.json"
chown $OWNER "$REC/$FAKE.json"; restorecon "$REC/$FAKE.json" >/dev/null 2>&1
open_app
tab "FPS"
PICK=tail
tap_text "UJI-80C" 2; opened=$?
PICK=head
if [ $opened = 0 ]; then
    sleep 1
    for i in 1 2 3; do input swipe 270 900 270 250 300; sleep 1; done
    shot 3-peringatan; dump_ui
    if grep -qE '(Temperature reached|Suhu mencapai) 85' "$T/ui.xml"; then ok "peringatan suhu 85 C tampil"
    else bad "peringatan suhu tidak terbaca (lihat 3-peringatan.png)"; fi
    stamp="$T/stamp"; : > "$stamp"
    if tap_text "Export CSV|Ekspor CSV" 3; then
        sleep 2
        tap_text "SAVE|Save|SIMPAN|Simpan" || shot 4-dialog
        sleep 3
        csv=$(find /sdcard /data/media/0 -name 'smollming_UJI*.csv' -newer "$stamp" 2>/dev/null | head -n 1)
        if [ -n "$csv" ]; then
            cp "$csv" "$OUT/4-ekspor.csv"
            n=$(grep -c . "$csv"); rm -f "$csv"
            [ "$n" = 6 ] && ok "CSV: header + 5 baris" || bad "CSV: $n baris (harus 6)"
        else
            shot 4-dialog; bad "CSV tidak ditemukan (lihat 4-dialog.png)"
        fi
    else
        bad "tombol Ekspor CSV tidak ketemu"
    fi
else
    bad "rekaman uji tidak muncul di tab FPS"
fi

# ---- crashes ----
logcat -d | grep -E "FATAL EXCEPTION|ANR in $P|Fatal signal.*smollm" > "$OUT/crash.txt"
[ -s "$OUT/crash.txt" ] && bad "ada crash/ANR, lihat crash.txt" || ok "tidak ada FATAL/ANR di logcat"

# ---- 7. tap sound: the user listens ----
am force-stop $P
rm -f "$REC/$FAKE.json"
open_app
say ""
say ">>> DENGARKAN: 8 ketukan tab, jeda 3 detik. Volume media harus naik, ponsel tidak senyap."
sleep 3
for t in "FPS" "Floating|Melayang" "Home|Beranda" "FPS" "Floating|Melayang" "Home|Beranda" "FPS" "Home|Beranda"; do
    tab "$t"; sleep 2
done
say ">>> Catat: apakah suaranya berganti-ganti, cukup keras, dan ada yang janggal?"
say ""
say "Selesai. Lulus=$(grep -c '^LULUS' "$OUT/hasil.txt")  Gagal=$(grep -c '^GAGAL' "$OUT/hasil.txt")  Folder: $OUT"
