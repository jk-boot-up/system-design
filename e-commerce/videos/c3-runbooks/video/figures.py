"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"outbox": dict(active=["ord", "pg"], bad=["kafka"], packets=[dict(**{"from": "ord", "to": "pg", "label": "outbox rows wait", "kind": "req"}), dict(**{"from": "ord", "to": "kafka", "label": "relay backs off to 30 s", "kind": "error"})], dim=["cart", "notif", "ana", "reco"])}

__getattr__ = map_figures(MAPS)
