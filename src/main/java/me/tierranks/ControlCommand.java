package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.List;

/** /control invis [on|off] - S-tier only. */
public class ControlCommand implements TabExecutor {

    private final RankManager ranks;
    private final InvisManager invis;

    public ControlCommand(RankManager ranks, InvisManager invis) {
        this.ranks = ranks;
        this.invis = invis;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Players only.", NamedTextColor.RED));
            return true;
        }
        if (!ranks.has(player, Rank.S)) {
            player.sendMessage(Component.text("Only S-tier players can use this.", NamedTextColor.RED));
            return true;
        }
        if (args.length == 0 || !args[0].equalsIgnoreCase("invis")) {
            player.sendMessage(Component.text("Usage: /control invis [on|off]", NamedTextColor.RED));
            return true;
        }

        boolean turnOn;
        if (args.length >= 2 && args[1].equalsIgnoreCase("on")) turnOn = true;
        else if (args.length >= 2 && args[1].equalsIgnoreCase("off")) turnOn = false;
        else turnOn = !invis.isEnabled(player); // plain "/control invis" toggles

        if (turnOn) {
            invis.enable(player);
            player.sendMessage(Component.text("Invisibility ON (unlimited).", NamedTextColor.GOLD));
        } else {
            invis.disable(player);
            player.sendMessage(Component.text("Invisibility OFF.", NamedTextColor.GOLD));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 1) return List.of("invis");
        if (args.length == 2) return List.of("on", "off");
        return List.of();
    }
}
