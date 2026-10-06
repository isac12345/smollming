echo @@ENG
if [ -r /dev/fas_rs/mode ]; then m=""; read m < /dev/fas_rs/mode; echo "FAS $m"; fi
for d in /data/adb/modules/*; do
  case "${d##*/}" in
    *[Uu][Pp][Ee][Rr][Ff]*) if [ ! -e "$d/disable" ] && [ ! -e "$d/remove" ]; then echo "UPERF ${d##*/}"; fi;;
  esac
done
