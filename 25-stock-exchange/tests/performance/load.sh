#!/usr/bin/env bash
# Three runs on the running stack, about a minute: a calm rate, a busy rate, and as fast as possible. Orders go over the real order port; every latency ends
# with an answer that is on two disks. The generator runs in a container beside the engines, so the port forwarding of the desktop is not measured.
set -euo pipefail
source "$(dirname "$0")/../e2e/lib.sh"
wait_for "a standby in sync" in_sync
echo "$(uname -sm), load average $(uptime | sed 's/.*averages*: //'), Docker: $(docker info --format '{{.NCPU}} CPUs, {{.MemTotal}} bytes')"
for plan in "${CALM:-2000} 15 4" "${BUSY:-20000} 15 4" "0 10 4"; do
  echo "--- $plan"
  dc --profile load run --rm --no-TTY load $plan 2>&1 | grep -vE 'Picked up|Creating|Created|Container'
  wait_for "both nodes at the same place" same_place
  sleep 1
done
find_primary
echo "--- both nodes after all this"
for u in $A $B; do curl -s $u/state; done
echo "--- inside the primary ($P), since its start"
curl -s $PU/metrics | grep -E '^exchange_(matching|journal_force|order)_seconds|_max_seconds|batches_total|commands_total'
C1=$(state $A checkpoint):$(state $A digest); C2=$(state $B checkpoint):$(state $B digest)
[ "$C1" = "$C2" ] && echo "same digest on both nodes at command ${C1%%:*}" || fail "different digests: $C1 and $C2"
