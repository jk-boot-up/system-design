#!/usr/bin/env bash
# A day of the payment system on the compose stack, with everything that can go wrong at a provider. Each part checks what it claims.
#   tests/e2e/smoke.sh            checks, one line for each part
#   STORY=1 tests/e2e/smoke.sh    the same with explanations (./run.sh demo)
set -euo pipefail
N1=${PAYMENT1:-http://localhost:20481}; N2=${PAYMENT2:-http://localhost:20482}; PROV=${PROVIDER:-http://localhost:20490}
OP=${PAYMENT_OPERATOR_KEY:-local-operator-key-0123456789}
here=$(cd "$(dirname "$0")/../.." && pwd); compose="docker compose -f $here/deploy/compose/compose.yaml"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
fail() { echo "FAIL: $*" >&2; [ -f "$tmp/body" ] && head -c 600 "$tmp/body" >&2; exit 1; }
part() { printf '\n== %s\n' "$1"; }
tell() { [ -z "${STORY:-}" ] || printf '   %s\n' "$@"; }
ok() { echo "   ok: $*"; }
newkey() { od -An -N12 -tx1 /dev/urandom | tr -d ' \n'; }
jf() { sed -n "s/.*\"$1\":\"\{0,1\}\([^\",}]*\).*/\1/p" | head -1; }               # last match of a simple field
top() { sed -n "s/^{[^[]*\"$1\":\"\{0,1\}\([^\",}]*\).*/\1/p" "$tmp/body"; }            # a field of the payment itself, not of its operations
# call METHOD url bearer body [key]  -> prints the status code, body in $tmp/body
call() { local d=(); [ -z "$4" ] || d=(-d "$4"); [ -z "${5:-}" ] || d+=(-H "Idempotency-Key: $5"); curl -s -o "$tmp/body" -w '%{http_code}' --max-time 20 -X "$1" "$2" -H "Authorization: Bearer $3" -H 'Content-Type: application/json' ${d[@]+"${d[@]}"}; }
card() { curl -sf -X POST "$PROV/v1/tokens" -H 'Content-Type: application/json' -d "{\"number\":\"$1\"}" | jf token; }
order() { echo "{\"orderId\":\"smoke\",\"amount\":$1,\"currency\":\"EUR\",\"cardToken\":\"$2\"}"; }
until_status() { local i; for i in $(seq 1 "${4:-60}"); do call GET "$1/v1/payments/$2" "$SHOP" "" >/dev/null; [ "$(top status)" = "$3" ] && return 0; sleep 0.5; done; fail "payment $2 is $(top status), wanted $3"; }
total() { curl -sf "$PROV/sim/totals" | sed "s/.*\"$1\":\([0-9]*\).*/\1/"; }
sql() { $compose exec -T postgres psql -U payments -d payments -Atc "$1"; }
ledger() { [ -z "${STORY:-}" ] || sql "SELECT '     ' || rpad(j.kind, 11) || rpad(regexp_replace(a.code, ':[0-9a-f-]{36}', ''), 26) || lpad(CASE WHEN l.amount_minor > 0 THEN to_char(l.amount_minor / 100.0, 'FM999990.00') ELSE '' END, 10) || lpad(CASE WHEN l.amount_minor < 0 THEN to_char(-l.amount_minor / 100.0, 'FM999990.00') ELSE '' END, 10) FROM journal j JOIN journal_line l ON l.journal_id = j.id JOIN account a ON a.id = l.account_id WHERE j.payment_id = '$1' ORDER BY j.id, l.amount_minor DESC"; }

for n in $N1 $N2; do for i in $(seq 1 90); do curl -sf "$n/actuator/health/readiness" >/dev/null && break; [ "$i" -lt 90 ] || fail "$n is not ready"; sleep 2; done; done
[ "$(call POST "$N1/v1/operator/merchants" "$OP" '{"name":"Smoke shop","feeBps":290,"feeFixed":30}')" = 201 ] || fail "merchant"
SHOP=$(jf apiKey < "$tmp/body")

part "A payment and its ledger lines"
tell "100.00 EUR with a good card: authorized, captured, and written down as one journal." "Debits left, credits right; the two columns add up to the same."
[ "$(call POST "$N1/v1/payments" "$SHOP" "$(order 10000 "$(card 4242424242424242)")" "$(newkey)")" = 201 ] || fail "payment"
P=$(top id); [ "$(top captured)" = 10000 ] || fail "captured"
ledger "$P"
[ "$(sql "SELECT count(*) || '/' || sum(amount_minor) FROM journal_line l JOIN journal j ON j.id = l.journal_id WHERE j.payment_id = '$P'")" = 3/0 ] || fail "three lines that add up to zero"
ok "captured, three ledger lines, sum zero"

part "Twenty presses of the Pay button"
tell "The same Idempotency-Key twenty times at once, half to each node. The unique index lets one through; the others get its payment."
K=$(newkey); O=$(order 1250 "$(card 4242424242424242)"); before=$(total captures)
for i in $(seq 1 20); do n=$N1; [ $((i % 2)) = 0 ] && n=$N2; curl -s --max-time 20 -X POST "$n/v1/payments" -H "Authorization: Bearer $SHOP" -H 'Content-Type: application/json' -H "Idempotency-Key: $K" -d "$O" | sed 's/^{"id":"\([^"]*\)".*/\1/' > "$tmp/r.$i" & done; wait
[ "$(cat "$tmp"/r.* | sort -u | wc -l | tr -d ' ')" = 1 ] || { [ "$(for f in "$tmp"/r.*; do cat "$f"; echo; done | grep . | sort -u | wc -l | tr -d ' ')" = 1 ] || fail "more than one payment"; }
P20=$(head -1 "$tmp/r.1"); until_status "$N2" "$P20" CAPTURED
[ $(($(total captures) - before)) = 1 ] || fail "the provider captured more than once"
ok "20 requests, 1 payment, 1 capture at the provider"
[ "$(call POST "$N2/v1/payments" "$SHOP" "$(order 1251 tok_different1)" "$K")" = 422 ] || fail "a reused key must be refused"
ok "the same key with another amount is refused (422)"

part "A declined card"
[ "$(call POST "$N1/v1/payments" "$SHOP" "$(order 1000 "$(card 4000000000000002)")" "$(newkey)")" = 201 ] && [ "$(top status)" = DECLINED ] || fail "declined"
ok "DECLINED, and nothing in the ledger: $(sql "SELECT count(*) FROM journal WHERE payment_id = '$(top id)'") journals"

part "The answer that came too late"
tell "The provider approves, but answers after four seconds; we give up after two. That is not a failure: we do not know." "The caller gets 202 and the payment stays AUTHORIZING until recovery asks again with the same key."
before=$(total captures)
[ "$(call POST "$N1/v1/payments" "$SHOP" "$(order 2000 "$(card 4000000000000010)")" "$(newkey)")" = 202 ] || fail "a timeout must be 202"
LATE=$(top id); tell "now: $(top status)"; until_status "$N1" "$LATE" CAPTURED
[ $(($(total captures) - before)) = 1 ] || fail "captured twice after a timeout"
ok "202 first, CAPTURED later, one capture; known from: $(sql "SELECT string_agg(type || ' ' || resolved_by, ', ' ORDER BY id) FROM operation WHERE payment_id = '$LATE'")"

part "A node dies in the middle of a payment"
tell "Node 1 is killed (SIGKILL) while it waits for the provider. The intention is in the database, so node 2 finishes the payment."
K=$(newkey); O=$(order 3000 "$(card 4000000000000010)")
(curl -s -o /dev/null --max-time 10 -X POST "$N1/v1/payments" -H "Authorization: Bearer $SHOP" -H 'Content-Type: application/json' -H "Idempotency-Key: $K" -d "$O" || true) & sleep 0.8
$compose kill -s SIGKILL payment-1 >/dev/null 2>&1; wait
code=$(call POST "$N2/v1/payments" "$SHOP" "$O" "$K"); DEAD=$(top id); [ -n "$DEAD" ] || fail "the payment is not known on node 2 ($code)"
tell "the shopper tries again on node 2 and gets the same payment: $(top status)"
until_status "$N2" "$DEAD" CAPTURED; $compose start payment-1 >/dev/null 2>&1
[ "$(sql "SELECT count(*) FROM payment p JOIN operation o ON o.payment_id = p.id WHERE o.idempotency_key = '$K'")" = 1 ] || fail "two payments"
ok "CAPTURED by node 2, one payment"

part "Webhooks late, three times each, newest before oldest"
call POST "$N2/v1/payments" "$SHOP" "$(order 1500 "$(card 4000000000000036)")" "$(newkey)" >/dev/null; W=$(top id); sleep 5
[ "$(sql "SELECT status FROM payment WHERE id = '$W'")" = CAPTURED ] || fail "a late event changed the status"
[ "$(sql "SELECT count(*) FROM journal WHERE payment_id = '$W'")" = 1 ] || fail "booked twice"
ok "six deliveries, $(sql "SELECT count(*) || ' stored, outcomes ' || string_agg(DISTINCT w.outcome, ', ') FROM webhook_event w JOIN operation o ON o.id = w.operation_id WHERE o.payment_id = '$W'"); still CAPTURED, one journal"

part "Only the webhook tells the truth"
[ "$(call POST "$N2/v1/payments" "$SHOP" "$(order 1700 "$(card 4000000000000069)")" "$(newkey)")" = 202 ] || fail "expected 202"
P=$(top id); until_status "$N2" "$P" CAPTURED 120
ok "every direct answer was an error; known from: $(sql "SELECT string_agg(type || ' ' || resolved_by, ', ' ORDER BY id) FROM operation WHERE payment_id = '$P'")"

part "The provider is away for six seconds"
curl -sf -X POST "$PROV/sim/away" -d '{"seconds":6}' >/dev/null; : > "$tmp/away"
for i in 1 2 3 4 5; do [ "$(call POST "$N2/v1/payments" "$SHOP" "$(order 900 "$(card 4242424242424242)")" "$(newkey)")" = 202 ] || fail "expected 202"; top id >> "$tmp/away"; done
while read -r id; do until_status "$N2" "$id" CAPTURED 80; done < "$tmp/away"
ok "five orders taken during the outage, five captured after it"

part "Ten full refunds at once"
id=$P20; before=$(total refunds)
for i in 1 2 3 4 5 6 7 8 9 10; do curl -s -o /dev/null -w '%{http_code}\n' --max-time 20 -X POST "$N2/v1/payments/$id/refunds" -H "Authorization: Bearer $SHOP" -H 'Content-Type: application/json' -H "Idempotency-Key: $(newkey)" -d '{"amount":1250}' > "$tmp/f.$i" & done; wait
until_status "$N2" "$id" REFUNDED
[ "$(cat "$tmp"/f.* | grep -c '^20[12]$')" = 1 ] && [ $(($(total refunds) - before)) = 1 ] || fail "refunded more than once"
ok "one refund, nine refusals"; ledger "$id"

part "The provider takes money and never says so"
tell "Every answer about this capture is an error and no webhook comes. The payment stays CAPTURING: neither paid nor failed."
call POST "$N2/v1/payments" "$SHOP" "$(order 4200 "$(card 4000000000000028)")" "$(newkey)" >/dev/null; LOST=$(top id); [ "$(top status)" = CAPTURING ] || fail "status $(top status)"
call POST "$N2/v1/payments" "$SHOP" "$(order 5000 "$(card 4000000000000044)")" "$(newkey)" >/dev/null
curl -sf -X POST "$PROV/sim/stray-capture" -d '{"amount":700,"currency":"EUR"}' >/dev/null
ok "one payment without an answer, one line that will differ, one capture nobody asked for"

part "The daily report finds and repairs"
[ "$(call POST "$N2/v1/operator/reconciliations" "$OP" "{\"date\":\"$(date -u +%F)\"}")" = 200 ] || fail "reconciliation"
tell "$(cat "$tmp/body")"
[ "$(jf repaired < "$tmp/body")" -ge 1 ] && [ "$(jf breaksNew < "$tmp/body")" = 2 ] || fail "expected a repair and two breaks"
until_status "$N2" "$LOST" CAPTURED
ok "the lost capture is booked from the report; two differences wait in suspense:"
sql "SELECT '     ' || rpad(kind, 16) || lpad((suspense_minor / 100.0)::numeric(12,2)::text, 8) || ' ' || currency FROM reconciliation_break WHERE status = 'OPEN' ORDER BY kind"
[ "$(call POST "$N2/v1/operator/reconciliations" "$OP" "{\"date\":\"$(date -u +%F)\"}")" = 200 ] && [ "$(jf rowsNew < "$tmp/body")" = 0 ] || fail "a second run booked something"
ok "running the day again books nothing"
B=$(sql "SELECT id FROM reconciliation_break WHERE status = 'OPEN' AND kind = 'AMOUNT_DIFFERS' LIMIT 1")
[ "$(call POST "$N2/v1/operator/breaks/$B/resolve" "$OP" '{"target":"WRITE_OFF","note":"one cent, provider rounding"}')" = 200 ] || fail "resolve"
ok "a person writes off the cent, with a journal of its own"

part "Payouts cannot overdraw"
call GET "$N2/v1/balance" "$SHOP" "" >/dev/null; have=$(jf amount < "$tmp/body")
for i in 1 2 3 4 5 6; do curl -s -o /dev/null -w '%{http_code}\n' --max-time 20 -X POST "$N2/v1/payouts" -H "Authorization: Bearer $SHOP" -H 'Content-Type: application/json' -H "Idempotency-Key: $(newkey)" -d "{\"amount\":$have,\"currency\":\"EUR\"}" > "$tmp/p.$i" & done; wait
[ "$(cat "$tmp"/p.* | grep -c '^201$')" = 1 ] && [ "$(cat "$tmp"/p.* | grep -c '^409$')" = 5 ] || fail "payout race: $(cat "$tmp"/p.* | tr '\n' ' ')"
ok "six payouts of the whole balance at once: one paid, five refused"

part "Events on Kafka"
for i in $(seq 1 30); do [ "$(sql 'SELECT count(*) FROM outbox')" = 0 ] && break; sleep 1; done
$compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --topic payment.events --from-beginning --timeout-ms 15000 --property print.key=true > "$tmp/events" 2>/dev/null || true
types=$( (grep "^$P20" "$tmp/events" || true) | sed 's/.*"type":"\([^"]*\)".*/\1/' | tr '\n' ' ')
[ "$types" = "payment.authorized payment.captured payment.refunded " ] || fail "events of one payment: $types"
ok "in order for one payment: $types"

part "The auditor's questions"
[ "$(call GET "$N2/v1/operator/audit" "$OP" "")" = 200 ] && grep -q '^{"ok":true' "$tmp/body" || fail "audit"
tr '{' '\n' < "$tmp/body" | sed -n 's/^"name":"\([^"]*\)","ok":true.*/   yes: \1/p'
ours=$(sql "SELECT coalesce(sum(captured_minor), 0) || ' ' || coalesce(sum(refunded_minor), 0) FROM payment"); theirs="$(total capturedMinor) $(total refundedMinor)"
[ "$ours" = "$theirs" ] || fail "we have '$ours', the provider '$theirs'"
ok "captured and refunded here and at the provider: $ours"
printf '\nSMOKE OK\n'
