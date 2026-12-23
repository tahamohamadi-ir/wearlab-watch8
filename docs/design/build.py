"""prototype.src.html + output of the real analysis on simulated weeks -> prototype.html (single file).   usage: python docs/design/build.py"""
import json
import sys
from pathlib import Path

here = Path(__file__).parent
sys.path.insert(0, str(here.parents[1] / "analysis"))
from wearlab.simulate import analyse, simulate  # noqa: E402

data = json.dumps(analyse(simulate()), separators=(",", ":"), default=float)
src = (here / "prototype.src.html").read_text(encoding="utf-8")
(here / "prototype.html").write_text(src.replace("/*SIM*/null", data), encoding="utf-8", newline="\n")
