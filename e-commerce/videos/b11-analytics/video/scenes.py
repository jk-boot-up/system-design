"""B11 · analytics (ClickHouse). Source: services/analytics/design/README.md and its SQL."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, code, mapfig, outro, poster, video  # noqa: E402

_poster, _cfg = poster(
    "Analytics With ClickHouse",
    "How much did the shop sell in the last minute? [[slnc 300]] Analytics answers within a minute of each order, from a "
    "copy of every order event. [[slnc 400]] Nothing in the shop ever waits for it, and a duplicate delivery never makes "
    "the numbers wrong.",
    [("ANALYTICS", "text"), ("CLICKHOUSE", "accent")], "Facts from Kafka, exact despite duplicates",
    ("sum on every insert", "a redelivery counts twice"), ("refresh from deduplicated facts", "exact numbers"),
    sub="This video looks inside the analytics service, built on ClickHouse.")

SCENES = [
    _poster,
    bullets("02-does", "What It Does, and Does Not",
            ["Keeps every order event as a fact for 25 months", "Revenue per minute, within a minute",
             "Daily revenue, orders, cancellations, average order", "Keeps unreadable messages for inspection", "",
             "Never: serve the shop, store personal data"],
            "What does it do? [[slnc 400]] It keeps every order event as a fact for twenty five months. [[slnc 300]] It shows "
            "revenue per minute, within a minute of each order, and daily figures. [[slnc 400]] Nothing on the request path "
            "reads it, and it stores no personal data: customer I Ds are hashed."),
    acronyms("03-acronyms", "SQL", "ID", "TTL"),
    mapfig("04-map", "Where It Sits", "place",
           "On the map. [[slnc 300]] Order events flow from Kafka into ClickHouse, through ClickHouse's own Kafka engine. "
           "[[slnc 300]] The gateway and the order service are greyed out: no request ever waits for analytics."),
    code("05-code-facts", "order_facts: Duplicates Collapse by event_id", "analytics/sql/001_order_events.sql", 11, 25,
         "Here is the fact table. [[slnc 300]] A duplicate delivery has the same event I D, and so the same sorting key. "
         "[[slnc 300]] A replacing merge tree keeps one row per key when parts merge. [[slnc 400]] Until that merge happens, "
         "queries that must be exact read with final. [[slnc 300]] Customer I Ds are stored only as a hash, and rows expire "
         "after twenty five months.", must_contain="ReplacingMergeTree"),
    code("06-code-rollup", "A Refreshable View, Not an Insert Trigger", "analytics/sql/002_rollups.sql", 13, 18,
         "And the rollup. [[slnc 300]] It is recomputed every thirty seconds from the deduplicated facts, over the last two "
         "days. [[slnc 400]] Why not a view that adds up on every insert? [[slnc 300]] Because a redelivered event would add "
         "its revenue twice, and the duplicate fact disappears only later, at merge time; the rollup would never learn.",
         must_contain="REFRESH EVERY 30 SECOND"),
    bullets("07-guarantees", "What It Guarantees",
            ["Exact numbers despite duplicate deliveries", "Fresh: Kafka engine flushes every second",
             "One bad message never blocks: kept in order_event_errors", "Read-only dashboards: SELECT only, 30 s, 2 GB limits",
             "Rebuildable from Kafka and the order database"],
            "What does it guarantee? [[slnc 400]] Exact numbers despite duplicates. [[slnc 300]] Fresh data, flushed every "
            "second. [[slnc 300]] A bad message becomes a row in an errors table, and ingestion continues. [[slnc 300]] "
            "Dashboards connect read only, with time and memory limits. [[slnc 300]] And everything can be rebuilt."),
    bullets("08-failure", "When Things Fail",
            ["Kafka down: ingestion pauses; dashboards show the last data", "ClickHouse down: no effect on the shop",
             "Bad message: a row in order_event_errors", "Refresh fails: the previous rollup stays"],
            "When things fail. [[slnc 400]] Kafka down: ingestion pauses. [[slnc 300]] ClickHouse down: the shop does not "
            "notice, and Kafka keeps seven days to catch up from. [[slnc 300]] A failed refresh keeps the previous rollup, and "
            "the next one retries."),
    outro("That is analytics. [[slnc 400]] Remember this. [[slnc 300]] When deliveries can repeat, aggregate from "
          "deduplicated facts, not from the stream of inserts.",
          "insert the same order event twice and query revenue with and without final.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Insert twice; compare FINAL."]),
]

VIDEO = video("Analytics", _cfg)
