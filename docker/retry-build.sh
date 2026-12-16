#!/bin/sh
# Retry network-dependent build commands, preserving a failed command's exit status.
set -u
retry_attempts=${BUILD_RETRY_ATTEMPTS:-3}
retry_delay=${BUILD_RETRY_DELAY_SECONDS:-10}
case "$retry_attempts" in ''|*[!0-9]*|0) echo 'Invalid BUILD_RETRY_ATTEMPTS' >&2; exit 2;; esac
case "$retry_delay" in ''|*[!0-9]*) echo 'Invalid BUILD_RETRY_DELAY_SECONDS' >&2; exit 2;; esac
[ "$#" -gt 0 ] || { echo 'Usage: retry-build command [args...]' >&2; exit 2; }
retry_index=1
while :; do
  if "$@"; then exit 0; else retry_status=$?; fi
  [ "$retry_index" -lt "$retry_attempts" ] || exit "$retry_status"
  printf 'Build command %s failed (%s), retrying in %ss (%s/%s)\n' "$1" "$retry_status" "$retry_delay" "$retry_index" "$retry_attempts" >&2
  sleep "$retry_delay"
  retry_index=$((retry_index + 1))
  retry_delay=$((retry_delay * 2))
done
