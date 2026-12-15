"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"place": dict(active=["cart", "redis"], packets=[dict(**{"from": "gw", "to": "cart", "label": "cart API", "kind": "req"}), dict(**{"from": "cart", "to": "redis", "label": "HSET + EXPIRE", "kind": "req"}), dict(**{"from": "cart", "to": "cat", "label": "prices", "kind": "req"}), dict(**{"from": "ord", "to": "cart", "label": "snapshot", "kind": "req"}), dict(**{"from": "kafka", "to": "cart", "label": "OrderConfirmed", "kind": "event"})])}

__getattr__ = map_figures(MAPS)
