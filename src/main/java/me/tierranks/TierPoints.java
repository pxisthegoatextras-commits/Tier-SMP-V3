package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tier points: every player can hold 0-5. Saved in plugins/TierRanks/tierpoints.yml. */
public class TierPoints implements CommandExecutor, TabCompleter {

    public static final int MAX_POINTS = 5;

    private final JavaPlugin plugin;
    private final File file;
    private final Map<UUID, Integer> points = new HashMap<>();

    public TierPoints(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "tierpoints.yml");
        load();
    }

    // ---------- API ----------
    public int get(UUID id) { return points.getOrDefault(id, 0); }

    public void set(UUID id, int amount) {
        points.put(id, Math.max(0, Math.min(MAX_POINTS, amount)));
        save();
    }

    /** @return the new total (never above the max of 5) */
    public int add(UUID id, int amount) {
        set(id, get(id) + amount);
        return get(id);
    }

    // ---------- power scaling ----------
    // index = tier points (0x..5x). 5x is the normal strength; fewer points = weaker + slower.
    private static final double[] DEFAULT_DAMAGE = {0.50, 0.60, 0.70, 0.80, 0.90, 1.00};
    private static final double[] DEFAULT_COOLDOWN = {1.50, 1.40, 1.30, 1.20, 1.10, 1.00};

    /** Damage multiplier for a power at this many points (1.0 = full damage). */
    public double damageMultiplierFor(int pts) {
        return pick("tier-points.damage-multiplier", DEFAULT_DAMAGE, pts);
    }

    /** Cooldown multiplier for a power at this many points (1.0 = normal, 1.5 = 50% longer). */
    public double cooldownMultiplierFor(int pts) {
        return pick("tier-points.cooldown-multiplier", DEFAULT_COOLDOWN, pts);
    }

    public double damageMultiplier(UUID id) { return damageMultiplierFor(get(id)); }

    public double cooldownMultiplier(UUID id) { return cooldownMultiplierFor(get(id)); }

    /** Reads config list entry [pts]; falls back to the built-in default if the config doesn't have it. */
    private double pick(String path, double[] fallback, int pts) {
        int i = Math.max(0, Math.min(MAX_POINTS, pts));
        List<Double> list = plugin.getConfig().getDoubleList(path);
        double v = list.size() > i ? list.get(i) : fallback[i];
        return Math.max(0.0, v);
    }

    // ---------- storage ----------
    private void load() {
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        var sec = yml.getConfigurationSection("players");
        if (sec == null) return;
        for (String k : sec.getKeys(false)) {
            try {
                points.put(UUID.fromString(k), Math.max(0, Math.min(MAX_POINTS, sec.getInt(k))));
            } catch (IllegalArgumentException ignored) { }
        }
    }

    public void save() {
        YamlConfiguration yml = new YamlConfiguration();
        for (var e : points.entrySet()) yml.set("players." + e.getKey(), e.getValue());
        try {
            plugin.getDataFolder().mkdirs();
            yml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not save tierpoints.yml: " + ex.getMessage());
        }
    }

    // ---------- /tierpoints ----------
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        // /tierpoints  -> your own points
        if (args.length == 0) {
            if (!(sender instanceof Player p)) {
                sender.sendMessage(Component.text("Usage: /tierpoints <give|take|set|check> <player> [amount]", NamedTextColor.RED));
                return true;
            }
            show(p, p.getName(), get(p.getUniqueId()));
            return true;
        }

        // /tierpoints check <player> is open to everyone; the rest is admin only
        String sub = args[0].toLowerCase();
        if (sub.equals("check") && args.length >= 2) {
            OfflinePlayer t = plugin.getServer().getOfflinePlayerIfCached(args[1]);
            if (t == null) { sender.sendMessage(Component.text("Unknown player.", NamedTextColor.RED)); return true; }
            show(sender, t.getName() == null ? args[1] : t.getName(), get(t.getUniqueId()));
            return true;
        }

        if (!sender.hasPermission("tierranks.admin")) {
            sender.sendMessage(Component.text("Only admins can change tier points.", NamedTextColor.RED));
            return true;
        }
        if (args.length < 3 || !(sub.equals("give") || sub.equals("take") || sub.equals("set"))) {
            sender.sendMessage(Component.text("Usage: /tierpoints <give|take|set> <player> <amount>", NamedTextColor.RED));
            return true;
        }
        OfflinePlayer t = plugin.getServer().getOfflinePlayerIfCached(args[1]);
        if (t == null) { sender.sendMessage(Component.text("Unknown player.", NamedTextColor.RED)); return true; }
        int amount;
        try { amount = Integer.parseInt(args[2]); }
        catch (NumberFormatException ex) { sender.sendMessage(Component.text("Amount must be a number.", NamedTextColor.RED)); return true; }

        switch (sub) {
            case "give" -> add(t.getUniqueId(), amount);
            case "take" -> add(t.getUniqueId(), -amount);
            default -> set(t.getUniqueId(), amount);
        }
        String name = t.getName() == null ? args[1] : t.getName();
        show(sender, name, get(t.getUniqueId()));
        if (t instanceof Player online && !online.equals(sender)) {
            show(online, online.getName(), get(online.getUniqueId()));
        }
        return true;
    }

    private void show(CommandSender to, String name, int pts) {
        Component bar = Component.empty();
        for (int i = 0; i < MAX_POINTS; i++) {
            bar = bar.append(Component.text(i < pts ? "\u2605" : "\u2606", i < pts ? NamedTextColor.GOLD : NamedTextColor.DARK_GRAY));
        }
        to.sendMessage(Component.text("Tier points for " + name + ": ", NamedTextColor.YELLOW)
                .append(Component.text(pts + "/" + MAX_POINTS + " ", NamedTextColor.GOLD))
                .append(bar));
        to.sendMessage(Component.text("Power at " + pts + "x: ", NamedTextColor.YELLOW)
                .append(Component.text(Math.round(damageMultiplierFor(pts) * 100) + "% damage, "
                        + Math.round(cooldownMultiplierFor(pts) * 100) + "% cooldown time", NamedTextColor.GRAY)));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.add("check");
            if (sender.hasPermission("tierranks.admin")) { out.add("give"); out.add("take"); out.add("set"); }
        } else if (args.length == 2) {
            plugin.getServer().getOnlinePlayers().forEach(pl -> out.add(pl.getName()));
        }
        String last = args[args.length - 1].toLowerCase();
        out.removeIf(s -> !s.toLowerCase().startsWith(last));
        return out;
    }
}
