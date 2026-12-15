"""Scene helpers shared by every e-commerce video, so each video's scenes.py holds only its own teaching content.

Spoken-text rules (VIDEO-PLAN.md section 4, the security repo's video teaching standard): acronyms are spoken with
spaces ("A P I"), "ID" is spoken "I D", numbers read aloud are words, pauses are [[slnc N]], the credit is in the
third person and the closing never names the next video.
"""

import json
import textwrap
from pathlib import Path

CODE_WIDTH = 72

CAPTURES = Path(__file__).resolve().parent / "captures"
AUTHOR = "Jayasekhar Konduru"

# short: (long form, how it is spoken)
ACRONYMS = {
    "API": ("Application Programming Interface", "A P I"),
    "HTTP": ("HyperText Transfer Protocol", "H T T P"),
    "HTTPS": ("HyperText Transfer Protocol Secure", "H T T P S"),
    "TLS": ("Transport Layer Security", "T L S"),
    "JWT": ("JSON Web Token", "J W T"),
    "JSON": ("JavaScript Object Notation", "jason"),
    "WAF": ("Web Application Firewall", "W A F"),
    "ID": ("identifier", "I D"),
    "SKU": ("Stock Keeping Unit: one sellable product variant", "S K U"),
    "SQL": ("Structured Query Language", "S Q L"),
    "PKCE": ("Proof Key for Code Exchange", "pixie"),
    "OIDC": ("OpenID Connect", "O I D C"),
    "BFF": ("Backend For Frontend", "B F F"),
    "SSR": ("Server-Side Rendering", "S S R"),
    "DLQ": ("Dead-Letter Queue", "D L Q"),
    "SLO": ("Service Level Objective", "S L O"),
    "SLI": ("Service Level Indicator", "S L I"),
    "p99": ("99th percentile: 99 of 100 requests are faster", "P ninety nine"),
    "ms": ("milliseconds", "milliseconds"),
    "TTL": ("Time To Live", "T T L"),
    "EUR": ("euro", "euro"),
    "ADR": ("Architecture Decision Record", "A D R"),
    "JDBC": ("Java Database Connectivity", "J D B C"),
    "ORM": ("Object-Relational Mapper", "O R M"),
    "URL": ("Uniform Resource Locator: a web address", "U R L"),
    "ETag": ("Entity Tag: a version label on an answer", "E tag"),
    "S3": ("Simple Storage Service: the object storage API", "S three"),
    "OWASP": ("Open Worldwide Application Security Project", "O WASP"),
    "CRS": ("Core Rule Set", "C R S"),
    "RAM": ("Random-Access Memory", "ram"),
    "LWT": ("Lightweight Transaction", "L W T"),
    "AMQP": ("Advanced Message Queuing Protocol", "A M Q P"),
    "CPU": ("Central Processing Unit", "C P U"),
    "SBOM": ("Software Bill Of Materials", "S BOM"),
    "SLA": ("Service Level Agreement", "S L A"),
    "SMTP": ("Simple Mail Transfer Protocol", "S M T P"),
    "CQL": ("Cassandra Query Language", "C Q L"),
}


def poster(title, opening, headline, tagline, before, after, sub=None):
    """Opening scene: the hook, then the third-person credit."""
    narration = ("Hello, and welcome. [[slnc 400]] %s [[slnc 300]] This video is presented by %s. [[slnc 600]] %s"
                 % (sub or "", AUTHOR, opening)).replace("  ", " ")
    return dict(key="01-poster", kind="poster", title=title, body=None, narration=narration), dict(
        headline=headline, taglines=[(tagline, "gold")],
        before=dict(code=before[0], note=before[1], tag="BEFORE"), after=dict(code=after[0], note=after[1], tag="AFTER"))


def acronyms(key, *shorts):
    lines, said = [], []
    for s in shorts:
        long, spoken = ACRONYMS[s]
        lines.append("%s: %s" % (s, long))
        said.append("%s is %s." % (spoken.capitalize() if spoken[0].islower() else spoken, long.split(":")[0]))
    return dict(key=key, kind="bullets", title="What the Letters Stand For", body=lines,
                narration="What the letters stand for. [[slnc 400]] " + " [[slnc 300]] ".join(said))


def bullets(key, title, body, narration):
    return dict(key=key, kind="bullets", title=title, body=body, narration=narration)


def step(key, title, number, narration):
    """A walkthrough step drawn from design/walkthrough/walkthrough.json (see walkthrough_figures.py)."""
    return dict(key=key, kind="figure", title=title, body="step_%d" % number, narration=narration)


def console(key, title, body, narration):
    return dict(key=key, kind="console", title=title, body=body, narration=narration)


def outro(remember, try_this, body):
    return dict(key="99-outro", kind="outro", title="Thanks for Watching", body=body,
                narration=("%s [[slnc 500]] The source code, diagrams and animated walkthroughs are in the repository. "
                           "[[slnc 400]] Try this: %s [[slnc 500]] If you found this useful, a like really helps. "
                           "[[slnc 300]] Kindly subscribe to the channel. [[slnc 400]] Thanks for watching!")
                % (remember, try_this))


def video(footer, poster_cfg, highlight=None):
    return dict(footer=footer + "  ·  E-commerce Platform  ·  System Design", tagline="SYSTEM DESIGN  -  E-COMMERCE",
                poster=poster_cfg, highlight=highlight or dict(
                    console_green=["THE REQUEST", "THE ANSWER: 2", "ADMITTED", "BEFORE"],
                    console_rose=["THE ANSWER: 4", "THE ANSWER: 5", "REFUSED"],
                    console_amber=["AFTERWARDS", "WHY", "THE SAME", "STOCK", "AFTER"]))


SERVICES = Path(__file__).resolve().parents[2] / "services"


def code(key, title, source, first, last, narration, comment=None, must_contain=None):
    """Real code: lines first..last of services/<source>, cut from the file, never retyped.

    must_contain guards the range: if the file changes and the lines move, the build fails instead of showing the
    wrong lines.
    """
    lines = (SERVICES / source).read_text(encoding="utf-8").splitlines()[first - 1:last]
    text = "\n".join(lines)
    if must_contain and must_contain not in text:
        raise SystemExit("code slide %s: %r is no longer in %s lines %d-%d" % (key, must_contain, source, first, last))
    indent = min(len(ln) - len(ln.lstrip()) for ln in lines if ln.strip())
    # Deep indents (a text block inside a call) are capped at 8 spaces so the code stays large; only whitespace changes.
    body = []
    for ln in lines:
        ln = ln[indent:]
        lead = len(ln) - len(ln.lstrip())
        ln = " " * min(lead, 8) + ln.lstrip()
        # Long lines wrap at spaces (never inside a word) with a deeper indent, so text stays readable on a slide.
        lead = len(ln) - len(ln.lstrip())
        body += textwrap.wrap(ln, width=CODE_WIDTH, subsequent_indent=" " * (lead + 6), break_long_words=False,
                              break_on_hyphens=False, drop_whitespace=True) or [ln]
    if comment:
        body.insert(0, "// " + comment)
    return dict(key=key, kind="code", title=title, body="\n".join(body), narration=narration)


def capture(name):
    return (CAPTURES / name).read_text(encoding="utf-8")


def capture_json(name):
    text = capture(name)
    return json.loads(text.split("\nHTTP ")[0]) if "\nHTTP " in text else json.loads(text)


def checkout_opening(first_key=5):
    """Steps 1 to 3 shared by every checkout scenario: the click, the gateway, the PENDING order and the snapshot."""
    k = first_key
    return [
        step("%02d-step-1" % k, "Step 1: Ada Presses Place Order", 1,
             "Step one. [[slnc 300]] Ada presses Place order. [[slnc 300]] The storefront adds the idempotency key it "
             "created when the checkout page opened, and her access token from its own session store. [[slnc 300]] The "
             "browser never sees the token."),
        step("%02d-step-2" % (k + 1), "Step 2: The Gateway Checks", 2,
             "Step two. [[slnc 300]] The gateway checks the token's signature, issuer and audience, applies Ada's "
             "checkout limit, and routes the call to the order service."),
        step("%02d-step-3" % (k + 2), "Step 3: A PENDING Order and a Snapshot", 3,
             "Step three. [[slnc 300]] The order service stores the key and a pending order in one transaction, then asks "
             "the cart service for a snapshot of the cart with current prices. [[slnc 300]] So far, everything is as in a "
             "checkout that succeeds."),
    ]


SAGA = "order-service/src/main/java/com/jkbootup/ecommerce/order/application/CheckoutSaga.java"


def mapfig(key, title, name, narration):
    """The system map drawn from MAPS[name] in the video's figures.py (see walkthrough_figures.map_figures)."""
    return dict(key=key, kind="figure", title=title, body="map_" + name, narration=narration)


