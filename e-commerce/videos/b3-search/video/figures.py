"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"place": dict(active=["srch", "os", "kafka"], packets=[dict(**{"from": "gw", "to": "srch", "label": "GET /search", "kind": "req"}), dict(**{"from": "srch", "to": "os", "label": "query / upsert", "kind": "req"}), dict(**{"from": "kafka", "to": "srch", "label": "catalog + inventory events", "kind": "event"})], dim=["cat", "inv"])}

__getattr__ = map_figures(MAPS)
