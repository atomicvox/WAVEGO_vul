"""Motion-direction table test for the browser control code.

`ugv_rpi/templates/control.js` is a plain browser script (no modules, DOM
at top level), so this test extracts the shipped `moveVector` function
source verbatim and executes it under Node with the speed globals the
page defines from state_table.yaml. That tests the REAL code that flies
the robot, without a DOM.

Covers the safety-relevant contract from commit 33037cd:
  - all 9 valid key combos map to the expected [left, right] heartbeat pair
  - the 7 invalid combos (e.g. forward+backward pressed together) return
    null so moveProcess leaves the previous heartbeat values untouched
"""

import pathlib
import shutil
import subprocess
import tempfile

import pytest

CONTROL_JS = pathlib.Path(__file__).resolve().parents[1] / "templates" / "control.js"

# The page sets these from state_table.yaml (ugv_rpi/voice .. args_config).
MAX_SPEED = 100
SLOW_SPEED = 40

# (forward, backward, left, right) -> expected [heartbeat_left, heartbeat_right]
VALID = {
    (0, 0, 0, 0): [0, 0],
    (1, 0, 0, 0): [MAX_SPEED, MAX_SPEED],
    (0, 1, 0, 0): [-MAX_SPEED, -MAX_SPEED],
    (0, 0, 1, 0): [-MAX_SPEED, MAX_SPEED],
    (0, 0, 0, 1): [MAX_SPEED, -MAX_SPEED],
    (1, 0, 1, 0): [SLOW_SPEED, MAX_SPEED],
    (1, 0, 0, 1): [MAX_SPEED, SLOW_SPEED],
    (0, 1, 1, 0): [-SLOW_SPEED, -MAX_SPEED],
    (0, 1, 0, 1): [-MAX_SPEED, -SLOW_SPEED],
}
INVALID = [
    (1, 1, 0, 0), (1, 1, 1, 0), (1, 1, 0, 1), (1, 1, 1, 1),
    (0, 1, 1, 1), (1, 0, 1, 1), (0, 0, 1, 1),
]


def js_valid_cases() -> str:
    """JS array literal: [[f,b,l,r,left,right], ...] (Python tuples would
    become comma-operator expressions in JavaScript)."""
    parts = [
        f"[{f},{b},{lv},{r},{w[0]},{w[1]}]"
        for (f, b, lv, r), w in VALID.items()
    ]
    return "[" + ",".join(parts) + "]"


def js_invalid_cases() -> str:
    parts = [f"[{f},{b},{lv},{r}]" for f, b, lv, r in INVALID]
    return "[" + ",".join(parts) + "]"


def extract_move_vector() -> str:
    src = CONTROL_JS.read_text(encoding="utf-8")
    start = src.index("function moveVector(")
    depth = 0
    for i in range(start, len(src)):
        if src[i] == "{":
            depth += 1
        elif src[i] == "}":
            depth -= 1
            if depth == 0:
                return src[start : i + 1]
    raise AssertionError("unbalanced braces extracting moveVector")


@pytest.mark.skipif(shutil.which("node") is None, reason="node not on PATH")
def test_move_vector_table_matches_expected_ladder():
    fn = extract_move_vector()
    harness = f"""
const max_speed = {MAX_SPEED};
const slow_speed = {SLOW_SPEED};
{fn}
let fails = 0;
const cases = {js_valid_cases()};
for (const [f, b, l, r, wantL, wantR] of cases) {{
    const got = moveVector(f, b, l, r);
    if (got === null || got[0] !== wantL || got[1] !== wantR) {{
        console.log(`FAIL valid ${{f}}${{b}}${{l}}${{r}}: got ${{got}} want [${{wantL}},${{wantR}}]`);
        fails++;
    }}
}}
const invalid = {js_invalid_cases()};
for (const [f, b, l, r] of invalid) {{
    const got = moveVector(f, b, l, r);
    if (got !== null) {{
        console.log(`FAIL invalid ${{f}}${{b}}${{l}}${{r}} should be null, got ${{got}}`);
        fails++;
    }}
}}
if (fails) process.exit(1);
console.log("moveVector: all cases OK");
"""
    with tempfile.NamedTemporaryFile(
        "w", suffix=".mjs", delete=False, encoding="utf-8"
    ) as f:
        f.write(harness)
        path = f.name
    try:
        proc = subprocess.run(
            ["node", path], capture_output=True, text=True, timeout=30
        )
    finally:
        pathlib.Path(path).unlink(missing_ok=True)
    assert proc.returncode == 0, f"node reported failures:\n{proc.stdout}\n{proc.stderr}"
    assert "all cases OK" in proc.stdout
