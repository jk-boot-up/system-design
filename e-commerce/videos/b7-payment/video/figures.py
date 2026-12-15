"""Pictures of this service video: the system map with this service, its calls and its events (see MAPS below)."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import map_figures  # noqa: E402

MAPS = {"place": dict(active=["pay", "psp", "pg"], packets=[dict(**{"from": "ord", "to": "pay", "label": "authorise / capture / void", "kind": "req"}), dict(**{"from": "pay", "to": "psp", "label": "key = order id", "kind": "req"}), dict(**{"from": "pay", "to": "pg", "label": "payments + attempts", "kind": "req"})])}

__getattr__ = map_figures(MAPS)
