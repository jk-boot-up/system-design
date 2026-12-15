"""A6 · Payment timeout. Sources: walkthrough scenario `timeout`, CheckoutSaga, PaymentService.reconcile, a real 504 from the stack."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import SAGA, acronyms, bullets, capture_json, checkout_opening, code, console, outro, poster, step, video  # noqa: E402

p = capture_json("timeout-504.txt")
PAY = "payment-service/src/main/java/com/jkbootup/ecommerce/payment/application/PaymentService.java"

_poster, _cfg = poster(
    "Payment Timeout",
    "The hardest failure is not a no. [[slnc 300]] It is silence. [[slnc 400]] The payment provider does not answer in "
    "time, and the shop cannot know whether Bob's card was charged. [[slnc 300]] Let us see how it stays safe without knowing.",
    [("PAYMENT", "text"), ("TIMEOUT", "accent")], "Outcome unknown: void, release, reconcile",
    ("wait and hope", "maybe charged, maybe not"), ("void, then reconcile", "never charged for a cancelled order"),
    sub="This video shows a checkout whose payment outcome is unknown.")

SCENES = [
    _poster,
    bullets("02-scenario", "The Scenario",
            ["Bob orders TRAIL-RUNNER-42.", "His token is tok_timeout:", "the provider will not answer in time.", "",
             "Was the card charged? Nobody knows yet."],
            "Here is the scenario. [[slnc 400]] Bob orders the trail runner. [[slnc 300]] His test token makes the provider too "
            "slow to answer. [[slnc 400]] Was the card charged? [[slnc 300]] At that moment, nobody knows."),
    bullets("03-words", "The Words",
            ["Timeout: no answer within the time allowed", "Unknown outcome: it may or may not have happened",
             "Void: cancel an authorisation before capture", "Reconcile: ask later what really happened"],
            "The words. [[slnc 400]] A timeout means no answer in the time allowed. [[slnc 300]] An unknown outcome may or may "
            "not have happened. [[slnc 400]] To void is to cancel an authorisation before any money moves. [[slnc 300]] And to "
            "reconcile is to ask later what really happened."),
    acronyms("04-acronyms", "API", "SKU", "ID"),
    *checkout_opening(5),
    step("08-step-4", "Step 4: The Provider Does Not Answer", 4,
         "Step four. [[slnc 300]] Stock is reserved and the authorisation is sent. [[slnc 300]] The provider does not answer "
         "in time."),
    step("09-step-5", "Step 5: Void to Be Safe, Release the Stock", 5,
         "Step five. [[slnc 300]] The order service cannot know whether the card was charged. [[slnc 400]] So it asks for a "
         "void, to be safe, and releases the stock. [[slnc 300]] Treating unknown as declined would risk charging Bob for "
         "an order he never gets."),
    code("10-code-unknown", "CheckoutSaga: Unknown Is Not Declined", SAGA, 107, 115,
         "Here is the difference in code. [[slnc 300]] Declined compensates without a void. [[slnc 300]] Unknown compensates "
         "with a void, the true at the end. [[slnc 300]] Both release the stock and cancel.", must_contain="PAYMENT_UNKNOWN"),
    step("11-step-6", "Step 6: 504, and You Were Not Charged", 6,
         "Step six. [[slnc 300]] The order is cancelled with reason payment unknown. [[slnc 300]] Bob gets five oh four, and "
         "is told he will not be charged."),
    console("12-real", "The Real Answer, Captured From the Running Stack",
            "THE REQUEST\n  POST /api/v1/orders   (Bob, token tok_timeout)\n"
            "THE ANSWER: 504 Gateway Timeout, in 1.73 s\n"
            "  code     %s\n  detail   The payment could not be confirmed in time;\n"
            "           the order was cancelled and you will not be charged\n"
            "  order    %s\n  status   %s\n  reason   %s" % (
                p["code"], p["order"]["id"], p["order"]["status"], p["order"]["cancelReason"]),
            "The real answer. [[slnc 400]] Five oh four, after about one point seven seconds of waiting. [[slnc 300]] Code "
            "payment unknown. [[slnc 300]] The order was cancelled, and the message promises Bob he will not be charged."),
    step("13-step-7", "Step 7: The Reconciler Finds Out", 7,
         "Step seven. [[slnc 300]] Every twenty seconds, the payment service's reconciler looks at payments left unsettled "
         "for more than thirty seconds, and asks the provider what really happened. [[slnc 400]] If the provider did "
         "authorise after all, and a void was requested, it voids it then. [[slnc 300]] An alert fires if timeouts keep "
         "happening."),
    code("14-code-reconcile", "PaymentService.reconcile: Ask, Then Settle", PAY, 139, 155,
         "Here is the reconciler's core. [[slnc 300]] It looks the payment up at the provider by its key. [[slnc 300]] If the "
         "provider approved it, it records that, and voids it at once when the order asked for a void. [[slnc 300]] If the "
         "provider is still unsure, it tries again on the next pass. [[slnc 300]] If the provider never heard of it, the "
         "payment is settled as declined.", must_contain="provider.lookup"),
    code("14b-code-key", "One Key per Order, for Every Provider Call",
         "payment-service/src/main/java/com/jkbootup/ecommerce/payment/application/PaymentService.java", 45, 52,
         "What makes asking later possible? [[slnc 300]] Every call to the provider carries one key: the order I D. "
         "[[slnc 300]] Authorise, capture, refund, void and lookup all use it. [[slnc 400]] So when the reconciler asks about "
         "the order, it is asking about exactly the attempt that timed out. [[slnc 300]] And a repeated authorise for the "
         "same order returns the payment's current state instead of charging again.",
         must_contain="provider.authorize(key(orderId)"),
    bullets("15-remember", "Safe Without Knowing",
            ["Unknown is its own outcome, not declined", "Void first, so a late success cannot charge",
             "Release the stock at once", "Reconcile later from the provider's record"],
            "How does the shop stay safe without knowing? [[slnc 400]] Unknown is its own outcome. [[slnc 300]] It voids first, "
            "so a late success can never charge. [[slnc 300]] It releases the stock at once. [[slnc 300]] And it reconciles "
            "later, from the provider's own record."),
    outro("That is a payment timeout. [[slnc 400]] Remember this. [[slnc 300]] When a remote call times out, the outcome is "
          "unknown, not failed; design an explicit path for unknown, and settle it later.",
          "use the timeout token, then look at the payment's audit trail after the reconciler has run.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Watch the reconciler settle a timeout."]),
]

VIDEO = video("Payment Timeout", _cfg)
