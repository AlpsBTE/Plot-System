package com.alpsbte.plotsystem.core.system.plot.generator.loader;

import java.util.List;

final class PlotClearBounds {
    private PlotClearBounds() {}

    record Bounds<T>(List<T> outline, int minY, int maxY) {}

    static <T> Bounds<T> resolve(
            List<T> outline,
            int worldMin,
            int worldMax,
            int pasteMinY,
            int pasteMaxY,
            boolean offset
    ) {
        int minY = worldMin;
        int maxY = worldMax;
        if (offset) {
            minY = Math.max(minY, pasteMinY);
            maxY = Math.min(maxY, pasteMaxY);
        }
        return new Bounds<>(outline, minY, maxY);
    }
}