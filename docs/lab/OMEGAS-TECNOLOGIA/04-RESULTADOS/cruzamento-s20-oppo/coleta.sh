#!/data/data/com.termux/files/usr/bin/bash
# Coletor incremental: MP48 (S20, via rish) + OBD (Oppo, via adb). Somente leitura.
export RISH_APPLICATION_ID=com.termux; R=$HOME/.cache/omegas-live-shizuku/rish
D=$HOME/omegas-lab/cross/vivo; mkdir -p $D
L=/sdcard/Android/data/com.omegas.v7.test/files/lab
OP="adb -s 10.203.203.139:5555"
so=0; oo=0; sf=""; of=""
while true; do
  w1=$(date +%s%3N)
  f=$(timeout 25 $R -c "ls -t $L/live-*.ndjson | head -1" 2>/dev/null | tr -d '\r')
  [ -n "$f" ] && { [ "$f" != "$sf" ] && { sf=$f; so=0; }
    timeout 40 $R -c "tail -c +$((so+1)) $f" > $D/.s20.tmp 2>/dev/null
    n=$(wc -c < $D/.s20.tmp)
    if [ "$n" -gt 0 ]; then
      # so aceita linhas completas
      last=$(tail -c 1 $D/.s20.tmp | od -An -c | tr -d ' ')
      tr -d '\r' < $D/.s20.tmp | sed "s/^/$w1 /" >> $D/s20_mp48.log; so=$((so+n)); fi; }
  g=$($OP shell "ls -t $L/live-*.ndjson | head -1" 2>/dev/null | tr -d '\r')
  [ "$g" != "$of" ] && { of=$g; oo=0; }
  osz=$($OP shell "stat -c %s $g" 2>/dev/null | tr -d '\r')
  if [ -n "$osz" ] && [ "$osz" -gt "$oo" ]; then
    $OP shell "tail -c +$((oo+1)) $g" 2>/dev/null | tr -d '\r' >> $D/oppo_obd.log; oo=$osz; fi
  echo "$(date +%T) mp48=$so obd=$oo" > $D/status.txt
  sleep 8
done
