"""C2 · Security and the supply chain. Source: design/12-security-design.md and deploy/k8s."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from kit import acronyms, bullets, code, console, mapfig, outro, poster, video  # noqa: E402

_poster, _cfg = poster(
    "Security and the Supply Chain",
    "Security in this platform is not one wall. [[slnc 300]] It is a series of trust boundaries, each with its own check, and a build "
    "pipeline that proves every running image came from the real source.",
    [("SECURITY", "text"), ("SUPPLY CHAIN", "accent")], "Trust boundaries, service identity, signed images",
    ("trusted inside the network", "one breach reaches everything"), ("every boundary checks", "a mistake is not a hole"),
    sub="This video shows how the platform is secured, from the browser to the build.")

SCENES = [
    _poster,
    mapfig("02-bounds", "The Boundaries a Checkout Crosses", "bounds",
           "Here are the boundaries a checkout crosses. [[slnc 300]] The internet to the edge: T L S, the firewall, rate "
           "limits. [[slnc 300]] The edge to the gateway: a bearer token, checked. [[slnc 300]] The gateway to a service: the "
           "token is checked again, with ownership. [[slnc 300]] Service to service: the caller's own service token. "
           "[[slnc 300]] And out to the payment provider, through an allow listed egress. [[slnc 300]] Card data never enters "
           "the platform."),
    acronyms("03-acronyms", "JWT", "SBOM", "WAF", "TLS"),
    bullets("04-identity", "Who Is Calling?",
            ["The browser never holds a token: a sealed session cookie", "Access tokens live 5 minutes; refresh tokens rotate",
             "Services: client-credentials tokens, 15 minutes", "Audience must name the callee; azp an allowed caller",
             "Roles come only from Keycloak, never from the request"],
            "Who is calling? [[slnc 400]] The browser never holds a token: the storefront keeps it, behind a sealed session "
            "cookie. [[slnc 300]] Access tokens live five minutes. [[slnc 300]] Services call each other with their own "
            "tokens, and the callee checks that the token was issued for it, by a caller it allows. [[slnc 400]] And roles "
            "come only from Keycloak: nothing in a request body or header can grant one."),
    bullets("05-data", "Protecting Data",
            ["Card numbers: never in the platform (PCI DSS SAQ A)", "One database and one user per service",
             "Volumes encrypted with a customer-managed key", "WAL archive + nightly encrypted backups, 30 days",
             "Traces and logs carry request IDs, not personal data"],
            "Protecting data. [[slnc 400]] Card numbers never enter the platform; the provider tokenises them in the browser. "
            "[[slnc 300]] Each service has its own database and user. [[slnc 300]] Every store's disks are encrypted, and a "
            "store cannot come up on unencrypted disks by mistake. [[slnc 300]] Order and payment databases can be restored "
            "to any moment of the last thirty days."),
    bullets("06-supply", "The Supply Chain",
            ["Pinned versions everywhere", "Every image: an SBOM (Syft), scanned (Trivy)",
             "On main: signed with Sigstore keyless signing", "SBOM attached as a signed attestation; SLSA provenance",
             "Renovate: weekly updates, 14 days old, security fixes at once"],
            "The supply chain. [[slnc 400]] Every version is pinned. [[slnc 300]] Every image gets a software bill of "
            "materials and a vulnerability scan; a fixable critical vulnerability fails the build. [[slnc 300]] On main, the "
            "image is signed with keyless signing: the certificate names the workflow and the commit. [[slnc 300]] And "
            "dependency updates arrive weekly, reviewed, with security fixes at once."),
    code("07-code-kyverno", "Kyverno: Only Signed Images Run", "../deploy/k8s/components/signed-images/policy.yaml", 20, 31,
         "And here is where it is enforced. [[slnc 300]] In staging and production, Kyverno admits a pod only if its image "
         "was signed by that exact workflow, on main. [[slnc 300]] It also requires the signed bill of materials. "
         "[[slnc 400]] And it replaces the tag with the verified digest, so pushing a new image under the same tag cannot "
         "change what runs.", must_contain="mutateDigest: true"),
    bullets("08-gaps", "Gaps, Written Down",
            ["Pod-to-pod traffic is plain HTTP: a token could be replayed within 15 min",
             "Plan: a mesh with mTLS", "Careful bots are only rate-limited", "Plan: bot scoring at a CDN"],
            "And the gaps, written down rather than hidden. [[slnc 400]] Calls between pods carry service tokens, but travel as "
            "plain H T T P; someone able to read pod traffic could replay a token within its fifteen minutes. The plan is a "
            "mesh with mutual T L S. [[slnc 300]] And a careful bot that behaves like a browser is only rate limited."),
    outro("That is security. [[slnc 400]] Remember this. [[slnc 300]] Check at every boundary, never trust a network for "
          "identity, and be able to prove where every running image came from.",
          "call an internal endpoint with a customer's token, and read the answer.",
          ["Source, diagrams and animated walkthroughs", "are in the repository.", "Call /internal with the wrong token."]),
]

VIDEO = video("Security and the Supply Chain", _cfg)
