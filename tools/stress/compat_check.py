"""Functional checks for the Overweight Farming and Macaw's Roofs compat. Server only (RCON). Needs
both mods in run-stress/server/mods and the stress server running.

    python tools/stress/compat_check.py                # roofs, audit, giants
    python tools/stress/compat_check.py giants         # any of them

Builds in a strip from x = 14000. Results: run-stress/results/F6-compat/checks.json.
The straw hat needs a player wearing it, so it is not covered here.
"""
import json
import re
import sys
import time

from harness import Session, log, out_dir
from scenarios import force, release, biome, status, wait_for, Y

C_X = 14000
RUN = int(time.time()) % 100000
OUT = out_dir("F6-compat") / "checks.json"
CHECKS = []
ATTIC = "mcwroofs:oak_attic_roof"


def check(name, ok, detail=""):
    CHECKS.append({"check": name, "ok": bool(ok), "detail": detail})
    log(f"  [{'PASS' if ok else 'FAIL'}] {name} {detail}")
    OUT.write_text(json.dumps(CHECKS, indent=1), encoding="utf-8")


def entry(s, label):
    st = status(s, label)
    return st[0] if st else {}


def clear(s, x1, y1, z1, x2, y2, z2):
    s.c(f"kill @e[type=crop_climates:hygrometer,x={x1},y={y1},z={z1},dx={x2 - x1},dy={y2 - y1},dz={z2 - z1}]", quiet=True)
    s.c(f"ccstress build clear {x1} {y1} {z1} {x2} {y2} {z2}", quiet=True)
    s.c(f"kill @e[type=item,x={x1},y={y1},z={z1},dx={x2 - x1},dy={y2 - y1},dz={z2 - z1}]", quiet=True)


# ---------------------------------------------------------------- roofs

def roofs(s):
    """An attic roof set into a greenhouse wall: closed it must seal, open it must leak."""
    x = C_X
    label = f"attic{RUN}"
    clear(s, x - 2, Y - 1, -2, x + 12, Y + 9, 12)
    s.c(f"ccstress build greenhouse {label} {x} {Y} 0 7 7 5 empty 0")
    ok, t = wait_for(s, lambda: entry(s, label).get("status") == "GREENHOUSE", 30, 0.5)
    base = entry(s, label)
    check("roofs: the glass test room is a greenhouse", ok, json.dumps(base))
    # The far wall (x + 8), mid-height, away from the hygrometer at x + 1.
    spot = f"{x + 8} {Y + 2} 4"
    for facing in ("east", "west", "north", "south"):
        s.c(f"setblock {spot} {ATTIC}[facing={facing},open=false]")
        time.sleep(4)
        ok, t = wait_for(s, lambda: entry(s, label).get("status") == "GREENHOUSE", 20, 0.5)
        check(f"roofs: closed attic roof facing {facing} seals the room", ok, json.dumps(entry(s, label)))
        s.c(f"setblock {spot} {ATTIC}[facing={facing},open=true]")
        ok, t = wait_for(s, lambda: entry(s, label).get("status") != "GREENHOUSE", 20, 0.5)
        check(f"roofs: opening it lets the air out", ok, f"after {t:.1f}s: {entry(s, label).get('status')}")
        s.c(f"setblock {spot} {ATTIC}[facing={facing},open=false]")
        ok, t = wait_for(s, lambda: entry(s, label).get("status") == "GREENHOUSE", 30, 0.5)
        check(f"roofs: closing it again re-seals", ok, f"after {t:.1f}s")
    # Control: a plain hole leaks, so the room really is tested through that cell.
    s.c(f"setblock {spot} air")
    ok, t = wait_for(s, lambda: entry(s, label).get("status") != "GREENHOUSE", 20, 0.5)
    check("roofs: control - an air hole in the same spot leaks", ok)
    s.c(f"setblock {spot} glass", quiet=True)


# ---------------------------------------------------------------- audit

def audit(s):
    out = s.c("cropclimates audit")
    check("audit: no overweight_farming blocks listed", "overweight_farming" not in out, out.strip()[:400])


# ---------------------------------------------------------------- giants

def count_giants(s, x1, z1, x2, z2):
    """Giant carrots in the field, counted by a non-destructive clone-style test per block type."""
    reply = s.c(f"fill {x1} {Y} {z1} {x2} {Y + 3} {z2} overweight_farming:overweight_carrot_block "
                f"replace overweight_farming:overweight_carrot_block", quiet=True)
    m = re.search(r"filled (\d+) block", reply)
    return int(m.group(1)) if m else 0


def field(s, label, x, b, seconds, w=100, d=100):
    force(s, x - 16, -16, x + w + 16, d + 16)
    time.sleep(5)
    clear(s, x - 1, Y - 1, -1, x + w + 1, Y + 4, d + 1)
    biome(s, x - 8, -8, x + w + 8, d + 8, "minecraft:" + b)
    s.c(f"ccstress build field {label} {x} {Y} 0 {w} {d} carrots 3 1")
    time.sleep(3)
    explain = s.c(f"cropclimates explain {x + 2} {Y} 2", quiet=True)
    s.c("gamerule randomTickSpeed 300", quiet=True)
    time.sleep(seconds)
    s.c("gamerule randomTickSpeed 3", quiet=True)
    n = count_giants(s, x - 1, -1, x + w + 1, d + 1)
    release(s, x - 16, -16, x + w + 16, d + 16)
    return n, explain


def giants(s):
    s.c("ccstress config regressionEnabled false")
    hostile, ex = field(s, f"gh{RUN}", C_X + 200, "snowy_plains", 60)
    log("  hostile explain: " + ex.strip().replace("\n", " | ")[:500])
    check("giants: a frozen carrot field makes no giants", hostile == 0, f"{hostile} giants")

    s.c("ccstress config overweightMinGrowth 0")
    vanilla, _ = field(s, f"gv{RUN}", C_X + 400, "snowy_plains", 60)
    check("giants: control - overweightMinGrowth 0 lets the frozen field make giants", vanilla > 0, f"{vanilla} giants")
    s.c("ccstress config overweightMinGrowth 1.0")

    thriving, ex = field(s, f"gt{RUN}", C_X + 600, "plains", 60)
    log("  thriving explain: " + ex.strip().replace("\n", " | ")[:500])
    check("giants: a thriving carrot field can still make giants", thriving > 0, f"{thriving} giants")
    s.c("ccstress config regressionEnabled true")


ALL = {"roofs": roofs, "audit": audit, "giants": giants}

if __name__ == "__main__":
    s = Session()
    s.rules(3)
    force(s, C_X - 16, -16, C_X + 32, 32)
    time.sleep(5)
    for name in sys.argv[1:] or list(ALL):
        ALL[name](s)
    release(s, C_X - 16, -16, C_X + 32, 32)
    passed = sum(c["ok"] for c in CHECKS)
    log(f"compat: {passed}/{len(CHECKS)} passed")
