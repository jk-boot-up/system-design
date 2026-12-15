"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"place": dict(active=["reco", "redis"], packets=[dict(**{"from": "kafka", "to": "reco", "label": "OrderConfirmed", "kind": "event"}), dict(**{"from": "reco", "to": "redis", "label": "one Lua script", "kind": "req"}), dict(**{"from": "gw", "to": "reco", "label": "GET also-bought", "kind": "req"})])}

__getattr__ = map_figures(MAPS)
