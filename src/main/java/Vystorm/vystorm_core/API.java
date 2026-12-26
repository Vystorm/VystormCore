package Vystorm.vystorm_core;

import Vystorm.vystorm_core._advancedMethods.areaHandler.AreaInterface;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructureGeneratorInterface;
import Vystorm.vystorm_core._advancedMethods.worldGeneratorHandler.WorldGeneratorInterface;
import Vystorm.vystorm_core._advancedMethods.particleHandler.ParticleInterface;
import Vystorm.vystorm_core._advancedMethods.interactionGeneratorHandler.InteractionGeneratorInterface;
import Vystorm.vystorm_core._advancedMethods.packageHandler.PackageInterface;
import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugMessages;

import Vystorm.vystorm_core._uiMethods.autoGui.GuiInteface;
import Vystorm.vystorm_core._uiMethods.dialog.DialogInterface;
import Vystorm.vystorm_core._uiMethods.commands.CommandInterface;
import Vystorm.vystorm_core._uiMethods.admin.AdminInterface;
import Vystorm.vystorm_core._uiMethods.admin.AdminRegistry;
import Vystorm.vystorm_core._coreMethods.dataBaseHandler.DataBaseInterface;
import Vystorm.vystorm_core._coreMethods.dataStorage.DataStorageInterface;
import Vystorm.vystorm_core._parsersDebuggerEtc.debugger.DebugInterface;
import Vystorm.vystorm_core._coreMethods.eventRegulator.PriorityInterface;
import Vystorm.vystorm_core._advancedMethods.inventoryInteractor.InteractorInterface;
import Vystorm.vystorm_core._integrations.luckpermsIntegration.LuckpermsInterface;
import Vystorm.vystorm_core._parsersDebuggerEtc.messageParser.MessageInterface;
import Vystorm.vystorm_core._coreMethods.eventRegulator.NBTInterface;
import Vystorm.vystorm_core._coreMethods.inventoryEventHandler.InventoryEventInterface;
import Vystorm.vystorm_core._coreMethods.playerHandler.PlayerHandlerInterface;
import Vystorm.vystorm_core._coreMethods.ressourceLoader.RessourceInterface;
import Vystorm.vystorm_core._integrations.vault.VaultInterface;
import Vystorm.vystorm_core.singeltons.*;
import org.bukkit.plugin.Plugin;

import static Vystorm.vystorm_core.main.getPlugin;

/**
 * Central API class of the Vystorm Core plugin.
 * <p>
 * This class is the hub of Vystorm Core: every area is a manager reached through one accessor here. Each manager
 * is held by a holder and can be replaced at runtime through the {@code override...} methods.
 * </p>
 * <p>
 * Since 0.64.0 the features that used to be reachable only through free-standing static classes
 * ({@code PlatformCompat}, {@code AtomicFiles}, {@code ConfigEditor}, {@code ChatActions}, {@code Panels} ...) are
 * parts of these managers: folded into the manager they belong to ({@code data().files()},
 * {@code settings().config()}, {@code message().chat()}, {@code gui().panels()} ...) or, where no manager covered
 * the area, behind a new one ({@link #compat()}, {@link #tasks()}, {@link #loot()}, {@link #web()},
 * {@link #parties()}, {@link #items()}, {@link #mobs()}, {@link #runtime()}). The static classes remain and behave
 * as before. The table is in {@code docs/API.md}, section "The managers".
 * </p>
 *
 * <h2>Available subsystems</h2>
 * <ul>
 *     <li><b>Debug</b> - debugging and logging</li>
 *     <li><b>Data</b> - data storage and management</li>
 *     <li><b>Player</b> - player management and player data</li>
 *     <li><b>Command</b> - command registration and handling</li>
 *     <li><b>Luckperms</b> - permission checks with wildcards through the Bukkit permission API (no LuckPerms API)</li>
 *     <li><b>Vault</b> - Vault integration for economy and permissions</li>
 *     <li><b>GUI</b> - automatic GUI creation and management</li>
 *     <li><b>InventoryInteractor</b> - inventory interaction management</li>
 *     <li><b>Message</b> - message parsing and formatting</li>
 *     <li><b>Ressource</b> - resource loading and management</li>
 *     <li><b>Database</b> - database access (MySQL, MariaDB, etc.)</li>
 * </ul>
 *
 * <h2>Thread contract</h2>
 * The legacy handlers ({@code data()}, {@code nbt()}, {@code player()}, {@code ressource()}, {@code message()},
 * {@code gui()}) partly use unguarded maps and must only be called from the server thread. The newer services
 * ({@code ItemServices}, {@code MobServices}, {@code RuntimeContextHub} …) each document their own contract.
 * Version and capability query: {@link CoreApi}.
 *
 * <h2>Usage example</h2>
 * <pre>{@code
 * API api = CoreApi.api().orElseThrow();   // empty while Core is not enabled
 *
 * // write a debug message
 * api.debug().mid("[MyPlugin] Started", LocalDateTime.now());
 *
 * // read a player setting
 * String value = api.player().getSetting(player.getUniqueId(), "my-setting");
 *
 * // open the menu directory
 * api.gui().openDirectory(player, 0);
 * }</pre>
 *
 * @author Vystorm
 * @see DebugInterface
 * @see DataStorageInterface
 * @see DataBaseInterface
 */
public class API {
    /** Owner-bound event registration and execution, independent of WorldForge or a storyteller. */
    public Vystorm.vystorm_core.worldevent.WorldEvents events() { return Vystorm.vystorm_core.worldevent.WorldEvents.get(); }

    private final AreaSingelton areaSystem = new AreaSingelton();
    private final StructureGeneratorSingelton structureGeneratorSystem = new StructureGeneratorSingelton();
    private final WorldGeneratorSingelton worldGeneratorSystem = new WorldGeneratorSingelton();
    private final ParticleSingelton particleSystem = new ParticleSingelton();
    private final InteractionGeneratorSingelton interactionGeneratorSystem = new InteractionGeneratorSingelton();
    private final PackageSingelton packagesSystem = new PackageSingelton();


    /** The version of the API */
    private final String version;

    /** Reference to the Bukkit plugin */
    private final Plugin plugin;

    /** Singleton for the debug system */
    private final DebugSystemSingelton dbs;

    /** Singleton for the data storage system */
    private final DataSystemSingelton fss;

    /** Singleton for player data management */
    private final PlayerDataSingelton pds;

    /** Singleton for the command handler */
    private final CommandHandlerSingelton cmS;

    /** Singleton for the permission checks (named after LuckPerms, uses the Bukkit permission API) */
    private final LuckpermsSingelton lps;

    /** Singleton for the Vault integration */
    private final VaultSingelton vas;

    /** Singleton for the GUI system */
    private final GuiSingelton gui;
    private final DialogSingelton dialogs;
    private final AdminRegistry admin = new AdminRegistry();
    private Vystorm.vystorm_core._uiMethods.settings.SettingsInterface settings;

    /** Singleton for the inventory interactor */
    private final InventoryInteractorSingelton lis;

    /** Singleton for the message system */
    private final MessageSingelton mss;

    /** Singleton for the resource loader */
    private final RessourceSingelton ressource;

    /** Singleton for the database access */
    private final DataBaseSingelton dbase;

    private final NBTSingelton nbt;

    private final PrioritySingelton pry;

    /** Singleton for coalesced, post-operation inventory change notifications. */
    private final InventoryEventSingelton inventoryEvents;

    /**
     * Creates a new API instance with the given version.
     * <p>
     * Initializes all subsystems and their singletons. The plugin reference
     * is taken from {@link main#getPlugin()}.
     * </p>
     *
     * @param version the version label of the API (e.g. "1.0.0")
     */
    public API(String version) {
        this.version = version;
        this.plugin = getPlugin();
        this.dbs = new DebugSystemSingelton();
        this.fss = new DataSystemSingelton();
        this.pds = new PlayerDataSingelton();
        this.cmS = new CommandHandlerSingelton();
        this.lps = new LuckpermsSingelton();
        this.vas = new VaultSingelton();
        this.gui = new GuiSingelton();
        this.dialogs = new DialogSingelton();
         this.lis = new InventoryInteractorSingelton();
        this.mss = new MessageSingelton();
        this.ressource = new RessourceSingelton();
        this.dbase = new DataBaseSingelton();
        this.nbt = new NBTSingelton();
        this.pry = new PrioritySingelton();
        this.inventoryEvents = new InventoryEventSingelton();

    }

    /**
     * Returns the debug interface.
     * <p>
     * Gives access to debugging: logging, debug messages
     * and error records.
     * </p>
     *
     * @return the {@link DebugInterface} for debugging
     */
    public DebugInterface debug() {
        return dbs.getDebugger();
    }

    /**
     * Returns the data storage interface.
     * <p>
     * Gives access to the data storage system for saving and loading
     * configuration data and other persistent data.
     * </p>
     *
     * @return the {@link DataStorageInterface} for data storage
     */
    public DataStorageInterface data() {
        return fss.getInstance();
    }

    /**
     * Returns the player handler interface.
     * <p>
     * Gives access to player management: player data,
     * settings and statistics.
     * </p>
     *
     * @return the {@link PlayerHandlerInterface} for player operations
     */
    public PlayerHandlerInterface player() {
        return pds.getInstance();
    }

    /** @deprecated use {@link #overridePlayerHandler(org.bukkit.plugin.Plugin, PlayerHandlerInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overridePlayerHandler(PlayerHandlerInterface replacement) {
        pds.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overridePlayerHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overridePlayerHandler(org.bukkit.plugin.Plugin owner, PlayerHandlerInterface replacement) {
        ownedOverrides.apply(owner, "player", this::player, this::overridePlayerHandler, replacement);
    }

    /**
     * Returns the command interface.
     * <p>
     * Registers and manages commands, including
     * tab completion and command handling.
     * </p>
     *
     * @return the {@link CommandInterface} for command operations
     */
    public CommandInterface command() {
        return cmS.getInstance();
    }

    /**
     * Returns the permission interface.
     * <p>
     * Permission checks with wildcards through the Bukkit permission API.
     * The name is historical; no LuckPerms API is used.
     * </p>
     *
     * @return the {@link LuckpermsInterface} for permission checks
     */
    public LuckpermsInterface luckperms() {
        return lps.getInstance();
    }

    /**
     * Returns the Vault interface.
     * <p>
     * Vault integration for economy and
     * permission functions.
     * </p>
     *
     * @return the {@link VaultInterface} for Vault operations
     */
    public VaultInterface vault() {
        return vas.getInstance();
    }

    /**
     * Returns the GUI interface.
     * <p>
     * Creates and manages automatic GUIs
     * for player interaction.
     * </p>
     *
     * @return the {@link GuiInteface} for GUI operations
     */
    public GuiInteface gui() {
        return gui.getInstance();
    }

    /** Runtime-only registry for curated third-party admin dashboard modules. */
    public AdminInterface admin() { return admin; }

    /**
     * Central settings registry: register PLAYER sections (personal preferences) and SERVER sections
     * (config, admins only); Core shows them as native dialogs under /vmenu → Einstellungen and the pause menu.
     */
    public Vystorm.vystorm_core._uiMethods.settings.SettingsInterface settings() {
        if (settings == null) settings = new Vystorm.vystorm_core._uiMethods.settings.SettingsRegistry(
                Vystorm.vystorm_core.main.getPlugin(), this::dialogs, p -> gui().openDirectory(p, 0));
        return settings;
    }

    /** @deprecated use {@link #overrideSettings(org.bukkit.plugin.Plugin, Vystorm.vystorm_core._uiMethods.settings.SettingsInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideSettings(Vystorm.vystorm_core._uiMethods.settings.SettingsInterface replacement) {
        java.util.Objects.requireNonNull(replacement, "replacement");
        if (settings != null && settings != replacement) settings.clear();
        settings = replacement;
        DebugMessages.mid("[API] Handler override applied: overrideSettings");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideSettings(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core._uiMethods.settings.SettingsInterface replacement) {
        ownedOverrides.apply(owner, "settings", this::settings, this::overrideSettings, replacement);
    }

    /**
     * Returns the inventory interactor interface.
     * <p>
     * Manages inventory interactions
     * and click events.
     * </p>
     *
     * @return the {@link InteractorInterface} for inventory interaction
     */
    public InteractorInterface inventoryInteractor() {
        return lis.getInstance();
    }

    /**
     * Returns post-operation inventory change notifications. Watch registrations and signals must
     * be made on the server thread; callbacks are coalesced and run on the following tick.
     */
    public InventoryEventInterface inventoryEvents() { return inventoryEvents.getInstance(); }

    /** @deprecated use {@link #overrideInventoryEventHandler(org.bukkit.plugin.Plugin, InventoryEventInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideInventoryEventHandler(InventoryEventInterface replacement) {
        inventoryEvents.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideInventoryEventHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideInventoryEventHandler(org.bukkit.plugin.Plugin owner, InventoryEventInterface replacement) {
        ownedOverrides.apply(owner, "inventoryEvents", this::inventoryEvents, this::overrideInventoryEventHandler, replacement);
    }

    /**
     * Returns the message interface.
     * <p>
     * Parses and formats messages
     * with colours and placeholders.
     * </p>
     *
     * @return the {@link MessageInterface} for message operations
     */
    public MessageInterface message() {
        return mss.getInstance();
    }

    /**
     * Returns the resource interface.
     * <p>
     * Loads and manages plugin resources
     * such as configuration and language files.
     * </p>
     *
     * @return the {@link RessourceInterface} for resource operations
     */
    public RessourceInterface ressource() {
        return ressource.getInstance();
    }

    /**
     * Returns the database interface.
     * <p>
     * Database operations for
     * MySQL, MariaDB and other database systems.
     * </p>
     *
     * @return the {@link DataBaseInterface} for database operations
     */
    public DataBaseInterface database() {
        return dbase.getInstance();
    }

    /**
     * Localization: per-plugin language bundles ({@code lang/<code>.yml}), language choice per viewer, MiniMessage
     * formatting with named placeholders. Thread-safe. Capability {@link CoreApi.Capability#LOCALIZATION}.
     *
     * @since 0.22.0
     */
    public Vystorm.vystorm_core.lang.Localization lang() {
        return Vystorm.vystorm_core.lang.Localization.get();
    }

    public NBTInterface nbt() {
        return nbt.getInstance();
    }

    public PriorityInterface priority() {
        return pry.getInstance();
    }

    /** @deprecated use {@link #overrideNBT(org.bukkit.plugin.Plugin, NBTInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideNBT(NBTInterface newMethod) {
        nbt.override(newMethod);
        DebugMessages.mid("[API] Handler override applied: overrideNBT");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideNBT(org.bukkit.plugin.Plugin owner, NBTInterface replacement) {
        ownedOverrides.apply(owner, "nbt", this::nbt, this::overrideNBT, replacement);
    }

    /**
     * Replaces the database handler with your own implementation.
     * <p>
     * The default database handler is replaced at runtime.
     * </p>
     *
     * @param newMethod the new {@link DataBaseInterface} implementation
     * @deprecated use {@link #overrideDatabase(org.bukkit.plugin.Plugin, DataBaseInterface)}, which goes back to the default when your plugin is disabled
     */
    @Deprecated
    public void overrideDatabase(DataBaseInterface newMethod) {
        dbase.override(newMethod);
        DebugMessages.mid("[API] Handler override applied: overrideDatabase");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideDatabase(org.bukkit.plugin.Plugin owner, DataBaseInterface replacement) {
        ownedOverrides.apply(owner, "database", this::database, this::overrideDatabase, replacement);
    }

    /**
     * Replaces the data storage handler with your own implementation.
     * <p>
     * The default data storage handler is replaced at runtime.
     * </p>
     *
     * @param newMethod the new {@link DataStorageInterface} implementation
     * @deprecated use {@link #overrideDataStorage(org.bukkit.plugin.Plugin, DataStorageInterface)}, which goes back to the default when your plugin is disabled
     */
    @Deprecated
    public void overrideDataStorage(DataStorageInterface newMethod) {
        fss.override(newMethod);
        DebugMessages.mid("[API] Handler override applied: overrideDataStorage");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideDataStorage(org.bukkit.plugin.Plugin owner, DataStorageInterface replacement) {
        ownedOverrides.apply(owner, "data", this::data, this::overrideDataStorage, replacement);
    }

    /**
     * Replaces the debug handler with your own implementation.
     * <p>
     * The default debug handler is replaced at runtime.
     * </p>
     *
     * @param newMethod the new {@link DebugInterface} implementation
     * @deprecated use {@link #overrideDebugger(org.bukkit.plugin.Plugin, DebugInterface)}, which goes back to the default when your plugin is disabled
     */
    @Deprecated
    public void overrideDebugger(DebugInterface newMethod) {
        dbs.override(newMethod);
        DebugMessages.mid("[API] Handler override applied: overrideDebugger");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideDebugger(org.bukkit.plugin.Plugin owner, DebugInterface replacement) {
        ownedOverrides.apply(owner, "debug", this::debug, this::overrideDebugger, replacement);
    }

    /**
     * Replaces the command handler with your own implementation.
     * <p>
     * The default command handler is replaced at runtime.
     * </p>
     *
     * @param newMethod the new {@link CommandInterface} implementation
     * @deprecated use {@link #overrideCommandHandler(org.bukkit.plugin.Plugin, CommandInterface)}, which goes back to the default when your plugin is disabled
     */
    @Deprecated
    public void overrideCommandHandler(CommandInterface newMethod) {
        cmS.override(newMethod);
        DebugMessages.mid("[API] Handler override applied: overrideCommandHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideCommandHandler(org.bukkit.plugin.Plugin owner, CommandInterface replacement) {
        ownedOverrides.apply(owner, "command", this::command, this::overrideCommandHandler, replacement);
    }

    /**
     * Replaces the permission handler with your own implementation.
     * <p>
     * The default permission handler is replaced at runtime.
     * </p>
     *
     * @param newMethod the new {@link LuckpermsInterface} implementation
     * @deprecated use {@link #overrideLuckpermsHandler(org.bukkit.plugin.Plugin, LuckpermsInterface)}, which goes back to the default when your plugin is disabled
     */
    @Deprecated
    public void overrideLuckpermsHandler(LuckpermsInterface newMethod) {
        lps.override(newMethod);
        DebugMessages.mid("[API] Handler override applied: overrideLuckpermsHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideLuckpermsHandler(org.bukkit.plugin.Plugin owner, LuckpermsInterface replacement) {
        ownedOverrides.apply(owner, "luckperms", this::luckperms, this::overrideLuckpermsHandler, replacement);
    }

    /**
     * Replaces the Vault handler with your own implementation.
     * <p>
     * The default Vault handler is replaced at runtime.
     * </p>
     *
     * @param newMethod the new {@link VaultInterface} implementation
     * @deprecated use {@link #overrideVaultHandler(org.bukkit.plugin.Plugin, VaultInterface)}, which goes back to the default when your plugin is disabled
     */
    @Deprecated
    public void overrideVaultHandler(VaultInterface newMethod) {
        vas.override(newMethod);
        DebugMessages.mid("[API] Handler override applied: overrideVaultHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideVaultHandler(org.bukkit.plugin.Plugin owner, VaultInterface replacement) {
        ownedOverrides.apply(owner, "vault", this::vault, this::overrideVaultHandler, replacement);
    }

    /**
     * Replaces the GUI handler with your own implementation.
     * <p>
     * The default GUI handler is replaced at runtime.
     * </p>
     *
     * @param newMethod the new {@link GuiInteface} implementation
     * @deprecated use {@link #overrideGuiHandler(org.bukkit.plugin.Plugin, GuiInteface)}, which goes back to the default when your plugin is disabled
     */
    @Deprecated
    public void overrideGuiHandler(GuiInteface newMethod) {
        gui.override(newMethod);
        DebugMessages.mid("[API] Handler override applied: overrideGuiHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideGuiHandler(org.bukkit.plugin.Plugin owner, GuiInteface replacement) {
        ownedOverrides.apply(owner, "gui", this::gui, this::overrideGuiHandler, replacement);
    }

    /** Registers the owner's bundled tutorial.yml as a read-only native guide in /vmenu. */
    public void registerTutorial(org.bukkit.plugin.Plugin owner) {
        Vystorm.vystorm_core._uiMethods.tutorial.TutorialGuide.register(this, owner);
    }

    public DialogInterface dialogs() { return dialogs.getInstance(); }

    /** @deprecated use {@link #overrideDialogHandler(org.bukkit.plugin.Plugin, DialogInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideDialogHandler(DialogInterface replacement) {
        dialogs.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideDialogHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideDialogHandler(org.bukkit.plugin.Plugin owner, DialogInterface replacement) {
        ownedOverrides.apply(owner, "dialogs", this::dialogs, this::overrideDialogHandler, replacement);
    }

    /**
     * Replaces the inventory interactor handler with your own implementation.
     * <p>
     * The default inventory interactor handler is replaced at runtime.
     * </p>
     *
     * @param newMethod the new {@link InteractorInterface} implementation
     * @deprecated use {@link #overrideInventoryInteractorHandler(org.bukkit.plugin.Plugin, InteractorInterface)}, which goes back to the default when your plugin is disabled
     */
    @Deprecated
    public void overrideInventoryInteractorHandler(InteractorInterface newMethod) {
        lis.override(newMethod);
        DebugMessages.mid("[API] Handler override applied: overrideInventoryInteractorHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideInventoryInteractorHandler(org.bukkit.plugin.Plugin owner, InteractorInterface replacement) {
        ownedOverrides.apply(owner, "inventoryInteractor", this::inventoryInteractor, this::overrideInventoryInteractorHandler, replacement);
    }

    /**
     * Replaces the message handler with your own implementation.
     * <p>
     * The default message handler is replaced at runtime.
     * </p>
     *
     * @param newMethod the new {@link MessageInterface} implementation
     * @deprecated use {@link #overrideMessageHandler(org.bukkit.plugin.Plugin, MessageInterface)}, which goes back to the default when your plugin is disabled
     */
    @Deprecated
    public void overrideMessageHandler(MessageInterface newMethod) {
        mss.override(newMethod);
        DebugMessages.mid("[API] Handler override applied: overrideMessageHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideMessageHandler(org.bukkit.plugin.Plugin owner, MessageInterface replacement) {
        ownedOverrides.apply(owner, "message", this::message, this::overrideMessageHandler, replacement);
    }

    /**
     * Replaces the resource handler with your own implementation.
     * <p>
     * The default resource handler is replaced at runtime.
     * </p>
     *
     * @param newMethod the new {@link RessourceInterface} implementation
     * @deprecated use {@link #overrideRessourceHandler(org.bukkit.plugin.Plugin, RessourceInterface)}, which goes back to the default when your plugin is disabled
     */
    @Deprecated
    public void overrideRessourceHandler(RessourceInterface newMethod) {
        ressource.override(newMethod);
        DebugMessages.mid("[API] Handler override applied: overrideRessourceHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideRessourceHandler(org.bukkit.plugin.Plugin owner, RessourceInterface replacement) {
        ownedOverrides.apply(owner, "ressource", this::ressource, this::overrideRessourceHandler, replacement);
    }

    public AreaInterface area() { return areaSystem.getInstance(); }
    /** @deprecated use {@link #overrideAreaHandler(org.bukkit.plugin.Plugin, AreaInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideAreaHandler(AreaInterface replacement) {
        areaSystem.override(replacement);
        DebugMessages.mid("[API] Handler override applied: overrideAreaHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideAreaHandler(org.bukkit.plugin.Plugin owner, AreaInterface replacement) {
        ownedOverrides.apply(owner, "area", this::area, this::overrideAreaHandler, replacement);
    }

    public WorldGeneratorInterface worldGenerator() { return worldGeneratorSystem.getInstance(); }
    /** @deprecated use {@link #overrideWorldGeneratorHandler(org.bukkit.plugin.Plugin, WorldGeneratorInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideWorldGeneratorHandler(WorldGeneratorInterface replacement) {
        worldGeneratorSystem.override(replacement);
        DebugMessages.mid("[API] Handler override applied: overrideWorldGeneratorHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideWorldGeneratorHandler(org.bukkit.plugin.Plugin owner, WorldGeneratorInterface replacement) {
        ownedOverrides.apply(owner, "worldGenerator", this::worldGenerator, this::overrideWorldGeneratorHandler, replacement);
    }

    public ParticleInterface particle() { return particleSystem.getInstance(); }
    /** @deprecated use {@link #overrideParticleHandler(org.bukkit.plugin.Plugin, ParticleInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideParticleHandler(ParticleInterface replacement) {
        particleSystem.override(replacement);
        DebugMessages.mid("[API] Handler override applied: overrideParticleHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideParticleHandler(org.bukkit.plugin.Plugin owner, ParticleInterface replacement) {
        ownedOverrides.apply(owner, "particle", this::particle, this::overrideParticleHandler, replacement);
    }

    public InteractionGeneratorInterface interactionGenerator() { return interactionGeneratorSystem.getInstance(); }
    /** @deprecated use {@link #overrideInteractionGeneratorHandler(org.bukkit.plugin.Plugin, InteractionGeneratorInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideInteractionGeneratorHandler(InteractionGeneratorInterface replacement) {
        interactionGeneratorSystem.override(replacement);
        DebugMessages.mid("[API] Handler override applied: overrideInteractionGeneratorHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideInteractionGeneratorHandler(org.bukkit.plugin.Plugin owner, InteractionGeneratorInterface replacement) {
        ownedOverrides.apply(owner, "interactionGenerator", this::interactionGenerator, this::overrideInteractionGeneratorHandler, replacement);
    }

    public PackageInterface packages() { return packagesSystem.getInstance(); }
    /** @deprecated use {@link #overridePackageHandler(org.bukkit.plugin.Plugin, PackageInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overridePackageHandler(PackageInterface replacement) {
        packagesSystem.override(replacement);
        DebugMessages.mid("[API] Handler override applied: overridePackageHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overridePackageHandler(org.bukkit.plugin.Plugin owner, PackageInterface replacement) {
        ownedOverrides.apply(owner, "packages", this::packages, this::overridePackageHandler, replacement);
    }

    public StructureGeneratorInterface structureGenerator() { return structureGeneratorSystem.getInstance(); }
    /** @deprecated use {@link #overrideStructureGeneratorHandler(org.bukkit.plugin.Plugin, StructureGeneratorInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideStructureGeneratorHandler(StructureGeneratorInterface replacement) {
        structureGeneratorSystem.override(replacement);
        DebugMessages.mid("[API] Handler override applied: overrideStructureGeneratorHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideStructureGeneratorHandler(org.bukkit.plugin.Plugin owner, StructureGeneratorInterface replacement) {
        ownedOverrides.apply(owner, "structureGenerator", this::structureGenerator, this::overrideStructureGeneratorHandler, replacement);
    }

    // ---- Managers added in 0.64.0. Each one delegates to the static classes that were the only entry before. ----

    private final ManagerHolder<Vystorm.vystorm_core.compat.CompatInterface> compatSystem =
            new ManagerHolder<>(new Vystorm.vystorm_core.compat.CompatInterface() {});
    private final ManagerHolder<Vystorm.vystorm_core.schedule.TaskGroupInterface> taskSystem =
            new ManagerHolder<>(Vystorm.vystorm_core.schedule.TaskGroupInterface.DEFAULT);
    private final ManagerHolder<Vystorm.vystorm_core.loot.LootInterface> lootSystem =
            new ManagerHolder<>(new Vystorm.vystorm_core.loot.LootInterface() {});
    private final ManagerHolder<Vystorm.vystorm_core.web.WebInterface> webSystem =
            new ManagerHolder<>(new Vystorm.vystorm_core.web.WebInterface() {});
    private final ManagerHolder<Vystorm.vystorm_core.party.PartyServicesInterface> partySystem =
            new ManagerHolder<>(Vystorm.vystorm_core.party.PartyServicesInterface.DEFAULT);
    private final ManagerHolder<Vystorm.vystorm_core.item.ItemsInterface> itemSystem =
            new ManagerHolder<>(new Vystorm.vystorm_core.item.ItemsInterface() {});
    private final ManagerHolder<Vystorm.vystorm_core.mob.MobsInterface> mobSystem =
            new ManagerHolder<>(new Vystorm.vystorm_core.mob.MobsInterface() {});
    private final ManagerHolder<Vystorm.vystorm_core.runtime.RuntimeInterface> runtimeSystem =
            new ManagerHolder<>(new Vystorm.vystorm_core.runtime.RuntimeInterface() {});

    /**
     * Differences between Paper 1.20.6 to 26.x and Spigot: {@code platform()}, {@code server()}, {@code inventory()},
     * {@code gameplay()}, {@code world()}, {@code storage()}, {@code items()}, {@code navigation()} and smaller groups.
     * Capability {@link CoreApi.Capability#MANAGERS}.
     *
     * @since 0.64.0
     */
    public Vystorm.vystorm_core.compat.CompatInterface compat() { return compatSystem.getInstance(); }

    /** @deprecated use {@link #overrideCompatHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.compat.CompatInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideCompatHandler(Vystorm.vystorm_core.compat.CompatInterface replacement) {
        compatSystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideCompatHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideCompatHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.compat.CompatInterface replacement) {
        ownedOverrides.apply(owner, "compat", this::compat, this::overrideCompatHandler, replacement);
    }

    /** Task groups of a plugin part: {@code api.tasks().of(plugin, name)}. @since 0.64.0 */
    public Vystorm.vystorm_core.schedule.TaskGroupInterface tasks() { return taskSystem.getInstance(); }

    /** @deprecated use {@link #overrideTaskHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.schedule.TaskGroupInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideTaskHandler(Vystorm.vystorm_core.schedule.TaskGroupInterface replacement) {
        taskSystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideTaskHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideTaskHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.schedule.TaskGroupInterface replacement) {
        ownedOverrides.apply(owner, "tasks", this::tasks, this::overrideTaskHandler, replacement);
    }

    /** Shared loot tables, rolls, mob drops, luck and reward pouches. @since 0.64.0 */
    public Vystorm.vystorm_core.loot.LootInterface loot() { return lootSystem.getInstance(); }

    /** @deprecated use {@link #overrideLootHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.loot.LootInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideLootHandler(Vystorm.vystorm_core.loot.LootInterface replacement) {
        lootSystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideLootHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideLootHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.loot.LootInterface replacement) {
        ownedOverrides.apply(owner, "loot", this::loot, this::overrideLootHandler, replacement);
    }

    /** Web modules, login links, live events and the optional client mod. @since 0.64.0 */
    public Vystorm.vystorm_core.web.WebInterface web() { return webSystem.getInstance(); }

    /** @deprecated use {@link #overrideWebHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.web.WebInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideWebHandler(Vystorm.vystorm_core.web.WebInterface replacement) {
        webSystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideWebHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideWebHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.web.WebInterface replacement) {
        ownedOverrides.apply(owner, "web", this::web, this::overrideWebHandler, replacement);
    }

    /** Parties of players, whichever plugin provides them. @since 0.64.0 */
    public Vystorm.vystorm_core.party.PartyServicesInterface parties() { return partySystem.getInstance(); }

    /** @deprecated use {@link #overridePartyHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.party.PartyServicesInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overridePartyHandler(Vystorm.vystorm_core.party.PartyServicesInterface replacement) {
        partySystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overridePartyHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overridePartyHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.party.PartyServicesInterface replacement) {
        ownedOverrides.apply(owner, "parties", this::parties, this::overridePartyHandler, replacement);
    }

    /** Managed items, item references, item locks and MMOItems. @since 0.64.0 */
    public Vystorm.vystorm_core.item.ItemsInterface items() { return itemSystem.getInstance(); }

    /** @deprecated use {@link #overrideItemHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.item.ItemsInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideItemHandler(Vystorm.vystorm_core.item.ItemsInterface replacement) {
        itemSystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideItemHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideItemHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.item.ItemsInterface replacement) {
        ownedOverrides.apply(owner, "items", this::items, this::overrideItemHandler, replacement);
    }

    /** Mob provider, mob extensions, mob references, relations and MythicMobs. @since 0.64.0 */
    public Vystorm.vystorm_core.mob.MobsInterface mobs() { return mobSystem.getInstance(); }

    /** @deprecated use {@link #overrideMobHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.mob.MobsInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideMobHandler(Vystorm.vystorm_core.mob.MobsInterface replacement) {
        mobSystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideMobHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideMobHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.mob.MobsInterface replacement) {
        ownedOverrides.apply(owner, "mobs", this::mobs, this::overrideMobHandler, replacement);
    }

    /** Cross-plugin hubs: context, actions, combat policies, threat and curves. @since 0.64.0 */
    public Vystorm.vystorm_core.runtime.RuntimeInterface runtime() { return runtimeSystem.getInstance(); }

    /** @deprecated use {@link #overrideRuntimeHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.runtime.RuntimeInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideRuntimeHandler(Vystorm.vystorm_core.runtime.RuntimeInterface replacement) {
        runtimeSystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideRuntimeHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideRuntimeHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.runtime.RuntimeInterface replacement) {
        ownedOverrides.apply(owner, "runtime", this::runtime, this::overrideRuntimeHandler, replacement);
    }

    // ---- Manager added in 0.69.0. ----

    private final ManagerHolder<Vystorm.vystorm_core.blocks.BlockWritesInterface> blocksSystem =
            new ManagerHolder<>(Vystorm.vystorm_core.blocks.BlockWritesInterface.DEFAULT);

    /**
     * Bulk block writes: the shared block state table, the Bukkit block writer with a check of the state before each
     * write and a time limit, chunk loads with plugin tickets, and {@code BlocksEditedEvent}. The protection ask for
     * such edits is {@code area().mayEdit(..)}. Capabilities {@link CoreApi.Capability#BLOCK_WRITES},
     * {@link CoreApi.Capability#CHUNK_LOADS}, {@link CoreApi.Capability#BLOCKS_EDITED_EVENT}.
     *
     * @since 0.69.0
     */
    public Vystorm.vystorm_core.blocks.BlockWritesInterface blocks() { return blocksSystem.getInstance(); }

    /** @deprecated use {@link #overrideBlocksHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.blocks.BlockWritesInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideBlocksHandler(Vystorm.vystorm_core.blocks.BlockWritesInterface replacement) {
        blocksSystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideBlocksHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideBlocksHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.blocks.BlockWritesInterface replacement) {
        ownedOverrides.apply(owner, "blocks", this::blocks, this::overrideBlocksHandler, replacement);
    }

    // ---- Manager added in 0.65.0. ----

    private final ManagerHolder<Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface> placeholderSystem =
            new ManagerHolder<>(Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderHandler.shared());

    /**
     * Placeholders of all Vystorm plugins: a plugin registers a namespace and its values
     * ({@code placeholders().register(plugin, "xpvault").value("balance", player -> ...)}), texts are resolved with
     * {@code resolve(viewer, text)}, and plugins that use PlaceholderAPI see every value as
     * {@code %vystorm_<namespace>_<key>%}. Capability {@link CoreApi.Capability#PLACEHOLDERS}.
     *
     * @since 0.65.0
     */
    public Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface placeholders() { return placeholderSystem.getInstance(); }

    /** @deprecated use {@link #overridePlaceholderHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overridePlaceholderHandler(Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface replacement) {
        placeholderSystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overridePlaceholderHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overridePlaceholderHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface replacement) {
        ownedOverrides.apply(owner, "placeholders", this::placeholders, this::overridePlaceholderHandler, replacement);
    }

    // ---- Manager added in 0.68.0. ----

    private final ManagerHolder<Vystorm.vystorm_core.survey.WorldSurveyInterface> surveySystem =
            new ManagerHolder<>(Vystorm.vystorm_core.survey.WorldSurveyInterface.DEFAULT);

    /**
     * The world survey: surface, rooms and caves of the worlds, how rooms join across chunks, live open cells of
     * loaded chunks and pre-compute jobs. Off until Core's switch {@code survey.enabled} is on or a plugin calls
     * {@code survey().require(plugin)}. Capability {@link CoreApi.Capability#WORLD_SURVEY}.
     *
     * @since 0.68.0
     */
    public Vystorm.vystorm_core.survey.WorldSurveyInterface survey() { return surveySystem.getInstance(); }

    /** @deprecated use {@link #overrideSurveyHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.survey.WorldSurveyInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideSurveyHandler(Vystorm.vystorm_core.survey.WorldSurveyInterface replacement) {
        surveySystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideSurveyHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideSurveyHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.survey.WorldSurveyInterface replacement) {
        ownedOverrides.apply(owner, "survey", this::survey, this::overrideSurveyHandler, replacement);
    }

    // ---- Manager added in 0.88.0. ----

    private final ManagerHolder<Vystorm.vystorm_core.assistant.AssistantInterface> assistantSystem =
            new ManagerHolder<>(Vystorm.vystorm_core.assistant.AssistantInterface.DEFAULT);

    /**
     * The assistant building block: actions, knowledge and context that plugins offer to an assistant plugin, the
     * permission and confirm gate for the model's tool calls, and the audit log. Registering costs nothing without an
     * assistant plugin. Capability {@link CoreApi.Capability#ASSISTANT}.
     *
     * @since 0.88.0
     */
    public Vystorm.vystorm_core.assistant.AssistantInterface assistant() { return assistantSystem.getInstance(); }

    /** @deprecated use {@link #overrideAssistantHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.assistant.AssistantInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideAssistantHandler(Vystorm.vystorm_core.assistant.AssistantInterface replacement) {
        assistantSystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideAssistantHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideAssistantHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.assistant.AssistantInterface replacement) {
        ownedOverrides.apply(owner, "assistant", this::assistant, this::overrideAssistantHandler, replacement);
    }

    // ---- Manager added in 0.88.2 (built as 0.86.0 on branch combo-1, first released with 0.88.2). ----

    private final ManagerHolder<Vystorm.vystorm_core.offer.OffersInterface> offerSystem =
            new ManagerHolder<>(Vystorm.vystorm_core.offer.OffersInterface.DEFAULT);

    /**
     * Offers between plugins: a plugin offers what it can do under a typed contract
     * ({@code offers().offer(plugin, RegionMembers.CONTRACT, provider)}), other plugins look it up
     * ({@code offers().all(..)}) and declare the combinations they use ({@code offers().uses(..)}, shown by
     * {@code /vadmin links}). Also fires {@code GatherEvent}s ({@code offers().gathered(..)}). Capability
     * {@link CoreApi.Capability#OFFERS}.
     *
     * @since 0.88.2
     */
    public Vystorm.vystorm_core.offer.OffersInterface offers() { return offerSystem.getInstance(); }

    /** @deprecated use {@link #overrideOffersHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.offer.OffersInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideOffersHandler(Vystorm.vystorm_core.offer.OffersInterface replacement) {
        offerSystem.override(java.util.Objects.requireNonNull(replacement, "replacement"));
        DebugMessages.mid("[API] Handler override applied: overrideOffersHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideOffersHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.offer.OffersInterface replacement) {
        ownedOverrides.apply(owner, "offers", this::offers, this::overrideOffersHandler, replacement);
    }

    private ManagerHolder<Vystorm.vystorm_core.quest.QuestInterface> questSystem;

    /** Server-thread quest definitions, progression and journal. @since 0.80.0 */
    public Vystorm.vystorm_core.quest.QuestInterface quests() {
        if (questSystem == null) questSystem = new ManagerHolder<>(Vystorm.vystorm_core.quest.internal.QuestRuntime.create(this));
        return questSystem.getInstance();
    }

    /** @deprecated use {@link #overrideQuestHandler(org.bukkit.plugin.Plugin, Vystorm.vystorm_core.quest.QuestInterface)}, which goes back to the default when your plugin is disabled */
    @Deprecated
    public void overrideQuestHandler(Vystorm.vystorm_core.quest.QuestInterface replacement) {
        if (questSystem == null) questSystem = new ManagerHolder<>(replacement);
        else questSystem.override(replacement);
        DebugMessages.mid("[API] Handler override applied: overrideQuestHandler");
    }

    /**
     * Replaces this manager for {@code owner}; when {@code owner} is disabled the manager goes back to the
     * implementation that was active before (normally Core's default), unless another plugin replaced it since.
     *
     * @since 0.91.0
     */
    public void overrideQuestHandler(org.bukkit.plugin.Plugin owner, Vystorm.vystorm_core.quest.QuestInterface replacement) {
        ownedOverrides.apply(owner, "quests", this::quests, this::overrideQuestHandler, replacement);
    }

    /** Owner-aware manager overrides (0.91.0); see {@code override...(Plugin, ...)}. */
    private final Vystorm.vystorm_core.singeltons.internal.OwnedOverrides ownedOverrides = new Vystorm.vystorm_core.singeltons.internal.OwnedOverrides();

    public void releaseAdvancedResources(Plugin owner) {
        if (questSystem != null) quests().release(owner);
        if (offers() != Vystorm.vystorm_core.offer.OffersInterface.DEFAULT) offers().release(owner);
        placeholders().unregisterAll(owner);
        dialogs().removeAll(owner);
        gui().unregisterMenus(owner);
        if (settings != null) settings.unregister(owner);
        inventoryEvents.removeAll(owner);
        structureGeneratorSystem.removeAll(owner);
        interactionGeneratorSystem.removeAll(owner);
        packagesSystem.removeAll(owner);
        // 0.91.0: managers this plugin replaced with an owner go back to their default
        ownedOverrides.release(owner);
    }

    public void shutdownAdvanced() {
        Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages.shared().clear();
        try { Vystorm.vystorm_core._advancedMethods.placeholderHandler.internal.PlaceholderRuntime.stop(); }
        catch (RuntimeException | LinkageError failure) { DebugMessages.high("[API] Stopping placeholders failed", failure); }
        admin.clear();
        if (settings != null) settings.clear();
        dialogs().clear();
        gui().clearManaged();
        inventoryEvents.clear();
        try { interactionGeneratorSystem.clear(); }
        finally {
            try { packagesSystem.clear(); }
            finally {
                try { areaSystem.clear(); }
                finally { structureGeneratorSystem.clear(); }
            }
        }
    }

    /** Close after all other shutdown operations, which can still emit debug messages. */
    public void shutdownDebugger() { dbs.close(); }
}
