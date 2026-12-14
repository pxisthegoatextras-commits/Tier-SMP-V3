package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Shows "[S] Name" in tier colour above heads, in tab and in chat using scoreboard teams.
 * Invisible S-tiers get no tag, a hidden nametag and a "???" tab name.
 */
public class TagManager {

    private final RankManager ranks;
    private InvisManager invis;
    private Scoreboard board;
    private final Map<Rank, Team> teams = new EnumMap<>(Rank.class);
    private Team invisTeam;

    public TagManager(RankManager ranks) {
        this.ranks = ranks;
    }

    public void setInvis(InvisManager invis) {
        this.invis = invis;
    }

    public void init() {
        board = Bukkit.getScoreboardManager().getMainScoreboard();
        // clean up leftovers from a crash / old run
        for (Team t : new ArrayList<>(board.getTeams())) {
            if (t.getName().startsWith("tr_")) t.unregister();
        }
        for (Rank r : Rank.values()) {
            // numbers make the tab list sort S first ... ? last
            Team t = board.registerNewTeam("tr_" + (Rank.values().length - r.ordinal()) + r.name());
            t.color(r.color());
            if (r == Rank.X) {
                // secret tier: black, no [X] tag, no readable name above the head
                t.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.NEVER);
            } else {
                t.prefix(r.tag().append(Component.space()));
            }
            teams.put(r, t);
        }
        invisTeam = board.registerNewTeam("tr_0invis");
        invisTeam.color(NamedTextColor.DARK_GRAY);
        invisTeam.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.NEVER);
    }

    public void refresh(Player p) {
        if (board == null) return;
        Rank rank = ranks.get(p);
        boolean hidden = invis != null && invis.isEnabled(p);
        Team target = hidden ? invisTeam : teams.get(rank);

        if (!target.hasEntry(p.getName())) target.addEntry(p.getName());

        // coloured name in chat / death messages etc.
        if (rank == Rank.X) {
            p.displayName(glitched(p));
        } else {
            p.displayName(Component.text(p.getName(), rank.color()));
        }

        if (hidden) {
            p.playerListName(Component.text("???", NamedTextColor.GRAY));
        } else if (rank == Rank.X) {
            p.playerListName(glitched(p)); // black, scrambled name nobody can read
        } else {
            p.playerListName(null); // default = team prefix + coloured name
        }
    }

    /** Black name with the scrambled "glitch" effect - unreadable to everyone. */
    public static Component glitched(Player p) {
        return Component.text(p.getName(), NamedTextColor.BLACK).decorate(TextDecoration.OBFUSCATED);
    }

    /** Removes a leaving player from our teams so no stale entries are left behind. */
    public void forget(Player p) {
        if (board == null) return;
        for (Team t : teams.values()) t.removeEntry(p.getName());
        invisTeam.removeEntry(p.getName());
    }

    public void shutdown() {
        if (board == null) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.playerListName(null);
            p.displayName(null);
        }
        for (Team t : new ArrayList<>(board.getTeams())) {
            if (t.getName().startsWith("tr_")) t.unregister();
        }
    }

    public List<Team> managedTeams() {
        List<Team> out = new ArrayList<>(teams.values());
        out.add(invisTeam);
        return out;
    }
}
