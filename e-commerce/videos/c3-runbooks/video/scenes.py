"""C3 · Resilience and runbooks. Source: design/15-runbooks.md and deploy/tools/dlq-replay."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, code, console, mapfig, outro, poster, video  # noqa: E402

_poster, _cfg = poster(
    "Resilience and Runbooks",
    "Something will go wrong at three in the morning. [[slnc 300]] A runbook is the note you write now, calmly, for the "
    "person who will be tired then. [[slnc 400]] Each one says how the problem shows itself, how to confirm it, what to do, "
    "and how to know it is over.",
    [("RESILIENCE", "text"), ("AND RUNBOOKS", "accent")], "Outbox, DLQ replay, stuck sagas, failover",
    ("improvise under pressure", "a fix that makes it worse"), ("signal, confirm, act, over", "calm and repeatable"),
    sub="This video walks through the platform's runbooks.")

SCENES = [
    _poster,
    bullets("02-first", "First Steps, Every Incident",
            ["Open SLOs and error budgets: what burns, since when", "A deploy in the last hour? Roll it back first",
             "Take a traceId from a problem response; open the trace"],
            "First steps, for every incident. [[slnc 400]] Open the S L O dashboard: which journeys are burning, and since "
            "when. [[slnc 300]] Was there a deploy in the last hour? If one lines up, roll it back first, and investigate "
            "afterwards. [[slnc 300]] Then take a failing request's trace I D, and open its trace."),
    acronyms("03-acronyms", "DLQ", "SLO", "SKU", "CPU"),
    mapfig("04-outbox", "Outbox Backlog", "outbox",
           "Runbook one: the outbox backlog. [[slnc 300]] The alert fires when a service's oldest unpublished event is older "
           "than thirty seconds. [[slnc 300]] Orders still succeed: their events wait in the outbox. [[slnc 300]] Downstream, "
           "search shows old prices and carts are not cleared. [[slnc 400]] Usually Kafka is the cause; fix it, and the relay "
           "catches up by itself. [[slnc 300]] Never delete an outbox row by hand: its consumers would never learn of it."),
    bullets("05-dlq", "Dead-letter Queue Replay",
            ["1. Fix the cause; deploy the fix", "2. dlq_replay.py list --dlq order.events.dlq",
             "3. replay --dry-run, check, then replay", "Consumers are idempotent: a repeat is harmless"],
            "Runbook two: replaying the dead letter queue. [[slnc 300]] First fix the cause and deploy the fix. [[slnc 300]] "
            "List the parked events, with the group that parked them and why. [[slnc 300]] Replay with dry run, check the list, "
            "then replay for real. [[slnc 400]] Because every consumer is idempotent, replaying an event that did get through "
            "does no harm."),
    code("06-code-replay", "Replay: Acknowledged Before Anything Is Deleted", "../deploy/tools/dlq-replay/dlq_replay.py", 136, 148,
         "Here is the tool's core. [[slnc 300]] The producer uses all acknowledgements and idempotence. [[slnc 300]] Every "
         "event is copied back onto the main topic, with its key and headers. [[slnc 400]] Only after every send is "
         "acknowledged are the replayed records deleted from the dead letter queue, so a crash in between can only replay "
         "twice, never lose an event.", must_contain="asyncio.gather"),
    bullets("07-saga", "Stuck Checkout Sagas",
            ["Orders stay PENDING or CANCELLING", "Recovery runs every 15 s, one replica (ShedLock)",
             "Count not falling: a dependency is failing", "Never mark CONFIRMED or CANCELLED by hand"],
            "Runbook three: stuck sagas. [[slnc 300]] Orders stay pending. [[slnc 300]] Recovery runs every fifteen seconds on "
            "one replica. [[slnc 300]] If the count does not fall, the step it retries is failing: look at inventory, payment "
            "or the provider. [[slnc 400]] And never mark an order confirmed or cancelled by hand: payment and stock would no "
            "longer match."),
    bullets("08-more", "Broker Loss, Stampede, Identity",
            ["One Kafka broker of three lost: nothing stops", "Two lost: checkouts complete, events wait in outboxes",
             "Never lower min.insync.replicas", "Redis lost: catalog reads PostgreSQL; scale catalog out",
             "Keycloak down: about 5 minutes of cached tokens, then 503"],
            "A few more. [[slnc 400]] One Kafka broker of three lost: nothing stops. [[slnc 300]] Two lost: checkouts still "
            "complete, and events wait; do not lower the in sync replica setting, which would risk losing acknowledged "
            "events. [[slnc 300]] Redis lost: the catalog reads the database; scale it out. [[slnc 300]] Keycloak down: "
            "cached tokens carry the shop for about five minutes, then checkout answers five oh three, and nothing is charged "
            "twice."),
    bullets("09-flash", "Hot SKU: The Design Working",
            ["Many 429s for one SKU during a sale", "Admission: 200 per second per SKU, burst 400",
             "Leave it: the sale cannot take checkout down for everyone", "Over when the sale ends or stock reaches zero"],
            "And sometimes the runbook says: leave it. [[slnc 300]] During a flash sale, many four two nines for one product "
            "are admission control doing its job. [[slnc 300]] It keeps one sale from taking checkout down for everyone else. "
            "[[slnc 300]] Out of stock is an answer, not an error."),
    outro("That is the runbook set. [[slnc 400]] Remember this. [[slnc 300]] Write down how a problem shows itself, how to "
          "confirm it, what to do, and how to know it is over, before you need it.",
          "stop Kafka for a minute, watch the outbox alert, start it again and watch it clear.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Stop Kafka; watch the outbox."]),
]

VIDEO = video("Resilience and Runbooks", _cfg)
