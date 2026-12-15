"""A2 · Add to cart. Sources: walkthrough scenario `cart`, CartService, real guest cart and merge captured from the stack."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, capture, capture_json, code, console, outro, poster, step, video  # noqa: E402

CART = "cart-service/src/main/java/com/jkbootup/ecommerce/cart/"
guest = capture_json("cart-guest.json")
merged = capture_json("cart-merge.json")
after = capture_json("cart-guest-after.json")

_poster, _cfg = poster(
    "Add to Cart",
    "Ada is not signed in, and she does not have to be. [[slnc 300]] She can fill a cart as a guest, and keep it when she "
    "signs in. [[slnc 400]] Meanwhile the cart must always show today's price, not the price from last week.",
    [("ADD TO", "text"), ("CART", "accent")], "Guest cart, prices from catalog, merge at sign-in",
    ("price stored in the cart", "last week's price at checkout"), ("price read from catalog", "the cart is always current"),
    sub="This video shows how a cart is kept, priced and merged.")

SCENES = [
    _poster,
    bullets("02-scenario", "The Scenario",
            ["Ada, not signed in, adds 2 x TRAIL-RUNNER-42.", "Then she signs in.", "", "Her guest cart must become her cart,",
             "at the current price, with nothing lost."],
            "Here is the scenario. [[slnc 400]] Ada is not signed in, and adds two pairs of the trail runner. [[slnc 300]] Then "
            "she signs in. [[slnc 400]] Her guest cart must become her account's cart, at the current price, with nothing lost."),
    bullets("03-words", "The Words",
            ["Guest ID: a random ID in a cookie, standing in for an account", "Merge: guest lines added to the account's cart",
             "Snapshot: the cart priced at one moment", "Pricing pending: prices unknown for now"],
            "The words. [[slnc 400]] A guest I D is a random I D kept in a cookie, standing in for an account. [[slnc 400]] To "
            "merge is to add the guest's lines to the account's cart. [[slnc 400]] A snapshot is the cart priced at one moment. "
            "[[slnc 400]] And pricing pending means the prices cannot be known right now."),
    acronyms("04-acronyms", "API", "SKU", "ID", "PKCE", "TTL"),
    step("05-step-1", "Step 1: A Random Guest ID", 1,
         "Step one. [[slnc 300]] Ada is not signed in. [[slnc 300]] The storefront gives her a random guest cookie, and sends "
         "it to the A P I as a guest I D header."),
    step("06-step-2", "Step 2: Admission, Then Redis", 2,
         "Step two. [[slnc 300]] The gateway checks the per product admission limit, the flash sale guard. [[slnc 300]] Then "
         "the cart service writes the line to the guest's cart in Redis, a hash keyed by the guest I D, with an expiry."),
    step("07-step-3", "Step 3: Current Prices From Catalog", 3,
         "Step three. [[slnc 300]] The cart stores quantities, not prices. [[slnc 300]] To show the cart, the cart service "
         "fetches current prices from the catalog for any S K U it has not looked up in the last thirty seconds. "
         "[[slnc 400]] If the catalog is down, the cart still opens, marked pricing pending, and checkout waits."),
    console("08-real-guest", "Ada's Guest Cart, Captured",
            "THE REQUEST\n  PUT /api/v1/cart/items/TRAIL-RUNNER-42\n  X-Guest-Id: %s\n  {\"quantity\": 2}\n"
            "THE ANSWER: 200 OK\n  owner    %s\n  line     %s x %d at %s %s\n  total    %s %s, pricing %s" % (
                guest["owner"][2:], guest["owner"], guest["lines"][0]["sku"], guest["lines"][0]["quantity"],
                guest["lines"][0]["unitPrice"]["amount"], guest["lines"][0]["unitPrice"]["currency"],
                guest["total"]["amount"], guest["total"]["currency"], guest["pricing"]),
            "The real guest cart. [[slnc 300]] The owner starts with g, for guest. [[slnc 300]] Two pairs at eighty nine euro "
            "ninety, one hundred seventy nine euro eighty in total, and the pricing is current."),
    step("09-step-4", "Step 4: Sign In, Then Merge", 4,
         "Step four. [[slnc 300]] Ada signs in through Keycloak, with the authorisation code and pixie. [[slnc 300]] The "
         "storefront starts a fresh session, merges the guest cart into her account's cart, and clears the guest cookie."),
    code("10-code-merge", "CartService.merge", CART + "application/CartService.java", 46, 57,
         "Here is the merge. [[slnc 300]] Load both carts. [[slnc 300]] If the guest cart has lines, add them to the "
         "account's cart, save it, and delete the guest cart. [[slnc 300]] Then price the result, so the answer shows "
         "current prices.", must_contain="mergeFrom"),
    console("11-real-merge", "The Merge, Captured",
            "THE REQUEST\n  POST /api/v1/cart/merge   (Ada's token)\n  {\"guestId\": \"%s\"}\n"
            "THE ANSWER: 200 OK\n  owner    %s\n  line     %s x %d, total %s %s\n"
            "AFTERWARDS, THE GUEST CART\n  lines    %d" % (
                guest["owner"][2:], merged["owner"], merged["lines"][0]["sku"], merged["lines"][0]["quantity"],
                merged["total"]["amount"], merged["total"]["currency"], len(after["lines"])),
            "And the merge, for real. [[slnc 300]] The owner now starts with c, for customer: Ada's account. [[slnc 300]] The "
            "two pairs moved over. [[slnc 300]] And the guest cart is empty afterwards."),
    bullets("12-remember", "What Keeps the Cart Honest",
            ["Guests get a cart without an account", "The cart keeps quantities; prices come from catalog",
             "Prices cached 30 s; catalog down: pricing pending", "Sign-in merges, then deletes the guest cart"],
            "What keeps the cart honest? [[slnc 400]] Guests get a cart without an account. [[slnc 300]] The cart keeps "
            "quantities, and prices come from the catalog. [[slnc 300]] If the catalog is down, the cart says so instead of "
            "guessing. [[slnc 300]] And signing in merges the guest cart, then deletes it."),
    outro("That is adding to a cart. [[slnc 400]] Remember this. [[slnc 300]] Store what the customer chose, not what it "
          "cost; read the price when it matters.",
          "fill a cart as a guest, change the product's price as staff, and open the cart again.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Change a price; watch the cart follow."]),
]

VIDEO = video("Add to Cart", _cfg)
