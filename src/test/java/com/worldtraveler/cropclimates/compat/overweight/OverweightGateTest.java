package com.worldtraveler.cropclimates.compat.overweight;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OverweightGateTest {

    @Test
    void giantsNeedAThrivingCrop() {
        assertFalse(OverweightGate.thriving(0.25, 1.0), "a slowed crop never turns giant");
        assertFalse(OverweightGate.thriving(0.999, 1.0));
        assertTrue(OverweightGate.thriving(1.0, 1.0), "vanilla speed counts as thriving");
        assertTrue(OverweightGate.thriving(1.25, 1.0));
    }

    @Test
    void zeroMinimumIsVanillaBehaviour() {
        assertTrue(OverweightGate.thriving(0.0, 0.0));
        assertTrue(OverweightGate.thriving(0.005, 0.0));
    }
}
