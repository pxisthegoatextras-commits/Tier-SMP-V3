package me.tierranks;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public class TierRanksPlugin extends JavaPlugin {

    private RankManager rankManager;
    private TagManager tags;
    private InvisManager invis;
    private ActiveAbilities actives;
    private FreezeManager freeze;
    private XTierManager xTier;
    private TierPoints tierPoints;
    private TierPointItems tierPointItems;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        rankManager = new RankManager(this);          // loads plugins/TierRanks/ranks.yml
        tags = new TagManager(rankManager);
        invis = new InvisManager(this, tags);
        tags.setInvis(invis);
        tags.init();

        tierPoints = new TierPoints(this);            // loads plugins/TierRanks/tierpoints.yml
        tierPointItems = new TierPointItems(this, tierPoints);
        getServer().getPluginManager().registerEvents(tierPointItems, this);

        actives = new ActiveAbilities(this, rankManager, invis, tierPoints);
        freeze = new FreezeManager(this);
        TierMenu menu = new TierMenu(this, rankManager);

        getServer().getPluginManager().registerEvents(new AbilityListener(this, rankManager, invis, actives, freeze), this);
        getServer().getPluginManager().registerEvents(freeze, this);
        getServer().getPluginManager().registerEvents(actives, this);
        getServer().getPluginManager().registerEvents(new TagListener(rankManager, tags), this);
        getServer().getPluginManager().registerEvents(menu, this);

        xTier = new XTierManager(this, rankManager);
        getServer().getPluginManager().registerEvents(xTier, this);
        xTier.start();

        // /ability is a backup for pressing F:  /ability  |  /ability <tier> [shift]
        getCommand("ability").setExecutor((sender, cmd, label, args) -> {
            if (!(sender instanceof Player p)) return true;
            if (args.length == 0) {
                actives.use(p);
                return true;
            }
            Rank r = Rank.fromString(args[0]);
            if (r == null || !rankManager.has(p, r)) {
                p.sendMessage(net.kyori.adventure.text.Component.text("You don't have that power.",
                        net.kyori.adventure.text.format.NamedTextColor.RED));
                return true;
            }
            actives.trigger(p, r, args.length > 1 && args[1].equalsIgnoreCase("shift"));
            return true;
        });

        PowerCommand power = new PowerCommand(rankManager, invis, actives, tags);
        getCommand("power").setExecutor(power);
        getCommand("power").setTabCompleter(power);

        RankCommand command = new RankCommand(this, rankManager, invis, actives, tags, menu);
        getCommand("rank").setExecutor(command);
        getCommand("rank").setTabCompleter(command);

        ControlCommand control = new ControlCommand(rankManager, invis);
        getCommand("control").setExecutor(control);
        getCommand("control").setTabCompleter(control);

        getCommand("tierpoints").setExecutor(tierPoints);
        getCommand("tierpoints").setTabCompleter(tierPoints);

        invis.startWatchdog();

        // plugin enabled while players are online (e.g. /reload): set them up too
        for (Player p : getServer().getOnlinePlayers()) {
            rankManager.onJoin(p);
            tags.refresh(p);
            rankManager.applyStats(p);
        }

        getLogger().info("TierRanks enabled!");
    }

    @Override
    public void onDisable() {
        if (xTier != null) xTier.shutdown();
        if (invis != null) invis.shutdown();
        if (actives != null) actives.shutdown();
        if (freeze != null) freeze.shutdown();
        if (tags != null) tags.shutdown();
        if (rankManager != null) rankManager.save();
        if (tierPoints != null) tierPoints.save();
        if (tierPointItems != null) tierPointItems.shutdown();
        getLogger().info("TierRanks disabled.");
    }
}
