package com.alpsbte.plotsystem;

import com.alpsbte.alpslib.hologram.DecentHologramDisplay;
import com.alpsbte.alpslib.io.YamlFileFactory;
import com.alpsbte.alpslib.io.config.ConfigNotImplementedException;
import com.alpsbte.alpslib.io.database.DatabaseConfigPaths;
import com.alpsbte.alpslib.io.database.DatabaseConnection;
import com.alpsbte.alpslib.utils.AlpsUtils;
import com.alpsbte.alpslib.utils.head.HeadLookupService;
import com.alpsbte.plotsystem.api.provider.PlotSnapshotProvider;
import com.alpsbte.plotsystem.commands.CommandManager;
import com.alpsbte.plotsystem.core.holograms.HologramRegister;
import com.alpsbte.plotsystem.core.integration.DefaultPlotSnapshotProvider;
import com.alpsbte.plotsystem.core.listener.EventListener;
import com.alpsbte.plotsystem.core.listener.LuckPermsEventListener;
import com.alpsbte.plotsystem.core.system.Builder;
import com.alpsbte.plotsystem.core.system.plot.Plot;
import com.alpsbte.plotsystem.core.system.plot.PlotHandler;
import com.alpsbte.plotsystem.core.system.plot.generator.world.SkeletonWorldGenerator;
import com.alpsbte.plotsystem.core.system.plot.utils.PlotUtils;
import com.alpsbte.plotsystem.core.system.tutorial.AbstractTutorial;
import com.alpsbte.plotsystem.core.system.tutorial.BeginnerTutorial;
import com.alpsbte.plotsystem.core.system.tutorial.Tutorial;
import com.alpsbte.plotsystem.core.system.tutorial.TutorialEventListener;
import com.alpsbte.plotsystem.core.system.tutorial.utils.TutorialNPCTurnTracker;
import com.alpsbte.plotsystem.core.system.tutorial.utils.TutorialUtils;
import com.alpsbte.plotsystem.utils.DependencyManager;
import com.alpsbte.plotsystem.utils.Utils;
import com.alpsbte.plotsystem.utils.io.ConfigPaths;
import com.alpsbte.plotsystem.utils.io.ConfigUtil;
import com.alpsbte.plotsystem.utils.io.LangUtil;
import com.google.common.io.CharStreams;
import de.oliver.fancynpcs.api.FancyNpcsPlugin;
import net.kyori.adventure.text.Component;
import net.luckperms.api.LuckPerms;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.ipvp.canvas.MenuFunctionListener;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY;
import static net.kyori.adventure.text.format.NamedTextColor.DARK_GREEN;
import static net.kyori.adventure.text.format.NamedTextColor.GOLD;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;
import static net.kyori.adventure.text.format.NamedTextColor.RED;
import static net.kyori.adventure.text.format.NamedTextColor.WHITE;
import static net.kyori.adventure.text.format.NamedTextColor.YELLOW;

public class PlotSystem extends JavaPlugin {
    private static PlotSystem plugin;
    private boolean pluginEnabled = false;
    private HeadLookupService headLookupService;

    @Override
    public void onEnable() {
        YamlFileFactory.registerPlugin(this);
        plugin = this;
        Component successPrefix = text("[", DARK_GRAY).append(text("✔", DARK_GREEN)).append(text("]", DARK_GRAY)).append(text(" ", GRAY));
        Component errorPrefix = text("[", DARK_GRAY).append(text("X", RED)).append(text("]", DARK_GRAY)).append(text(" ", GRAY));

        // Load config, if it throws an exception disable plugin
        try {
            ConfigUtil.init();
            getComponentLogger().info(successPrefix.append(text("Successfully loaded configuration files.")));
        } catch (ConfigNotImplementedException ex) {
            getComponentLogger().error(errorPrefix.append(text("Could not load configuration file.")));
            getComponentLogger().info(text("The config file must be configured!", YELLOW));
            this.getServer().getPluginManager().disablePlugin(this);
            return;
        }
        reloadConfig();

        // Load language files
        try {
            LangUtil.init();
            getComponentLogger().info(successPrefix.append(text("Successfully loaded language files.")));
        } catch (Exception ex) {
            PlotSystem.getPlugin().getComponentLogger().error(text("Could not load language file."), ex);
            this.getServer().getPluginManager().disablePlugin(this);
            return;
        }

        // Initialize database connection
        try {
            initDatabase();
            Bukkit.getServicesManager().register(
                    PlotSnapshotProvider.class,
                    new DefaultPlotSnapshotProvider(),
                    this,
                    ServicePriority.Normal);
            getComponentLogger().info(successPrefix.append(text("Successfully initialized database connection.")));
        } catch (Exception ex) {
            getComponentLogger().error(errorPrefix.append(text("Could not initialize database connection.")), ex);
            this.getServer().getPluginManager().disablePlugin(this);
            return;
        }

        // Register event listeners
        try {
            this.getServer().getPluginManager().registerEvents(new EventListener(), this);
            this.getServer().getPluginManager().registerEvents(new MenuFunctionListener(), this);
            headLookupService = HeadLookupService.createForPlugin(this).registerEvents(this);
            if (getConfig().getBoolean(ConfigPaths.TUTORIAL_ENABLE))
                this.getServer().getPluginManager().registerEvents(new TutorialEventListener(), this);

            RegisteredServiceProvider<LuckPerms> luckPermsProvider = Bukkit.getServicesManager().getRegistration(LuckPerms.class);
            if (luckPermsProvider != null) {
                LuckPerms luckPerms = luckPermsProvider.getProvider();
                new LuckPermsEventListener().subscribe(luckPerms);
            }
            getComponentLogger().info(successPrefix.append(text("Successfully registered event listeners.")));
        } catch (Exception ex) {
            getComponentLogger().error(errorPrefix.append(text("Could not register event listeners.")), ex);
            this.getServer().getPluginManager().disablePlugin(this);
            return;
        }

        // Register commands
        try {
            CommandManager commandManager = new CommandManager();
            commandManager.init();
            getComponentLogger().info(successPrefix.append(text("Successfully registered commands.")));
        } catch (Exception ex) {
            getComponentLogger().error(errorPrefix.append(text("Could not register commands.")), ex);
            this.getServer().getPluginManager().disablePlugin(this);
            return;
        }

        DecentHologramDisplay.registerPlugin(this);
        HologramRegister.init();
        Utils.ChatUtils.checkForChatInputExpiry();
        PlotUtils.Effects.startTimer();

        // Start task that checks for and abandons inactive plots every hour
        Bukkit.getScheduler().runTaskTimerAsynchronously(PlotSystem.getPlugin(), PlotHandler::abandonInactivePlots, 0L, 20 * 60 * 60L);

        // Register tutorials
        if (getConfig().getBoolean(ConfigPaths.TUTORIAL_ENABLE)) {
            AbstractTutorial.registerTutorials(Collections.singletonList(BeginnerTutorial.class));
            Bukkit.getScheduler().runTaskTimer(FancyNpcsPlugin.get().getPlugin(), new TutorialNPCTurnTracker(), 0, 1L);
        }

        // Generate Skeleton World
        if (!DependencyManager.getMultiverseCore().getWorldManager().isWorld(SkeletonWorldGenerator.WORLD_KEY.value())) {
            getComponentLogger().info("No skeleton world found! Generating skeleton world...");
            new SkeletonWorldGenerator();
        }

        pluginEnabled = true;
        getComponentLogger().info(text("Enabled Plot-System plugin.", DARK_GREEN));
        getComponentLogger().info(text("------------------------------------------------------", GOLD));
        getComponentLogger().info(text("> ", DARK_GRAY).append(text("Made by ", GRAY)).append(text("Alps BTE (AT/CH/LI)", RED)));
        getComponentLogger().info(text("> ", DARK_GRAY).append(text("GitHub: ", GRAY)).append(text("https://github.com/AlpsBTE/Plot-System", WHITE)));
        getComponentLogger().info(text("------------------------------------------------------", GOLD));
    }

    @Override
    public void onDisable() {
        if (!pluginEnabled) {
            getComponentLogger().info(text("Disabling plugin...", RED));
            getComponentLogger().info(text("------------------------------------------------------", GOLD));
            getComponentLogger().info(text("> ", DARK_GRAY).append(text("Made by ", GRAY)).append(text("Alps BTE (AT/CH/LI)", RED)));
            getComponentLogger().info(text("> ", DARK_GRAY).append(text("GitHub: ", GRAY)).append(text("https://github.com/AlpsBTE/Plot-System", WHITE)));
            getComponentLogger().info(text("------------------------------------------------------", GOLD));

            DecentHologramDisplay.activeDisplays.forEach(DecentHologramDisplay::delete);
        } else {
            // Close database connection
            DatabaseConnection.shutdown();

            // Unload plots
            for (UUID player : PlotUtils.Cache.getCachedInProgressPlots().keySet()) {
                Builder builder = Builder.byUUID(player);
                for (Plot plot : PlotUtils.Cache.getCachedInProgressPlots(builder)) {
                    if (plot != null) plot.getWorld().unloadWorld(true);
                }
            }

            // Unload tutorials
            for (Tutorial tutorial : List.copyOf(AbstractTutorial.getActiveTutorials())) {
                tutorial.onTutorialStop(tutorial.getPlayerUUID());
            }
        }
    }

    @Override
    public @NotNull FileConfiguration getConfig() {
        return ConfigUtil.getInstance().configs[0];
    }

    @Override
    public void reloadConfig() {
        ConfigUtil.getInstance().reloadFiles();
        ConfigUtil.getInstance().saveFiles();
        Utils.ChatUtils.setChatFormat(getConfig().getString(ConfigPaths.CHAT_FORMAT_INFO_PREFIX),
                getConfig().getString(ConfigPaths.CHAT_FORMAT_ALERT_PREFIX));
        String chatPrefix = getConfig().getString(ConfigPaths.TUTORIAL_CHAT_PREFIX);
        if (chatPrefix != null) TutorialUtils.CHAT_TASK_PREFIX_COMPONENT = AlpsUtils.deserialize(chatPrefix);
    }

    @Override
    public void saveConfig() {
        ConfigUtil.getInstance().saveFiles();
    }

    public static PlotSystem getPlugin() {
        return plugin;
    }

    public void initDatabase() throws IOException, SQLException {
        String urlParameter = "";
        String databaseUrl = getConfig().getString(DatabaseConfigPaths.DATABASE_URL);

        if (databaseUrl != null) {
            String[] parts = databaseUrl.split("\\?", 2);

            if (parts.length == 2) {
                urlParameter = parts[1];
                getConfig().set(DatabaseConfigPaths.DATABASE_URL, parts[0]);
            }
        }

        databaseUrl = getConfig().getString(DatabaseConfigPaths.DATABASE_URL);

        if (databaseUrl != null && !databaseUrl.endsWith("/")) {
            getConfig().set(DatabaseConfigPaths.DATABASE_URL, getConfig().getString(DatabaseConfigPaths.DATABASE_URL) + "/");
        }

        DatabaseConnection.initializeDatabase(
                DatabaseConfigPaths.getConfig(getConfig()),
                true,
                urlParameter
        );

        try (var reader = Objects.requireNonNull(getTextResource("DATABASE.sql"));
             var con = DatabaseConnection.getConnection();
             var statement = con.createStatement()) {

            statement.execute(CharStreams.toString(reader));
        }
    }

    @Override
    public ChunkGenerator getDefaultWorldGenerator(@NotNull String worldName, String id) {
        return new SkeletonWorldGenerator.EmptyChunkGenerator();
    }

    public HeadLookupService getHeadLookupService() {
        return headLookupService;
    }
}