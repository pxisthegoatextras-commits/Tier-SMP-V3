package me.tierranks;

import org.bukkit.plugin.java.JavaPlugin;

/** Reads cooldowns (in seconds) from the "cooldowns:" section of config.yml. Changes apply after /tier reload. */
final class Cooldowns {
    private Cooldowns() { }

    /** @return the cooldown in milliseconds; decimals like 12.5 are fine, 0 = no cooldown */
    static long ms(JavaPlugin plugin, String key, double defaultSeconds) {
        double secs = plugin.getConfig().getDouble("cooldowns." + key, defaultSeconds);
        return Math.max(0L, Math.round(secs * 1000.0));
    }
}
