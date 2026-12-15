"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"place": dict(active=["ord", "pg", "kafka"], packets=[dict(**{"from": "gw", "to": "ord", "label": "POST /orders", "kind": "req"}), dict(**{"from": "ord", "to": "cart", "label": "snapshot", "kind": "req"}), dict(**{"from": "ord", "to": "inv", "label": "reserve", "kind": "req"}), dict(**{"from": "ord", "to": "pay", "label": "authorise", "kind": "req"}), dict(**{"from": "ord", "to": "kafka", "label": "order.events", "kind": "event"})])}

__getattr__ = map_figures(MAPS)
