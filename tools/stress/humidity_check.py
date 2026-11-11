"""Functional checks for the greenhouse humidity work: rooms sharing a wall, the new humidifier and
desiccant blocks, and Create encased fans. Server only (RCON), no client needed. Needs the stress
server running; the fan checks need Create in it (python tools/stress/setup.py --create, then
restart the server) and are skipped without it.

    python tools/stress/humidity_check.py                 # walls, blocks, fans
    python tools/stress/humidity_check.py walls blocks    # any of them

Everything is built in a strip along z = 0..10 from x = 13000, cleared first, so a rerun replaces
the last run's builds (their hygrometers drop as items when their walls go).
Rooms are built with the stress builder: the soil layer (grass) is at Y, the open floor at Y + 1. Results: run-stress/results/F5-humidity/checks.json.
"""
import json
import sys
import time

from harness import Session, log, out_dir
from scenarios import force, status, wait_for, Y

H_X = 13000
K = 4.0  # humidityBlockMultiplier default
NAN = float("nan")  # an unknown weight: compares false with everything
RUN = int(time.time()) % 100000
OUT = out_dir("F5-humidity") / "checks.json"
CHECKS = []


def check(name, ok, detail=""):
    CHECKS.append({"check": name, "ok": bool(ok), "detail": detail})
    log(f"  [{'PASS' if ok else 'FAIL'}] {name} {detail}")
    OUT.write_text(json.dumps(CHECKS, indent=1), encoding="utf-8")


def entry(s, label):
    st = status(s, label)
    return st[0] if st else {}


def net(e):
    """The room's net source weight, recovered from humidity - base = K * net / size."""
    if not e.get("size"):
        return NAN
    return (e["humidity"] - e["base"]) * e["size"] / K


def settle(s, label, timeout=30.0):
    """Waits until the room's humidity and size hold still for ~3 s; returns its status entry."""
    last, same, t0 = None, 0, time.time()
    while time.time() - t0 < timeout:
        e = entry(s, label)
        key = (e.get("status"), e.get("size"), round(e.get("humidity", -1), 6))
        same = same + 1 if key == last else 0
        last = key
        if same >= 6:
            return e
        time.sleep(0.5)
    return entry(s, label)


def clear(s, x1, y1, z1, x2, y2, z2):
    """Removes the last run's build here, hygrometers first: the builder clears blocks without
    neighbour updates and the rebuild puts the walls straight back, so an old hygrometer would
    survive into the new room as an extra member."""
    s.c(f"kill @e[type=crop_climates:hygrometer,x={x1},y={y1},z={z1},dx={x2 - x1},dy={y2 - y1},dz={z2 - z1}]", quiet=True)
    s.c(f"kill @e[type=item,x={x1},y={y1},z={z1},dx={x2 - x1},dy={y2 - y1},dz={z2 - z1}]", quiet=True)
    s.c(f"ccstress build clear {x1} {y1} {z1} {x2} {y2} {z2}", quiet=True)


def still(s, *labels):
    """How many times these rooms were scanned in 30 s, after 10 s for the follow-up scans a change
    brings (the change delay, neighbours' shape updates). The bug this guards against was two rooms
    absorbing each other forever. Counted per room from each scan's finishing tick, polled twice a
    second - so scans elsewhere in the world don't count."""
    time.sleep(10)
    seen = {label: {entry(s, label).get("lastScan")} for label in labels}
    t0 = time.time()
    while time.time() - t0 < 30:
        for label in labels:
            seen[label].add(entry(s, label).get("lastScan"))
        time.sleep(0.5)
    return sum(len(v) - 1 for v in seen.values())


# ---------------------------------------------------------------- shared walls

WALLS = ["glass", "glass_pane", "iron_bars", "oak_fence", "cobblestone_wall", "oak_trapdoor[half=top,open=true]"]


def fill_wall(s, x, block, iy=5):
    """Fills the shared wall at x (open rows Y+1..Y+iy-1, z 1..7), leaving the glass B's hygrometer hangs on
    (Y+2, z 4)."""
    s.c(f"fill {x} {Y + 1} 1 {x} {Y + iy - 1} 3 {block}", quiet=True)
    s.c(f"fill {x} {Y + 1} 5 {x} {Y + iy - 1} 7 {block}", quiet=True)
    s.c(f"setblock {x} {Y + 1} 4 {block}", quiet=True)
    s.c(f"fill {x} {Y + 3} 4 {x} {Y + iy - 1} 4 {block}", quiet=True)


def walls(s, x0):
    for i, block in enumerate(WALLS):
        x = x0 + i * 30
        short = block.split("[")[0]
        a, b = f"wA{RUN}{short}", f"wB{RUN}{short}"
        log(f"walls: {block} at x {x}")
        clear(s, x - 2, Y, -2, x + 20, Y + 9, 12)
        s.c(f"ccstress build greenhouse {a} {x} {Y} 0 7 7 5 empty 0")
        s.c(f"ccstress build greenhouse {b} {x + 8} {Y} 0 7 7 5 empty 0")
        fill_wall(s, x + 8, block)
        ea, eb = settle(s, a), settle(s, b)
        separate = ea.get("room") != eb.get("room")
        both = ea.get("status") == eb.get("status") == "GREENHOUSE"
        log(f"  {short}: {'separate rooms' if separate else 'one room'}  A {json.dumps(ea)}  B {json.dumps(eb)}")
        check(f"{short} wall: both hygrometers are in a greenhouse", both)
        if separate:
            check(f"{short} wall: separate rooms, one hygrometer each",
                  ea.get("members") == 1 and eb.get("members") == 1)
        else:
            check(f"{short} wall: the wall lets air through, so one room holds both", ea.get("members") == 2)

        n = still(s, a, b)
        ea2, eb2 = entry(s, a), entry(s, b)
        check(f"{short} wall: left alone, no endless rescans and nothing moves",
              n == 0 and ea2.get("room") == ea.get("room") and eb2.get("room") == eb.get("room")
              and ea2.get("members") == ea.get("members") and eb2.get("members") == eb.get("members"),
              f"{n} scans in 30 s, sizes {ea.get('size')}/{eb.get('size')} -> {ea2.get('size')}/{eb2.get('size')}")
        if not separate or not both:
            continue

        # A door in the shared wall: one room with both hygrometers.
        s.c(f"fill {x + 8} {Y + 1} 2 {x + 8} {Y + 2} 2 air")
        ok, t = wait_for(s, lambda: entry(s, a).get("room") == entry(s, b).get("room")
                         and entry(s, a).get("members") == 2, 30, 0.5)
        merged = settle(s, a)
        check(f"{short} wall: opening a doorway merges them", ok and merged.get("status") == "GREENHOUSE",
              f"after {t:.1f}s, size {merged.get('size')}")
        n = still(s, a)
        check(f"{short} wall: the merged room then sits still", n == 0, f"{n} scans in 30 s")

        # Close it again: two rooms, each with its own hygrometer.
        fill_wall(s, x + 8, block)
        ok, t = wait_for(s, lambda: entry(s, a).get("room") != entry(s, b).get("room")
                         and entry(s, a).get("status") == entry(s, b).get("status") == "GREENHOUSE", 60, 0.5)
        ea3, eb3 = settle(s, a), settle(s, b)
        check(f"{short} wall: closing it splits them back, same sizes as before",
              ok and ea3.get("members") == 1 and eb3.get("members") == 1
              and ea3.get("size") == ea.get("size") and eb3.get("size") == eb.get("size"),
              f"after {t:.1f}s, sizes {ea3.get('size')}/{eb3.get('size')}")
        n = still(s, a, b)
        check(f"{short} wall: and they sit still again", n == 0, f"{n} scans in 30 s")

        # A loses its roof. A wet sponge set into the shared wall must still reach B: a cell A held passes to B.
        s.c(f"setblock {x + 4} {Y + 5} 4 air")
        wait_for(s, lambda: entry(s, a).get("status") != "GREENHOUSE", 30, 0.5)
        eb4 = settle(s, b)
        check(f"{short} wall: A leaking leaves B a greenhouse of the same size",
              entry(s, a).get("status") != "GREENHOUSE" and eb4.get("status") == "GREENHOUSE"
              and eb4.get("size") == eb.get("size"), f"A {entry(s, a).get('status')}, B size {eb4.get('size')}")
        s.c(f"setblock {x + 8} {Y + 1} 6 wet_sponge")
        ok, t = wait_for(s, lambda: abs((net(entry(s, b))) - 1.0) < 0.01, 30, 0.5)
        check(f"{short} wall: a wet sponge put into the shared wall then counts for B", ok,
              f"after {t:.1f}s, B net weight {net(entry(s, b))}")
        s.c(f"setblock {x + 8} {Y + 1} 6 {block}", quiet=True)
        s.c(f"setblock {x + 4} {Y + 5} 4 glass", quiet=True)
        ok, t = wait_for(s, lambda: entry(s, a).get("status") == "GREENHOUSE"
                         and entry(s, a).get("room") != entry(s, b).get("room"), 90, 0.5)
        check(f"{short} wall: roof back on, A is its own greenhouse again", ok, f"after {t:.1f}s")


# ---------------------------------------------------------------- blocks

BLOCKS = [  # block, expected net weight; set on the floor of a 7x7x5 empty greenhouse
    ("water_cauldron[level=3]", 1), ("lava_cauldron", -1), ("cauldron", 0),
    ("fire", -1), ("campfire[lit=true]", -1), ("campfire[lit=false]", 0), ("soul_campfire[lit=true]", 0),
    ("white_concrete_powder", -1), ("magenta_concrete_powder", -1), ("pink_concrete_powder", -1),
    ("wet_sponge", 1), ("sponge", -1), ("stone", 0),
]


def blocks(s, x0):
    label = f"blk{RUN}"
    clear(s, x0 - 2, Y, -2, x0 + 12, Y + 9, 12)
    s.c(f"ccstress build greenhouse {label} {x0} {Y} 0 7 7 5 empty 0")
    base = settle(s, label)
    check("blocks: the empty test greenhouse has no sources", base.get("status") == "GREENHOUSE"
          and abs(net(base)) < 1e-6, json.dumps(base))
    spot = f"{x0 + 4} {Y + 1} 2"
    for block, want in BLOCKS:
        s.c(f"setblock {spot} {block}")
        ok, t = wait_for(s, lambda: abs((net(entry(s, label))) - want) < 1e-3, 8 if want == 0 else 30, 0.5)
        if want == 0:
            time.sleep(3)  # long enough for a rescan to have shown anything
            ok = abs((net(entry(s, label)))) < 1e-3
        e = entry(s, label)
        check(f"blocks: {block} weighs {want:+d}", ok, f"net {net(e)}, sources {e.get('sources')}")
        s.c(f"setblock {spot} air", quiet=True)
        wait_for(s, lambda: abs(net(entry(s, label))) < 1e-3, 30, 0.5)
    # A campfire put out in place stops drying; relit, it dries again.
    s.c(f"setblock {spot} campfire[lit=true]")
    wait_for(s, lambda: abs((net(entry(s, label))) + 1) < 1e-3, 30, 0.5)
    s.c(f"setblock {spot} campfire[lit=false]")
    ok, t = wait_for(s, lambda: abs(net(entry(s, label))) < 1e-3, 30, 0.5)
    check("blocks: putting out a campfire in place stops it drying", ok, f"after {t:.1f}s")
    s.c(f"setblock {spot} campfire[lit=true]")
    ok, t = wait_for(s, lambda: abs((net(entry(s, label))) + 1) < 1e-3, 30, 0.5)
    check("blocks: relighting it dries again", ok, f"after {t:.1f}s")
    s.c(f"setblock {spot} air", quiet=True)


# ---------------------------------------------------------------- Create fans

FULL = {"water": 10.0, "lava": -10.0, "campfire": -5.0}  # createSplashing/Blasting/SmokingFanWeight defaults
CATALYST = {"water": "water", "lava": "lava", "campfire": "campfire[lit=true]"}
ZC = 2  # the fan row is at Y + 1, z ZC; the hygrometer hangs at Y + 3, z 4
FY = Y + 1


def has_create(s):
    out = s.c(f"setblock {H_X - 50} {Y + 20} 0 create:shaft", quiet=True)
    s.c(f"setblock {H_X - 50} {Y + 20} 0 air", quiet=True)
    return "Changed the block" in out


def motor(s, x, facing, rpm):
    """A creative motor at x (row FY, z ZC) turning at rpm, or none for rpm None."""
    s.c(f"setblock {x} {FY} {ZC} air", quiet=True)
    if rpm is not None:
        s.c(f"setblock {x} {FY} {ZC} create:creative_motor[facing={facing}]{{ScrollValue:{rpm}}}")


def catalyst(s, x, kind, channel):
    """Puts the catalyst at x; water and lava run east down a glass channel so they stay in the fan row."""
    if channel:
        s.c(f"fill {x} {FY} {ZC - 1} {x + 7} {FY} {ZC - 1} glass", quiet=True)
        s.c(f"fill {x} {FY} {ZC + 1} {x + 7} {FY} {ZC + 1} glass", quiet=True)
    if kind == "water":
        # A drain one block on: the water falls into it instead of running 7 blocks down the row.
        # Water cells are not interior, and a 64 RPM fan reaches only ~7 blocks, so a full run
        # would leave its splashing air no room cell to cross.
        s.c(f"setblock {x + 1} {Y} {ZC} air", quiet=True)
    s.c(f"setblock {x} {FY} {ZC} {CATALYST[kind]}")


def fan_weight(e, off):
    """The fans' weight from humidity, against the same room with the motor off."""
    return net(e) - net(off)


def fan_case(s, x0, name, kind, fan_x, fan_facing, motor_x, cat_x, rpm, want, channel=True):
    label = f"fan{RUN}{name}"
    clear(s, x0 - 3, Y, -2, x0 + 16, Y + 9, 12)
    s.c(f"ccstress build greenhouse {label} {x0} {Y} 0 12 7 6 empty 0")
    if fan_x == x0:
        s.c(f"setblock {fan_x} {FY} {ZC} create:encased_fan[facing={fan_facing}]")
    catalyst(s, cat_x, kind, channel)
    if fan_x != x0:
        s.c(f"setblock {fan_x} {FY} {ZC} create:encased_fan[facing={fan_facing}]")
    motor(s, motor_x, fan_facing, None)
    off = settle(s, label, 40)
    found = (off.get("sources") or {}).get("FAN", 0)
    check(f"fans {name}: the scan finds the fan", off.get("status") == "GREENHOUSE" and found == 1,
          f"status {off.get('status')}, sources {off.get('sources')}")
    if off.get("status") != "GREENHOUSE":
        return
    for r in ([rpm, rpm // 4] if want else [rpm]):
        motor(s, motor_x, fan_facing, r)
        expect = want * min(abs(r) / 256, 1.0)
        ok, t = wait_for(s, lambda: abs((fan_weight(entry(s, label), off)) - expect) < 0.02, 20, 0.5)
        if not want:
            time.sleep(5)
            ok = abs(fan_weight(entry(s, label), off)) < 0.02
        e = entry(s, label)
        misting, drying = e.get("mistingFans"), e.get("dryingFans")
        shown = (misting, drying) == ((1, 0) if expect > 0 else (0, 1) if expect < 0 else (0, 0))
        check(f"fans {name} at {r} RPM: weighs {expect:+.2f}, report shows misting {int(expect > 0)} drying {int(expect < 0)}",
              ok and shown, f"weight {fan_weight(e, off)}, fanWeight {e.get('fanWeight')}, misting {misting} drying {drying}")
    motor(s, motor_x, fan_facing, None)
    ok, t = wait_for(s, lambda: abs(fan_weight(entry(s, label), off)) < 0.02, 20, 0.5)
    check(f"fans {name}: motor removed, the fan stops counting", ok, f"after {t:.1f}s")


def fans(s, x0):
    if not has_create(s):
        log("fans: Create is not loaded on the stress server - skipped (setup.py --create, then restart it)")
        check("fans: Create is loaded on the stress server", False, "skipped")
        return
    step = 30
    # In the west wall, blowing east across the room; the catalyst just inside.
    for i, kind in enumerate(["water", "lava", "campfire"]):
        x = x0 + i * step
        fan_case(s, x, f"wall-{kind}", kind, x, "east", x - 1, x + 1, 256, FULL[kind], channel=kind != "campfire")
    # Fan and motor inside the room.
    x = x0 + 3 * step
    fan_case(s, x, "inside-campfire", "campfire", x + 2, "east", x + 1, x + 3, 256, FULL["campfire"], channel=False)
    # Pulling: the motor turns the other way, air is drawn toward the fan past a campfire. Create's
    # reach shrinks with speed (3 blocks at rest up to 20 at 256 RPM: ~7 at 64), so the campfire sits
    # 6 out - in reach at both speeds checked.
    x = x0 + 4 * step
    fan_case(s, x, "pull-campfire", "campfire", x, "east", x - 1, x + 6, -256, FULL["campfire"], channel=False)
    # In the wall but facing out: its processed air never crosses the room.
    x = x0 + 5 * step
    fan_case(s, x, "facing-out", "campfire", x, "west", x + 1, x - 1, 256, 0, channel=False)


# ---------------------------------------------------------------- main

if __name__ == "__main__":
    session = Session()
    session.rules(3)
    force(session, H_X - 64, -16, H_X + 800, 40)
    wanted = sys.argv[1:] or ["walls", "blocks", "fans"]
    if "walls" in wanted:
        walls(session, H_X)
    if "blocks" in wanted:
        blocks(session, H_X + 250)
    if "fans" in wanted:
        fans(session, H_X + 300)
    log(f"humidity check: {sum(c['ok'] for c in CHECKS)}/{len(CHECKS)} passed -> {OUT}")
