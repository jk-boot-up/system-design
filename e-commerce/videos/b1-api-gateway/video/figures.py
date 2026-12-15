"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"place": dict(active=["edge", "gw"], packets=[dict(**{"from": "cust", "to": "edge", "label": "HTTPS", "kind": "req"}), dict(**{"from": "edge", "to": "gw", "label": "/api/v1/...", "kind": "req"}), dict(**{"from": "gw", "to": "cat", "label": "route", "kind": "req"}), dict(**{"from": "gw", "to": "ord", "label": "route", "kind": "req"}), dict(**{"from": "gw", "to": "redis", "label": "token buckets", "kind": "req"})], badges=[dict(node="edge", text="WAF", tone="warn")])}

__getattr__ = map_figures(MAPS)
