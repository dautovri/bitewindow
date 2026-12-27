# Real captures in each App Store language. Build the app with capture.patch applied, run
# `python3 locales.py` once for the sample spots and setup.sh on a new simulator, then:
#   APP=<BiteWindow.app> bash capture.sh <udid> <out folder> <screens, comma separated> <locale ...>
# iPad maps need longer: MW=22. A full run costs about 1,000 calls of the shared weather budget.
S=$(cd "$(dirname "$0")" && pwd); U=$1; O=$2; ONLY=$3; shift 3; B=com.dautovri.bitecurve
: "${APP:?path to BiteWindow.app}"
for K in "$@"; do
  eval "$(python3 -c "
import sys;sys.path.insert(0,'$S');from locales import L
u,l,m,f,s=L['$K'];q={'ru':s[0],'ur-PK':s[-1]}.get('$K') or next((x for x in s if x[3]=='s'),s[0]);print(f'LANGU={u} LOCA={l} MAP={m} FISH={f} PLACE={q[1]},{q[2]},1.1 PICK={q[1]},{q[2]}');import shlex;print('SPOT='+shlex.quote(s[0][0]))" )"
  mkdir -p $O/$K; xcrun simctl terminate $U $B 2>/dev/null; xcrun simctl uninstall $U $B; xcrun simctl install $U $APP
  go() { n=$1; m=$2; w=$3; shift 3; case ",$ONLY," in *,$n,*) ;; *) return;; esac
    xcrun simctl terminate $U $B 2>/dev/null; xcrun simctl ui $U appearance $m
    xcrun simctl launch $U $B -BCSkipWelcome YES -BCSeedSpots YES -BCPro YES -BCSeedJSON $S/seed/$K.json -AppleLanguages "($LANGU)" -AppleLocale $LOCA "$@" >/dev/null 2>&1
    sleep $w; xcrun simctl io $U screenshot $O/$K/$n.png >/dev/null 2>&1; }
  # first launch seeds and loads the spots' forecasts
  xcrun simctl launch $U $B -BCSkipWelcome YES -BCSeedSpots YES -BCPro YES -BCSeedJSON $S/seed/$K.json -AppleLanguages "($LANGU)" -AppleLocale $LOCA -BCTab 1 >/dev/null 2>&1; sleep 5
  xcrun simctl terminate $U $B; xcrun simctl launch $U $B -BCSkipWelcome YES -BCPro YES -AppleLanguages "($LANGU)" -AppleLocale $LOCA -BCTab 0 >/dev/null 2>&1; sleep 4
  go detail light 5 -BCTab 1 -BCOpenSpot "$SPOT" -BCBestDay YES
  go map ${MM:-light} ${MW:-12} -BCWater '"'$MAP'"' -BCWaterBest YES -BCWaterPart ${PART:-0.25}
  go fish light 8 -BCWater '"'$FISH'"' -BCWaterFish YES
  go spots light 4 -BCTab 1
  go planner light 4 -BCTab 1 -BCPlanner YES
  go factors light 6 -BCTab 1 -BCOpenSpot "$SPOT" -BCBestDay YES -BCScrollTo factors
  go journal light 4 -BCTab 2
  go guide light 4 -BCGuide all
  xcrun simctl status_bar $U clear; xcrun simctl status_bar $U override --time 9:41 --dataNetwork hide --wifiMode failed --wifiBars 0 --cellularMode searching --cellularBars 0 --batteryState charged --batteryLevel 100 --operatorName ""
  go offline light 6 -BCTab 1 -BCAPIBase http://127.0.0.1:9 -BCNoDeviceWeather YES
  xcrun simctl status_bar $U clear; xcrun simctl status_bar $U override --time 9:41 --dataNetwork wifi --wifiMode active --wifiBars 3 --cellularMode active --cellularBars 4 --batteryState charged --batteryLevel 100 --operatorName ""
  go pick light ${PW:-20} -BCWater '"'$PLACE'"' -BCWaterPick '"'$PICK'"' -BCWaterBest YES -BCWaterPart ${PART:-0.25}
  go tide light 6 -BCTab 1 -BCOpenSpot "Tampa Bay" -BCBestDay YES -BCScrollTo tide
done
