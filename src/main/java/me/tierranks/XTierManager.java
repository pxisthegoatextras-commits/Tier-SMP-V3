package me.tierranks;

import org.bukkit.Bukkit;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** X-tier perk: Haste 255 (infinite) for as long as a pickaxe is in the main hand. */
public class XTierManager implements Listener {

    private static final int HASTE_AMPLIFIER = 254; // amplifier 254 = Haste level 255

    private final JavaPlugin plugin;
    private final RankManager ranks;
    private final Set<UUID> applied = new HashSet<>();

    public XTierManager(JavaPlugin plugin, RankManager ranks) {
        this.plugin = plugin;
        this.ranks = ranks;
    }

    public void start() {
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 2L, 2L);
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            boolean want = ranks.get(p) == Rank.X
                    && Tag.ITEMS_PICKAXES.isTagged(p.getInventory().getItemInMainHand().getType());
            if (want) {
                PotionEffect cur = p.getPotionEffect(PotionEffectType.HASTE);
                if (cur == null || cur.getAmplifier() != HASTE_AMPLIFIER
                        || cur.getDuration() != PotionEffect.INFINITE_DURATION) {
                    p.addPotionEffect(new PotionEffect(PotionEffectType.HASTE,
                            PotionEffect.INFINITE_DURATION, HASTE_AMPLIFIER, false, false, false));
                }
                applied.add(id);
            } else if (applied.remove(id)) {
                clear(p);
            }
        }
    }

    private void clear(Player p) {
        PotionEffect cur = p.getPotionEffect(PotionEffectType.HASTE);
        if (cur != null && cur.getAmplifier() == HASTE_AMPLIFIER) p.removePotionEffect(PotionEffectType.HASTE);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (applied.remove(event.getPlayer().getUniqueId())) clear(event.getPlayer());
    }

    /** Plugin shutting down: take the Haste back off everyone. */
    public void shutdown() {
        for (UUID id : new HashSet<>(applied)) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) clear(p);
        }
        applied.clear();
    }
}
