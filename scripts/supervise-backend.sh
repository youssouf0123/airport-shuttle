#!/bin/bash
# This process owns the PID file. TERM to the supervisor is an intentional stop.
set -u
umask 077
java_bin=$1
jar=$2
child=
stop() {
  trap '' TERM INT
  if [ -n "$child" ]; then
    kill -TERM "$child" 2>/dev/null || true
    wait "$child" 2>/dev/null || true
  fi
  exit 0
}
trap stop TERM INT
retries=0
while :; do
  started=$SECONDS
  "$java_bin" -Xms64m -Xmx384m -jar "$jar" &
  child=$!
  wait "$child"
  code=$?
  child=
  if [ "$code" -eq 0 ]; then exit 0; fi
  if (( SECONDS - started >= 300 )); then retries=0; fi
  if (( retries >= 5 )); then
    echo "SHUTTLE_ALERT Backend failed repeatedly. Automatic restarts stopped." >&2
    exit "$code"
  fi
  delay=$((2 << retries))
  retries=$((retries+1))
  echo "Backend exited ($code). Restart $retries in ${delay}s." >&2
  sleep "$delay" &
  child=$!
  wait "$child"
  child=
done
