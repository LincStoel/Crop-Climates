package com.worldtraveler.cropclimates.net;

import net.minecraft.Util;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Caps how many of one kind of request each player may make per second, whatever their client sends. */
final class RateLimit {

    private final int perSecond;
    private final Map<UUID, long[]> windows = new ConcurrentHashMap<>();

    RateLimit(int perSecond) {
        this.perSecond = perSecond;
    }

    boolean allow(ServerPlayer player) {
        // Real time: game time stands still during /tick freeze.
        long second = Util.getMillis() / 1000;
        long[] window = windows.computeIfAbsent(player.getUUID(), k -> new long[]{second, 0});
        if (window[0] != second) {
            window[0] = second;
            window[1] = 0;
        }
        return ++window[1] <= perSecond;
    }

    void forget(UUID player) {
        windows.remove(player);
    }
}
