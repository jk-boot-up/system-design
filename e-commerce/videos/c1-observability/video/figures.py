"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"trace": dict(active=["gw", "ord", "cart", "inv", "pay", "kafka"], packets=[dict(**{"from": "gw", "to": "ord", "label": "traceparent", "kind": "req"}), dict(**{"from": "ord", "to": "inv", "label": "same trace", "kind": "req"}), dict(**{"from": "ord", "to": "pay", "label": "same trace", "kind": "req"}), dict(**{"from": "ord", "to": "kafka", "label": "outbox row keeps traceparent", "kind": "event"}), dict(**{"from": "kafka", "to": "cart", "label": "same trace", "kind": "event"})], badges=[dict(node="ord", text="one trace ID", tone="ok")])}

__getattr__ = map_figures(MAPS)
