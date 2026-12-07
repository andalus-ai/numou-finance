#!/usr/bin/env bash
# Retry Maven only when Maven Central explicitly rate-limits dependency resolution.
# Other build failures fail immediately so real regressions are not hidden.
set -uo pipefail

attempt=1
max_attempts=5
delay_seconds=10
log_file="$(mktemp)"
trap 'rm -f "$log_file"' EXIT

while (( attempt <= max_attempts )); do
  : >"$log_file"
  set +e
  mvn "$@" 2>&1 | tee "$log_file"
  status=${PIPESTATUS[0]}
  set -e

  if (( status == 0 )); then
    exit 0
  fi

  if ! grep -Eqi 'status code: 429|HTTP 429|Too Many Requests' "$log_file"; then
    echo "Maven failed with exit code $status for a non-rate-limit reason; not retrying." >&2
    exit "$status"
  fi

  if (( attempt == max_attempts )); then
    echo "Maven Central continued returning HTTP 429 after $max_attempts attempts." >&2
    exit "$status"
  fi

  echo "Maven Central rate-limited dependency resolution (HTTP 429); retry $((attempt + 1))/$max_attempts in ${delay_seconds}s." >&2
  sleep "$delay_seconds"
  delay_seconds=$((delay_seconds * 2))
  attempt=$((attempt + 1))
done
