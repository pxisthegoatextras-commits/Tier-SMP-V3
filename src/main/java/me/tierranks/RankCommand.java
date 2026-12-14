package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** /rank and /tier (alias): info, list, menu, set, clear, reload. */
public class RankCommand implements TabExecutor {

    private static final String ADMIN = "tierranks.admin";
    private final JavaPlugin plugin;
    private final RankManager ranks;
    private final InvisManager invis;
    private final ActiveAbilities actives;
    private final TagManager tags;
    private final TierMenu menu;

    public RankCommand(JavaPlugin plugin, RankManager ranks, InvisManager invis,
                       ActiveAbilities actives, TagManager tags, TierMenu menu) {
        this.plugin = plugin;
        this.ranks = ranks;
        this.invis = invis;
        this.actives = actives;
        this.tags = tags;
        this.menu = menu;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String sub = args.length == 0 ? "info" : args[0].toLowerCase();

        switch (sub) {
            case "menu" -> {
                if (sender instanceof Player p) menu.open(p, 0);
                else sender.sendMessage(Component.text("Players only.", NamedTextColor.RED));
            }

            case "list" -> {
                sender.sendMessage(Component.text("--- Tier Ranks ---", NamedTextColor.YELLOW));
                for (Rank r : Rank.values()) {
                    if (r == Rank.X && !sender.hasPermission(ADMIN)) continue; // secret tier
                    sender.sendMessage(r.tag()
                            .append(Component.text(" " + r.abilityName(), r.color()))
                            .append(Component.text(" - " + r.description(), NamedTextColor.GRAY)));
                    sender.sendMessage(Component.text("    Active (F): " + r.activeName() + " - " + r.activeDescription(), NamedTextColor.DARK_GRAY));
                }
            }

            case "info" -> {
                OfflinePlayer target;
                if (args.length >= 2) {
                    target = find(args[1]);
                    if (target == null) {
                        sender.sendMessage(Component.text("Player not found.", NamedTextColor.RED));
                        return true;
                    }
                } else if (sender instanceof Player p) {
                    target = p;
                } else {
                    sender.sendMessage(Component.text("Usage: /rank info <player>", NamedTextColor.RED));
                    return true;
                }

                String name = target.getName() == null ? args[1] : target.getName();
                Rank rank = ranks.get(target.getUniqueId());
                boolean seeX = sender.hasPermission(ADMIN) || target.getUniqueId().equals(
                        sender instanceof Player sp ? sp.getUniqueId() : null);
                if (rank == Rank.X && !seeX) rank = Rank.NONE; // secret tier looks unranked
                if (rank == Rank.NONE) {
                    sender.sendMessage(Component.text(name + " is unranked (?).", NamedTextColor.GRAY));
                } else {
                    sender.sendMessage(Component.text(name + " is ", NamedTextColor.YELLOW)
                            .append(rank.tag()));
                    sender.sendMessage(Component.text("Ability: ", NamedTextColor.YELLOW)
                            .append(Component.text(rank.abilityName(), rank.color()))
                            .append(Component.text(" - " + rank.description(), NamedTextColor.GRAY)));
                    sender.sendMessage(Component.text("Active (press F): ", NamedTextColor.YELLOW)
                            .append(Component.text(rank.activeName(), rank.color()))
                            .append(Component.text(" - " + rank.activeDescription(), NamedTextColor.GRAY)));
                }
            }

            case "set" -> {
                if (!sender.hasPermission(ADMIN)) return noPerm(sender);
                if (args.length < 3) {
                    sender.sendMessage(Component.text("Usage: /rank set <player> <?|F|D|C|B|A|S|X>", NamedTextColor.RED));
                    return true;
                }
                OfflinePlayer target = find(args[1]);
                Rank rank = Rank.fromString(args[2]);
                if (target == null) {
                    sender.sendMessage(Component.text("That player has never joined.", NamedTextColor.RED));
                    return true;
                }
                if (rank == null) {
                    sender.sendMessage(Component.text("Rank must be ?, F, D, C, B, A, S or X.", NamedTextColor.RED));
                    return true;
                }
                ranks.set(target, rank);
                Player online = target.getPlayer();
                if (online != null) {
                    if (!ranks.has(online, Rank.S)) invis.disable(online); // invis needs the S power
                    tags.refresh(online);
                    ranks.applyStats(online);
                    actives.resetState(online);
                    online.sendMessage(Component.text("You are now ", NamedTextColor.YELLOW)
                            .append(rank.tag())
                            .append(Component.text(" - " + rank.abilityName(), rank.color())));
                }
                sender.sendMessage(Component.text("Set " + target.getName() + " to ", NamedTextColor.GREEN)
                        .append(rank.tag()));
            }

            case "clear" -> {
                if (!sender.hasPermission(ADMIN)) return noPerm(sender);
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Usage: /rank clear <player>", NamedTextColor.RED));
                    return true;
                }
                OfflinePlayer target = find(args[1]);
                if (target == null) {
                    sender.sendMessage(Component.text("That player has never joined.", NamedTextColor.RED));
                    return true;
                }
                ranks.clear(target);
                Player online = target.getPlayer();
                if (online != null) {
                    invis.disable(online);
                    tags.refresh(online);
                    ranks.applyStats(online);
                    actives.resetState(online);
                }
                sender.sendMessage(Component.text("Cleared rank for " + target.getName() + ".", NamedTextColor.GREEN));
            }

            case "reload" -> {
                if (!sender.hasPermission(ADMIN)) return noPerm(sender);
                plugin.reloadConfig();
                sender.sendMessage(Component.text("TierRanks config reloaded (cooldowns updated).", NamedTextColor.GREEN));
            }

            default -> sender.sendMessage(Component.text("Usage: /tier <info|list|menu|set|clear>", NamedTextColor.RED));
        }
        return true;
    }

    /** Online player first, otherwise anyone who has joined before. */
    private OfflinePlayer find(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        OfflinePlayer op = Bukkit.getOfflinePlayer(name);
        return op.hasPlayedBefore() ? op : null;
    }

    private boolean noPerm(CommandSender sender) {
        sender.sendMessage(Component.text("You don't have permission.", NamedTextColor.RED));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(List.of("info", "list", "menu"));
            if (sender.hasPermission(ADMIN)) out.addAll(List.of("set", "clear", "reload"));
        } else if (args.length == 2 && !args[0].equalsIgnoreCase("menu")
                && !args[0].equalsIgnoreCase("list") && !args[0].equalsIgnoreCase("reload")) {
            for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
        } else if (args.length == 3 && args[0].equalsIgnoreCase("set")) {
            Arrays.stream(Rank.values()).forEach(r -> out.add(r.display()));
        }
        String typed = args[args.length - 1].toLowerCase();
        out.removeIf(s -> !s.toLowerCase().startsWith(typed));
        return out;
    }
}
