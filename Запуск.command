#!/bin/zsh
set -eu
ROOT=${0:A:h}
PORT=${TAXI_PORT:-8765}
DB=${TAXI_DB:-$ROOT/data/taxi.sqlite3}
if ! /usr/bin/java -version >/dev/null 2>&1 || ! /usr/bin/javac -version >/dev/null 2>&1; then
  print -u2 'Установите JDK 17 или новее и повторите запуск.'
  exit 1
fi
BUILD=$(mktemp -d "${TMPDIR:-/tmp}/taxi-build.XXXXXX")
trap 'rm -rf -- "$BUILD"' EXIT
/usr/bin/javac -encoding UTF-8 -d "$BUILD" "$ROOT"/src/*.java
/usr/bin/java -cp "$BUILD" Main "$ROOT" "$PORT" "$DB" &
SERVER=$!
trap 'kill "$SERVER" 2>/dev/null || true' INT TERM
if [[ ${TAXI_NO_OPEN:-0} != 1 ]]; then
  for attempt in {1..30}; do
    kill -0 "$SERVER" 2>/dev/null || break
    if /usr/bin/curl -fs "http://127.0.0.1:$PORT/api/tariffs" >/dev/null; then
      /usr/bin/open "http://127.0.0.1:$PORT/"
      break
    fi
    sleep 0.1
  done
fi
wait "$SERVER"
