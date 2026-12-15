"""A5 · Payment declined. Sources: walkthrough scenario `declined`, design/07-state-diagrams.md, CheckoutSaga, a real 402 from the stack."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import SAGA, acronyms, bullets, capture_json, checkout_opening, code, console, outro, poster, step, video  # noqa: E402

p = capture_json("declined-402.txt")

_poster, _cfg = poster(
    "Payment Declined",
    "The stock is reserved, the pair is set aside for Bob, and then the bank says no. [[slnc 400]] The shop has already "
    "done one step it now has to undo. [[slnc 300]] Let us see how the saga puts the pair back on the shelf.",
    [("PAYMENT", "text"), ("DECLINED", "accent")], "Release the stock, cancel, tell the customer",
    ("card declined", "stock stays held by nobody"), ("compensate", "stock released at once"),
    sub="This video shows a checkout whose payment is declined.")

SCENES = [
    _poster,
    bullets("02-scenario", "The Scenario",
            ["Bob orders TRAIL-RUNNER-42, 89.90 EUR.", "Stock is available.", "", "His card token is tok_decline:",
             "the provider will refuse it."],
            "Here is the scenario. [[slnc 400]] Bob orders the trail runner, eighty nine euro ninety. [[slnc 300]] Stock is "
            "available this time. [[slnc 400]] But his test card token is one the provider will refuse."),
    bullets("03-words", "The Words",
            ["Authorise: ask the bank to hold the money", "Declined: the bank refuses",
             "Compensation: undo the steps already done", "Release: give reserved stock back"],
            "The words. [[slnc 400]] To authorise is to ask the bank to hold the money. [[slnc 300]] Declined means the bank "
            "refuses. [[slnc 400]] Compensation undoes the steps already done. [[slnc 300]] And release gives reserved stock back."),
    acronyms("04-acronyms", "API", "SKU", "ID"),
    *checkout_opening(5),
    step("08-step-4", "Step 4: Stock Is Reserved", 4,
         "Step four. [[slnc 300]] Stock is reserved: one pair now sits in reserved, not in available. [[slnc 300]] Nobody "
         "else can buy it while Bob pays."),
    step("09-step-5", "Step 5: The Provider Declines", 5,
         "Step five. [[slnc 300]] The payment service asks the provider to authorise the card token. [[slnc 300]] The "
         "provider declines."),
    step("10-step-6", "Step 6: Compensate", 6,
         "Step six, compensation. [[slnc 300]] The order service records that it is compensating, releases the reservation "
         "so the pair is available to others, and cancels the order with reason payment declined. [[slnc 400]] Each of "
         "these is saved, so a crash in the middle is finished by the recovery job."),
    code("11-code-comp", "CheckoutSaga.compensateBeforeCapture", SAGA, 172, 177,
         "Here is the compensation, in full. [[slnc 300]] Record the step. [[slnc 300]] Void the payment, but only when its "
         "outcome is unknown. [[slnc 300]] Release the stock. [[slnc 300]] Cancel with the reason. [[slnc 400]] For a decline "
         "there is nothing to void: the bank held no money.", must_contain="inventory.release"),
    step("12-step-7", "Step 7: 402 Payment Required", 7,
         "Step seven. [[slnc 300]] Bob gets four oh two, payment required, and can try another card. [[slnc 300]] The new "
         "attempt is a new checkout, with a new idempotency key."),
    console("13-real", "The Real Answer, Captured From the Running Stack",
            "THE REQUEST\n  POST /api/v1/orders   (Bob, token tok_decline)\n"
            "THE ANSWER: 402 Payment Required, in 0.30 s\n"
            "  code     %s\n  detail   %s\n  order    %s\n  status   %s\n  reason   %s" % (
                p["code"], p["detail"], p["order"]["id"], p["order"]["status"], p["order"]["cancelReason"]),
            "The real answer. [[slnc 400]] Four oh two, in under a third of a second. [[slnc 300]] Code payment declined. "
            "[[slnc 300]] The order is cancelled with reason payment declined, and the pair is back in available stock."),
    code("13b-code-states", "OrderStatus: Only Legal Moves",
         "order-service/src/main/java/com/jkbootup/ecommerce/order/domain/OrderStatus.java", 7, 18,
         "Behind every cancel is a small state machine. [[slnc 300]] A pending order can become confirmed or cancelled. "
         "[[slnc 300]] A confirmed order can start cancelling, or ship. [[slnc 300]] Cancelling can only end in cancelled. "
         "[[slnc 400]] Cancelled and delivered are final: nothing moves them. [[slnc 300]] Any other move is refused by the "
         "domain, so a bug elsewhere cannot, for example, confirm an order that was already cancelled after a decline.",
         must_contain="case PENDING"),
    bullets("14-remember", "What Compensation Means",
            ["Every forward step has an undo", "Undo in reverse order: payment, then stock, then the order",
             "Each undo is saved, so recovery can finish it", "The customer gets a clear, specific answer"],
            "What does compensation mean? [[slnc 400]] Every forward step has an undo. [[slnc 300]] The undos run in reverse "
            "order. [[slnc 300]] Each one is saved, so recovery can finish it. [[slnc 300]] And the customer gets a clear, "
            "specific answer."),
    outro("That is a declined payment. [[slnc 400]] Remember this. [[slnc 300]] A saga does not roll back like a database; "
          "it runs explicit undo steps, and it saves each one.",
          "decline a payment, then check that the product's available stock is what it was before the order.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Check the stock after a decline."]),
]

VIDEO = video("Payment Declined", _cfg)
