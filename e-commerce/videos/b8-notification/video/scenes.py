"""B8 · notification-service (Go). Source: services/notification-service/design/README.md and its code."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, code, mapfig, outro, poster, video  # noqa: E402

_poster, _cfg = poster(
    "The Notification Service",
    "An order confirmation email should arrive once. [[slnc 300]] Not zero times, and ideally not twice. [[slnc 400]] Email "
    "has no undo and no idempotency key, so this small Go service is a lesson in being honest about what can be "
    "guaranteed.",
    [("NOTIFICATION", "text"), ("SERVICE", "accent")], "Kafka in, RabbitMQ work queue, a retry ladder",
    ("send on every delivery", "duplicate emails"), ("sent log + claim", "one email, in practice"),
    sub="This video looks inside the notification service, written in Go.")

SCENES = [
    _poster,
    bullets("02-does", "What It Does, and Does Not",
            ["Turns OrderConfirmed and OrderCancelled into emails", "Order emails before bulk email",
             "Retries temporary failures with growing delays", "Sends each event's email once, even if delivered twice", "",
             "Never: decide about orders, store emails, retry forever"],
            "What does it do? [[slnc 400]] It turns order confirmed and order cancelled events into emails. [[slnc 300]] Order "
            "emails go before bulk mail. [[slnc 300]] Temporary failures are retried with growing delays. [[slnc 300]] And each "
            "event's email is sent once, even when the event arrives several times. [[slnc 400]] It never retries forever: "
            "five attempts, then the job is set aside."),
    acronyms("03-acronyms", "AMQP", "SMTP", "DLQ", "ID"),
    mapfig("04-map", "Where It Sits", "place",
           "On the map. [[slnc 300]] Order events arrive from Kafka. [[slnc 300]] Inside, a router turns each one into a job on "
           "a RabbitMQ queue, and workers send the emails. [[slnc 300]] Redis keeps the log of what was already sent."),
    bullets("05-why-rabbit", "Why a Work Queue, Not Just Kafka",
            ["Email jobs are tasks, not facts", "Acknowledgements, priorities and delayed retries",
             "One slow email would hold up a whole Kafka partition", "Kafka offset committed only after RabbitMQ confirms"],
            "Why a second broker? [[slnc 400]] Email jobs are tasks, not facts. [[slnc 300]] A work queue gives "
            "acknowledgements, priorities and delayed retries. [[slnc 300]] On a Kafka topic, one slow email would hold up "
            "the whole partition. [[slnc 400]] And no event is lost on the way: the router commits the Kafka offset only after "
            "RabbitMQ confirms the job."),
    code("06-code-handle", "Worker.Handle: Check, Claim, Send, Record", "notification-service/internal/app/worker.go", 32, 58,
         "Here is the worker. [[slnc 300]] First, was this event's email already sent? Then it is a duplicate. [[slnc 300]] "
         "If the sent log cannot be read at all, the job waits rather than risk a second email. [[slnc 400]] Next, a two "
         "minute claim, so two workers cannot send at once. [[slnc 300]] Then send. [[slnc 300]] A failure releases the "
         "claim and schedules a retry, or sets the job aside. [[slnc 300]] Success is recorded for seven days, Kafka's "
         "retention.", must_contain="SentLog.Claim"),
    bullets("07-ladder", "The Retry Ladder",
            ["Attempt 1 fails: wait 30 s", "Attempt 2 fails: wait 2 min", "Attempts 3 and 4 fail: wait 10 min",
             "Attempt 5 fails, or any 5xx: email.dead", "", "Delay queues have no consumer: TTL, then dead-letter back"],
            "The retry ladder. [[slnc 300]] Thirty seconds, two minutes, ten minutes, ten minutes. [[slnc 300]] After the fifth "
            "failure, or at once for a permanent rejection such as a bad address, the job goes to email dot dead. [[slnc 400]] "
            "The delays need no scheduler: each delay queue has no consumer, a message waits out the queue's time to live, "
            "and RabbitMQ dead letters it back to the email exchange."),
    bullets("08-honest", "Exactly Once? No. Once, in Practice.",
            ["A failed send releases the claim: never zero emails", "Crash after send, before record: one duplicate possible",
             "SMTP has no idempotency key", "Redis down: jobs wait, nothing is duplicated"],
            "Is it exactly once? [[slnc 300]] Honestly, no. [[slnc 300]] A crash after sending but before recording can send a "
            "second email, because S M T P has no idempotency key. [[slnc 300]] So the guarantee is at least once, with a very "
            "small duplicate window, and never zero. [[slnc 300]] And if Redis is down, jobs wait instead of being sent twice."),
    outro("That is the notification service. [[slnc 400]] Remember this. [[slnc 300]] When the far side cannot deduplicate, "
          "say what you really guarantee, and make the gap as small as you can.",
          "deliver the same order event twice and count the emails in Mailpit.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Send one event twice; count emails."]),
]

VIDEO = video("Notification Service", _cfg)
