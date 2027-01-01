# Runbooks

Locally, `./run.sh` and `docker compose -f deploy/compose/compose.yaml …` are the tools. First look, always:

```
curl -s http://127.0.0.1:21521/state; curl -s http://127.0.0.1:21522/state
docker compose -f deploy/compose/compose.yaml logs --tail 30 engine-a engine-b
docker compose -f deploy/compose/compose.yaml exec postgres psql -U exchange -c 'TABLE leadership'
```

## Nobody takes orders

Alert `ExchangeHasNoPrimary`. Members get `OUTCOME_UNKNOWN`.

| You see | Meaning | Do |
|---|---|---|
| A log line "no standby and no witness: results wait" | Two parts are away at once | Bring back either one. The database is usually quicker |
| One node `PRIMARY_CLOSED` | It waits until its journal is committed | It needs the standby or the witness, as above |
| One node `STANDBY`, log line "I am not in sync and stay standby" | The leader died while it worked alone. This node lacks confirmed orders | **Bring the old leader back.** Its disk has the orders. See below if the disk is lost |
| "waiting for the witness" | The database does not answer | Repair the database |
| "the witness is empty but this disk has a history" | Somebody deleted the row | Find the node with the highest epoch and the longest journal (`/state` or the last record), and insert the row with its name and a higher epoch |

If the disk of a leader that worked alone is really lost, confirmed orders are lost. That decision belongs to people and not to a program. After they decide:

```sql
-- engine-b will lead. Everything after its last command is gone. Write down both numbers.
UPDATE leadership SET in_sync = true;
```

The standby notices it within a second and takes over.

## Two nodes say they lead

Alert `ExchangeHasTwoPrimaries`. The one with the lower epoch cannot confirm anything and ends itself at its next question to the witness. If it cannot reach the witness, it stays. Stop that
process. No order is affected: its members never got an answer.

## The primary works alone

Alert `StandbyNotInSync`. Trading goes on, without a safety net.

1. Is the standby running? Start it. It catches up by itself; `exchange_replication_lag_commands` falls.
2. Does it start again and again? Read its last log lines: a damaged file, other rules, or a different digest.
3. Damaged file: stop it, delete its `/data`, start it. It fetches the whole journal from the primary.
4. Still not in sync, although connected: the witness cannot be written. Look at the database.

Do not restart the primary in this state unless you must.

## The standby computed something else

Alert `StandbyDiverged`, log line "state differs from the primary at command …". The two nodes ran different code, or memory was damaged, or the core is not deterministic.

1. Trading goes on with the primary. Do not take over by hand.
2. Save the journals of both nodes and the version of both images.
3. Replay both journals with both versions. The first command with a different digest lies within the 1,024 before the reported one.
4. Equal versions and equal journals, yet different digests on one machine only: replace that machine.
5. Start the standby with an empty disk and the version of the primary.

## Orders are slow

Alert `OrdersSlow`. Find the stage:

| Highest ring | Slow stage | Typical cause |
|---|---|---|
| `door` | engine thread | It lost its core to another program; a snapshot by hand |
| `journal` | disk | `exchange_journal_force_seconds` rose: another program writes to the same disk, or the disk is nearly full |
| `publish` | commit number | The disk, the standby or the line; compare with the replication lag |
| none | outside the engine | Gateway, network, or the members themselves |

If the standby is the slow one, stop it: after one second the primary goes on alone. Then repair it. That exchanges safety for speed, so do it on purpose and not by habit.

## The history is late

Alert `HistoryLate`. Trading is fine; members see old orders and candles. Look for slow statements or a full disk in PostgreSQL. The projector catches up by itself. If the tables are damaged:

```sql
BEGIN;
TRUNCATE orders, trades, candles, book_levels, balances, market_state;
UPDATE feed_position SET next_event = 1;
COMMIT;
```

Then restart the gateways. They build everything again from the event file.

## An instrument is halted

Look at the last trades. Was it news or a mistake? Inform the members, then `POST /api/v1/admin/market/{symbol}/resume`. A new window begins with the last trade price.

## Practise

Once a month, kill the primary with `docker compose … kill -s KILL engine-a` on a test stack, or let `./run.sh demo` do it. A takeover that is practised only in emergencies does not work in them.
