"""A9 · Flash sale. Sources: walkthrough scenario `flash`, api-gateway config and RedisTokenBuckets, a real burst against the stack."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, capture, capture_json, code, console, outro, poster, step, video  # noqa: E402

f = capture_json("flash-429.json")
GW = "api-gateway/src/main/"

_poster, _cfg = poster(
    "Flash Sale",
    "A limited shoe goes on sale at noon. [[slnc 300]] Thousands of shoppers press Add to cart in the same second. "
    "[[slnc 400]] Without protection, they all queue behind the same database rows, and the whole shop slows down for "
    "everyone else.",
    [("FLASH", "text"), ("SALE", "accent")], "Admission control protects checkout",
    ("let everyone in", "the whole shop slows down"), ("admit 200 a second", "the rest get a fast 429"),
    sub="This video shows how the shop survives a flash sale.")

SCENES = [
    _poster,
    bullets("02-scenario", "The Scenario",
            ["One SKU, thousands of shoppers, one second.", "", "The shop must:", "  never oversell the shoe,",
             "  answer the rest fast,", "  keep every other product selling."],
            "Here is the scenario. [[slnc 400]] One S K U, thousands of shoppers, the same second. [[slnc 400]] The shop must "
            "never oversell the shoe, must answer everyone else fast, and must keep every other product selling normally."),
    bullets("03-words", "The Words",
            ["Admission control: let in only what can be served", "Token bucket: tokens refill at a rate, up to a burst",
             "429: Too Many Requests", "Retry-After: when to try again"],
            "The words. [[slnc 400]] Admission control lets in only what can be served. [[slnc 400]] A token bucket holds tokens "
            "that refill at a steady rate, up to a maximum burst; each request takes one. [[slnc 400]] Four two nine means too "
            "many requests, and Retry After says when to try again."),
    acronyms("04-acronyms", "SKU", "HTTP", "API"),
    step("05-step-1", "Step 1: Thousands at Once", 1,
         "Step one. [[slnc 300]] The sale starts. [[slnc 300]] Thousands of shoppers press Add to cart for the same shoe in the "
         "same second."),
    step("06-step-2", "Step 2: One Bucket per SKU, in Redis", 2,
         "Step two. [[slnc 300]] The gateway admits at most two hundred requests a second for that S K U, with bursts up to "
         "four hundred. [[slnc 400]] The bucket lives in Redis, so every gateway pod counts against the same budget."),
    code("07-code-config", "The Limits, as Configured", GW + "resources/application.yaml", 135, 138,
         "These are the real limits. [[slnc 300]] Browsing: twenty a second per person or address. [[slnc 300]] Checkout: "
         "three orders, then one every five seconds. [[slnc 300]] And the hot S K U limit: two hundred a second per product, "
         "across all users.", must_contain="hot-sku"),
    code("08-code-lua", "RedisTokenBuckets: the Bucket in One Lua Script",
         GW + "java/com/jkbootup/ecommerce/gateway/adapter/admission/RedisTokenBuckets.java", 30, 42,
         "And the bucket itself, one Lua script that Redis runs atomically. [[slnc 300]] Refill the tokens for the time that "
         "passed, never above the burst. [[slnc 300]] If a token is left, take it and allow the request. [[slnc 300]] Save the "
         "bucket with an expiry, so idle products cost nothing. [[slnc 300]] Because Redis runs it as one step, two gateway "
         "pods can never both take the last token.", must_contain="redis.call('TIME')"),
    step("09-step-3", "Step 3: The Rest Get 429 at Once", 3,
         "Step three. [[slnc 300]] Everyone above the limit gets four two nine at once, with Retry After. [[slnc 300]] They "
         "fail fast, instead of piling up behind the database and slowing everyone down."),
    console("10-real", "A Real Burst Against the Running Stack",
            "THE REQUEST, 3000 TIMES IN %.1f s\n  PUT /api/v1/cart/items/TRAIL-RUNNER-42\n  (60 clients, a new guest each time)\n"
            "ADMITTED\n  200 OK                  %d\n"
            "REFUSED\n  429 Too Many Requests   %d\n  503 cart fallback       %d\n"
            "THE 429 ANSWER\n  Retry-After: 1\n  detail  %s" % (
                f["seconds"], f["codes"]["200"], f["codes"]["429"], f["codes"]["503"], f["sample_429"]["detail"]),
            "This burst was real. [[slnc 300]] Three thousand requests for one S K U in about seven seconds. [[slnc 400]] "
            "Nineteen hundred and forty four were admitted: that is the burst of four hundred, plus two hundred a second. "
            "[[slnc 400]] One thousand and forty one got four two nine, naming the hot S K U limit, with retry after one "
            "second. [[slnc 300]] Fifteen got the cart's own fallback, as its circuit breaker shed load for a moment."),
    step("11-step-4", "Step 4: Stock Still Cannot Be Oversold", 4,
         "Step four. [[slnc 300]] The shoppers who were admitted check out normally. [[slnc 300]] Their reservations are "
         "conditional updates, so the shoe can never be oversold. [[slnc 300]] When stock reaches zero, the answer is out of "
         "stock."),
    step("12-step-5", "Step 5: Everything Else Keeps Selling", 5,
         "Step five. [[slnc 300]] Every other product keeps selling normally. [[slnc 300]] The limit applies to one S K U, not "
         "to the shop."),
    bullets("13-remember", "Surviving a Flash Sale",
            ["Limit per SKU, not per shop", "One shared bucket in Redis, updated atomically",
             "Refuse fast with 429 and Retry-After", "Correctness still comes from the conditional update"],
            "How does the shop survive? [[slnc 400]] It limits per S K U, not per shop. [[slnc 300]] The bucket is shared and "
            "updated atomically. [[slnc 300]] Refusals are fast and say when to retry. [[slnc 300]] And correctness never "
            "depends on the limiter: the conditional update still guards the stock."),
    outro("That is a flash sale. [[slnc 400]] Remember this. [[slnc 300]] Protect the shop by admitting only what it can "
          "serve, and make every refusal fast and honest.",
          "send a burst at one product and count the two hundreds and the four two nines.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Burst one SKU; count the 429s."]),
]

VIDEO = video("Flash Sale", _cfg)
