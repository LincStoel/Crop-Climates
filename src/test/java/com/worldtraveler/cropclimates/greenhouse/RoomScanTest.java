package com.worldtraveler.cropclimates.greenhouse;

import com.worldtraveler.cropclimates.climate.EnclosureHumidity;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link RoomScan} against synthetic grids - a set of solid cells plus a
 * sky predicate. No Minecraft world is ever touched.
 *
 * <p>{@link #stepsFollowingOpenCells} models Cold Sweat's hearth spreading: a
 * solid destination is enqueued (it cannot be rejected before being visited)
 * but never itself propagates further.
 */
class RoomScanTest {

    private static final RoomScan.Limits LIMITS = new RoomScan.Limits(4096, 12);
    private static final BlockPos ORIGIN = new BlockPos(0, 1, 0);

    /** A room from (-r,0,-r) to (r,h,r) inclusive, walls solid, interior open. */
    private static Set<BlockPos> sealedRoom(int r, int h) {
        Set<BlockPos> solid = new HashSet<>();
        for (int x = -r; x <= r; x++) {
            for (int y = 0; y <= h; y++) {
                for (int z = -r; z <= r; z++) {
                    if (x == -r || x == r || z == -r || z == r || y == 0 || y == h) {
                        solid.add(new BlockPos(x, y, z));
                    }
                }
            }
        }
        return solid;
    }

    private static RoomScan.Steps stepsFollowingOpenCells(Set<BlockPos> solid) {
        return (from, inDir, to, outDir) -> !solid.contains(from);
    }

    private static RoomScan.Cells cells(Set<BlockPos> solid, Predicate<BlockPos> sky, Set<BlockPos> wet,
                                        Predicate<BlockPos> loaded) {
        return new RoomScan.Cells() {
            @Override
            public boolean isLoaded(BlockPos pos) {
                return loaded.test(pos);
            }

            @Override
            public boolean isOpen(BlockPos pos) {
                return !solid.contains(pos);
            }

            @Override
            public boolean seesSky(BlockPos pos) {
                return sky.test(pos);
            }

            @Override
            public EnclosureHumidity.Effect effect(BlockPos pos) {
                return wet.contains(pos) ? EnclosureHumidity.Effect.HUMIDIFIER : EnclosureHumidity.Effect.NONE;
            }
        };
    }

    private static RoomScan.Cells cells(Set<BlockPos> solid, Predicate<BlockPos> sky) {
        return cells(solid, sky, Set.of(), p -> true);
    }

    private static RoomScan.Status run(RoomScan scan) {
        RoomScan.Status status;
        do {
            status = scan.step(Integer.MAX_VALUE);
        } while (status == RoomScan.Status.RUNNING);
        return status;
    }

    @Test
    void sealedRoomIsEnclosedAndCountsOnlyInteriorCells() {
        Set<BlockPos> solid = sealedRoom(3, 4); // 5x3x5 interior = 75 cells
        RoomScan scan = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid), cells(solid, p -> false), LIMITS);
        assertEquals(RoomScan.Status.ENCLOSED, run(scan));
        assertEquals(5 * 3 * 5, scan.interior().size());
        assertTrue(scan.visited() > scan.interior().size(), "walls are visited but not interior");
        for (BlockPos wall : solid) {
            assertFalse(scan.interior().contains(wall.asLong()));
        }
    }

    @Test
    void wallFanBesideACellThatDoesNotSpreadIsFoundOnce() {
        Set<BlockPos> solid = sealedRoom(3, 4);
        BlockPos fan = new BlockPos(-3, 1, 0);
        BlockPos water = new BlockPos(-2, 1, 0);
        // Water is open but stops the spread, so nothing ever steps into the fan
        // from it; the fan's other neighbours are wall.
        RoomScan.Steps steps = (from, inDir, to, outDir) -> !solid.contains(from) && !from.equals(water)
                && !to.equals(fan);
        RoomScan.Cells base = cells(solid, p -> false);
        RoomScan.Cells cells = new RoomScan.Cells() {
            @Override
            public boolean isLoaded(BlockPos pos) {
                return true;
            }

            @Override
            public boolean isOpen(BlockPos pos) {
                return base.isOpen(pos);
            }

            @Override
            public boolean seesSky(BlockPos pos) {
                return false;
            }

            @Override
            public EnclosureHumidity.Effect effect(BlockPos pos) {
                return pos.equals(fan) ? EnclosureHumidity.Effect.FAN : EnclosureHumidity.Effect.NONE;
            }

            @Override
            public boolean isWallFan(BlockPos pos) {
                return pos.equals(fan);
            }
        };
        RoomScan scan = new RoomScan(ORIGIN, steps, cells, LIMITS);
        assertEquals(RoomScan.Status.ENCLOSED, run(scan));
        assertArrayEquals(new long[]{fan.asLong()}, scan.fans());
        assertEquals(1, scan.tally().count(EnclosureHumidity.Effect.FAN));
    }

    @Test
    void resumesAcrossManySmallSteps() {
        Set<BlockPos> solid = sealedRoom(3, 4);
        RoomScan scan = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid), cells(solid, p -> false), LIMITS);
        int calls = 0;
        RoomScan.Status status;
        do {
            status = scan.step(7);
            calls++;
        } while (status == RoomScan.Status.RUNNING);
        assertEquals(RoomScan.Status.ENCLOSED, status);
        assertTrue(calls > 5);
        assertEquals(75, scan.interior().size());
    }

    @Test
    void wallHoleLeaks() {
        Set<BlockPos> solid = sealedRoom(3, 4);
        solid.remove(new BlockPos(3, 1, 0));
        RoomScan scan = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid), cells(solid, p -> p.getX() > 3), LIMITS);
        assertEquals(RoomScan.Status.LEAKED, run(scan));
    }

    @Test
    void roofHoleLeaks() {
        Set<BlockPos> solid = sealedRoom(3, 4);
        BlockPos hole = new BlockPos(0, 4, 0);
        solid.remove(hole);
        RoomScan scan = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid),
                cells(solid, p -> p.equals(hole) || p.getY() > 4), LIMITS);
        assertEquals(RoomScan.Status.LEAKED, run(scan));
    }

    @Test
    void openFieldLeaksImmediately() {
        RoomScan scan = new RoomScan(ORIGIN, (f, i, t, o) -> true, cells(Set.of(), p -> true), LIMITS);
        assertEquals(RoomScan.Status.LEAKED, run(scan));
        assertEquals(1, scan.visited());
    }

    @Test
    void tinyPocketIsTooSmall() {
        Set<BlockPos> solid = sealedRoom(2, 3); // 3x2x3 = 18 interior
        RoomScan scan = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid), cells(solid, p -> false),
                new RoomScan.Limits(4096, 50));
        assertEquals(RoomScan.Status.TOO_SMALL, run(scan));
    }

    @Test
    void cavernIsTooLarge() {
        RoomScan scan = new RoomScan(ORIGIN, (f, i, t, o) -> true, cells(Set.of(), p -> false),
                new RoomScan.Limits(50, 12));
        assertEquals(RoomScan.Status.TOO_LARGE, run(scan));
    }

    @Test
    void unloadedNeighbourDefersInsteadOfLeaking() {
        Set<BlockPos> solid = sealedRoom(3, 4);
        RoomScan scan = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid),
                cells(solid, p -> false, Set.of(), p -> p.getZ() < 3), LIMITS);
        assertEquals(RoomScan.Status.UNLOADED, run(scan));
    }

    @Test
    void wallSpongesAreWeighed() {
        Set<BlockPos> solid = sealedRoom(3, 4);
        Set<BlockPos> sponges = Set.of(new BlockPos(3, 1, 0), new BlockPos(-3, 2, 1));
        RoomScan scan = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid),
                cells(solid, p -> false, sponges, p -> true), LIMITS);
        assertEquals(RoomScan.Status.ENCLOSED, run(scan));
        assertEquals(2, scan.tally().count(EnclosureHumidity.Effect.HUMIDIFIER));
        assertEquals(2, scan.tally().net());
    }

    @Test
    void reachesCoversWallsPlusOne() {
        Set<BlockPos> solid = sealedRoom(3, 4);
        RoomScan scan = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid), cells(solid, p -> false), LIMITS);
        run(scan);
        assertTrue(scan.reaches(new BlockPos(4, 1, 0)));
        assertFalse(scan.reaches(new BlockPos(5, 1, 0)));
    }

    @Test
    void leakIsTheHoleInTheRoof() {
        Set<BlockPos> solid = sealedRoom(4, 5);
        BlockPos hole = new BlockPos(3, 5, 2);
        solid.remove(hole);
        Predicate<BlockPos> sky = p -> p.getX() == 3 && p.getZ() == 2;
        RoomScan scan = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid), cells(solid, sky), LIMITS);
        assertEquals(RoomScan.Status.LEAKED, run(scan));
        assertEquals(hole, scan.leak());
    }

    @Test
    void leakIsTheHoleInTheWall() {
        Set<BlockPos> solid = sealedRoom(4, 5);
        BlockPos hole = new BlockPos(4, 2, 1);
        solid.remove(hole);
        RoomScan scan = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid), cells(solid, p -> p.getX() > 4), LIMITS);
        assertEquals(RoomScan.Status.LEAKED, run(scan));
        assertEquals(hole, scan.leak());
    }

    @Test
    void leakInTheWallBesideUnloadedChunksIsStillTheWall() {
        Set<BlockPos> solid = sealedRoom(4, 5);
        BlockPos hole = new BlockPos(4, 2, 1);
        solid.remove(hole);
        // Outside the hole: walls to the north and south, unloaded chunks to the east.
        for (int y = 0; y <= 5; y++) {
            for (int x = 5; x <= 8; x++) {
                solid.add(new BlockPos(x, y, 0));
                solid.add(new BlockPos(x, y, 2));
            }
        }
        RoomScan scan = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid),
                cells(solid, p -> p.getX() > 4, Set.of(), p -> p.getX() <= 8), LIMITS);
        assertEquals(RoomScan.Status.LEAKED, run(scan));
        assertEquals(hole, scan.leak());
    }

    @Test
    void hangingInTheOpenLeaksAtTheOriginAndSealedRoomsNowhere() {
        RoomScan open = new RoomScan(ORIGIN, stepsFollowingOpenCells(Set.of()), cells(Set.of(), p -> true), LIMITS);
        assertEquals(RoomScan.Status.LEAKED, run(open));
        assertEquals(ORIGIN, open.leak());

        Set<BlockPos> solid = sealedRoom(4, 5);
        RoomScan sealed = new RoomScan(ORIGIN, stepsFollowingOpenCells(solid), cells(solid, p -> false), LIMITS);
        assertEquals(RoomScan.Status.ENCLOSED, run(sealed));
        assertEquals(null, sealed.leak());
    }
}
