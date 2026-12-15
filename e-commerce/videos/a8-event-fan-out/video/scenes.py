"""A8 · Event fan-out. Sources: walkthrough scenario `fanout`, design/10-event-catalogue.md, CartService, RedisProcessedEvents, SearchConfiguration."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, capture, capture_json, code, console, outro, poster, step, video  # noqa: E402

_poster, _cfg = poster(
    "Event Fan-out",
    "One order is confirmed. [[slnc 300]] Now five other parts of the shop must react: empty the cart, send an email, learn "
    "what is bought together, count the revenue. [[slnc 400]] None of them is called by the order service. [[slnc 300]] They "
    "all hear one event.",
    [("EVENT", "text"), ("FAN-OUT", "accent")], "One order, many consumers, exactly-once effects",
    ("order calls everyone", "one slow consumer slows checkout"), ("one event, many listeners", "checkout never waits"),
    sub="This video follows one event to every service that listens for it.")

SCENES = [
    _poster,
    bullets("02-scenario", "The Scenario",
            ["Ada's order is CONFIRMED.", "An OrderConfirmed row waits in order-service's outbox.", "",
             "Cart, notification, recommendation and analytics", "all need to know."],
            "Here is the scenario. [[slnc 400]] Ada's order is confirmed. [[slnc 300]] An order confirmed row waits in the order "
            "service's outbox table. [[slnc 400]] The cart, notification, recommendation and analytics services all need to "
            "know."),
    bullets("03-words", "The Words",
            ["Topic: a named, ordered log of events (order.events)", "Consumer group: one reader per service",
             "At-least-once: an event may arrive twice", "Idempotent consumer: a repeat changes nothing",
             "Dead-letter queue: where unreadable events wait for a person"],
            "The words. [[slnc 400]] A topic is a named, ordered log of events, like order dot events. [[slnc 300]] Each service "
            "reads it as its own consumer group. [[slnc 400]] At least once means an event may arrive twice. [[slnc 300]] An "
            "idempotent consumer makes a repeat change nothing. [[slnc 400]] And a dead letter queue is where unreadable events "
            "wait for a person."),
    acronyms("04-acronyms", "DLQ", "ID", "ms"),
    step("05-step-1", "Step 1: The Relay Publishes", 1,
         "Step one. [[slnc 300]] The outbox relay sends the order confirmed row to Kafka, about a tenth of a second after the "
         "commit. [[slnc 300]] It marks as sent only what Kafka acknowledged, so a crash in between sends it again rather "
         "than losing it."),
    step("06-step-2", "Step 2: The Trace Travels Along", 2,
         "Step two. [[slnc 300]] The outbox row stored the request's trace context. [[slnc 300]] The relay sends inside it, so "
         "the trace that began with Ada's click continues into every consumer. [[slnc 300]] One trace shows the click, the "
         "saga, the event and its effects."),
    step("07-step-3", "Step 3: Cart and Email", 3,
         "Step three. [[slnc 300]] The cart service empties Ada's cart. [[slnc 300]] The notification service, written in Go, "
         "turns the event into an email job on RabbitMQ, and only then commits its Kafka offset."),
    step("08-step-4", "Step 4: Recommendations and Analytics", 4,
         "Step four. [[slnc 300]] The recommendation service, written in Python, counts which products were bought together. "
         "[[slnc 300]] Analytics loads the order into ClickHouse for the revenue dashboards."),
    step("09-step-5", "Step 5: Twice Must Mean Once", 5,
         "Step five. [[slnc 300]] Kafka may deliver an event twice: after a consumer restart, or a rebalance. [[slnc 300]] So "
         "each consumer records the event I D it has processed, and a duplicate changes nothing. [[slnc 300]] No cart is "
         "emptied twice, and no email goes out twice."),
    code("10-code-seen", "CartService.orderConfirmed: First Time Only",
         "cart-service/src/main/java/com/jkbootup/ecommerce/cart/application/CartService.java", 64, 67,
         "Here is the cart's consumer. [[slnc 300]] It empties the cart only if this is the first time it sees the event I D.",
         must_contain="firstTime"),
    code("11-code-redis", "RedisProcessedEvents: SET NX With an Expiry",
         "cart-service/src/main/java/com/jkbootup/ecommerce/cart/adapter/redis/RedisProcessedEvents.java", 8, 21,
         "And first time is one Redis command: set the key cart seen, plus the event I D, only if it does not exist, kept for "
         "fourteen days. [[slnc 400]] Two copies of the event race for that key, and exactly one wins.",
         must_contain="setIfAbsent"),
    step("12-step-6", "Step 6: Unreadable Events Are Parked", 6,
         "Step six. [[slnc 300]] An event no consumer can read is parked on order dot events dot D L Q at once, for an "
         "operator, instead of blocking every event behind it. [[slnc 300]] An email that fails five times goes to email dot "
         "dead."),
    code("13-code-dlq", "SearchConfiguration: Park the Unreadable, Retry the Rest",
         "search-service/src/main/java/com/jkbootup/ecommerce/search/config/SearchConfiguration.java", 65, 77,
         "The search service shows the rule clearly. [[slnc 300]] Unreadable events go to the dead letter topic at once. "
         "[[slnc 300]] Anything else, like OpenSearch being down, is retried with back off, up to thirty seconds apart, "
         "without limit. [[slnc 300]] The partition waits, and no event is skipped or reordered.",
         must_contain="DeadLetterPublishingRecoverer"),
    bullets("14-remember", "Fan-out Done Right",
            ["Publish through the outbox: sent if and only if committed", "Each service is its own consumer group",
             "Record event IDs: duplicates change nothing", "Unreadable: park at once; transient: retry, never skip"],
            "Fan out, done right. [[slnc 400]] Publish through the outbox. [[slnc 300]] Let each service read as its own group. "
            "[[slnc 300]] Record event I Ds, so duplicates change nothing. [[slnc 300]] Park what cannot be read, and retry what "
            "can, without skipping."),
    outro("That is an event fanning out. [[slnc 400]] Remember this. [[slnc 300]] Delivery is at least once; the effect is "
          "exactly once only because every consumer makes it so.",
          "replay one order confirmed event by hand and check that no second email arrives.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Replay an event; count the emails."]),
]

VIDEO = video("Event Fan-out", _cfg)
