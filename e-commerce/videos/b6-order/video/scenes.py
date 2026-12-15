"""B6 · order-service. Source: services/order-service/design/README.md and its code."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import SAGA, acronyms, bullets, capture_json, code, console, mapfig, outro, poster, video  # noqa: E402

O = "order-service/src/main/java/com/jkbootup/ecommerce/order/"
order = capture_json("checkout-201.txt")

_poster, _cfg = poster(
    "The Order Service",
    "The order service is the conductor of checkout. [[slnc 300]] It owns no stock and no money, yet it must make sure that "
    "an order and its payment always end up agreeing, through crashes, timeouts and double clicks.",
    [("ORDER", "text"), ("SERVICE", "accent")], "Idempotent orders, a saved saga, an outbox",
    ("a chain of calls", "a crash leaves money and stock adrift"), ("a saved saga", "always resumes to a final state"),
    sub="This video looks inside the order service.")

SCENES = [
    _poster,
    bullets("02-does", "What It Does, and Does Not",
            ["Turns a priced cart into an order; runs the checkout saga", "One order per idempotency key",
             "Compensates: release, void, return, refund", "Cancels confirmed orders; finishes interrupted sagas",
             "Serves order history", "", "Never: price, keep carts, hold stock, talk to the provider"],
            "What does it do? [[slnc 400]] It turns a priced cart into an order and runs the checkout saga. [[slnc 300]] It "
            "guarantees one order per idempotency key. [[slnc 300]] It compensates every failure, cancels confirmed orders on "
            "request, finishes interrupted sagas, and serves order history. [[slnc 400]] It never prices, keeps carts, holds "
            "stock, or talks to the payment provider itself."),
    acronyms("03-acronyms", "API", "ID", "SQL"),
    mapfig("04-map", "Where It Sits", "place",
           "On the map. [[slnc 300]] Checkout arrives from the gateway. [[slnc 300]] The order service takes a snapshot from the "
           "cart, reserves with inventory, authorises with payment, and publishes order events through its outbox."),
    bullets("05-guarantees", "What It Guarantees",
            ["One order per request: (customer_id, key) primary key", "No charge without an order, and no order without one",
             "No lost progress: each saga step saved before the next call", "Never charged for a cancelled order",
             "Events if and only if the change commits", "Fast lookups: monthly partitions, UUIDv7 order IDs"],
            "What does it guarantee? [[slnc 400]] One order per request. [[slnc 300]] No charge without an order, and no order "
            "without a charge. [[slnc 300]] No lost progress, because each step is saved before the next call. [[slnc 300]] "
            "Never a charge for a cancelled order. [[slnc 300]] Events if and only if the change commits. [[slnc 300]] And fast "
            "lookups at any size, from monthly partitions."),
    code("06-code-key", "JdbcOrderRepository.insert: the Key Goes In First", O + "adapter/persistence/JdbcOrderRepository.java", 56, 63,
         "Here is idempotency. [[slnc 300]] Before the order row, the key is inserted into its own table, whose primary key "
         "is the customer and the key. [[slnc 300]] A second request with the same key hits a duplicate key, and insert "
         "returns false. [[slnc 300]] The service then returns the stored order, and calls nothing downstream.",
         must_contain="DuplicateKeyException"),
    code("07-code-saga", "CheckoutSaga: Each Outcome, Its Own Path", SAGA, 93, 104,
         "And the saga's first branch. [[slnc 300]] Each answer from inventory is a sealed type, so the compiler checks every "
         "case is handled: out of stock, unavailable, reserved. [[slnc 300]] Every forward step is followed by a saved step, "
         "so the recovery job, every fifteen seconds, can resume exactly there.", must_contain="OutOfStock"),
    bullets("08-ids", "UUIDv7 and Monthly Partitions",
            ["Order ID: %s" % order["id"], "UUIDv7: the first 48 bits are the creation time",
             "Orders are partitioned by month", "The ID alone tells which partition to read", "Archiving a month is a cheap DETACH PARTITION"],
            "A detail with a big effect. [[slnc 300]] Order I Ds are U U I D version seven: the first forty eight bits are the "
            "time the order was created. [[slnc 400]] Orders are stored in monthly partitions, so the I D alone tells the "
            "database which month to read. [[slnc 300]] Archiving a whole month is one cheap detach. [[slnc 300]] A test makes sure "
            "every order is created at millisecond precision, so its time always matches its I D."),
    bullets("09-failure", "When Things Fail",
            ["Crash mid-saga: recovery resumes from the saved step", "Payment unknown: void, release, cancel; reconcile later",
             "Inventory or payment down: fast 503 via breakers; nothing half-done stays", "Double click: same key, same order"],
            "When things fail. [[slnc 400]] A crash in the middle of a saga: the recovery job resumes from the saved step. "
            "[[slnc 300]] A payment with an unknown outcome is voided, and settled later. [[slnc 300]] A dependency that is down "
            "fails fast through its circuit breaker. [[slnc 300]] And a double click returns the same order."),
    outro("That is the order service. [[slnc 400]] Remember this. [[slnc 300]] An orchestrator that saves every step can "
          "always finish what it started, whatever crashed along the way.",
          "stop the order service in the middle of a checkout, start it again, and watch the order reach a final state.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Crash mid-checkout; watch recovery."]),
]

VIDEO = video("Order Service", _cfg)
