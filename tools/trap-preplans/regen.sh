#!/bin/bash
# Regenerates preplans.bin through the testkit generator case (one client, ~1 h). See README.md here.
MOD=${MOD:-C:/kmtest/wt/mod/trap-preplan-1130}
TK=${TK:-/c/kmtest/wt/tk/trap-preplan-1130}
JAR=${JAR:-$MOD/build/libs/killer560smod-1.1.0-26.3-cheat.jar}
OUT=${OUT:-C:/kmtest/jars/trap-preplan-1130/preplans.bin}
cd "$TK" || exit 1
bash /c/Users/Hunter/km-scripts/clientslot.sh 1 ${MINUTES:-120} < /dev/null
TESTKIT_PREPLAN_OUT="$OUT" TESTKIT_MOD_SOURCE="$MOD" powershell -NoProfile -ExecutionPolicy Bypass -File ./run-scenario.ps1 \
  -Scenario 1130-sim-trap-preplan-gen -TimeoutSeconds ${TIMEOUT:-10800} -Minecraft 26.3 -ModUnderTest "$JAR" < /dev/null
