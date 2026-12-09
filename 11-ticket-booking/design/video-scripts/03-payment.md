# 3. Payment outside the transaction, refunds on a lost race

Length: about 8 minutes (about 1,000 words). Checked against: [ADR 0003](../adr/0003-payment-outside-transaction.md), [ADR 0005](../adr/0005-simulated-payments.md), `service/BookingService.java` (`confirm`), `store/BookingStore.java` (`beginPayment`), `core/SimulatedPayments.java`, `application.yml` (`pay-window: 30s`), tests `aDeclinedPaymentKeepsTheHoldSoTheBuyerCanRetry`, `aPaymentThatOutlastsTheHoldIsRefundedAndSellsNothing`, `confirmSellsTheSeatsAndIsIdempotent`.
Acronyms spelled out: API, SQL, ID (I D), HTTP.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Paying means calling another company, over the network. It may take two seconds, or twenty. And a card can be declined. How do you take money without losing seats, or losing money?

## Scene 2: Why not inside the transaction (80 s)
**On screen:** WRONG: begin transaction → lock seats → call payment provider (slow) → sell → commit. Everyone who wants those seats waits for the network.
**Narration:** The simple way is to lock the seats, call the payment provider, then sell, all in one transaction. But the locks are held during the network call. Every other buyer of those seats waits, and a slow provider slows the whole sale. So we do not do that.

## Scene 3: Three steps (150 s)
**On screen:** STEP 1 (short transaction): hold ACTIVE → PAYING; set seat expiry to at least now + 30 s. STEP 2 (no transaction): `charge(holdId:token, amount, token)`. STEP 3 (short transaction): lock the hold; if PAYING → seats SOLD, booking written, hold CONFIRMED.
**Narration:** The design splits payment into three steps. [pause] Step one, a short transaction. The hold is marked paying. The seats' end time is moved to at least thirty seconds from now, so they cannot be taken during the payment. Only one payment at a time is allowed for a hold. A second attempt gets four zero nine, payment in progress. [pause] Step two, no transaction. The payment is charged. The key sent with it is the hold and the token, so if the call is repeated, the provider charges only once. [pause] Step three, a short transaction. The hold is locked again. If it is still paying, the seats become sold, the booking is written, and the hold is confirmed.

## Scene 4: A declined card (60 s)
**On screen:** INPUT: token `pay_declined`. RESULT: `402 PAYMENT_DECLINED`; hold back to ACTIVE with the time left.
**Narration:** Here is the input. The token pay underscore declined. The answer is four zero two. The hold goes back to active. The buyer keeps the seats, for the time that remains, and can try another card.

## Scene 5: The lost race (110 s)
**On screen:** INPUT: the charge takes 45 s, longer than the 30 s protection. Meanwhile the sweeper marks the hold EXPIRED. Step 3 finds status ≠ PAYING → `410 HOLD_EXPIRED` → `refund(reference)`. RESULT: no seat sold, money returned.
**Narration:** Now a hard case. The input: the charge takes forty five seconds. That is longer than the protection of thirty. Meanwhile, the sweeper marks the hold expired, and the seats are free. Someone else may take them. [pause] When the charge returns, step three locks the hold and finds it is no longer paying. It sells nothing. It refunds the payment, and answers four ten. [pause] Here is the result. No seat is sold twice, and the money goes back. A test checks exactly this.

## Scene 6: Confirm twice (60 s)
**On screen:** `POST /confirm` again → `200` with the same booking (first was `201`). `bookings.hold_id` is UNIQUE.
**Narration:** A buyer may press the button twice, or a network may retry. The second confirm finds the hold already confirmed, and returns the first booking, with status two hundred. A unique rule on the booking's hold also makes a second booking impossible.

## Scene 7: What remains open (70 s)
**On screen:** crash between charge and sale → provider idempotency + reconciliation job (open). Gateway interface: `charge`, `refund`. Simulated: tokens starting `pay_`.
**Narration:** One gap is left, and it is stated. If a node crashes after the charge, and before the sale, the buyer has paid and has no booking. The retry with the same key would not charge twice, and a job that reconciles the provider's records with ours would repair it. That job is not built. [pause] Payments are simulated here. A real provider, and its notifications, are not connected. But the steps and the failure handling are shaped for one.

## Scene 8: Closing (15 s)
**Narration:** Never hold a lock across the network. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
