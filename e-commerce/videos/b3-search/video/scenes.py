"""B3 · search-service. Source: services/search-service/design/README.md and its code."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, capture_json, code, console, mapfig, outro, poster, video  # noqa: E402

S = "search-service/src/main/java/com/jkbootup/ecommerce/search/"
back = capture_json("search-catchup.json")[0]

_poster, _cfg = poster(
    "The Search Service",
    "Search never asks another service anything. [[slnc 300]] It keeps its own copy of every product, built only from "
    "events. [[slnc 400]] The hard part is that those events arrive late, twice, or in the wrong order, from two "
    "different sources.",
    [("SEARCH", "text"), ("SERVICE", "accent")], "A read model built from events, in any order",
    ("last event wins", "an old price overwrites a new one"), ("version guard per source", "late events are no-ops"),
    sub="This video looks inside the search service.")

SCENES = [
    _poster,
    bullets("02-does", "What It Does, and Does Not",
            ["Keeps a searchable copy of every product, with availability", "Full text, filters, facets, sorting, cursor pages",
             "Applies catalog and stock events in any order, any number of times", "",
             "Never: own product or stock data, show drafts, call other services"],
            "What does it do? [[slnc 400]] It keeps a searchable copy of every product, with its availability. [[slnc 300]] It "
            "answers full text queries with filters, facets, sorting and cursor pages. [[slnc 300]] And it applies events from "
            "the catalog and from inventory in any order, any number of times. [[slnc 400]] It owns no data of its own, and "
            "calls nobody."),
    acronyms("03-acronyms", "API", "SKU", "DLQ", "ID"),
    mapfig("04-map", "Where It Sits", "place",
           "On the map. [[slnc 300]] Searches arrive through the gateway. [[slnc 300]] Catalog and inventory events arrive "
           "through Kafka. [[slnc 300]] Everything is stored in one OpenSearch index. [[slnc 300]] The catalog and inventory "
           "are greyed out: search never calls them."),
    bullets("05-guarantees", "What It Guarantees",
            ["Out-of-order events never overwrite newer data", "No dedupe table: a repeat is simply not newer",
             "Two sources, one document, two versions", "A stock event before its product is not lost",
             "No event skipped while OpenSearch is down", "Stable pages with search_after"],
            "What does it guarantee? [[slnc 400]] An event that arrives late never overwrites newer data. [[slnc 300]] No "
            "table of seen events is needed: a repeated event is simply not newer. [[slnc 300]] Product and stock events "
            "update different fields of the same document, each with its own version. [[slnc 300]] A stock event that arrives "
            "before its product is kept, hidden until the product arrives. [[slnc 300]] And while OpenSearch is down, nothing "
            "is skipped."),
    code("06-code-script", "Two Version Guards in One Scripted Upsert", S + "adapter/opensearch/OpenSearchIndex.java", 35, 40,
         "Here are the two guards. [[slnc 300]] A product event writes only if its catalog version is higher than the one "
         "stored; otherwise the operation is none. [[slnc 300]] A stock event does the same with the stock version, and "
         "touches only the stock fields. [[slnc 400]] Plain external versioning in OpenSearch allows one version per "
         "document. [[slnc 300]] Two sources need two, so the check runs inside OpenSearch as a script.",
         must_contain="ctx.op = 'none'"),
    code("07-code-errors", "Park the Unreadable, Wait for the Rest", S + "config/SearchConfiguration.java", 65, 77,
         "And the error handling. [[slnc 300]] An unreadable event goes to the dead letter topic at once. [[slnc 300]] "
         "Everything else is retried with back off, up to thirty seconds apart, without limit. [[slnc 300]] The partition "
         "waits, so no event is skipped or reordered.", must_contain="ExponentialBackOff"),
    console("08-real", "Catching Up, Captured",
            "WHILE SEARCH WAS DOWN\n  staff created %s\nAFTER SEARCH CAME BACK\n"
            "THE ANSWER: 200 OK\n  sku      %s\n  price    %s %s\n  inStock  %s" % (
                back["sku"], back["sku"], back["price"]["amount"], back["price"]["currency"], str(back["inStock"]).lower()),
            "This happened on the running stack. [[slnc 300]] A product was created while the search service was stopped. "
            "[[slnc 300]] When it started, it read the waiting events, and a search found the product with its price and stock."),
    bullets("09-failure", "When Things Fail",
            ["OpenSearch down: 503 SEARCH_UNAVAILABLE; indexing pauses", "Unreadable event: to <topic>.dlq, move on",
             "Duplicate or late event: a no-op, counted", "Index lost: rebuilt by replaying the topics"],
            "When things fail. [[slnc 400]] OpenSearch down: searches answer five oh three, and indexing pauses at the same "
            "offset. [[slnc 300]] An unreadable event is parked. [[slnc 300]] A late or repeated event does nothing, and is "
            "counted. [[slnc 300]] And if the whole index is lost, it is rebuilt by replaying the catalog and inventory topics."),
    outro("That is the search service. [[slnc 400]] Remember this. [[slnc 300]] A read model fed by events must expect "
          "them late, twice and out of order; a version per source makes all three harmless.",
          "send an old product event by hand after a newer one, and check the index did not change.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Replay an old event; nothing changes."]),
]

VIDEO = video("Search Service", _cfg)
