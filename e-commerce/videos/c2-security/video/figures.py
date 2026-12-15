"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"bounds": dict(active=["edge", "gw", "ord", "pay", "psp"], packets=[dict(**{"from": "cust", "to": "edge", "label": "B1 TLS + WAF", "kind": "req"}), dict(**{"from": "edge", "to": "gw", "label": "B3 bearer token", "kind": "req"}), dict(**{"from": "gw", "to": "ord", "label": "B4 validate again", "kind": "req"}), dict(**{"from": "ord", "to": "pay", "label": "B5 service token", "kind": "req"}), dict(**{"from": "pay", "to": "psp", "label": "B7 allow-listed egress", "kind": "req"})])}

__getattr__ = map_figures(MAPS)
