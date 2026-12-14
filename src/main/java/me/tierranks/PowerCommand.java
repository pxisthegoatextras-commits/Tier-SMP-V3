package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * /power - X-tier (and anyone an X-tier / OP allowed) chooses which tier powers they have.
 *   /power list
 *   /power add <F|D|C|B|A|S>      /power remove <tier>      /power set <tiers...>      /power clear
 *   /power bind <tier>            which chosen power the F key uses
 *   /power allow <player>         let someone else choose powers too (X-tier / OP only)
 *   /power disallow <player>
 * Anyone who is not allowed gets the normal "Unknown command" message so the tier stays secret.
 */
public class PowerCommand implements TabExecutor {

    private static final String ADMIN = "tierranks.admin";
    private static final List<Rank> PICKABLE = List.of(Rank.F, Rank.D, Rank.C, Rank.B, Rank.A, Rank.S);

    private final RankManager ranks;
    private final InvisManager invis;
    private final ActiveAbilities actives;
    private final TagManager tags;

    public PowerCommand(RankManager ranks, InvisManager invis, ActiveAbilities actives, TagManager tags) {
        this.ranks = ranks;
        this.invis = invis;
        this.actives = actives;
        this.tags = tags;
    }

    private boolean eligible(CommandSender sender) {
        if (sender.hasPermission(ADMIN)) return true;
        return sender instanceof Player p && ranks.canSelect(p.getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!eligible(sender)) {
            sender.sendMessage(Component.text("Unknown command. Type \"/help\" for help.", NamedTextColor.RED));
            return true;
        }
        String sub = args.length == 0 ? "list" : args[0].toLowerCase();

        switch (sub) {
            case "allow", "disallow" -> {
                boolean isX = sender instanceof Player p && ranks.get(p) == Rank.X;
                if (!isX && !sender.hasPermission(ADMIN)) {
                    sender.sendMessage(Component.text("Only X-tier (or an OP) can do that.", NamedTextColor.RED));
                    return true;
                }
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Usage: /power " + sub + " <player>", NamedTextColor.RED));
                    return true;
                }
                OfflinePlayer target = find(args[1]);
                if (target == null) {
                    sender.sendMessage(Component.text("That player has never joined.", NamedTextColor.RED));
                    return true;
                }
                boolean allow = sub.equals("allow");
                ranks.setCanSelect(target.getUniqueId(), allow);
                Player online = target.getPlayer();
                if (online != null) {
                    refresh(online);
                    // deliberately does not say who did it
                    online.sendMessage(allow
                            ? Component.text("You can now choose your powers with /power.", NamedTextColor.GOLD)
                            : Component.text("You can no longer choose powers.", NamedTextColor.GRAY));
                }
                sender.sendMessage(Component.text((allow ? "Allowed " : "Removed power-choosing from ")
                        + target.getName() + (allow ? " to choose powers." : "."), NamedTextColor.GREEN));
            }

            case "list" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Players only (use /power allow <player> from console).", NamedTextColor.RED));
                    return true;
                }
                if (!ranks.canSelect(p.getUniqueId())) {
                    sender.sendMessage(Component.text("You can't choose powers yourself. Use /power allow " + p.getName() + " first.", NamedTextColor.RED));
                    return true;
                }
                Set<Rank> mine = ranks.powers(p);
                Rank bound = ranks.activeRank(p);
                sender.sendMessage(Component.text("--- Your powers ---", NamedTextColor.YELLOW));
                for (Rank r : PICKABLE) {
                    boolean on = mine.contains(r);
                    sender.sendMessage(Component.text((on ? "[ON]  " : "[off] "), on ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY)
                            .append(r.tag())
                            .append(Component.text(" " + r.abilityName() + " / " + r.activeName(), on ? r.color() : NamedTextColor.GRAY))
                            .append(Component.text(r == bound ? "  <- F key" : "", NamedTextColor.GOLD)));
                }
                sender.sendMessage(Component.text("/power add|remove <tier>, /power set <tiers...>, /power bind <tier>, /power allow <player>", NamedTextColor.GRAY));
            }

            case "add", "remove", "set", "clear", "bind" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(Component.text("Players only.", NamedTextColor.RED));
                    return true;
                }
                if (!ranks.canSelect(p.getUniqueId())) {
                    sender.sendMessage(Component.text("You can't choose powers yourself. Use /power allow " + p.getName() + " first.", NamedTextColor.RED));
                    return true;
                }
                modify(p, sub, args);
            }

            default -> sender.sendMessage(Component.text(
                    "Usage: /power <list|add|remove|set|clear|bind|allow|disallow>", NamedTextColor.RED));
        }
        return true;
    }

    private void modify(Player p, String sub, String[] args) {
        Set<Rank> chosen = ranks.picks(p.getUniqueId());

        if (sub.equals("clear")) {
            chosen.clear();
        } else {
            if (args.length < 2) {
                p.sendMessage(Component.text("Usage: /power " + sub + " <" + (sub.equals("set") ? "tiers..." : "tier") + ">", NamedTextColor.RED));
                return;
            }
            Set<Rank> given = EnumSet.noneOf(Rank.class);
            for (int i = 1; i < args.length; i++) {
                Rank r = Rank.fromString(args[i]);
                if (r == null || !RankManager.isPickable(r)) {
                    p.sendMessage(Component.text("'" + args[i] + "' isn't a tier. Pick from F, D, C, B, A, S.", NamedTextColor.RED));
                    return;
                }
                given.add(r);
            }
            switch (sub) {
                case "add" -> chosen.addAll(given);
                case "remove" -> chosen.removeAll(given);
                case "set" -> { chosen.clear(); chosen.addAll(given); }
                case "bind" -> {
                    Rank r = given.iterator().next();
                    if (!ranks.has(p, r)) {
                        p.sendMessage(Component.text("You don't have that power. /power add " + r.display() + " first.", NamedTextColor.RED));
                        return;
                    }
                    ranks.setBound(p.getUniqueId(), r);
                    p.sendMessage(Component.text("F key now uses ", NamedTextColor.GREEN)
                            .append(Component.text(r.activeName(), r.color())));
                    return;
                }
                default -> { }
            }
        }

        ranks.setPicks(p.getUniqueId(), chosen);
        refresh(p);
        p.sendMessage(Component.text("Powers updated: ", NamedTextColor.GREEN)
                .append(Component.text(ranks.powers(p).isEmpty() ? "none"
                        : String.join(" ", ranks.powers(p).stream().map(Rank::display).toList()), NamedTextColor.GOLD)));
    }

    /** Re-applies everything that depends on which powers a player has. */
    private void refresh(Player p) {
        if (!ranks.has(p, Rank.S)) invis.disable(p);
        tags.refresh(p);
        ranks.applyStats(p);
        actives.resetState(p);
    }

    private OfflinePlayer find(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        OfflinePlayer op = Bukkit.getOfflinePlayer(name);
        return op.hasPlayedBefore() ? op : null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        List<String> out = new ArrayList<>();
        if (!eligible(sender)) return out;
        if (args.length == 1) {
            out.addAll(List.of("list", "add", "remove", "set", "clear", "bind", "allow", "disallow"));
        } else if (args[0].equalsIgnoreCase("allow") || args[0].equalsIgnoreCase("disallow")) {
            if (args.length == 2) for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
        } else if (!args[0].equalsIgnoreCase("list") && !args[0].equalsIgnoreCase("clear")) {
            for (Rank r : PICKABLE) out.add(r.display());
        }
        String typed = args[args.length - 1].toLowerCase();
        out.removeIf(s -> !s.toLowerCase().startsWith(typed));
        return out;
    }
}
