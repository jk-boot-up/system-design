"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"place": dict(active=["notif", "redis"], packets=[dict(**{"from": "kafka", "to": "notif", "label": "OrderConfirmed, OrderCancelled", "kind": "event"}), dict(**{"from": "notif", "to": "redis", "label": "sent log + claim", "kind": "req"})], badges=[dict(node="notif", text="RabbitMQ", tone="warn")])}

__getattr__ = map_figures(MAPS)
