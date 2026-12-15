"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"place": dict(active=["cat", "pg", "redis", "kafka"], packets=[dict(**{"from": "gw", "to": "cat", "label": "products", "kind": "req"}), dict(**{"from": "cat", "to": "redis", "label": "cache-aside", "kind": "req"}), dict(**{"from": "cat", "to": "pg", "label": "products + outbox", "kind": "req"}), dict(**{"from": "cat", "to": "kafka", "label": "catalog.events", "kind": "event"}), dict(**{"from": "cart", "to": "cat", "label": "prices", "kind": "req"})])}

__getattr__ = map_figures(MAPS)
