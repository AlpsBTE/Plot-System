package com.alpsbte.plotsystem.core.system.plot.generator.loader;

import com.alpsbte.plotsystem.PlotSystem;
import com.alpsbte.plotsystem.core.system.Builder;
import com.alpsbte.plotsystem.core.system.plot.AbstractPlot;
import com.alpsbte.plotsystem.core.system.plot.Plot;
import com.alpsbte.plotsystem.core.system.plot.PlotHandler;
import com.alpsbte.plotsystem.core.system.plot.utils.PlotType;
import com.alpsbte.plotsystem.core.system.plot.utils.PlotUtils;
import com.alpsbte.plotsystem.core.system.plot.world.CityPlotWorld;
import com.alpsbte.plotsystem.core.system.plot.world.PlotWorld;
import com.alpsbte.plotsystem.utils.enums.Status;
import com.alpsbte.plotsystem.utils.io.LangPaths;
import com.alpsbte.plotsystem.utils.io.LangUtil;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;

public class DefaultPlotLoader extends AbstractPlotLoader {
    public DefaultPlotLoader(@NotNull AbstractPlot plot, Builder builder, PlotType plotType, PlotWorld plotWorld) {
        super(plot, builder, plotType, plotWorld);
    }

    public DefaultPlotLoader(
            @NotNull AbstractPlot plot,
            Builder builder,
            PlotType plotType,
            PlotWorld plotWorld,
            boolean completionActionsEnabled,
            boolean abandonOnFailure
    ) {
        super(plot, builder, plotType, plotWorld, completionActionsEnabled, abandonOnFailure);
    }

    public DefaultPlotLoader(@NotNull AbstractPlot plot, Builder builder) {
        this(plot, builder, builder.getPlotType());
    }

    public DefaultPlotLoader(@NotNull AbstractPlot plot, Builder builder, PlotType plotType) {
        this(plot, builder, plotType, PlotWorld.getByType(plotType, (Plot) plot));
    }

    @Override
    protected void generateStructure() throws Exception {
        if (!(plot instanceof Plot p)) {
            super.generateStructure();
            return;
        }

        byte[] completedSchematic = PlotHandler.getNormalizedCompletedSchematic(p);
        if (completedSchematic != null) {
            byte[] toPaste = completedSchematic;
            runFaweBlocking(() -> pasteSchematic(true, toPaste, plotWorld, true, true));
        } else super.generateStructure();
        copyToCityWorld(completedSchematic == null ? schematicBytes : completedSchematic, completedSchematic != null);
    }

    @Override
    protected void onCompletion() {
        if (!completionActionsEnabled) return;
        Bukkit.getScheduler().runTask(PlotSystem.getPlugin(), () -> {
            if (builder == null || builder.getPlayer() == null) return;
            PlotUtils.Cache.clearCache(builder.getUUID());
            plotWorld.teleportPlayer(builder.getPlayer());
            LangUtil.getInstance().broadcast(LangPaths.Message.Info.CREATED_NEW_PLOT, builder.getName());
        });
    }

    protected void copyToCityWorld(byte[] structureBytes, boolean completedSchematic) throws IOException {
        assert plot instanceof Plot;
        if (plot.getStatus() == Status.completed) return;
        if (!PlotWorld.isOnePlotWorld(plotWorld.getWorldName())) return;

        // If the player is playing in his own world, then additionally generate the plot in the city world.
        // Environment copies only fill void; completed builds may replace env solids inside the outline.
        CityPlotWorld cityPlotWorld = new CityPlotWorld((Plot) plot);
        try {
            ensureWorldGenerated(cityPlotWorld);
            if (completedSchematic) {
                byte[] environment = ((Plot) plot).getInitialSchematicBytes();
                if (environment != null && environment.length > 0) {
                    runFaweBlocking(() -> AbstractPlotLoader.pasteSchematic(
                            true,
                            environment,
                            cityPlotWorld,
                            false,
                            true,
                            true
                    ));
                }
            }
            runFaweBlocking(() -> AbstractPlotLoader.pasteSchematic(
                    true,
                    structureBytes,
                    cityPlotWorld,
                    completedSchematic,
                    true,
                    !completedSchematic
            ));
        } catch (IOException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IOException("Could not copy plot to city world!", exception);
        }
    }
}
