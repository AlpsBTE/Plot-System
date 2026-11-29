package com.alpsbte.plotsystem.core.system.plot.utils;

import com.alpsbte.alpslib.utils.MapLink;
import com.alpsbte.alpslib.utils.MapLinkEntryConfig;
import com.alpsbte.alpslib.utils.MapLinks;
import com.alpsbte.alpslib.utils.MapLinksConfig;
import com.alpsbte.plotsystem.PlotSystem;
import com.alpsbte.plotsystem.commands.plot.CMD_Plot_Members;
import com.alpsbte.plotsystem.core.database.DataProvider;
import com.alpsbte.plotsystem.core.system.Builder;
import com.alpsbte.plotsystem.core.system.CityProject;
import com.alpsbte.plotsystem.core.system.plot.AbstractPlot;
import com.alpsbte.plotsystem.core.system.plot.Plot;
import com.alpsbte.plotsystem.core.system.plot.world.PlotWorld;
import com.alpsbte.plotsystem.core.system.review.PlotReview;
import com.alpsbte.plotsystem.core.system.review.ReviewNotification;
import com.alpsbte.plotsystem.utils.DependencyManager;
import com.alpsbte.plotsystem.utils.ShortLink;
import com.alpsbte.plotsystem.utils.Utils;
import com.alpsbte.plotsystem.utils.conversion.CoordinateConversion;
import com.alpsbte.plotsystem.utils.conversion.projection.OutOfProjectionBoundsException;
import com.alpsbte.plotsystem.utils.enums.Status;
import com.alpsbte.plotsystem.utils.io.ConfigPaths;
import com.alpsbte.plotsystem.utils.io.LangPaths;
import com.alpsbte.plotsystem.utils.io.LangUtil;
import com.github.fierioziy.particlenativeapi.api.ParticleNativeAPI;
import com.github.fierioziy.particlenativeapi.api.Particles_1_13;
import com.github.fierioziy.particlenativeapi.plugin.ParticleNativePlugin;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardWriter;
import com.sk89q.worldedit.function.operation.ForwardExtentCopy;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector2;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Polygonal2DRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.RoundingMode;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.kyori.adventure.text.Component.empty;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY;
import static net.kyori.adventure.text.format.NamedTextColor.GOLD;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;
import static net.kyori.adventure.text.format.NamedTextColor.GREEN;

public final class PlotUtils {
    private PlotUtils() {}

    private static final String MSG_LINE = "--------------------------";
    public static final Map<UUID, BukkitTask> plotReminder = new HashMap<>();

    /**
     * Returns the plot that the player is currently standing on or next to.
     * In a single-plot world this is the plot of that world.
     * In a city world this prefers the city-inspiration plot whose outline contains the player,
     * and falls back to the nearest city-inspiration plot when standing outside every outline.
     *
     * @return the current plot of the player
     */
    @Nullable
    public static AbstractPlot getCurrentPlot(@NotNull Builder builder, Status @Nullable ... statuses) {
        if (!builder.isOnline()) return null;

        Status[] statusFilter = statuses == null ? new Status[0] : statuses;
        String worldName = builder.getPlayer().getWorld().getName();
        if (PlotWorld.isOnePlotWorld(worldName)) {
            return resolveOnePlotWorld(worldName, statusFilter);
        }
        if (PlotWorld.isCityPlotWorld(worldName)) {
            return resolveCityPlot(builder, statusFilter);
        }
        return null;
    }

    @Nullable
    public static AbstractPlot getCurrentPlotForLinks(@NotNull Builder builder) {
        if (!builder.isOnline()) return null;

        String worldName = builder.getPlayer().getWorld().getName();
        if (PlotWorld.isOnePlotWorld(worldName)) {
            return resolveOnePlotWorld(worldName, new Status[]{
                    Status.unfinished,
                    Status.unreviewed,
                    Status.completed
            });
        }
        if (!PlotWorld.isCityPlotWorld(worldName)) return null;

        String cityID = worldName.substring(2);
        Optional<CityProject> city = DataProvider.CITY_PROJECT.getById(cityID);
        if (city.isEmpty()) return null;

        Location playerLoc = builder.getPlayer().getLocation();
        List<Plot> completedPlots = new ArrayList<>();
        List<Plot> containingCompletedPlots = new ArrayList<>();
        for (Plot plot : DataProvider.PLOT.getPlots(city.get(), Status.completed)) {
            if (plot.getPlotType() == PlotType.CITY_INSPIRATION_MODE) continue;

            completedPlots.add(plot);
            if (isInsidePlotOutline(plot, playerLoc)) containingCompletedPlots.add(plot);
        }
        if (!containingCompletedPlots.isEmpty()) return nearestPlot(containingCompletedPlots, playerLoc);

        Plot existingPlot = resolveCityPlot(builder, new Status[]{Status.unfinished, Status.unreviewed});
        if (existingPlot != null && isInsidePlotOutline(existingPlot, playerLoc)) return existingPlot;

        if (existingPlot != null) completedPlots.add(existingPlot);
        return nearestPlot(completedPlots, playerLoc);
    }

    @Nullable
    private static AbstractPlot resolveOnePlotWorld(@NotNull String worldName, Status @NotNull [] statuses) {
        try {
            int id = Integer.parseInt(worldName.substring(2));
            AbstractPlot plot = worldName.toLowerCase(Locale.ROOT).startsWith("p-")
                    ? DataProvider.PLOT.getPlotById(id)
                    : DataProvider.TUTORIAL_PLOT.getById(id).orElse(null);

            if (plot == null) return null;
            if (statuses.length == 0) return plot;
            for (Status status : statuses) {
                if (status == plot.getStatus()) return plot;
            }
            return null;
        } catch (NumberFormatException _) {
            return null;
        }
    }

    @Nullable
    private static Plot resolveCityPlot(@NotNull Builder builder, Status @NotNull [] statuses) {
        String cityID = builder.getPlayer().getWorld().getName().substring(2);
        Optional<CityProject> city = DataProvider.CITY_PROJECT.getById(cityID);
        if (city.isEmpty()) return null;

        List<Plot> candidates = new ArrayList<>();
        for (Plot plot : DataProvider.PLOT.getPlots(city.get(), statuses)) {
            if (plot.getPlotType() == PlotType.CITY_INSPIRATION_MODE) candidates.add(plot);
        }
        if (candidates.isEmpty()) return null;

        Location playerLoc = builder.getPlayer().getLocation();
        List<Plot> containing = new ArrayList<>();
        for (Plot plot : candidates) {
            if (isInsidePlotOutline(plot, playerLoc)) containing.add(plot);
        }

        List<Plot> selectable = containing.isEmpty() ? candidates : containing;
        if (selectable.size() == 1) return selectable.getFirst();
        return nearestPlot(selectable, playerLoc);
    }

    @Nullable
    private static Plot nearestPlot(@NotNull List<Plot> plots, @NotNull Location playerLoc) {
        BlockVector3 playerPoint = BlockVector3.at(playerLoc.getBlockX(), playerLoc.getBlockY(), playerLoc.getBlockZ());
        Plot chosenPlot = null;
        double distance = Double.MAX_VALUE;

        for (Plot plot : plots) {
            double currentDistance = distanceToPlot(plot, playerPoint);
            if (currentDistance < distance) {
                distance = currentDistance;
                chosenPlot = plot;
            }
        }
        return chosenPlot;
    }

    private static double distanceToPlot(@NotNull Plot plot, @NotNull BlockVector3 playerPoint) {
        BlockVector3 plotCenter = plot.getCenter();
        return plotCenter == null
                ? Double.MAX_VALUE
                : plotCenter.withY(playerPoint.y()).distance(playerPoint);
    }

    /**
     * Checks whether the location is inside the plot's 2D outline polygon.
     * Y is ignored so containment matches the build footprint.
     */
    public static boolean isInsidePlotOutline(@NotNull AbstractPlot plot, @NotNull Location location) {
        List<BlockVector2> outline = plot.getOutline();
        if (outline == null || outline.size() < 3) return false;

        BlockVector3 point = BlockVector3.at(location.getBlockX(), location.getBlockY(), location.getBlockZ());
        return Polygonal2DRegion.contains(outline, Integer.MIN_VALUE, Integer.MAX_VALUE, point);
    }

    public static boolean isPlayerOnPlot(@NotNull AbstractPlot plot, Player player) {
        PlotWorld world = plot.getWorld();
        if (!world.isWorldLoaded() || !world.getBukkitWorld().getPlayers().contains(player)) {
            return false;
        }

        // Prefer the polygonal build region; the entry cylinder overlaps neighbouring plots.
        ProtectedRegion buildRegion = world.getProtectedBuildRegion();
        if (buildRegion != null) {
            Location playerLoc = player.getLocation();
            return buildRegion.contains(BlockVector3.at(playerLoc.getBlockX(), playerLoc.getBlockY(), playerLoc.getBlockZ()));
        }
        return isInsidePlotOutline(plot, player.getLocation());
    }

    public static @Nullable CuboidRegion getPlotAsRegion(@NotNull AbstractPlot plot) throws IOException {
        // No longer supported!
        if (plot.getVersion() < 4) return null;

        if (!plot.getWorld().loadWorld()) return null;
        AbstractPlot.SchematicMetadata metadata = plot.getSchematicMetadata();
        return new CuboidRegion(
                metadata.minimumPoint().withY(plot.getWorld().getPlotHeight()),
                metadata.maximumPoint().withY(plot.getWorld().getBukkitWorld().getMaxHeight() - 1));
    }

    public static boolean isPlotWorld(@NotNull World world) {
        return DependencyManager.getMultiverseCore().getWorldManager().isLoadedWorld(world) && (PlotWorld.isOnePlotWorld(world.getName()) || PlotWorld.isCityPlotWorld(world.getName()));
    }

    public static byte @Nullable [] getOutlinesSchematicBytes(@NotNull AbstractPlot plot, byte[] initialSchematic) throws IOException {
        Clipboard clipboard;
        ByteArrayInputStream inputStream = new ByteArrayInputStream(initialSchematic);
        try (ClipboardReader reader = AbstractPlot.CLIPBOARD_FORMAT.getReader(inputStream)) {
            clipboard = reader.read();
        }

        Polygonal2DRegion region = new Polygonal2DRegion(
                null,
                plot.getOutline(),
                clipboard.getMinimumPoint().y(),
                clipboard.getMaximumPoint().y()
        );

        BlockArrayClipboard newClipboard = new BlockArrayClipboard(region);
        // Match pasteSchematic's destination (schematic center), not the polygon centroid —
        // otherwise the outline paste is shifted and leaves voids beside the plot.
        BlockVector3 pasteOrigin = plot.getSchematicMetadata().center();
        newClipboard.setOrigin(BlockVector3.at(pasteOrigin.x(), region.getMinimumPoint().y(), pasteOrigin.z()));
        ForwardExtentCopy copy = new ForwardExtentCopy(
                clipboard,
                region,
                newClipboard,
                region.getMinimumPoint()
        );

        Operations.complete(copy);

        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        try (ClipboardWriter writer = AbstractPlot.CLIPBOARD_FORMAT.getWriter(outputStream)) {
            writer.write(newClipboard);
        }
        return outputStream.toByteArray();
    }

    public static @NotNull Path getTutorialSchematicPath() {
        return Paths.get(PlotSystem.getPlugin().getDataFolder().getAbsolutePath(), "tutorial", "schematics");
    }

    public static @Nullable CompletableFuture<double[]> convertTerraToPlotXZ(@NotNull AbstractPlot plot, double[] terraCoords) throws IOException {
        // Calculate min and max points of schematic
        CuboidRegion plotRegion = getPlotAsRegion(plot);
        if (plotRegion == null) return null;
        AbstractPlot.SchematicMetadata metadata = plot.getSchematicMetadata();

        // Convert terra schematic coordinates into relative plot schematic coordinates
        double[] schematicCoords = {
                terraCoords[0] - metadata.minimumPoint().x(),
                terraCoords[1] - metadata.minimumPoint().z()
        };

        // Add additional plot sizes to relative plot schematic coordinates
        double[] plotCoords = {
                schematicCoords[0] + plotRegion.getMinimumPoint().x(),
                schematicCoords[1] + plotRegion.getMinimumPoint().z()
        };

        // Return coordinates if they are in the schematic plot region
        PlotWorld world = plot.getWorld();
        ProtectedRegion protectedPlotRegion = world.getProtectedRegion() != null
                ? world.getProtectedRegion()
                : world.getProtectedBuildRegion();
        if (protectedPlotRegion.contains(BlockVector3.at((int) plotCoords[0], world.getPlotHeightCentered(), (int) plotCoords[1]))) {
            return CompletableFuture.completedFuture(plotCoords);
        }

        return null;
    }

    public static void informPlayerAboutUnfinishedPlots(@NotNull Player player, Builder builder) {
        try {
            List<Plot> plots = Cache.getCachedInProgressPlots(builder);
            if (plots.isEmpty()) return;
            ChatFormatting.sendUnfinishedPlotReminderMessage(plots, player);
        } catch (Exception ex) {
            PlotSystem.getPlugin().getComponentLogger().error(text("An error occurred while trying to inform the player about his unfinished plots!"), ex);
        }
    }

    public static void startUnfinishedPlotReminderTimer(Player player) {
        int interval = PlotSystem.getPlugin().getConfig().getInt(ConfigPaths.UNFINISHED_REMINDER_INTERVAL);
        if (interval == -1) return;
        plotReminder.put(player.getUniqueId(), Bukkit.getScheduler().runTaskTimerAsynchronously(PlotSystem.getPlugin(),
                () -> informPlayerAboutUnfinishedPlots(player, Builder.byUUID(player.getUniqueId())),
                20L * 60 * interval,
                20L * 60 * interval));
    }

    public static final class Cache {
        private Cache() {}

        private static final HashMap<UUID, List<Plot>> cachedInProgressPlots = new HashMap<>();

        public static void clearCache() {
            cachedInProgressPlots.clear();
        }

        public static void clearCache(UUID builderUUID) {
            cachedInProgressPlots.remove(builderUUID);
        }

        public static List<Plot> getCachedInProgressPlots(@NotNull Builder builder) {
            if (!cachedInProgressPlots.containsKey(builder.getUUID())) {
                cachedInProgressPlots.put(builder.getUUID(), DataProvider.PLOT.getPlots(builder, Status.unfinished));
            }

            return cachedInProgressPlots.get(builder.getUUID());
        }

        public static Map<UUID, List<Plot>> getCachedInProgressPlots() {
            return cachedInProgressPlots;
        }
    }

    public static final class Effects {
        private Effects() {}

        public static final int CACHE_UPDATE_TICKS = 20 * 60;
        private static int time;

        private static boolean particleAPIEnabled = false;
        private static Particles_1_13 particles;

        public static void loadParticleNativeAPI() {
            particleAPIEnabled = DependencyManager.isParticleNativeAPIEnabled();

            // get API
            ParticleNativeAPI api = ParticleNativePlugin.getAPI();

            // choose particle list you want to use
            particles = api.getParticles_1_13();
        }

        public static void startTimer() {
            if (DependencyManager.isParticleNativeAPIEnabled())
                loadParticleNativeAPI();

            Bukkit.getScheduler().scheduleSyncDelayedTask(PlotSystem.getPlugin(), () -> {
                if (DependencyManager.isParticleNativeAPIEnabled())
                    loadParticleNativeAPI();
            }, 20 * 10L);


            Bukkit.getScheduler().runTaskTimerAsynchronously(PlotSystem.getPlugin(), Effects::tick, 0L, 0L);
        }

        public static void tick() {
            time++;
            if (time % CACHE_UPDATE_TICKS == 0) Cache.clearCache();
            if (time % 10 == 0) showOutlines();
        }

        public static void showOutlines() {
            for (Player player : Bukkit.getOnlinePlayers()) {
                Builder builder = Builder.byUUID(player.getUniqueId());
                List<Plot> plots = plotsForOutlines(builder);
                if (plots.isEmpty()) continue;

                BlockVector2 playerPos2D = BlockVector2.at(player.getLocation().getX(), player.getLocation().getZ());
                for (Plot plot : plots) {
                    if (!plot.getWorld().getWorldName().equalsIgnoreCase(player.getWorld().getName())) {
                        continue;
                    }
                    // Focus-mode / legacy plots have no environment outlines to render
                    if (!plot.getPlotType().hasEnvironment() || plot.getVersion() <= 2) {
                        continue;
                    }

                    List<BlockVector2> points = plot.getBlockOutline();
                    for (BlockVector2 point : points) {
                        if (point.distanceSq(playerPos2D) >= 50 * 50) continue;
                        if (!particleAPIEnabled) {
                            player.spawnParticle(Particle.FLAME, point.x(), player.getLocation().getY() + 1, point.z(), 1, 0.0, 0.0, 0.0, 0);
                            continue;
                        }
                        Location loc = new Location(player.getWorld(), point.x(), player.getLocation().getY() + 1, point.z());
                        Object packet = particles.FLAME().packet(true, loc);
                        particles.sendPacket(player, packet);
                    }
                }
            }
        }

        /**
         * Unfinished plots the player owns/is a member of (building),
         * plus the unreviewed plot they are standing on (reviewing).
         */
        private static List<Plot> plotsForOutlines(@NotNull Builder builder) {
            List<Plot> plots = new ArrayList<>(Cache.getCachedInProgressPlots(builder));

            AbstractPlot current = getCurrentPlot(builder, Status.unreviewed);
            if (!(current instanceof Plot unreviewedPlot)) {
                return plots;
            }

            boolean alreadyIncluded = plots.stream().anyMatch(plot -> plot.getId() == unreviewedPlot.getId());
            if (!alreadyIncluded) {
                plots.add(unreviewedPlot);
            }
            return plots;
        }
    }

    public static final class ChatFormatting {
        private ChatFormatting() {}

        public static void sendLinkMessages(AbstractPlot plot, Player player) {
            Bukkit.getScheduler().runTaskAsynchronously(PlotSystem.getPlugin(), () -> {
                List<Component> linkMessages;
                try {
                    BlockVector3 mcCoordinates = plot.getCoordinates();
                    double[] geoCoordinates = CoordinateConversion.convertToGeo(mcCoordinates.x(), mcCoordinates.z());

                    MapLinksConfig mapLinksConfig = getMapLinksConfigFromPlugin();
                    MapLinks mapLinks = mapLinksConfig == null ? new MapLinks(geoCoordinates[1], geoCoordinates[0]) : new MapLinks(geoCoordinates[1], geoCoordinates[0], mapLinksConfig);

                    if (mapLinks.getAllLinks().isEmpty()) {
                        PlotSystem.getPlugin().getComponentLogger().warn(text("No map links are enabled for plot #" + plot.getId()));
                        return;
                    }

                    boolean shortLinksEnabled = PlotSystem.getPlugin().getConfig().getBoolean(ConfigPaths.SHORTLINK_ENABLE);
                    linkMessages = new ArrayList<>(mapLinks.getAllLinks().size());
                    for (MapLink link : mapLinks.getAllLinks()) {
                        linkMessages.add(buildMapLinkMessage(player, link.name(), link.url(), shortLinksEnabled));
                    }
                } catch (IOException | URISyntaxException | NumberFormatException | NullPointerException | OutOfProjectionBoundsException ex) {
                    PlotSystem.getPlugin().getComponentLogger().error(text("An error occurred while creating map links!"), ex);
                    return;
                }

                // Temporary fix for bedrock players
                Component coords = null;
                try {
                    BlockVector3 mcCoordinates = plot.getCoordinates();
                    double[] geoCoordinates = CoordinateConversion.convertToGeo(mcCoordinates.x(), mcCoordinates.z());
                    DecimalFormat df = new DecimalFormat("##.#####");
                    df.setRoundingMode(RoundingMode.FLOOR);
                    String formattedCoords = df.format(geoCoordinates[1]) + ", " + df.format(geoCoordinates[0]);
                    coords = text(formattedCoords, GREEN)
                            .clickEvent(ClickEvent.copyToClipboard(formattedCoords))
                            .hoverEvent(text(LangUtil.getInstance().get(player, LangPaths.Note.Action.CLICK_TO_COPY_TO_CLIPBOARD), GRAY));
                } catch (IOException | OutOfProjectionBoundsException ex) {
                    PlotSystem.getPlugin().getComponentLogger().error(text(ex.getMessage()), ex);
                }

                player.sendMessage(text(MSG_LINE, DARK_GRAY));
                if (coords != null) player.sendMessage(text("Coords: ", GRAY).append(coords));
                for (Component linkMessage : linkMessages) {
                    player.sendMessage(linkMessage);
                }
                player.sendMessage(text(MSG_LINE, DARK_GRAY));

                if (plot instanceof Plot p) {
                    sendGroupTipMessage(p, player);
                    sendViewModeTipMessage(p, player);
                }
            });
        }

        private static @NotNull Component buildMapLinkMessage(@NotNull Player player, @NotNull String providerName, @NotNull String targetUrl,
                                                              boolean shortLinksEnabled) throws IOException, URISyntaxException {
            String providerLabel = " " + providerName + " ";
            Component message;
            String clickUrl = targetUrl;

            if (shortLinksEnabled) {
                clickUrl = ShortLink.generateShortLink(targetUrl);
                message = text("» ", DARK_GRAY)
                        .append(LangUtil.getInstance().getComponent(player.getUniqueId(), LangPaths.Note.Action.CLICK_TO_OPEN_LINK_WITH_SHORTLINK,
                                GRAY, text(providerLabel, GREEN), text(clickUrl, GREEN)));
            } else {
                message = text("» ", DARK_GRAY)
                        .append(LangUtil.getInstance().getComponent(player.getUniqueId(), LangPaths.Note.Action.CLICK_TO_OPEN_LINK,
                                GRAY, text(providerLabel, GREEN)));
            }

            return message
                    .clickEvent(ClickEvent.openUrl(clickUrl))
                    .hoverEvent(text(providerLabel));
        }

        private static @Nullable MapLinksConfig getMapLinksConfigFromPlugin() {
            ConfigurationSection linksRoot = PlotSystem.getPlugin().getConfig().getConfigurationSection(ConfigPaths.MAP_LINKS);
            if (linksRoot == null) {
                return null;
            }

            ConfigurationSection linksSection = linksRoot.getConfigurationSection("links");
            if (linksSection == null) {
                return null;
            }

            Map<String, MapLinkEntryConfig> links = new LinkedHashMap<>();
            for (String key : linksSection.getKeys(false)) {
                ConfigurationSection entry = linksSection.getConfigurationSection(key);
                if (entry == null) {
                    continue;
                }

                String id = entry.getString("id", key);
                String name = entry.getString("name");
                String template = entry.getString("url-template", entry.getString("urlTemplate"));
                Boolean enabled = entry.isSet("enabled") ? entry.getBoolean("enabled") : null;
                links.put(key, new MapLinkEntryConfig(id, name, template, enabled));
            }

            return links.isEmpty() ? null : new MapLinksConfig(links);
        }

        public static void sendGroupTipMessage(@NotNull Plot plot, Player player) {
            if (plot.getPlotMembers().isEmpty() && PlotSystem.getPlugin().getConfig().getBoolean(ConfigPaths.ENABLE_GROUP_SUPPORT)
                    && player.hasPermission(CMD_Plot_Members.PERMISSION)) {
                Component tc = text("» ", DARK_GRAY)
                        .append(text(LangUtil.getInstance().get(player, LangPaths.Note.Action.CLICK_TO_PLAY_WITH_FRIENDS), GRAY))
                        .clickEvent(ClickEvent.runCommand("/plot members " + plot.getId()))
                        .hoverEvent(text(LangUtil.getInstance().get(player, LangPaths.Plot.MEMBERS)));

                player.sendMessage(tc);
                player.sendMessage(text(MSG_LINE, DARK_GRAY));
            }
        }

        /**
         * Nudges newcomers toward Companion → Settings → view modes while they still have no accepted plots.
         */
        public static void sendViewModeTipMessage(@NotNull Plot plot, @NotNull Player player) {
            Builder builder = Builder.byUUID(player.getUniqueId());
            boolean isParticipant = plot.getPlotOwner().getUUID().equals(builder.getUUID())
                    || plot.getPlotMembers().stream().anyMatch(member -> member.getUUID().equals(builder.getUUID()));
            if (!isParticipant || hasCompletedPlots(builder)) return;

            player.sendMessage(text("» ", DARK_GRAY)
                    .append(text(LangUtil.getInstance().get(player, LangPaths.Message.Info.VIEW_MODE_TIP), GREEN)));
            player.sendMessage(text(LangUtil.getInstance().get(player, LangPaths.Note.Action.CLICK_TO_CHANGE_VIEW_MODE), GOLD)
                    .clickEvent(ClickEvent.runCommand("/companion"))
                    .hoverEvent(text(LangUtil.getInstance().get(player, LangPaths.MenuTitle.SETTINGS))));
            player.sendMessage(text(MSG_LINE, DARK_GRAY));
        }

        /**
         * Sent after a builder's first accepted plot so they know Medium/Hard are available via Companion.
         */
        public static void sendDifficultyUnlockedMessage(@NotNull Player player) {
            player.sendMessage(text(MSG_LINE, DARK_GRAY));
            player.sendMessage(text("» ", DARK_GRAY)
                    .append(text(LangUtil.getInstance().get(player, LangPaths.Message.Info.DIFFICULTY_UNLOCKED), GREEN)));
            player.sendMessage(text(LangUtil.getInstance().get(player, LangPaths.Note.Action.CLICK_TO_SELECT_DIFFICULTY), GOLD)
                    .clickEvent(ClickEvent.runCommand("/companion"))
                    .hoverEvent(text(LangUtil.getInstance().get(player, LangPaths.MenuTitle.PLOT_DIFFICULTY))));
            player.sendMessage(text(MSG_LINE, DARK_GRAY));
        }

        public static void sendFeedbackMessage(@NotNull List<ReviewNotification> notifications, @NotNull Player player) {
            player.sendMessage(text(MSG_LINE, DARK_GRAY));
            boolean mayHaveUnlockedDifficulty = false;
            for (ReviewNotification notification : notifications) {
                PlotReview review = DataProvider.REVIEW.getReview(notification.reviewId()).orElseThrow();
                Plot reviewedPlot = review.getPlot();
                player.sendMessage(text("» ", DARK_GRAY).append(text(LangUtil.getInstance().get(player, LangPaths.Message.Info.REVIEWED_PLOT, String.valueOf(reviewedPlot.getId())), GREEN)));

                Component tc = text(LangUtil.getInstance().get(player, LangPaths.Note.Action.CLICK_TO_SHOW_FEEDBACK), GOLD)
                        .clickEvent(ClickEvent.runCommand("/plot feedback " + reviewedPlot.getId()))
                        .hoverEvent(text(LangUtil.getInstance().get(player, LangPaths.Plot.PLOT_NAME) + " " + LangUtil.getInstance().get(player, LangPaths.Review.FEEDBACK)));
                player.sendMessage(tc);

                if (reviewedPlot.getStatus() == Status.completed) {
                    mayHaveUnlockedDifficulty = true;
                }

                DataProvider.REVIEW.removeReviewNotification(notification.reviewId(), notification.uuid());

                if (notifications.size() != notifications.indexOf(notification) + 1) {
                    player.sendMessage(empty());
                }
            }
            player.sendMessage(text(MSG_LINE, DARK_GRAY));
            player.playSound(player.getLocation(), Utils.SoundUtils.FINISH_PLOT_SOUND, 1, 1);

            // Offline builders receive review notices on join after the plot is already completed.
            if (mayHaveUnlockedDifficulty && countDistinctCompletedPlots(Builder.byUUID(player.getUniqueId())) == 1) {
                sendDifficultyUnlockedMessage(player);
            }
        }

        private static boolean hasCompletedPlots(@NotNull Builder builder) {
            return countDistinctCompletedPlots(builder) > 0;
        }

        private static long countDistinctCompletedPlots(@NotNull Builder builder) {
            return DataProvider.PLOT.getPlots(builder, Status.completed).stream()
                    .map(Plot::getId)
                    .distinct()
                    .count();
        }

        public static void sendUnfinishedPlotReminderMessage(@NotNull List<Plot> plots, @NotNull Player player) {
            player.sendMessage(text("» ", DARK_GRAY).append(text(LangUtil.getInstance().get(player, plots.size() <= 1 ? LangPaths.Message.Info.UNFINISHED_PLOT : LangPaths.Message.Info.UNFINISHED_PLOTS, String.valueOf(plots.size())), GREEN)));

            Component tc = text(LangUtil.getInstance().get(player, LangPaths.Note.Action.CLICK_TO_SHOW_PLOTS), GOLD)
                    .clickEvent(ClickEvent.runCommand("/plots"))
                    .hoverEvent(text(LangUtil.getInstance().get(player, LangPaths.MenuTitle.SHOW_PLOTS)));
            player.sendMessage(tc);
        }

        public static void sendUnreviewedPlotsReminderMessage(@NotNull List<Plot> plots, @NotNull Player player) {
            player.sendMessage(text("» ", DARK_GRAY).append(text(LangUtil.getInstance().get(player, plots.size() <= 1 ?
                    LangPaths.Message.Info.UNREVIEWED_PLOT :
                    LangPaths.Message.Info.UNREVIEWED_PLOTS, String.valueOf(plots.size())), GREEN)));

            Component tc = text(LangUtil.getInstance().get(player, LangPaths.Note.Action.CLICK_TO_SHOW_OPEN_REVIEWS), GOLD)
                    .clickEvent(ClickEvent.runCommand("/review"))
                    .hoverEvent(text(LangUtil.getInstance().get(player, LangPaths.MenuTitle.SHOW_PLOTS)))
                    .appendNewline();
            player.sendMessage(tc);
        }
    }
}
