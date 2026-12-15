"""Pictures of this video: the steps of one walkthrough scenario, drawn from design/walkthrough/walkthrough.json."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "common"))
from walkthrough_figures import scenario_figures  # noqa: E402

__getattr__ = scenario_figures("SCENARIO")
