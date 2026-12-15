"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"place": dict(active=["inv", "pg", "kafka"], packets=[dict(**{"from": "ord", "to": "inv", "label": "reserve / commit / release", "kind": "req"}), dict(**{"from": "inv", "to": "pg", "label": "conditional update", "kind": "req"}), dict(**{"from": "inv", "to": "kafka", "label": "inventory.events", "kind": "event"})])}

__getattr__ = map_figures(MAPS)
