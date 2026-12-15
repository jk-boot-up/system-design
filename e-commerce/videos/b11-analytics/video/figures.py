"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"place": dict(active=["ana", "kafka"], packets=[dict(**{"from": "kafka", "to": "ana", "label": "order.events", "kind": "event"})], badges=[dict(node="ana", text="ClickHouse", tone="warn")], dim=["gw", "ord"])}

__getattr__ = map_figures(MAPS)
