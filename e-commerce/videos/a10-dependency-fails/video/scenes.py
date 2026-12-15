"""A10 · A dependency fails. Sources: walkthrough scenario `failure`, FallbackController, a real 503 and a real catch-up from Kafka."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, capture, capture_json, code, console, outro, poster, step, video  # noqa: E402

down = capture_json("search.txt")
back = capture_json("search-catchup.json")[0]

_poster, _cfg = poster(
    "A Dependency Fails",
    "Sooner or later, something breaks. [[slnc 300]] A database restarts, a node dies, a disk fills up. [[slnc 400]] The "
    "question is not whether a part of the shop fails, but how much of the shop it takes down with it.",
    [("A DEPENDENCY", "text"), ("FAILS", "accent")], "Degrade, do not fall over",
    ("wait on the broken part", "the whole shop hangs"), ("breaker + fallback", "one feature off, the rest working"),
    sub="This video shows what happens when OpenSearch goes down.")

SCENES = [
    _poster,
    bullets("02-scenario", "The Scenario",
            ["OpenSearch is down: search-service cannot answer.", "Meanwhile staff add a new product,",
             "TRAIL-RUNNER-42.", "", "Does browsing still work? Checkout?", "Is the new product lost to search?"],
            "Here is the scenario. [[slnc 400]] OpenSearch is down, so the search service cannot answer. [[slnc 300]] Meanwhile, "
            "staff add a new product, the trail runner forty two. [[slnc 400]] Does browsing still work? Checkout? [[slnc 300]] "
            "And is the new product lost to search?"),
    bullets("03-words", "The Words",
            ["Circuit breaker: stop calling what keeps failing", "Fallback: a fast, honest answer instead",
             "Degrade: switch one feature off, keep the rest", "Offset: how far a consumer has read a topic"],
            "The words. [[slnc 400]] A circuit breaker stops calling something that keeps failing, and tries again later. "
            "[[slnc 400]] A fallback is the fast, honest answer given instead. [[slnc 300]] To degrade is to switch one feature "
            "off and keep the rest. [[slnc 400]] And an offset is how far a consumer has read a topic."),
    acronyms("04-acronyms", "API", "SKU", "HTTP", "ID"),
    step("05-step-1", "Step 1: OpenSearch Goes Down", 1,
         "Step one. [[slnc 300]] OpenSearch goes down. [[slnc 300]] The search service cannot answer, and the gateway's "
         "circuit breaker for the search route opens."),
    step("06-step-2", "Step 2: A Fast, Honest 503", 2,
         "Step two. [[slnc 300]] Searches now get a fast five oh three from the gateway's fallback: search is temporarily "
         "unavailable, product pages still work. [[slnc 300]] No request hangs waiting for a broken service."),
    console("07-real-503", "The Real Fallback, Captured",
            "THE REQUEST\n  GET /api/v1/search?q=trail\n"
            "THE ANSWER: 503 Service Unavailable\n  code     %s\n  service  %s\n  detail   %s\n  instance %s" % (
                down["code"], down["service"], down["detail"], down["instance"]),
            "This is the real answer, captured while search was not running. [[slnc 300]] Five oh three, code search "
            "unavailable. [[slnc 300]] The detail tells the shopper what still works. [[slnc 300]] And the instance shows it came "
            "from the gateway's fallback, not from the search service."),
    code("08-code-fallback", "FallbackController: One Answer for Every Broken Route",
         "api-gateway/src/main/java/com/jkbootup/ecommerce/gateway/adapter/web/FallbackController.java", 20, 30,
         "Here is the fallback. [[slnc 300]] Every route's circuit breaker forwards here when its service is down, too slow, "
         "or its breaker is open. [[slnc 300]] It answers five oh three at once, with a retry after of five seconds, and a "
         "trace I D.", must_contain="SEARCH_UNAVAILABLE"),
    step("09-step-3", "Step 3: Everything Else Carries On", 3,
         "Step three. [[slnc 300]] Browsing, carts and checkout never touch OpenSearch. [[slnc 300]] So they carry on as if "
         "nothing happened."),
    step("10-step-4", "Step 4: Nothing Is Lost", 4,
         "Step four. [[slnc 300]] Products changed in the meantime are not lost. [[slnc 300]] Their events wait in Kafka. "
         "[[slnc 300]] When OpenSearch returns, the search service continues from its last committed offset, and catches up."),
    console("11-real-catchup", "The Catch-up, Captured",
            "WHILE SEARCH WAS DOWN\n  staff created %s (%s)\n"
            "AFTER SEARCH CAME BACK\n  GET /api/v1/search?q=Trail Runner 2&brand=Acme\n"
            "THE ANSWER: 200 OK\n  sku      %s\n  price    %s %s\n  inStock  %s" % (
                back["sku"], back["name"], back["sku"], back["price"]["amount"], back["price"]["currency"],
                str(back["inStock"]).lower()),
            "And this is real too. [[slnc 300]] The trail runner forty two was created while search was down. [[slnc 300]] When "
            "the search service started, it read the waiting events from Kafka. [[slnc 300]] A search found it moments later, "
            "with its price and its stock."),
    step("12-step-5", "Step 5: The Same Pattern Everywhere", 5,
         "Step five. [[slnc 300]] The same pattern holds across the shop. [[slnc 300]] If the catalog is down, the cart shows "
         "prices pending. [[slnc 300]] If Redis is down, the catalog reads PostgreSQL. [[slnc 300]] If Kafka is down, the "
         "outboxes keep the events until it is back."),
    bullets("13-remember", "Degrade, Do Not Fall Over",
            ["A breaker per route: one failure stays local", "Fallbacks answer fast and say what still works",
             "Read paths never depend on unrelated stores", "Events wait in Kafka; consumers catch up"],
            "Degrade, do not fall over. [[slnc 400]] One breaker per route keeps a failure local. [[slnc 300]] Fallbacks answer "
            "fast, and say what still works. [[slnc 300]] Paths do not depend on stores they do not need. [[slnc 300]] And "
            "events wait in Kafka until consumers catch up."),
    outro("That is a dependency failing. [[slnc 400]] Remember this. [[slnc 300]] Decide in advance what each feature does "
          "when a part it needs is gone, and make that answer fast.",
          "stop OpenSearch, add a product, start it again, and search for the product.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Stop OpenSearch; add; restart; search."]),
]

VIDEO = video("A Dependency Fails", _cfg)
