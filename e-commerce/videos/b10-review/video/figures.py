"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"place": dict(active=["rev", "kafka"], packets=[dict(**{"from": "gw", "to": "rev", "label": "POST review", "kind": "req"}), dict(**{"from": "kafka", "to": "rev", "label": "OrderConfirmed", "kind": "event"}), dict(**{"from": "rev", "to": "kafka", "label": "ReviewPosted", "kind": "event"})], badges=[dict(node="rev", text="Cassandra", tone="warn")])}

__getattr__ = map_figures(MAPS)
