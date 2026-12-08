"""Functional check for the readouts and what teaches them, with StressBot as the player: the
Soil Tester's panels (screenshots), leaking and late-sealing greenhouses, the advancement chain,
the Alt tooltips and bone meal. Needs the stress server running; launches the stress client.

    python tools/stress/readout_check.py

Results: run-stress/results/F6-readouts/checks.json, run-stress/client/screenshots/panel-*.png.
"""
import json
import re
import time

from harness import Session, log, out_dir
from scenarios import biome, force, status, wait_for, Y
from client_session import BOT, CLIENT, launch, leave

X = 30000
OUT = out_dir("F6-readouts") / "checks.json"
CHAT = CLIENT / "stress-chat.txt"
TIPS = CLIENT / "stress-tooltips.txt"
IDS = ["greenhouse", "soiled_it", "thriving", "desperate_conditions", "invasive", "climate_control", "hothouse_flower"]
CHECKS = []
RUN = int(time.time())  # labels outlive a run: each needs its own
G = X + 20  # the glass box: G..G+8, Y+1..Y+6, z 5..13


def check(name, ok, detail=""):
    CHECKS.append({"check": name, "ok": bool(ok), "detail": str(detail)})
    log(f"  [{'PASS' if ok else 'FAIL'}] {name} {detail}")
    OUT.write_text(json.dumps(CHECKS, indent=1), encoding="utf-8")


def chat():
    return CHAT.read_text(encoding="utf-8") if CHAT.exists() else ""


def has(s, adv):
    return "passed" in s.c(f"execute if entity @a[name={BOT},advancements={{crop_climates:{adv}=true}}]", quiet=True).lower()


def hold(s, item, hand="mainhand"):
    other = "offhand" if hand == "mainhand" else "mainhand"
    s.c(f"item replace entity {BOT} weapon.{other} with air", quiet=True)
    s.c(f"item replace entity {BOT} weapon.{hand} with {item}", quiet=True)


def look(s, name, x, y, z, yaw, pitch, settle=3.0):
    s.c(f"tp {BOT} {x} {y} {z} {yaw} {pitch}", quiet=True)
    s.c(f"ccstress fly {BOT}", quiet=True)
    time.sleep(settle)
    if name:
        s.c(f"ccstress instruct {BOT} shot panel-{name}", quiet=True)
        time.sleep(1.5)


def growth(s, x, z):
    text = s.c(f"cropclimates explain {x} {Y + 1} {z}", quiet=True)
    m = re.search(r"Growth ([\d.]+)x", text)
    return float(m.group(1)) if m else None


def plant(s, x, z, block, ground="farmland[moisture=7]"):
    s.c(f"setblock {x} {Y} {z} {ground}", quiet=True)
    s.c(f"setblock {x} {Y + 1} {z} {block}", quiet=True)


def bonemeal(s, x, z, n):
    """Bone meals a wheat crop at age 0 n times; returns (worked, left over in the hand at the end)."""
    worked = 0
    for _ in range(n):
        s.c(f"setblock {x} {Y + 1} {z} wheat[age=0]", quiet=True)
        s.c(f"ccstress useitem {BOT} minecraft:bone_meal {x} {Y + 1} {z} up", quiet=True)
        if "passed" not in s.c(f"execute if block {x} {Y + 1} {z} wheat[age=0]", quiet=True).lower():
            worked += 1
    left = s.c(f"execute if items entity {BOT} weapon.mainhand minecraft:bone_meal", quiet=True)
    return worked, "passed" in left.lower()


def main(s):
    for f in (CHAT, TIPS):
        if f.exists():
            f.unlink()
    s.rules(0)
    force(s, X - 8, -8, X + 136, 60)
    biome(s, X - 8, -8, X + 60, 40, "minecraft:plains")
    biome(s, X + 64, -8, X + 136, 40, "minecraft:desert")
    s.c(f"kill @e[type=crop_climates:hygrometer,x={X - 8},y=0,z=-8,dx=144,dy=200,dz=60]", quiet=True)
    s.c(f"fill {X} {Y + 1} 0 {X + 60} {Y + 12} 30 air", quiet=True)
    s.c(f"fill {X} {Y} 0 {X + 60} {Y} 30 grass_block", quiet=True)
    plant(s, X + 5, 5, "wheat[age=3]")
    plant(s, X + 8, 5, "poppy", "grass_block")
    plant(s, X + 11, 5, "dead_bush", "sand")
    plant(s, X + 14, 5, "nether_wart[age=1]", "soul_sand")
    plant(s, X + 70, 5, "beetroots[age=2]")
    plant(s, X + 73, 5, "melon_stem[age=2]")
    proc = launch(s)
    if proc is None:
        return
    s.rules(0)
    s.c(f"gamemode creative {BOT}")
    s.c(f"tp {BOT} {X + 30} {Y + 10} 30")
    s.c(f"ccstress fly {BOT}")
    for adv in IDS:
        s.c(f"advancement revoke {BOT} only crop_climates:{adv}", quiet=True)
    time.sleep(12)  # past the temperature cache's lifetime

    # ---- Soil Tester panels
    hold(s, "minecraft:stick")
    look(s, "none", X + 5.5, Y + 1, 7.5, 180, 31)
    check("looking at a crop without a Soil Tester earns nothing", not has(s, "soiled_it"))
    hold(s, "crop_climates:soil_tester")
    look(s, "ground", X + 2.5, Y + 1, 12.5, 180, 50)
    check("a Soil Tester on bare ground earns nothing", not has(s, "soiled_it"))
    before = len(chat())
    look(s, "wheat", X + 5.5, Y + 1, 7.5, 180, 31)
    check("looking at a crop with it earns 'Soiled it!'", has(s, "soiled_it"))
    hold(s, "crop_climates:soil_tester", "offhand")
    look(s, "wheat-offhand", X + 5.5, Y + 1, 7.5, 180, 31)
    hold(s, "crop_climates:soil_tester")
    look(s, "farmland", X + 5.5, Y + 1, 7.5, 180, 42)
    look(s, "poppy", X + 8.5, Y + 1, 7.5, 180, 31)
    look(s, "deadbush", X + 11.5, Y + 1, 7.5, 180, 31)
    look(s, "netherwart", X + 14.5, Y + 1, 7.5, 180, 33)
    look(s, "beetroot-desert", X + 70.5, Y + 1, 7.5, 180, 33)
    look(s, "melon-desert", X + 73.5, Y + 1, 7.5, 180, 33)
    s.c("time set 18000", quiet=True)
    look(s, "wheat-night", X + 5.5, Y + 1, 7.5, 180, 31, settle=12)
    s.c("time set 6000", quiet=True)
    s.c("weather rain", quiet=True)
    look(s, "wheat-rain", X + 5.5, Y + 1, 7.5, 180, 31, settle=12)
    s.c("weather clear", quiet=True)
    new = chat()[before:]
    check("none of it printed a report in chat", "Humidity" not in new and "┌" not in new, new.strip()[-160:])

    # ---- Sunlight on solid ground (#3)
    reply = s.c(f"cropclimates explain {X + 2} {Y} 12", quiet=True)
    check("explain on the ground sees the sun", "☀" in reply, [l for l in reply.splitlines() if "Sunlight" in l][:1])

    # ---- Greenhouse: leaks, then is sealed (#1, #6)
    s.c(f"fill {G} {Y + 1} 5 {G + 8} {Y + 6} 13 glass hollow", quiet=True)
    s.c(f"fill {G + 1} {Y + 1} 6 {G + 7} {Y + 1} 12 air", quiet=True)  # the ground is the floor
    s.c(f"setblock {G + 6} {Y + 6} 10 air", quiet=True)
    look(s, None, G + 5.5, Y + 2, 9.5, 90, 0, settle=1)
    before = len(chat())
    s.c(f"ccstress use readout{RUN} {BOT} {G} {Y + 3} 9 east")
    time.sleep(4)
    new = chat()[before:]
    check("hanging one in a leaking room names the hole", f"open to the sky near {G + 6}, " in new and ", 10" in new, new.strip()[-160:])
    check("and grants nothing yet", not has(s, "greenhouse"))
    hold(s, "crop_climates:soil_tester")
    look(s, "hygrometer-leak", G + 3.0, Y + 2, 9.5, 90, 2)
    before = len(chat())
    s.c(f"ccstress interact readout{RUN} 0 {BOT} true")
    time.sleep(3)
    check("a rescan says so again", "open to the sky near" in chat()[before:], chat()[before:].strip()[-160:])
    s.c(f"ccstress interact readout{RUN} 0 {BOT} false")
    before = len(chat())
    s.c(f"setblock {G + 6} {Y + 6} 10 glass", quiet=True)
    ok, t = wait_for(s, lambda: has(s, "greenhouse"), 20, 0.5)
    time.sleep(1)
    new = chat()[before:]
    check("closing the hole later grants 'Hygrometer? I hardly know her!'", ok, f"after {t:.1f}s")
    check("and says it is sealed, once", new.count("Greenhouse sealed: ") == 1, new.strip()[-160:])
    before = len(chat())
    s.c(f"ccstress interact readout{RUN} 0 {BOT} true")
    time.sleep(3)
    check("a rescan of a sealed room says so", chat()[before:].count("Greenhouse sealed: ") == 1, chat()[before:].strip()[-160:])

    # ---- Plain right-click: a short chat report, but not with the tester in hand
    before = len(chat())
    s.c(f"ccstress interact readout{RUN} 0 {BOT} false")
    time.sleep(2)
    check("a right-click with the Soil Tester prints nothing", "Humidity" not in chat()[before:])
    hold(s, "minecraft:stick")
    time.sleep(2)
    before = len(chat())
    s.c(f"ccstress interact readout{RUN} 0 {BOT} false")
    time.sleep(2)
    new = chat()[before:]
    check("without it, a short report", "Greenhouse sealed" in new and len(new.strip().splitlines()) <= 5, new.strip())

    # ---- Contributions and the last two advancements (#7, #8)
    check("no 'Climate control' before changing the humidity", not has(s, "climate_control"))
    s.c(f"fill {G + 1} {Y} 6 {G + 5} {Y} 9 water", quiet=True)
    s.c(f"setblock {G + 7} {Y} 12 lava", quiet=True)
    time.sleep(1)
    s.c(f"fill {G + 5} {Y + 1} 12 {G + 7} {Y + 1} 12 wet_sponge", quiet=True)
    hold(s, "crop_climates:soil_tester")
    look(s, "hygrometer-sealed", G + 3.0, Y + 2, 9.5, 90, 2, settle=5)
    ok, _ = wait_for(s, lambda: has(s, "climate_control"), 10, 0.5)
    check("a humidity 20 points from the biome's grants 'Climate control'", ok, json.dumps(status(s, f"readout{RUN}")))
    check("not yet 'Hothouse flower'", not has(s, "hothouse_flower"))
    s.c(f"fill {G + 1} {Y} 6 {G + 6} {Y} 11 water", quiet=True)
    plant(s, G + 7, 7, "air")
    time.sleep(12)
    s.c(f"ccstress useitem {BOT} minecraft:melon_seeds {G + 7} {Y} 7 up")
    ok, _ = wait_for(s, lambda: has(s, "hothouse_flower"), 5, 0.5)
    check("melon thriving in a humid greenhouse on the plains grants 'Hothouse flower'", ok,
          f"{growth(s, G + 7, 7)} " + json.dumps(status(s, f"readout{RUN}")))
    hold(s, "crop_climates:soil_tester")
    look(s, "greenhouse-melon", G + 5.5, Y + 1, 7.5, 270, 33)

    # ---- Status light, outdoors and too small (#14); an outdoor one stays quiet unless asked
    s.c(f"fill {X + 40} {Y + 1} 5 {X + 43} {Y + 3} 7 glass hollow", quiet=True)
    before = len(chat())
    s.c(f"ccstress use small{RUN} {BOT} {X + 40} {Y + 2} 6 east")
    time.sleep(3)
    check("a too-small room is said to be", "too small" in chat()[before:])
    s.c(f"setblock {X + 50} {Y + 2} 6 stone", quiet=True)
    before = len(chat())
    s.c(f"ccstress use outside{RUN} {BOT} {X + 50} {Y + 2} 6 east")
    time.sleep(3)
    check("one hung outdoors is quiet", "greenhouse" not in chat()[before:].lower(), chat()[before:].strip()[-160:])
    s.c(f"ccstress interact outside{RUN} 0 {BOT} true")
    time.sleep(3)
    check("until asked", "out in the open" in chat()[before:], chat()[before:].strip()[-160:])
    hold(s, "crop_climates:soil_tester")
    look(s, "hygrometer-outside", X + 52.5, Y + 1, 6.5, 90, -2)
    s.c(f"setblock {X + 43} {Y + 2} 6 air", quiet=True)
    s.c(f"setblock {X + 43} {Y + 2} 6 barrier", quiet=True)
    time.sleep(3)
    s.c(f"tp {BOT} {X + 41.9} {Y + 1} 6.5 90 2", quiet=True)
    look(s, "hygrometer-small", X + 42.4, Y + 1.0, 6.5, 90, 0)
    hold(s, "minecraft:stick")
    look(s, "light-day", X + 42.4, Y + 1.0, 6.5, 90, 0)
    s.c(f"item replace entity {BOT} weapon.mainhand with air", quiet=True)
    look(s, "hygrometer-barehanded", X + 42.4, Y + 1.0, 6.5, 90, 0)
    s.c("time set 18000", quiet=True)
    look(s, "light-night", X + 42.4, Y + 1.0, 6.5, 90, 0)
    look(s, "hygrometer-small-night", X + 42.4, Y + 1.0, 6.5, 90, 0)
    s.c("time set 6000", quiet=True)

    # ---- Taking temperatures (#12)
    s.c(f"summon minecraft:iron_golem {X + 30} {Y + 1} 25 {{NoAI:1b}}", quiet=True)
    time.sleep(1)
    before = len(chat())
    for _ in range(3):
        s.c(f"ccstress useentity {BOT} crop_climates:soil_tester {X + 30} {Y + 1} 25 go")
    time.sleep(1)
    new = chat()[before:]
    check("three quick uses on a mob answer once", new.count("The Iron Golem's temperature is") == 1 and has(s, "invasive"), new.strip())
    s.c(f"data merge entity @e[type=minecraft:iron_golem,x={X + 30},y={Y + 1},z=25,distance=..4,limit=1] {{CustomName:'\"Steve\"'}}", quiet=True)
    time.sleep(2)
    before = len(chat())
    s.c(f"ccstress useentity {BOT} crop_climates:soil_tester {X + 30} {Y + 1} 25 go")
    time.sleep(1)
    check("a named one is not 'The'", "] Steve's temperature" in chat()[before:], chat()[before:].strip())
    s.c(f"kill @e[type=minecraft:iron_golem,x={X + 30},y={Y + 1},z=25,distance=..4]", quiet=True)

    # ---- Bone meal (#2)
    plant(s, X + 5, 5, "wheat[age=0]")
    plant(s, X + 76, 5, "wheat[age=0]")
    time.sleep(12)
    for label, x in (("plains", X + 5), ("desert", X + 76)):
        expected = growth(s, x, 5)
        worked, left = bonemeal(s, x, 5, 60)
        want = min(1.0, expected) * 60
        check(f"bone meal in the {label} works as often as it grows ({expected}x)", abs(worked - want) <= 13, f"{worked}/60, want {want:.0f}")
        check("and is used up every time", not left)
    s.config("bonemealFollowsClimate", "false")
    worked, _ = bonemeal(s, X + 76, 5, 20)
    check("with the switch off it always works", worked == 20, f"{worked}/20")
    s.config("bonemealFollowsClimate", "true")

    # ---- Tooltips (#4, #7, #9), in the desert
    s.c(f"tp {BOT} {X + 76}.5 {Y + 1} 8.5", quiet=True)
    time.sleep(2)
    for item in ("minecraft:beetroot_seeds", "minecraft:nether_wart", "minecraft:melon_seeds", "minecraft:wet_sponge",
                 "minecraft:sponge", "minecraft:water_bucket", "minecraft:lava_bucket", "crop_climates:soil_tester"):
        for _ in range(2):
            s.c(f"ccstress instruct {BOT} tooltip {item}", quiet=True)
            time.sleep(1.5)
    tips = TIPS.read_text(encoding="utf-8")
    for want in ("Here right now: ", "Too hot, ", "Too dry, ", "keep out of the sun", "In the sun", "raises humidity",
                 "lowers humidity", "lava lowers humidity a lot", "look at a crop"):
        check(f"a tooltip says '{want.strip()}'", want in tips)
    s.c(f"advancement revoke {BOT} only crop_climates:recipes/tools/soil_tester", quiet=True)
    s.c(f"advancement revoke {BOT} only crop_climates:recipes/tools/hygrometer", quiet=True)
    s.c(f"recipe take {BOT} crop_climates:soil_tester", quiet=True)
    s.c(f"recipe take {BOT} crop_climates:hygrometer", quiet=True)
    s.c(f"clear {BOT}", quiet=True)
    s.c(f"give {BOT} minecraft:copper_ingot", quiet=True)
    time.sleep(2)
    for r in ("soil_tester", "hygrometer"):
        ok = "passed" in s.c(f"execute if entity @a[name={BOT},advancements={{crop_climates:recipes/tools/{r}=true}}]", quiet=True).lower()
        check(f"picking up copper unlocks the {r} recipe", ok)
    leave(s, proc)
    log(f"readout check: {sum(c['ok'] for c in CHECKS)}/{len(CHECKS)} passed")


if __name__ == "__main__":
    main(Session())
