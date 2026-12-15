"""C1 · Observability and SLOs. Source: design/13-observability-and-slos.md and deploy/observability."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, code, console, mapfig, outro, poster, video  # noqa: E402

_poster, _cfg = poster(
    "Observability and SLOs",
    "A customer says checkout failed. [[slnc 300]] Eleven services, two brokers, and one question: what happened to that "
    "one request? [[slnc 400]] And a second question, just as important: is the shop as a whole healthy enough, or should "
    "someone be woken up?",
    [("OBSERVABILITY", "text"), ("AND SLOs", "accent")], "One trace across the outbox, burn-rate alerts",
    ("alert on every error", "pages nobody trusts"), ("error budgets + burn rates", "a page means act now"),
    sub="This video shows how the platform is observed, and when it pages a person.")

SCENES = [
    _poster,
    bullets("02-signals", "Three Signals, One Pipeline",
            ["Traces: OpenTelemetry, from the edge inwards", "Metrics: Prometheus, histograms per route",
             "Logs: one JSON object per line, with traceId and spanId", "Alloy collects; Tempo, Prometheus, Loki store",
             "Grafana shows all three, linked by trace ID"],
            "Three signals, one pipeline. [[slnc 400]] Traces, started at the edge, where the request enters. [[slnc 300]] "
            "Metrics, with latency histograms per route. [[slnc 300]] And logs, one jason object per line, each carrying its "
            "trace I D. [[slnc 400]] Grafana shows all three, and the trace I D links them."),
    acronyms("03-acronyms", "SLO", "SLI", "ID", "JSON"),
    mapfig("04-trace", "One Trace, Even Through Kafka", "trace",
           "The hard part is the asynchronous half. [[slnc 300]] The outbox writer stores the request's trace parent with each "
           "event. [[slnc 300]] The relay sends the event inside that context. [[slnc 300]] So when the cart service clears "
           "the cart, seconds later, its span belongs to the same trace as the click."),
    console("05-real", "Verified With a Real Checkout",
            "THE REQUEST  POST /api/v1/orders\n"
            "api-gateway          http post /api/v1/orders\n"
            "  order-service        http post /api/v1/orders\n"
            "    cart-service         checkout-snapshot\n"
            "    inventory-service    POST /internal/reservations\n"
            "    payment-service      POST /internal/payments/authorize\n"
            "    order-service        order.events send   (relay)\n"
            "      cart-service         order.events process\n"
            "      inventory-service    order.events process\n"
            "AFTERWARDS  Loki: the same traceId on every log line",
            "This was verified on the running stack. [[slnc 300]] One checkout, one trace: the gateway, the order service, "
            "the cart snapshot, the reservation, the authorisation, then the relay, and the consumers. [[slnc 400]] And "
            "Loki shows every log line of that request under the same trace I D. [[slnc 300]] A problem response returns "
            "that I D, so support can paste it and land on the trace."),
    bullets("06-slos", "SLOs, Measured at the Gateway",
            ["Browse and cart: 99.95 % non-5xx  (21.6 min budget)", "Checkout: 99.9 %  (43.2 min budget)",
             "Product page under 150 ms, 99 %", "Search under 300 ms; add to cart under 100 ms",
             "Checkout under 1.5 s, 99 %", "A decline or out of stock is a correct answer, not an error"],
            "Service level objectives, over thirty days, measured at the gateway. [[slnc 400]] Browse and cart: ninety nine "
            "point nine five percent of answers are not server errors; that is twenty one minutes of budget a month. "
            "[[slnc 300]] Checkout: ninety nine point nine. [[slnc 300]] And latency: product pages under a hundred and fifty "
            "milliseconds, checkout under one and a half seconds, for ninety nine percent of requests. [[slnc 400]] A declined "
            "card is a correct answer. It does not burn the budget."),
    code("07-code-burns", "One Table Generates Every Rule", "../deploy/observability/generate.py", 24, 36,
         "All of it lives in one table. [[slnc 300]] A generator writes the recording rules, the alerts and the dashboard "
         "from it, and C I fails if the generated files are stale. [[slnc 400]] The last line is the alert policy: page when "
         "the budget burns fourteen point four times too fast over one hour and five minutes, which would empty it in about "
         "two days. [[slnc 300]] Both windows must burn, so an alert starts fast and stops soon after the problem does.",
         must_contain="BURNS"),
    bullets("08-causes", "Alerts on Causes SLOs See Late",
            ["OutboxBacklogStale: oldest unpublished event > 30 s", "DeadLetterQueueNotEmpty", "ConsumerLagGrowing",
             "PaymentOutcomeUnknown: > 5 timeouts in 15 min", "RateLimiterDegraded", "Every alert: a runbook and promtool tests"],
            "Some problems hurt before any S L O notices. [[slnc 300]] An outbox that stopped publishing. [[slnc 300]] A dead "
            "letter queue that is not empty. [[slnc 300]] Consumers falling behind. [[slnc 300]] Payments with unknown "
            "outcomes. [[slnc 400]] Each has its own alert, its own runbook, and unit tests in C I."),
    outro("That is observability. [[slnc 400]] Remember this. [[slnc 300]] Carry the trace through your events, and page a "
          "person only when the error budget is really burning.",
          "place an order, copy the trace I D from the logs, and open it in Tempo.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Find your order's trace."]),
]

VIDEO = video("Observability and SLOs", _cfg)
