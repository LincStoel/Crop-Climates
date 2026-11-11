package com.worldtraveler.cropclimates.stress.mixin;

import com.worldtraveler.cropclimates.greenhouse.Room;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The game tick a room's last scan finished on - a per-room scan counter for humidity_check.py. */
@Mixin(value = Room.class, remap = false)
public interface RoomAccessor {

    @Accessor("lastScan")
    long cc$lastScan();
}
