#!/usr/bin/env bash
# Retry transport errors from the wrapper or Maven Central, never failing tests.
set -uo pipefail
log=$(mktemp) || exit 1
trap 'rm -f "$log"' EXIT
for attempt in 1 2 3; do
  ./mvnw "$@" 2>&1 | tee "$log"
  status=("${PIPESTATUS[@]}")
  if (( status[1] != 0 )); then exit 1; fi
  if (( status[0] == 0 )); then exit 0; fi
  if (( attempt == 3 )) || grep -Eiq 'There are test failures|Failed tests:|Tests run: .*Failures: [1-9]|Tests run: .*Errors: [1-9]|COMPILATION ERROR' "$log"; then
    exit "${status[0]}"
  fi
  if ! grep -Eiq '(wget|curl): Failed to fetch .*apache-maven-|Could not transfer artifact .*([[:space:]]429|[[:space:]]50[0234]|timed out|connection reset|temporary failure)' "$log"; then
    exit "${status[0]}"
  fi
  echo "Maven download failed. Retrying in $((attempt * 15)) seconds." >&2
  sleep "$((attempt * 15))" || exit 1
done
