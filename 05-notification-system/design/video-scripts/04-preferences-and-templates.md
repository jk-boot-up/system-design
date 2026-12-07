# 4. Preferences, quiet hours and templates

Length: about 6 minutes (about 780 words). Checked against: `api/NotificationService.java` (suppression reasons, CRITICAL bypass), `core/QuietHours.java`, `core/TemplateRenderer.java`, [09 API](../09-api-catalogue.md), `application.yml` (`rate-per-user-per-hour: 20`).
Acronyms spelled out: HTML, API, DST (daylight saving time), UTC.

## Scene 1: Opening (15 s)
**Narration:** This video is presented by Jayasekhar Konduru. Sending a message is easy. Deciding not to send it is the part users notice. Here are the rules that decide.

## Scene 2: The user's preferences (60 s)
**On screen:** `PUT /api/v1/users/u-42/preferences`: email, phone, push token, per-channel switches, quiet start `22:00`, quiet end `07:00`, time zone `Europe/Oslo`, `optedOut: ["marketing_weekly"]`.
**Narration:** Each user has preferences. An address for each channel, a switch for each channel, a quiet hours window with a time zone, and a list of templates they opted out of.

## Scene 3: The decision, in order (100 s)
**On screen:** checklist applied per channel, in order: channel disabled → `CHANNEL_DISABLED`; no address → `NO_ADDRESS`; opted out of this template → `OPTED_OUT`; more than 20 in the last hour → `RATE_LIMITED`; else PENDING. Stored as status SUPPRESSED with the reason.
**Narration:** For each channel, the service checks in order. Is the channel switched off? Is there no address? Did the user opt out of this template? Have twenty messages already gone to this user on this channel in the last hour? The first that applies decides, and the delivery is stored as suppressed, with the reason. [pause] Suppressed deliveries are kept, so a support person can answer why a message never arrived.

## Scene 4: Critical messages (60 s)
**On screen:** `priority: CRITICAL` skips opt-out, rate limit and quiet hours; still needs an address and an enabled channel; claimed first.
**Narration:** One priority is special. A critical message, like a security code, skips the opt out, the hourly limit, and quiet hours. It still needs an address, and an enabled channel. And the dispatcher claims critical messages first.

## Scene 5: Quiet hours (100 s)
**On screen:** INPUT: window 22:00 to 07:00 in `Europe/Oslo`; message accepted at 23:30 local. RESULT: `next_attempt_at` = 07:00 local the next morning; the delivery is PENDING until then. Note: window may cross midnight; start equal to end means no window; DST-safe.
**Narration:** Here is the input. A quiet window from ten at night to seven in the morning, in Oslo. A normal message arrives at eleven thirty at night. [pause] Here is the result. The delivery is not suppressed. It waits, with its next attempt time set to seven the next morning in the user's own time zone. The same column used for retries holds it. [pause] The window can cross midnight. And the end is computed in the user's zone, so a daylight saving change cannot make it wrong. A test checks that.

## Scene 6: Templates (80 s)
**On screen:** INPUT: `Your order {{orderId}} shipped, {{name}}` with params `orderId=1001`, `name=<b>Ann</b>`. RESULT email: `Your order 1001 shipped, &lt;b&gt;Ann&lt;/b&gt;`; SMS: `Your order 1001 shipped, <b>Ann</b>`. Missing param → `400 MISSING_PARAM`, nothing stored.
**Narration:** A template has placeholders in double braces. Here is the input, a name that contains H T M L. [pause] For an email, which is H T M L, the value is escaped, so the tags show as text and cannot change the page. For text messages and push, the value is left as it is. [pause] A missing parameter is an error, never an empty gap. The request gets a four hundred, and nothing is stored.

## Scene 7: Closing (15 s)
**Narration:** Decide per channel, keep the reason, and wait when asked to be quiet. [pause] This video was presented by Jayasekhar Konduru. If it helped, please like and subscribe.
