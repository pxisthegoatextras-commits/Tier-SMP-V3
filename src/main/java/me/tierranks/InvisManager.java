package me.tierranks;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * S-tier's toggleable, unlimited invisibility. Attacking does NOT break it.
 * While invisible: "???" tab name (see TagManager) and, if configured, a black tab skin.
 */
public class InvisManager {

    private final JavaPlugin plugin;
    private final TagManager tags;
    private final Set<UUID> enabled = new HashSet<>();
    private final Map<UUID, PlayerProfile> originalProfiles = new HashMap<>();

    public InvisManager(JavaPlugin plugin, TagManager tags) {
        this.plugin = plugin;
        this.tags = tags;
    }

    public boolean isEnabled(Player p) {
        return enabled.contains(p.getUniqueId());
    }

    public void enable(Player p) {
        enabled.add(p.getUniqueId());
        applyEffect(p);
        swapSkin(p);
        tags.refresh(p);
    }

    public void disable(Player p) {
        if (enabled.remove(p.getUniqueId())) {
            p.removePotionEffect(PotionEffectType.INVISIBILITY);
            // a tick later so it is safe to call from death/quit style events
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) {
                    restoreSkin(p);
                    tags.refresh(p);
                }
            });
        }
    }

    /** Player left: just forget them (their skin/profile is rebuilt fresh on the next join). */
    public void forget(Player p) {
        enabled.remove(p.getUniqueId());
        originalProfiles.remove(p.getUniqueId());
    }

    /** Re-applies the effect if something removed it (milk, totem...). */
    public void startWatchdog() {
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            for (UUID id : new ArrayList<>(enabled)) {
                Player p = Bukkit.getPlayer(id);
                if (p == null || !p.isOnline()) continue;
                if (!p.hasPotionEffect(PotionEffectType.INVISIBILITY)) applyEffect(p);
            }
        }, 20L, 20L);
    }

    /** Plugin is shutting down: undo everything immediately. */
    public void shutdown() {
        for (UUID id : new ArrayList<>(enabled)) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            p.removePotionEffect(PotionEffectType.INVISIBILITY);
            restoreSkin(p);
        }
        enabled.clear();
    }

    private void applyEffect(Player p) {
        // infinite duration, no swirly particles, icon shown so you know it's on
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY,
                PotionEffect.INFINITE_DURATION, 0, false, false, true));
    }

    // ---------- black skin in tab (needs a skin value in config.yml) ----------

    private void swapSkin(Player p) {
        String value = plugin.getConfig().getString("invisible-skin.value", "");
        if (value == null || value.isBlank()) return;
        String sig = plugin.getConfig().getString("invisible-skin.signature", "");
        try {
            originalProfiles.putIfAbsent(p.getUniqueId(), p.getPlayerProfile());
            PlayerProfile black = Bukkit.createProfile(p.getUniqueId(), p.getName());
            black.setProperty(new ProfileProperty("textures", value.trim(),
                    (sig == null || sig.isBlank()) ? null : sig.trim()));
            p.setPlayerProfile(black);
        } catch (Exception ex) {
            plugin.getLogger().warning("Could not apply the black invisible skin: " + ex.getMessage());
        }
    }

    private void restoreSkin(Player p) {
        PlayerProfile original = originalProfiles.remove(p.getUniqueId());
        if (original == null) return;
        try {
            p.setPlayerProfile(original);
        } catch (Exception ex) {
            plugin.getLogger().warning("Could not restore skin for " + p.getName() + ": " + ex.getMessage());
        }
    }
}
