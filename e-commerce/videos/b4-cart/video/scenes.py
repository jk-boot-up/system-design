"""B4 · cart-service. Source: services/cart-service/design/README.md and its code."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, capture_json, code, console, mapfig, outro, poster, video  # noqa: E402

C = "cart-service/src/main/java/com/jkbootup/ecommerce/cart/"

_poster, _cfg = poster(
    "The Cart Service",
    "A cart looks like the simplest thing in a shop. [[slnc 300]] But it serves guests and customers, must never show a "
    "stale price, and must keep working when the catalog does not. [[slnc 400]] Let us look inside.",
    [("CART", "text"), ("SERVICE", "accent")], "Redis carts, live prices, exactly-once emptying",
    ("prices saved in the cart", "stale at checkout"), ("quantities in Redis", "priced on every read"),
    sub="This video looks inside the cart service.")

SCENES = [
    _poster,
    bullets("02-does", "What It Does, and Does Not",
            ["Keeps carts for guests and customers", "Prices lines from the catalog on every read",
             "Merges a guest cart at sign-in", "Hands order-service a priced snapshot", "Empties the cart after the order", "",
             "Never: hold stock, store prices, create orders"],
            "What does it do? [[slnc 400]] It keeps carts for guests and customers. [[slnc 300]] It prices every line from the "
            "catalog on every read. [[slnc 300]] It merges a guest cart at sign in, hands the order service a priced snapshot, "
            "and empties the cart after the order. [[slnc 400]] It never holds stock, never stores a price, and never creates "
            "an order."),
    acronyms("03-acronyms", "API", "SKU", "ID", "TTL"),
    mapfig("04-map", "Where It Sits", "place",
           "On the map. [[slnc 300]] Shoppers reach it through the gateway. [[slnc 300]] Carts live in Redis. [[slnc 300]] It "
           "asks the catalog for prices, gives the order service a snapshot at checkout, and hears order confirmed through "
           "Kafka."),
    bullets("05-guarantees", "What It Guarantees",
            ["Prices are current at checkout, or 503 instead of a guess", "Catalog down: pricing PENDING, checkout blocked",
             "No orphan keys: line and 30-day expiry in one Lua script", "Emptied exactly once per order: SET NX on the event ID",
             "Bounded: 1 to 99 per line, at most 100 lines"],
            "What does it guarantee? [[slnc 400]] Prices are current at checkout; if the catalog cannot confirm them, the "
            "answer is five oh three, never a guess. [[slnc 300]] When the catalog is down, the cart still opens, marked pricing "
            "pending, and checkout waits. [[slnc 300]] No key ever lives without an expiry. [[slnc 300]] The cart is emptied "
            "exactly once per order. [[slnc 300]] And carts are bounded."),
    code("06-code-lua", "RedisCartRepository: a Line and Its Expiry, Together", C + "adapter/redis/RedisCartRepository.java", 18, 23,
         "Here is the line write. [[slnc 300]] A quantity of zero deletes the line; anything else sets it. [[slnc 300]] Then, "
         "if the cart still exists, its expiry is renewed. [[slnc 400]] Because it is one Lua script, Redis runs it as one "
         "step: a crash can never leave a cart without an expiry, filling memory forever.", must_contain="EXPIRE"),
    code("07-code-merge", "CartService: Merge, Snapshot, Empty Once", C + "application/CartService.java", 46, 67,
         "And the service's three key moves. [[slnc 300]] Merge adds the guest's lines to the account's cart, then deletes "
         "the guest cart. [[slnc 300]] The checkout snapshot is priced right now. [[slnc 300]] And order confirmed empties "
         "the cart only the first time its event I D is seen.", must_contain="firstTime"),
    bullets("08-failure", "When Things Fail",
            ["Catalog down: pricing PENDING; checkout snapshot 503", "Redis down: cart requests fail fast with 503 (200 ms timeout)",
             "OrderConfirmed delivered twice: emptied once", "A price changes: the next read shows it"],
            "When things fail. [[slnc 400]] Catalog down: carts open with pricing pending, and checkout is refused until prices "
            "are known. [[slnc 300]] Redis down: cart requests fail fast, with five oh three after at most two hundred milliseconds, and nothing else is affected. [[slnc 300]] An "
            "event delivered twice empties the cart once. [[slnc 300]] And a price change shows on the next read, because "
            "prices are never stored."),
    bullets("09-decisions", "The Decisions Behind It",
            ["Redis hashes: one key per cart, 30-day expiry (ADR 0008)", "Quantities only; prices read with a 30 s cache",
             "Circuit breaker around the catalog call", "A guest ID in a cookie, merged at sign-in"],
            "The decisions behind it. [[slnc 400]] Carts are Redis hashes, one key per cart, with a thirty day expiry. "
            "[[slnc 300]] The cart stores quantities only; prices are read through a thirty second cache. [[slnc 300]] The catalog "
            "call has a circuit breaker. [[slnc 300]] And guests get a random I D in a cookie, merged at sign in."),
    outro("That is the cart service. [[slnc 400]] Remember this. [[slnc 300]] Keep what the customer chose, compute what it "
          "costs, and say so honestly when you cannot.",
          "stop the catalog, open a cart, and read its pricing field.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Stop the catalog; open a cart."]),
]

VIDEO = video("Cart Service", _cfg)
