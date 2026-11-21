#!/usr/bin/env bash
# Tests of the offline / synchronisation logic (SQLite SQL + sync engine against the REAL PHP API).
#
#   bash tests/sync/run_sync_tests.sh http://127.0.0.1:8000/api/
#
# Needs: JDK 8 or newer (javac), Python 3, git (to download the small org.json library once),
#        and the backend running (php -S 127.0.0.1:8000 + MySQL) with a freshly imported schema.sql.
# Windows: run it from "Git Bash" (installed with Git). See tests/sync/README.md.
set -e

BASE="${1:-http://127.0.0.1:8000/api/}"
HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/../../android/app/src/main/java/com/chicflow/tunisia"
WORK="${TMPDIR:-/tmp}/chicflow_sync_tests"

case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) SEP=";" ;; *) SEP=":" ;; esac
PY=python3; command -v python3 >/dev/null 2>&1 || PY=python

rm -rf "$WORK/out" "$WORK/json"; mkdir -p "$WORK/out" "$WORK/json"

echo "[1/5] org.json library"
JSON_DIR="${JSON_JAVA_DIR:-$WORK/JSON-java}"
# the source files of org.json (found with "find", so it does not matter where the project keeps them)
json_sources() { find "$JSON_DIR" -path '*/src/main/java/org/json/*.java' 2>/dev/null; }
if [ -z "$(json_sources)" ]; then                       # missing, or an earlier download that did not finish
  rm -rf "$JSON_DIR"
  git clone --quiet --depth 1 https://github.com/stleary/JSON-java.git "$JSON_DIR" || echo "  (could not download org.json with git)"
fi
if [ -n "$(json_sources)" ]; then
  javac --release 8 -nowarn -d "$WORK/json" $(json_sources) 2>&1 | grep -v "^Note:\|warning" || true
fi
if [ ! -f "$WORK/json/org/json/JSONObject.class" ]; then  # last resort: the ready-made library from Maven Central
  echo "  trying the org.json jar from Maven Central"
  curl -fsSL -o "$WORK/json.jar" https://repo1.maven.org/maven2/org/json/json/20231013/json-20231013.jar \
    && (cd "$WORK/json" && jar xf ../json.jar) || true
fi
if [ ! -f "$WORK/json/org/json/JSONObject.class" ]; then
  echo "Cannot get the org.json library (needs internet access to github.com or maven.org). Nothing was tested."
  exit 1
fi

echo "[2/5] compiling the app's sync code (plain Java part)"
javac --release 8 -nowarn -cp "$WORK/json" -d "$WORK/out" \
  "$SRC/models/ClothingItem.java" "$SRC/models/Outfit.java" "$SRC/models/PlanRow.java" \
  "$SRC/models/Purchase.java" "$SRC/models/BudgetRow.java" "$SRC/models/Brand.java" "$SRC/utils/BudgetMath.java" "$SRC/utils/AiOutfitResolver.java" "$SRC/utils/OtpCode.java" "$SRC/utils/PurchaseToItem.java" "$SRC/network/VerificationInfo.java" "$SRC/network/AiSuggestion.java" "$SRC/network/AiProblem.java" \
  "$SRC/sync/SyncStatus.java" "$SRC/sync/LocalStore.java" "$SRC/sync/OutfitStore.java" "$SRC/sync/PlanStore.java" \
  "$SRC/sync/RemoteApi.java" "$SRC/sync/SyncResult.java" "$SRC/sync/SyncSupport.java" \
  "$SRC/sync/BudgetStore.java" "$SRC/sync/PurchaseStore.java" "$SRC/sync/BrandStore.java" \
  "$SRC/sync/ItemSync.java" "$SRC/sync/OutfitSync.java" "$SRC/sync/PlanSync.java" \
  "$SRC/sync/BudgetSync.java" "$SRC/sync/PurchaseSync.java" "$SRC/sync/BrandSync.java" "$SRC/sync/SyncEngine.java" \
  "$SRC/network/ApiException.java" "$SRC/network/Transport.java" "$SRC/network/ItemJson.java" \
  "$SRC/network/OutfitJson.java" "$SRC/network/PurchaseJson.java" "$SRC/network/BrandJson.java" "$SRC/network/RestRemoteApi.java" \
  "$SRC/models/PhotoRow.java" "$SRC/sync/PhotoStore.java" "$SRC/sync/PhotoApi.java" "$SRC/sync/PhotoSync.java" "$SRC/network/HttpPhotoApi.java" \
  "$SRC/utils/WeekDays.java" "$SRC/reminders/ReminderTime.java" "$SRC/db/PhotoSql.java" \
  "$SRC/db/ItemSql.java" "$SRC/db/OutfitSql.java" "$SRC/db/PlanSql.java" \
  "$SRC/db/BudgetSql.java" "$SRC/db/PurchaseSql.java" "$SRC/db/BrandSql.java" \
  "$HERE/DumpSql.java" "$HERE/E2E.java" "$HERE/AiClientTest.java" "$HERE/OtpClientTest.java" "$HERE/PurchaseToItemTest.java" "$HERE/PhotoSyncTest.java" "$HERE/ReminderTimeTest.java" 2>&1 | grep -v "^Note:\|warning: \[options\]" || true

# If the compilation failed, say so (javac errors are printed just above)
[ -f "$WORK/out/E2E.class" ] || { echo "COMPILATION FAILED: see the javac errors above."; exit 1; }

# Java runs from the work folder with RELATIVE paths: on Windows (Git Bash) absolute /tmp/... paths
# are not understood by Java, which gave "Could not find or load main class E2E".
cd "$WORK"

echo "[3/5] SQL statements, executed in SQLite"
java -cp "out" DumpSql > "dump.txt"
"$PY" "$HERE/test_sql.py" "dump.txt" | grep -v "^  PASS"

echo "[4/5] sync engine against the real server: $BASE"
java -cp "out${SEP}json" E2E "$BASE" | grep -v "^  PASS" | grep -v "^$" | grep -v "^=="

echo "[5/5] the app side of the AI feature and of the email code (reading answers, matching ids, code format)"
java -cp "out${SEP}json" AiClientTest | grep -v "^  PASS" | grep -v "^$" | grep -v "^=="
java -cp "out${SEP}json" OtpClientTest | grep -v "^  PASS" | grep -v "^$" | grep -v "^=="
java -cp "out${SEP}json" PurchaseToItemTest | grep -v "^  PASS" | grep -v "^$" | grep -v "^=="
java -cp "out${SEP}json" PhotoSyncTest | grep -v "^  PASS" | grep -v "^$" | grep -v "^=="
java -cp "out${SEP}json" ReminderTimeTest | grep -v "^  PASS" | grep -v "^$" | grep -v "^=="
