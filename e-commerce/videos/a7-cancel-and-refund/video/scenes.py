"""A7 · Cancellation and refund. Sources: walkthrough scenario `cancel`, CheckoutSaga, real cancels captured from the stack."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import SAGA, acronyms, bullets, capture, capture_json, code, console, outro, poster, step, video  # noqa: E402

done = capture_json("cancel-200.txt")
other = capture_json("cancel-other-404.txt")
stock = capture_json("stock-after.json")

_poster, _cfg = poster(
    "Cancellation and Refund",
    "Ada changed her mind. [[slnc 300]] Her order is confirmed, paid and its stock is committed. [[slnc 400]] Cancelling it "
    "means giving the money back and putting the pair back on the shelf, even if a service is down at that moment.",
    [("CANCEL", "text"), ("AND REFUND", "accent")], "Refund, return stock, cancel, notify",
    ("delete the order", "money and stock lost track of"), ("a saga in reverse", "retried until it is finished"),
    sub="This video shows how a confirmed order is cancelled.")

SCENES = [
    _poster,
    bullets("02-scenario", "The Scenario",
            ["Ada's order is CONFIRMED: 1 x TRAIL-RUNNER-42, 89.90 EUR.", "The money is captured, the stock committed.", "",
             "She presses Cancel order.", "Bob tries to cancel her order too."],
            "Here is the scenario. [[slnc 400]] Ada's order is confirmed: one pair, eighty nine euro ninety. [[slnc 300]] The "
            "money is captured and the stock committed. [[slnc 400]] She presses Cancel order. [[slnc 300]] And, to test the "
            "shop, Bob tries to cancel her order too."),
    bullets("03-words", "The Words",
            ["Refund: money given back after capture", "Return stock: committed stock back to available",
             "CANCELLING: started, not finished yet", "Safety net: a second path that fixes a missed step"],
            "The words. [[slnc 400]] A refund gives money back after it was captured. [[slnc 300]] Returning stock moves committed "
            "stock back to available. [[slnc 400]] Cancelling is the state of a cancellation that has started but not finished. "
            "[[slnc 400]] And a safety net is a second path that fixes a step the first path missed."),
    acronyms("04-acronyms", "API", "SKU", "ID"),
    step("05-step-1", "Step 1: Ada Cancels", 1,
         "Step one. [[slnc 300]] Ada presses Cancel order on her order page. [[slnc 300]] The storefront calls the cancel "
         "endpoint of the A P I with her token."),
    step("06-step-2", "Step 2: Her Order, and Only Hers", 2,
         "Step two. [[slnc 300]] The order service checks the order is hers. [[slnc 300]] Someone else's order answers four "
         "oh four, not found, exactly like an order that does not exist, so order I Ds cannot be probed. [[slnc 400]] Then "
         "the order moves to cancelling, and that is saved."),
    console("07-real-404", "Bob Tries to Cancel Ada's Order",
            "THE REQUEST\n  POST /api/v1/orders/%s/cancel\n  (Bob's token)\n"
            "THE ANSWER: 404 Not Found\n  code     %s\n  detail   Order %s\n           not found" % (
                done["id"], other["code"], done["id"]),
            "This is real. [[slnc 300]] Bob sends a cancel for Ada's order I D. [[slnc 300]] The answer is four oh four, not "
            "found. [[slnc 300]] Bob cannot even learn that the order exists."),
    code("08-code-owner", "CheckoutSaga.cancelByCustomer", SAGA, 84, 91,
         "Here is the code. [[slnc 300]] A customer who does not own the order gets the same not found as a missing order. "
         "[[slnc 300]] Cancelling twice is harmless: an order already cancelled is simply returned. [[slnc 300]] Then the "
         "cancellation is requested, saved, and finished.", must_contain="isOwnedBy"),
    step("09-step-3", "Step 3: Refund, Then Return the Stock", 3,
         "Step three. [[slnc 300]] The order service refunds the payment and returns the stock. [[slnc 400]] If either fails, "
         "the order simply stays cancelling, and saga recovery retries it every fifteen seconds until both are done."),
    code("10-code-finish", "CheckoutSaga.finishCancellation", SAGA, 164, 170,
         "Here is that rule in code. [[slnc 300]] Only when the refund is approved and the stock is returned does the order "
         "become cancelled. [[slnc 300]] Otherwise it stays cancelling, and the recovery job tries again.",
         must_contain="returnStock"),
    step("11-step-4", "Step 4: CANCELLED, and the Event Fans Out", 4,
         "Step four. [[slnc 300]] The order becomes cancelled, and an order cancelled event is published through the outbox. "
         "[[slnc 400]] The notification service emails Ada. [[slnc 300]] Inventory also releases anything still held for "
         "the order, as a safety net."),
    console("12-real", "Ada's Cancel, Captured From the Running Stack",
            "THE REQUEST\n  POST /api/v1/orders/%s/cancel\n  (Ada's token)\n"
            "THE ANSWER: 200 OK\n  status   %s\n  reason   %s\n"
            "STOCK OF %s AFTERWARDS\n  available %d, reserved %d" % (
                done["id"], done["status"], done["cancelReason"], stock["sku"], stock["available"], stock["reserved"]),
            "And this is Ada's own cancel, from the running system. [[slnc 400]] Two hundred, O K: status cancelled, reason "
            "customer request. [[slnc 400]] The stock of the trail runner went up by one, to six available, nothing reserved."),
    code("12b-code-net", "Inventory's Safety Net: OrderCancelled",
         "inventory-service/src/main/java/com/jkbootup/ecommerce/inventory/adapter/messaging/OrderCancelledListener.java", 36, 48,
         "And here is the safety net. [[slnc 300]] Inventory listens to order events. [[slnc 300]] On order cancelled, and only "
         "the first time it sees that event I D, it releases any stock still held for the order, in the same transaction "
         "that records the event as processed. [[slnc 400]] If a release was ever missed on the way, the event repairs it.",
         must_contain="OrderCancelled"),
    bullets("13-remember", "Cancelling Safely",
            ["Not yours: 404, same as missing", "CANCELLING is saved before any refund",
             "Refund and return stock, retried every 15 s", "OrderCancelled: email, plus a stock safety net"],
            "How is the cancel kept safe? [[slnc 400]] An order that is not yours answers not found. [[slnc 300]] Cancelling is "
            "saved before any refund. [[slnc 300]] The refund and the stock return are retried until both are done. "
            "[[slnc 300]] And the event triggers the email, plus a safety net in inventory."),
    outro("That is a cancellation. [[slnc 400]] Remember this. [[slnc 300]] Save the intent first, then do the steps, and "
          "let a recovery job finish anything that was interrupted.",
          "stop the payment service, cancel an order, then start it again and watch the order finish cancelling.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Cancel while payment is down."]),
]

VIDEO = video("Cancellation and Refund", _cfg)
