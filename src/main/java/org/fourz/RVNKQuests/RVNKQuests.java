package org.fourz.RVNKQuests;

import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.fourz.RVNKQuests.command.CommandManager;
import org.fourz.RVNKQuests.config.ConfigManager;
import org.fourz.RVNKQuests.data.DatabaseManager;
import org.fourz.RVNKQuests.data.IQuestRepository;
import org.fourz.RVNKQuests.data.QuestChainDefinitionSeeder;
import org.fourz.RVNKQuests.data.QuestDefinitionSeeder;
import org.fourz.RVNKQuests.data.QuestRepositoryImpl;
import org.fourz.RVNKQuests.data.QuestYamlRepository;
import org.fourz.rvnkcore.data.FallbackTracker;
import org.fourz.RVNKQuests.data.repository.IPreferenceRepository;
import org.fourz.RVNKQuests.data.repository.PreferenceRepositoryImpl;
import org.fourz.RVNKQuests.event.ChainProgressListener;
import org.fourz.RVNKQuests.event.PlayerJoinQuitListener;
import org.fourz.RVNKQuests.quest.QuestManager;
import org.fourz.RVNKQuests.service.IObjectiveService;
import org.fourz.RVNKQuests.service.IQuestDatabaseService;
import org.fourz.RVNKQuests.service.IQuestProgressService;
import org.fourz.RVNKQuests.service.IQuestService;
import org.fourz.RVNKQuests.service.IQuestChainService;
import org.fourz.RVNKQuests.service.IRewardService;
import org.fourz.RVNKQuests.service.IJournalService;
import org.fourz.RVNKQuests.service.INotificationService;
import org.fourz.RVNKQuests.service.IRepeatableQuestService;
import org.fourz.RVNKQuests.service.ObjectiveServiceImpl;
import org.fourz.RVNKQuests.service.QuestProgressServiceImpl;
import org.fourz.RVNKQuests.service.QuestChainServiceImpl;
import org.fourz.RVNKQuests.service.RewardServiceImpl;
import org.fourz.RVNKQuests.service.JournalServiceImpl;
import org.fourz.RVNKQuests.service.NotificationServiceImpl;
import org.fourz.RVNKQuests.service.RepeatableQuestServiceImpl;
import org.fourz.RVNKQuests.ui.QuestMenuListener;
import org.fourz.rvnkcore.util.log.LogManager;
import org.fourz.RVNKQuests.lore.LoreDatabase;
import org.fourz.RVNKQuests.reward.QuestItem;
import org.fourz.RVNKQuests.integration.ILoreIntegration;
import org.fourz.RVNKQuests.integration.LoreIntegrationImpl;

import java.util.logging.Level;

/**
 * Main plugin class for RVNKQuests, a dynamic narrative quest system for Bukkit/Spigot servers.
 *
 * <p>The plugin architecture follows a manager-based approach:</p>
 * <ul>
 *   <li>ConfigManager handles all configuration access</li>
 *   <li>DatabaseManager handles database connections and schema</li>
 *   <li>QuestProgressService manages per-player quest state persistence</li>
 *   <li>QuestManager manages quest registration, state tracking and event handling</li>
 *   <li>CommandManager handles player commands and subcommands</li>
 *   <li>JournalService provides quest history and statistics</li>
 *   <li>RepeatableQuestService manages quest repeatability and cooldowns</li>
 *   <li>PreferenceRepository manages player notification preferences</li>
 *   <li>LoreDatabase (optional) stores narrative content for quests</li>
 * </ul>
 *
 * <p>Each manager is independent but can be accessed through this main class,
 * providing a clean API for extensions or add-ons.</p>
 */
public class RVNKQuests extends JavaPlugin {
    // Unified logging system (RVNKCore)
    private LogManager logger;

    // Configuration
    private ConfigManager configManager;

    // Database and persistence
    private FallbackTracker fallbackTracker;
    private DatabaseManager databaseManager;
    private IQuestRepository questRepository;
    private IQuestProgressService questProgressService;
    private IPreferenceRepository preferenceRepository;

    // Quest system
    private QuestManager questManager;
    private CommandManager commandManager;

    // Service layer
    private IRewardService rewardService;
    private IQuestChainService questChainService;
    private IObjectiveService objectiveService;
    private IJournalService journalService;
    private INotificationService notificationService;
    private IRepeatableQuestService repeatableQuestService;

    // Optional features
    private LoreDatabase loreDatabase;
    private ILoreIntegration loreIntegration;
    private org.fourz.RVNKQuests.integration.WorldActivationService worldActivation;

    // Quest party (#1982) — shared beat advancement; in-memory, dissolved on restart
    private org.fourz.RVNKQuests.party.QuestPartyService questPartyService;

    /** Detects and dispatches WORLD_EVENT quest beats (#1017). */
    private org.fourz.RVNKQuests.trigger.WorldEventScheduler worldEventScheduler;

    /** Central NPC listener: dialogue lines and key validation (#2214). Null without the RVNKCore NPC bridge. */
    private org.fourz.RVNKQuests.npc.NpcInteractionCoordinator npcCoordinator;

    /** Server-wide record of fired once:server rewards (#2268). */
    private org.fourz.RVNKQuests.data.IOnceRewardStore onceRewardStore;

    /** Per-player quest flags with their cache (#2702, NPC_DIALOGUE). */
    private org.fourz.RVNKQuests.service.PlayerFlagService playerFlags;

    /** NPC_DIALOGUE conversations and /quest say (#2702). Null without the RVNKCore NPC bridge. */
    private org.fourz.RVNKQuests.dialogue.DialogueService dialogueService;

    /** Objective waypoints (#2264): tracked quest, bossbar, compass, trail. */
    private org.fourz.RVNKQuests.waypoint.WaypointService waypointService;

    /** Actionbar lines for a committed beat and its on_advance rewards (#2440). */
    private org.fourz.RVNKQuests.quest.AdvanceActionbar advanceActionbar;

    /** Opaque PlaceholderAPI expansion handle; typed Object so this class never links PAPI (#2214). */
    private Object placeholderExpansion;

    // RVNKCore integration
    private boolean rvnkCoreAvailable = false;
    private Object rvnkCoreInstance = null;

    @Override
    public void onEnable() {
        // Initialize both new and legacy loggers
        logger = LogManager.getInstance(this, getClass());

        logger.info("Initializing RVNKQuests plugin");

        try {
            // Load configuration
            configManager = new ConfigManager(this);

            // Update log level from config
            updateGlobalLogLevel(configManager.getLogLevel());

            // Initialize database layer
            fallbackTracker = new FallbackTracker(
                    configManager.getConfig().getInt("database.fallback.consecutive_failures", 3),
                    configManager.getConfig().getInt("database.fallback.recovery_minutes", 5) * 60 * 1000L,
                    LogManager.getInstance(this, "FallbackTracker"));
            databaseManager = new DatabaseManager(this, fallbackTracker);

            if (!databaseManager.initialize()) {
                logger.warning("Database initialization failed - using YAML fallback");
            }

            // Initialize quest definition repository (SQL primary, YAML fallback)
            if (databaseManager.isAvailable()) {
                questRepository = new QuestRepositoryImpl(this, databaseManager);
                logger.debug("Quest definition repository initialized (SQL)");
            } else {
                questRepository = new QuestYamlRepository(this);
                logger.debug("Quest definition repository initialized (YAML fallback)");
            }

            // once: server reward records (#2268): SQL table when the database is up, else a file
            if (databaseManager.isAvailable()) {
                onceRewardStore = new org.fourz.RVNKQuests.data.OnceRewardRepositoryImpl(
                        databaseManager::getConnection, databaseManager.table("quest_once_rewards"),
                        databaseManager.isMySQL(), databaseManager.getExecutor());
            } else {
                onceRewardStore = new org.fourz.RVNKQuests.data.OnceRewardYamlStore(
                        new java.io.File(getDataFolder(), "once_rewards.yml"));
            }

            // Per-player quest flags (#2702): SQL table when the database is up, else a file
            org.fourz.RVNKQuests.data.IPlayerFlagStore flagStore;
            if (databaseManager.isAvailable()) {
                flagStore = new org.fourz.RVNKQuests.data.PlayerFlagRepositoryImpl(
                        databaseManager::getConnection, databaseManager.table("quest_player_flags"),
                        databaseManager.isMySQL(), databaseManager.getExecutor());
            } else {
                flagStore = new org.fourz.RVNKQuests.data.PlayerFlagYamlStore(
                        new java.io.File(getDataFolder(), "player_flags.yml"));
            }
            playerFlags = new org.fourz.RVNKQuests.service.PlayerFlagService(flagStore,
                    LogManager.getInstance(this, "PlayerFlags")::warning);

            // Initialize quest progress service
            questProgressService = new QuestProgressServiceImpl(this, databaseManager);

            // Initialize preference repository
            preferenceRepository = new PreferenceRepositoryImpl(this, databaseManager);

            // Initialize managers in correct dependency order
            questPartyService = new org.fourz.RVNKQuests.party.QuestPartyService(this);
            questManager = new QuestManager(this);
            commandManager = new CommandManager(this);
            commandManager.initialize();

            // Initialize service layer — RewardService receives questManager so that
            // QuestUnlockRewardProcessor can start quests without a post-construction cast.
            rewardService = new RewardServiceImpl(this, questManager);
            questChainService = new QuestChainServiceImpl(this, questProgressService, rewardService);
            objectiveService = new ObjectiveServiceImpl(this);
            journalService = new JournalServiceImpl(this);
            notificationService = new NotificationServiceImpl(this);
            repeatableQuestService = new RepeatableQuestServiceImpl(this, databaseManager, questProgressService);

            // WORLD_EVENT detection (#1017). Started after questManager exists because the
            // scheduler discovers components by walking the live quest list rather than keeping a
            // registry — see WorldEventScheduler for why there is no registry.
            worldEventScheduler = new org.fourz.RVNKQuests.trigger.WorldEventScheduler(this);
            worldEventScheduler.start();

            // Register player join/quit listener for progress loading/saving
            getServer().getPluginManager().registerEvents(new PlayerJoinQuitListener(this), this);

            // Register quest menu listener for GUI interactions (feat-24)
            getServer().getPluginManager().registerEvents(new QuestMenuListener(this), this);

            // Register chain progress listener — bridges quest completion to chain service
            getServer().getPluginManager().registerEvents(new ChainProgressListener(this), this);

            // NPC bridge (#2214) - before quests register, so their key check can be scheduled
            initNpcBridge();

            // Sky-stack relay (#2704) - before quests register, so SKYSTACK_* components are built
            org.fourz.RVNKQuests.skystack.SkyStackBridge.install(this, LogManager.getInstance(this, "SkyStackBridge"));

            // quest debug fire checks rvnkcore.qa.subject on the target (#2265)
            registerQaSubjectPermission();

            // Initialize lore database if enabled
            if (configManager.isLoreDatabaseEnabled()) {
                loreDatabase = new LoreDatabase(this, databaseManager);
            }

            // Seed default quest definitions on first run
            new QuestDefinitionSeeder(this).seedIfNeeded();

            // Register quests (loads from repository + hardcoded fallbacks)
            questManager.initializeQuests();

            // Seed quest chain definitions (requires quests to be loaded first)
            logger.debug("About to seed quest chain definitions...");
            new QuestChainDefinitionSeeder(this).seedIfNeeded();
            logger.debug("Quest chain seeding complete");

            // Softdepend bridge for activating worlds a quest declares (#1875).
            worldActivation = new org.fourz.RVNKQuests.integration.WorldActivationService(this);

            // Initialize lore integration and pre-populate quest books from lore DB
            loreIntegration = new LoreIntegrationImpl(this);
            QuestItem.setLoreIntegration(loreIntegration);
            if (rewardService instanceof RewardServiceImpl) {
                ((RewardServiceImpl) rewardService).setLoreIntegration(loreIntegration);
            }
            // Seed known quest books (async, falls back to hardcoded if RVNKLore unavailable)
            QuestItem.populateFromLoreAsync("grotsnouts_journal",
                    "DIS AIN'T RIGHT!", "GrotSnout's journal about being stuck in the overworld.");
            QuestItem.populateFromLoreAsync("grotsnouts_last_stand",
                    "GrotSnout's Last Stand", "GrotSnout's final journal entry before facing the portal guardians.");
            logger.info("Lore integration initialized (available: " + loreIntegration.isLoreAvailable() + ")");

            // Register services with RVNKCore if available
            registerWithRVNKCore();

            // %rvnkquests_*% placeholders (#2214) - only when PlaceholderAPI is enabled
            initPlaceholders();

            // Actionbar feedback for beats and on_advance rewards (#2440); prefs apply in the sender
            advanceActionbar = new org.fourz.RVNKQuests.quest.AdvanceActionbar(this::sendActionbarFeedback,
                System::currentTimeMillis);

            // Objective waypoints (#2264) - after quests load, so the tick finds them
            waypointService = org.fourz.RVNKQuests.waypoint.WaypointService.create(this);
            waypointService.start();

            logger.info("RVNKQuests plugin enabled successfully");
        } catch (Exception e) {
            logger.error("Failed to initialize RVNKQuests plugin", e);
        }
    }

    /**
     * Makes sure {@code rvnkcore.qa.subject} is a declared, default-false node (#2265).
     *
     * <p>{@code quest debug fire} checks it on the target. An undeclared node defaults to OP in
     * Bukkit, so on a server whose RVNKCore predates 1.5.102 (RVNK Event ran 1.5.101) every op would
     * silently count as a QA subject. RVNKCore 1.5.102+ declares the node itself; declaring it a
     * second time in plugin.yml would make the server log a duplicate-permission warning with a
     * stack trace on every boot, so it is added here only when nobody has declared it.</p>
     */
    private void registerQaSubjectPermission() {
        try {
            org.bukkit.plugin.PluginManager pm = getServer().getPluginManager();
            if (pm.getPermission(org.fourz.RVNKQuests.util.QaFireGate.PERM_QA_SUBJECT) == null) {
                pm.addPermission(new org.bukkit.permissions.Permission(
                        org.fourz.RVNKQuests.util.QaFireGate.PERM_QA_SUBJECT,
                        "Target of /quest debug fire on a non-Dev tier (#2265); granted by the QA group",
                        org.bukkit.permissions.PermissionDefault.FALSE));
                logger.debug("Declared " + org.fourz.RVNKQuests.util.QaFireGate.PERM_QA_SUBJECT
                        + " (default false) - RVNKCore did not");
            }
        } catch (IllegalArgumentException alreadyDeclared) {
            // Declared between the check and the add; the existing declaration stands.
        }
    }

    @Override
    public void onDisable() {
        logger.info("Disabling RVNKQuests plugin");

        try {
            // Drop the PlaceholderAPI expansion before the services it reads go away (#2214)
            shutdownPlaceholders();

            // Remove every waypoint bar before the quests it reads go away (#2264)
            if (waypointService != null) {
                waypointService.shutdown();
                waypointService = null;
            }

            // Unregister from RVNKCore first
            unregisterFromRVNKCore();

            // Shut down commands before tearing down services they may reference
            if (commandManager != null) {
                commandManager.shutdown();
            }

            // Stop WORLD_EVENT polling before the quests it reads are torn down (#1017),
            // otherwise a poll can land mid-cleanup and walk a half-dismantled quest list.
            if (worldEventScheduler != null) {
                worldEventScheduler.shutdown();
            }

            // Drop every /quest debug trace sink (#2093). Each one holds a CommandSender, so
            // leaving them attached leaks the sender across a reload. The QA session log level
            // needs no unwinding here: it is raised in memory only and LogManager.clearLoggers()
            // below discards it.
            org.fourz.RVNKQuests.util.QuestTrace.clear();

            // Clean up quests first
            if (questManager != null) {
                questManager.cleanupQuests();
            }

            // Dissolve quest parties (#1982) — in-memory only, nothing to persist
            if (questPartyService != null) {
                questPartyService.shutdown();
            }

            // Flush chain progress to DB before shutting down the connection pool
            if (questChainService instanceof QuestChainServiceImpl chainServiceImpl) {
                try {
                    chainServiceImpl.flush().get(5, java.util.concurrent.TimeUnit.SECONDS);
                } catch (Exception e) {
                    logger.warning("Chain progress flush timed out or failed: " + e.getMessage());
                }
            }

            // Shutdown quest progress service (flushes pending saves)
            if (questProgressService != null) {
                questProgressService.shutdown();
            }

            // Shutdown repeatable quest service
            if (repeatableQuestService != null) {
                repeatableQuestService.shutdown();
            }

            // Shutdown database
            if (databaseManager != null) {
                databaseManager.shutdown();
            }

            // Close lore database
            if (loreDatabase != null) {
                loreDatabase.close();
            }

            // Shutdown notification service
            if (notificationService != null) {
                notificationService.shutdown();
            }

            logger.info("RVNKQuests plugin disabled successfully");
        } catch (Exception e) {
            logger.error("Error during plugin shutdown", e);
        }

        // Clean up loggers on shutdown
        LogManager.clearLoggers(this);
    }

    /**
     * Gets the LogManager instance for this plugin.
     * @return The LogManager instance
     */
    public LogManager getLogManager() {
        return logger;
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    /**
     * Gets the quest party service (#1982), or null before onEnable completes.
     * Callers fetch lazily at use time — quests are constructed during registration.
     */
    public org.fourz.RVNKQuests.party.QuestPartyService getQuestPartyService() {
        return questPartyService;
    }

    /**
     * The central NPC listener (#2214), or null when the running RVNKCore has no NPC bridge.
     * NPC components fetch it at click time, never in their constructors.
     */
    public org.fourz.RVNKQuests.npc.NpcInteractionCoordinator getNpcCoordinator() {
        return npcCoordinator;
    }

    /**
     * Registers the central NPC listener (#2214).
     *
     * <p>Skipped with one warning when RVNKCore is older than 1.5.99-alpha: there the
     * {@code RvnkNpcInteractEvent} class does not exist, and registering a listener for it throws
     * {@code NoClassDefFoundError}, an Error that would abort the rest of onEnable.</p>
     */
    private void initNpcBridge() {
        if (!org.fourz.RVNKQuests.npc.NpcApi.isPresent()) {
            logger.warning("RVNKCore has no NPC bridge (needs 1.5.99-alpha+) - NPC_INTERACT, TALK_TO and DELIVER are disabled");
            return;
        }
        try {
            LogManager npcLog = LogManager.getInstance(this, "NpcInteraction");
            npcCoordinator = new org.fourz.RVNKQuests.npc.NpcInteractionCoordinator(
                () -> org.fourz.RVNKQuests.npc.NpcInteractionCoordinator.collect(
                    questManager != null ? questManager.getAllQuests() : java.util.List.of()),
                () -> org.fourz.rvnkcore.RVNKCore.getServiceSafe(org.fourz.rvnkcore.api.service.INpcService.class),
                (key, context) -> {
                    ILoreIntegration lore = loreIntegration;
                    if (lore == null || !lore.isLoreAvailable()) {
                        return java.util.concurrent.CompletableFuture.completedFuture(java.util.Optional.empty());
                    }
                    return lore.getNPCDialogue(key, context);
                },
                task -> {
                    if (isEnabled()) getServer().getScheduler().runTask(this, task);
                },
                // 5 s: lets Citizens finish loading its NPCs after startup before keys are checked
                task -> {
                    if (isEnabled()) getServer().getScheduler().runTaskLater(this, task, 100L);
                },
                npcLog::warning,
                npcLog::debug);
            // One real click can arrive as two events; the second speaks no line (#2696)
            npcCoordinator.setDuplicateClickWindow(250L, null);
            getServer().getPluginManager().registerEvents(npcCoordinator, this);
            logger.info("NPC bridge listener registered (NPC_INTERACT, TALK_TO, DELIVER, npc_<key>_<context> dialogue)");
            initDialogue();
        } catch (Throwable t) {
            npcCoordinator = null;
            logger.warning("NPC bridge listener failed to register: " + t.getClass().getSimpleName()
                + ": " + t.getMessage());
        }
    }

    /**
     * NPC_DIALOGUE (#2702): the conversation engine, its opener on the NPC coordinator, the
     * quit/death/world-change listener, and a 30-second sweep of timed-out sessions.
     */
    private void initDialogue() {
        if (npcCoordinator == null || playerFlags == null) return;
        try {
            dialogueService = new org.fourz.RVNKQuests.dialogue.DialogueService(
                new org.fourz.RVNKQuests.dialogue.BukkitDialogueRuntime(this),
                new org.fourz.RVNKQuests.dialogue.DialogueSessionManager(), playerFlags);
            npcCoordinator.setDialogueOpener((player, component, npcName, npcLocation) ->
                component instanceof org.fourz.RVNKQuests.dialogue.GenericNpcDialogueObjective dialogue
                    && dialogueService.open(player, dialogue, npcName, npcLocation));
            getServer().getPluginManager().registerEvents(
                new org.fourz.RVNKQuests.dialogue.DialogueLifecycleListener(dialogueService), this);
            getServer().getScheduler().runTaskTimer(this,
                () -> dialogueService.sessions().sweep(System.currentTimeMillis()), 600L, 600L);
            logger.info("NPC_DIALOGUE enabled (/quest say)");
        } catch (Throwable t) {
            dialogueService = null;
            logger.warning("NPC_DIALOGUE failed to start: " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /** The NPC_DIALOGUE engine (#2702); null without the NPC bridge. */
    public org.fourz.RVNKQuests.dialogue.DialogueService getDialogueService() {
        return dialogueService;
    }

    /** Per-player quest flags (#2702); null before onEnable has run, and in unit tests. */
    public org.fourz.RVNKQuests.service.PlayerFlagService getPlayerFlags() {
        return playerFlags;
    }

    /**
     * Registers {@code %rvnkquests_*%} when PlaceholderAPI is enabled (#2214).
     *
     * <p>PlaceholderAPI classes are reached only through {@code PlaceholderRegistrar}, which is
     * loaded after the enabled check, so RVNKQuests loads normally without PlaceholderAPI.
     * Values come from in-memory progress, never the database.</p>
     */
    private void initPlaceholders() {
        try {
            Plugin papi = getServer().getPluginManager().getPlugin("PlaceholderAPI");
            if (papi == null || !papi.isEnabled()) {
                logger.info("PlaceholderAPI not enabled - %rvnkquests_*% placeholders not registered");
                return;
            }
            org.fourz.RVNKQuests.placeholder.QuestPlaceholderSource source =
                new org.fourz.RVNKQuests.placeholder.QuestPlaceholderSource(
                    uuid -> {
                        IQuestProgressService service = questProgressService;
                        return service == null ? null : service.getCachedProgress(uuid).orElse(null);
                    },
                    questId -> {
                        QuestManager manager = questManager;
                        org.fourz.RVNKQuests.quest.Quest quest =
                            manager == null ? null : manager.findQuestQuietly(questId);
                        if (quest instanceof org.fourz.RVNKQuests.quest.DataDrivenQuest dq) {
                            return dq.getStepModel();
                        }
                        return quest == null ? null
                            : org.fourz.RVNKQuests.placeholder.QuestStepModel.nameOnly(quest.getName());
                    });
            Object handle = org.fourz.RVNKQuests.placeholder.PlaceholderRegistrar.register(this, source);
            if (handle == null) {
                logger.warning("PlaceholderAPI refused the rvnkquests expansion - placeholders not registered");
                return;
            }
            placeholderExpansion = handle;
            logger.info("PlaceholderAPI expansion registered - %rvnkquests_*%");
        } catch (Throwable t) {
            logger.warning("PlaceholderAPI expansion failed to register: "
                + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void shutdownPlaceholders() {
        if (placeholderExpansion == null) return;
        try {
            org.fourz.RVNKQuests.placeholder.PlaceholderRegistrar.unregister(placeholderExpansion);
        } catch (Throwable t) {
            logger.warning("Failed to unregister PlaceholderAPI expansion: " + t.getMessage());
        }
        placeholderExpansion = null;
    }

    /**
     * Gets the WORLD_EVENT scheduler (#1017), or null before onEnable completes.
     */
    public org.fourz.RVNKQuests.trigger.WorldEventScheduler getWorldEventScheduler() {
        return worldEventScheduler;
    }

    public QuestManager getQuestManager() {
        return questManager;
    }

    /**
     * Gets the database manager instance.
     * @return The database manager
     */
    public DatabaseManager getDatabaseManager() {
        return databaseManager;
    }

    /**
     * The server-wide record of fired {@code once: server} rewards (#2268).
     * @return the store; null only before onEnable has run
     */
    public org.fourz.RVNKQuests.data.IOnceRewardStore getOnceRewardStore() {
        return onceRewardStore;
    }

    /**
     * Gets the quest definition repository.
     * @return The quest repository (SQL or YAML fallback)
     */
    public IQuestRepository getQuestRepository() {
        return questRepository;
    }

    /**
     * Gets the quest progress service for per-player state management.
     * @return The quest progress service
     */
    public IQuestProgressService getQuestProgressService() {
        return questProgressService;
    }

    /**
     * Gets the preference repository for player notification preferences.
     * @return The preference repository
     */
    public IPreferenceRepository getPreferenceRepository() {
        return preferenceRepository;
    }

    /**
     * Actionbar feedback for committed beats and on_advance rewards (#2440). Null before enable
     * finishes and in unit tests.
     */
    public org.fourz.RVNKQuests.quest.AdvanceActionbar getAdvanceActionbar() {
        return advanceActionbar;
    }

    /** One actionbar line, through the notification service so the player's prefs apply. */
    @SuppressWarnings("deprecation")
    private void sendActionbarFeedback(org.bukkit.entity.Player player, String text) {
        INotificationService notif = getNotificationService();
        if (notif != null) {
            notif.sendActionbarFeedback(player, text);
        } else {
            player.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                net.md_5.bungee.api.chat.TextComponent.fromLegacyText(text));
        }
    }

    /**
     * Objective waypoints (#2264). Null before enable finishes, after disable, and in unit tests.
     */
    public org.fourz.RVNKQuests.waypoint.WaypointService getWaypointService() {
        return waypointService;
    }

    /**
     * Gets the shared RVNKLore integration (soft-dep). May be null before startup
     * completes or if RVNKLore is absent; callers should null-check and treat null
     * as "lore unavailable". This is the single RVNKLore reflection surface (#1494).
     * @return The lore integration, or null
     */
    public ILoreIntegration getLoreIntegration() {
        return loreIntegration;
    }

    /**
     * Bridge for making a quest's declared worlds usable (#1875). Never null once enabled;
     * degrades to a logged no-op when RVNKWorlds is absent.
     *
     * @return The world activation service
     */
    public org.fourz.RVNKQuests.integration.WorldActivationService getWorldActivation() {
        return worldActivation;
    }

    /**
     * Gets the fallback tracker for database failure handling.
     * @return The fallback tracker
     */
    public FallbackTracker getFallbackTracker() {
        return fallbackTracker;
    }

    /**
     * Gets the lore database instance
     * @return The lore database or null if not enabled
     */
    public LoreDatabase getLoreDatabase() {
        return loreDatabase;
    }

    /**
     * Checks if this plugin has an active lore database
     * @return true if the lore database is enabled and initialized
     */
    public boolean hasLoreDatabase() {
        return loreDatabase != null;
    }

    /**
     * Gets the reward service for reward delivery.
     * @return The reward service
     */
    public IRewardService getRewardService() {
        return rewardService;
    }

    /**
     * Gets the quest chain service for chain management.
     * @return The quest chain service
     */
    public IQuestChainService getQuestChainService() {
        return questChainService;
    }

    /**
     * Gets the objective service for objective management.
     * @return The objective service
     */
    public IObjectiveService getObjectiveService() {
        return objectiveService;
    }

    /**
     * Gets the journal service for quest history and statistics.
     * @return The journal service
     */
    public IJournalService getJournalService() {
        return journalService;
    }

    /**
     * Gets the notification service for quest notifications.
     * @return The notification service
     */
    public INotificationService getNotificationService() {
        return notificationService;
    }

    /**
     * Gets the repeatable quest service for repeatability and cooldowns.
     * @return The repeatable quest service
     */
    public IRepeatableQuestService getRepeatableQuestService() {
        return repeatableQuestService;
    }

    /**
     * Updates the log level across all plugin components.
     * This ensures consistent logging behavior throughout the plugin.
     *
     * @param level The new logging level to apply
     */
    public void updateGlobalLogLevel(Level level) {
        // Set plugin-wide log level for all existing and future LogManager instances
        LogManager.setPluginLogLevel(this, level);
    }

    // ==================== RVNKCore Integration ====================

    /**
     * Checks if RVNKCore integration is available.
     * @return true if RVNKCore services are registered
     */
    public boolean isRVNKCoreAvailable() {
        return rvnkCoreAvailable;
    }

    /**
     * Registers services with RVNKCore ServiceRegistry if available.
     * Uses reflection to avoid hard dependency on RVNKCore classes.
     */
    private void registerWithRVNKCore() {
        Plugin rvnkCorePlugin = getServer().getPluginManager().getPlugin("RVNKCore");
        if (rvnkCorePlugin == null || !rvnkCorePlugin.isEnabled()) {
            logger.info("RVNKCore not found - running in standalone mode");
            return;
        }

        try {
            // Get RVNKCore instance via static getInstance() method
            Class<?> rvnkCoreClass = Class.forName("org.fourz.rvnkcore.RVNKCore");
            Object coreInstance = rvnkCoreClass.getMethod("getInstance").invoke(null);
            if (coreInstance == null) {
                logger.warning("RVNKCore instance is null - services not registered");
                return;
            }

            // Get the ServiceRegistry from RVNKCore
            Object serviceRegistry = rvnkCoreClass.getMethod("getServiceRegistry").invoke(coreInstance);
            if (serviceRegistry == null) {
                logger.warning("RVNKCore ServiceRegistry is null - services not registered");
                return;
            }

            // Get the registerService method
            Class<?> registryClass = serviceRegistry.getClass();
            java.lang.reflect.Method registerMethod = registryClass.getMethod("registerService", Class.class, Object.class);

            // Register all services with RVNKCore ServiceRegistry
            registerMethod.invoke(serviceRegistry, IQuestService.class, questManager);
            registerMethod.invoke(serviceRegistry, IQuestProgressService.class, questProgressService);
            registerMethod.invoke(serviceRegistry, IQuestDatabaseService.class, databaseManager);
            registerMethod.invoke(serviceRegistry, IRewardService.class, rewardService);
            registerMethod.invoke(serviceRegistry, IQuestChainService.class, questChainService);
            registerMethod.invoke(serviceRegistry, IObjectiveService.class, objectiveService);
            registerMethod.invoke(serviceRegistry, IJournalService.class, journalService);
            registerMethod.invoke(serviceRegistry, IRepeatableQuestService.class, repeatableQuestService);

            // REST endpoint (#2043). Guarded by its own Class.forName: an older RVNKCore
            // without IQuestsApiService must cost the REST surface only, not the other
            // eight services and not the plugin.
            try {
                Class<?> serviceInterface = Class.forName("org.fourz.rvnkcore.api.service.IQuestsApiService");
                Object apiEndpoint = Class.forName("org.fourz.RVNKQuests.api.QuestApiEndpointImpl")
                        .getConstructor(RVNKQuests.class).newInstance(this);
                registerMethod.invoke(serviceRegistry, serviceInterface, apiEndpoint);
                logger.info("Quest REST endpoint registered (IQuestsApiService)");
            } catch (ClassNotFoundException e) {
                logger.warning("Quest REST endpoint not registered - RVNKCore build predates IQuestsApiService (needs 1.5.82+)");
            } catch (Exception e) {
                logger.warning("Quest REST endpoint registration failed: " + e.getMessage());
            }

            rvnkCoreAvailable = true;
            rvnkCoreInstance = coreInstance;
            logger.info("RVNKCore integration enabled - 8 services registered");

            // Register notification types with PlayerPreferencesService
            registerNotificationTypes();

        } catch (ClassNotFoundException e) {
            logger.info("RVNKCore classes not found - running in standalone mode");
        } catch (Exception e) {
            logger.warning("Failed to register with RVNKCore: " + e.getMessage());
            logger.warning("Running in standalone mode");
        }
    }

    /**
     * Registers notification types with PlayerPreferencesService so players can control
     * which quest notifications they receive via /pref rvnkquests.
     *
     * <p>Wrapped in a ClassNotFoundException / NoClassDefFoundError catch so that this
     * method is safe when RVNKCore classes are absent from the classpath (standalone mode).</p>
     */
    private void registerNotificationTypes() {
        try {
            org.fourz.rvnkcore.RVNKCore core = org.fourz.rvnkcore.RVNKCore.getInstance();
            if (core == null) return;

            org.fourz.rvnkcore.service.registry.ServiceRegistry registry = core.getServiceRegistry();
            if (registry == null) return;

            org.fourz.rvnkcore.api.service.PlayerPreferencesService prefsService =
                    registry.getService(org.fourz.rvnkcore.api.service.PlayerPreferencesService.class);
            if (prefsService == null) {
                logger.debug("PlayerPreferencesService not available - notification types not registered");
                return;
            }

            java.util.List<org.fourz.rvnkcore.api.model.NotificationTypeDefinition> types =
                    java.util.Arrays.asList(
                            new org.fourz.rvnkcore.api.model.NotificationTypeDefinition(
                                    "rvnkquests", "quest_start", "New quest started", true),
                            new org.fourz.rvnkcore.api.model.NotificationTypeDefinition(
                                    "rvnkquests", "quest_complete", "Quest completed", true),
                            new org.fourz.rvnkcore.api.model.NotificationTypeDefinition(
                                    "rvnkquests", "quest_failed", "Quest failed or abandoned", true),
                            new org.fourz.rvnkcore.api.model.NotificationTypeDefinition(
                                    "rvnkquests", "objective_progress", "Objective progress updates", true),
                            new org.fourz.rvnkcore.api.model.NotificationTypeDefinition(
                                    "rvnkquests", "objective_complete", "Objective completed", true),
                            new org.fourz.rvnkcore.api.model.NotificationTypeDefinition(
                                    "rvnkquests", "quest_available", "New quest available notifications", true),
                            new org.fourz.rvnkcore.api.model.NotificationTypeDefinition(
                                    "rvnkquests", "milestone", "Quest milestone reached", true),
                            new org.fourz.rvnkcore.api.model.NotificationTypeDefinition(
                                    "rvnkquests", "chain_progress", "Quest chain progress", true)
                    );

            prefsService.registerNotificationTypes("rvnkquests", types);
            logger.debug("Registered " + types.size() + " notification types with PlayerPreferencesService");

        } catch (NoClassDefFoundError e) {
            logger.debug("RVNKCore not available for notification type registration");
        } catch (Exception e) {
            logger.debug("Failed to register notification types: " + e.getMessage());
        }
    }

    /**
     * Unregisters services from RVNKCore ServiceRegistry.
     */
    private void unregisterFromRVNKCore() {
        if (!rvnkCoreAvailable || rvnkCoreInstance == null) {
            return;
        }

        try {
            Class<?> rvnkCoreClass = rvnkCoreInstance.getClass();
            Object serviceRegistry = rvnkCoreClass.getMethod("getServiceRegistry").invoke(rvnkCoreInstance);
            if (serviceRegistry == null) {
                return;
            }

            Class<?> registryClass = serviceRegistry.getClass();
            java.lang.reflect.Method unregisterMethod = registryClass.getMethod("unregisterService", Class.class);

            // Unregister services in reverse order
            unregisterMethod.invoke(serviceRegistry, IRepeatableQuestService.class);
            unregisterMethod.invoke(serviceRegistry, IJournalService.class);
            unregisterMethod.invoke(serviceRegistry, IObjectiveService.class);
            unregisterMethod.invoke(serviceRegistry, IQuestChainService.class);
            unregisterMethod.invoke(serviceRegistry, IRewardService.class);
            unregisterMethod.invoke(serviceRegistry, IQuestDatabaseService.class);
            unregisterMethod.invoke(serviceRegistry, IQuestProgressService.class);
            unregisterMethod.invoke(serviceRegistry, IQuestService.class);

            logger.info("Services unregistered from RVNKCore");

        } catch (Exception e) {
            logger.warning("Failed to unregister from RVNKCore: " + e.getMessage());
        }

        rvnkCoreAvailable = false;
        rvnkCoreInstance = null;
    }
}
