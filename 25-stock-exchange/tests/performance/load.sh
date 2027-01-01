#!/usr/bin/env bash
# Three runs on the running stack, about two minutes: a calm rate, a busy rate, and as fast as possible. Orders go over the real order port; every latency ends
# with an answer that is on two disks. The generator runs in a container beside the engines, so the port forwarding of the desktop is not measured.
set -euo pipefail
source "$(dirname "$0")/../e2e/lib.sh"
wait_for "a standby in sync" in_sync
echo "$(uname -sm), load average $(uptime | sed 's/.*averages*: //'), Docker: $(docker info --format '{{.NCPU}} CPUs, {{.MemTotal}} bytes')"
for plan in "${CALM:-2000} 15 4" "${BUSY:-20000} 15 4" "0 10 4"; do
  echo "--- $plan"
  dc --profile load run --rm --no-TTY load $plan 2>&1 | grep -vE 'Picked up|Creating|Created|Container'
  wait_for "both nodes at the same place" same_place
  find_primary
  curl -s $PU/metrics | awk -F'[{} ]' '/^exchange_order_seconds\{/ {printf "inside the primary since its start, door to outcome %s: %.1f ms\n", $2, $4*1000}'
done
find_primary
T0=$(now); E0=$(curl -s "$GW/actuator/prometheus" | awk '/^exchange_projector_next_event/ {printf "%d", $2}')
for _ in $(seq 1 600); do history_is_complete && break; sleep 0.5; done
history_is_complete || fail "the history did not catch up in five minutes"
python3 -c "print('--- history: %d events late when the load ended; caught up in %.1f s = %d events/s' % ($(state $PU events)+1-$E0, ($(now)-$T0)/1000, ($(state $PU events)+1-$E0)*1000/($(now)-$T0)))"
echo "--- both nodes after all this"
for u in $A $B; do curl -s $u/state; done
echo "--- inside the primary ($P), since its start"
curl -s $PU/metrics | grep -E '^exchange_(matching|journal_force|order)_seconds|_max_seconds|batches_total|commands_total'
C1=$(state $A checkpoint):$(state $A digest); C2=$(state $B checkpoint):$(state $B digest)
[ "$C1" = "$C2" ] && echo "same digest on both nodes at command ${C1%%:*}" || fail "different digests: $C1 and $C2"
