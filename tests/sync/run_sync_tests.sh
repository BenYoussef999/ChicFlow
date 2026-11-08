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

echo "[1/4] org.json library"
JSON_DIR="${JSON_JAVA_DIR:-$WORK/JSON-java}"
[ -d "$JSON_DIR" ] || git clone --quiet --depth 1 https://github.com/stleary/JSON-java.git "$JSON_DIR"
javac --release 8 -nowarn -d "$WORK/json" "$JSON_DIR"/src/main/java/org/json/*.java 2>&1 | grep -v "^Note:\|warning" || true

echo "[2/4] compiling the app's sync code (plain Java part)"
javac --release 8 -nowarn -cp "$WORK/json" -d "$WORK/out" \
  "$SRC/models/ClothingItem.java" "$SRC/models/Outfit.java" "$SRC/models/PlanRow.java" \
  "$SRC/models/Purchase.java" "$SRC/models/BudgetRow.java" "$SRC/models/Brand.java" "$SRC/utils/BudgetMath.java" \
  "$SRC/sync/SyncStatus.java" "$SRC/sync/LocalStore.java" "$SRC/sync/OutfitStore.java" "$SRC/sync/PlanStore.java" \
  "$SRC/sync/RemoteApi.java" "$SRC/sync/SyncResult.java" "$SRC/sync/SyncSupport.java" \
  "$SRC/sync/BudgetStore.java" "$SRC/sync/PurchaseStore.java" "$SRC/sync/BrandStore.java" \
  "$SRC/sync/ItemSync.java" "$SRC/sync/OutfitSync.java" "$SRC/sync/PlanSync.java" \
  "$SRC/sync/BudgetSync.java" "$SRC/sync/PurchaseSync.java" "$SRC/sync/BrandSync.java" "$SRC/sync/SyncEngine.java" \
  "$SRC/network/ApiException.java" "$SRC/network/Transport.java" "$SRC/network/ItemJson.java" \
  "$SRC/network/OutfitJson.java" "$SRC/network/PurchaseJson.java" "$SRC/network/BrandJson.java" "$SRC/network/RestRemoteApi.java" \
  "$SRC/db/ItemSql.java" "$SRC/db/OutfitSql.java" "$SRC/db/PlanSql.java" \
  "$SRC/db/BudgetSql.java" "$SRC/db/PurchaseSql.java" "$SRC/db/BrandSql.java" \
  "$HERE/DumpSql.java" "$HERE/E2E.java" 2>&1 | grep -v "^Note:\|warning: \[options\]" || true

# If the compilation failed, say so (javac errors are printed just above)
[ -f "$WORK/out/E2E.class" ] || { echo "COMPILATION FAILED: see the javac errors above."; exit 1; }

# Java runs from the work folder with RELATIVE paths: on Windows (Git Bash) absolute /tmp/... paths
# are not understood by Java, which gave "Could not find or load main class E2E".
cd "$WORK"

echo "[3/4] SQL statements, executed in SQLite"
java -cp "out" DumpSql > "dump.txt"
"$PY" "$HERE/test_sql.py" "dump.txt" | grep -v "^  PASS"

echo "[4/4] sync engine against the real server: $BASE"
java -cp "out${SEP}json" E2E "$BASE" | grep -v "^  PASS" | grep -v "^$" | grep -v "^=="
