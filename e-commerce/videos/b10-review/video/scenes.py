"""B10 · review-service (Cassandra). Source: services/review-service/design/README.md and its code."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, code, mapfig, outro, poster, video  # noqa: E402

R = "review-service/src/main/java/com/jkbootup/ecommerce/review/"

_poster, _cfg = poster(
    "The Review Service",
    "One review per customer per product, newest first, with a rating summary. [[slnc 300]] Simple in SQL. [[slnc 400]] "
    "But this service runs on Cassandra, which has no transactions across tables, so every guarantee is built by hand.",
    [("REVIEW", "text"), ("SERVICE", "accent")], "Cassandra, lightweight transactions, a guard row",
    ("check, then insert", "two reviews from one customer"), ("INSERT ... IF NOT EXISTS", "exactly one wins"),
    sub="This video looks inside the review service, built on Cassandra.")

SCENES = [
    _poster,
    bullets("02-does", "What It Does, and Does Not",
            ["Stores reviews; shows them newest first with a summary", "One review per customer per product",
             "Marks verified purchases", "", "Never: moderate text, call order-service"],
            "What does it do? [[slnc 400]] It stores reviews and shows them newest first, with a rating summary. [[slnc 300]] "
            "It allows one review per customer per product. [[slnc 300]] And it marks verified purchases. [[slnc 400]] It never "
            "calls the order service: purchases arrive as events."),
    acronyms("03-acronyms", "LWT", "CQL", "SKU", "ID"),
    mapfig("04-map", "Where It Sits", "place",
           "On the map. [[slnc 300]] Reviews are posted through the gateway. [[slnc 300]] Order confirmed events tell it who "
           "bought what. [[slnc 300]] It stores everything in Cassandra, and publishes review posted."),
    bullets("05-guarantees", "What It Guarantees",
            ["One review per customer per product: LWT on a guard row", "Counters never double-count",
             "A crash half-way is not a dead end: a retry finishes it", "Verified means bought before reviewing",
             "Bounded partitions: product and month"],
            "What does it guarantee? [[slnc 400]] One review per customer per product. [[slnc 300]] Counters that never count a "
            "review twice. [[slnc 300]] A crash half way is not a dead end. [[slnc 300]] Verified means bought before reviewing. "
            "[[slnc 300]] And partitions stay bounded, because reviews are split by product and month."),
    code("06-code-guard", "Two Lightweight Transactions", R + "adapter/cassandra/CassandraReviewStore.java", 28, 31,
         "Here are the two conditional statements. [[slnc 300]] Insert into the guard if not exists: a lightweight "
         "transaction, decided by Paxos among the replicas, so of any number of concurrent attempts, exactly one wins. "
         "[[slnc 400]] And set counted to true, only if it is still false: only the one caller that flips it may update the "
         "counters.", must_contain="IF NOT EXISTS"),
    code("07-code-post", "ReviewService.post: Claim, Then Finish", R + "application/ReviewService.java", 49, 67,
         "And the flow. [[slnc 300]] Claim the guard. [[slnc 300]] If a claim exists and was counted, the customer already "
         "reviewed: refused. [[slnc 300]] If it exists but was never counted, an earlier attempt crashed half way, so this "
         "retry finishes it with the original review. [[slnc 400]] Finish appends the review, flips the flag, and only then "
         "counts and publishes.", must_contain="markCounted"),
    bullets("08-tradeoff", "The One Gap, Chosen on Purpose",
            ["Crash after the flag flips, before the counter update", "The summary is one review short",
             "One too few is safer than one too many", "Rare, and written down in the design"],
            "One gap is left on purpose. [[slnc 300]] A crash after the flag flips, and before the counter update, leaves the "
            "summary one review short. [[slnc 400]] Of the two possible errors, one too few, or one too many, one too few is the "
            "safer. [[slnc 300]] It is rare, and the design says so."),
    bullets("09-failure", "When Things Fail",
            ["One Cassandra node of three down: LOCAL_QUORUM still succeeds", "Cassandra unavailable: 500; consumer retries",
             "Pod dies while posting: the retry finishes the review", "Kafka down for ReviewPosted: logged; review kept"],
            "When things fail. [[slnc 400]] One Cassandra node of three down: quorum reads and writes still succeed. "
            "[[slnc 300]] Cassandra unavailable: requests fail, and the order event consumer retries without skipping. "
            "[[slnc 300]] A pod dying while posting: the retry finishes the review."),
    outro("That is the review service. [[slnc 400]] Remember this. [[slnc 300]] Without transactions, a guard row with "
          "conditional updates can still give you exactly one winner, and a way to finish what a crash left.",
          "post the same review from two terminals at once, and see which one wins.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Post twice at once; one wins."]),
]

VIDEO = video("Review Service", _cfg)
