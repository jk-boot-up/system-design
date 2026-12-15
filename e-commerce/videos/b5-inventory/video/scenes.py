"""B5 · inventory-service. Source: services/inventory-service/design/README.md and its code."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, capture_json, code, console, mapfig, outro, poster, video  # noqa: E402

I = "inventory-service/src/main/java/com/jkbootup/ecommerce/inventory/"

_poster, _cfg = poster(
    "The Inventory Service",
    "Fifty customers try to buy the last ten pairs at the same moment. [[slnc 300]] Exactly ten must succeed, and forty "
    "must be told no. [[slnc 400]] That is the inventory service's one job, and it must never get it wrong.",
    [("INVENTORY", "text"), ("SERVICE", "accent")], "Reservations that can never oversell",
    ("read stock, then write", "two buyers, one pair"), ("one conditional update", "50 orders, exactly 10 reserved"),
    sub="This video looks inside the inventory service.")

SCENES = [
    _poster,
    bullets("02-does", "What It Does, and Does Not",
            ["Keeps available and reserved units per SKU", "Reserves all lines of an order, or none",
             "Commits, releases, returns and expires reservations", "Publishes StockChanged for search and carts", "",
             "Never: know prices, decide checkout, talk to customers"],
            "What does it do? [[slnc 400]] It keeps available and reserved units for each S K U. [[slnc 300]] It reserves all "
            "lines of an order, or none. [[slnc 300]] It commits, releases, returns and expires reservations, and publishes "
            "stock changed events for search and carts. [[slnc 400]] It knows no prices, does not decide whether checkout "
            "goes on, and is never reached by customers directly."),
    acronyms("03-acronyms", "SKU", "SQL", "ID"),
    mapfig("04-map", "Where It Sits", "place",
           "On the map. [[slnc 300]] Only the order service calls it, with reserve, commit and release. [[slnc 300]] Stock "
           "lives in PostgreSQL. [[slnc 300]] And every change goes out as an inventory event."),
    bullets("05-guarantees", "What It Guarantees",
            ["No overselling: one conditional update + CHECK (available >= 0)", "All or nothing per order: one transaction",
             "No deadlocks: lines merged per SKU, locked in SKU order", "Idempotent: keyed by (order_id, sku)",
             "Never stuck: reservations expire after 15 minutes", "Events never lost: outbox, SKIP LOCKED relay"],
            "What does it guarantee? [[slnc 400]] No overselling: one conditional update, and a check constraint as a last "
            "guard. [[slnc 300]] All or nothing per order. [[slnc 300]] No deadlocks, because every order locks its products in "
            "the same order. [[slnc 300]] Every command can be repeated safely. [[slnc 300]] Stock is never stuck: a reservation "
            "expires after fifteen minutes. [[slnc 300]] And no event is lost."),
    code("06-code-reserve", "ReservationService.reserve: All or None, in SKU Order", I + "application/ReservationService.java", 51, 74,
         "Here is the reservation. [[slnc 300]] Lines are merged per S K U and sorted. [[slnc 300]] If this order already "
         "reserved, the stored result is replayed. [[slnc 300]] Then each S K U is reserved with the conditional update; one "
         "short line throws, and the whole transaction rolls back. [[slnc 400]] Sorting matters: two orders that both want "
         "shoes and socks lock them in the same order, so they can never wait on each other forever.",
         must_contain="sorted(Comparator.comparing(OrderLine::sku))"),
    code("07-code-update", "The Update That Cannot Oversell", I + "adapter/persistence/JdbcStockRepository.java", 23, 30,
         "And the update itself. [[slnc 300]] Available goes down and reserved goes up, only where available is at least the "
         "quantity. [[slnc 300]] The version goes up too, and travels in the event, so search can ignore late stock events.",
         must_contain="available >= :q"),
    bullets("08-proof", "Proved by a Test",
            ["50 concurrent orders for 10 units", "Exactly 10 reserved, 40 OUT_OF_STOCK", "available never below 0",
             "Run against a real PostgreSQL in a container"],
            "This is not just a claim. [[slnc 300]] A test sends fifty concurrent orders for ten units, against a real "
            "PostgreSQL in a container. [[slnc 300]] Exactly ten are reserved, forty are told out of stock, and available never "
            "goes below zero."),
    bullets("09-failure", "When Things Fail",
            ["Order-service crashes after reserving: the hold expires in 15 min", "Reserve answer lost: retry replays the result",
             "OrderCancelled: releases anything still held (safety net)", "Kafka down: outbox rows wait"],
            "When things fail. [[slnc 400]] If the order service crashes after reserving, the hold expires after fifteen minutes "
            "and the stock returns. [[slnc 300]] If an answer is lost, the retry replays the stored result. [[slnc 300]] An order "
            "cancelled event releases anything still held, as a safety net. [[slnc 300]] And if Kafka is down, events wait in "
            "the outbox."),
    outro("That is the inventory service. [[slnc 400]] Remember this. [[slnc 300]] To never oversell, let the database check "
          "and change the stock in one statement, and give every hold an expiry.",
          "run fifty orders for ten units at once, and count how many were reserved.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "50 orders, 10 units: count."]),
]

VIDEO = video("Inventory Service", _cfg)
