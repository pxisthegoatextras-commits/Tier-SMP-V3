package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.time.Duration;

/**
 * Freezes a player: can't move, attack, or place/break, the screen goes fully black and they hear
 * beeping. A frozen player CAN still eat golden apples and drink/throw health potions.
 * Used by the shield-stun finisher of S-tier and X-tier (X gets a dark green glitch version).
 */
public class FreezeManager implements Listener {

    private final JavaPlugin plugin;
    private final Map<UUID, Long> frozenUntil = new HashMap<>();
    /** Players currently in the X-tier glitch freeze (so their titles get cleared at the end). */
    private final Set<UUID> glitching = new HashSet<>();

    // X-tier glitch freeze
    private static final String X_MESSAGE = "FIND him before he kills them all";
    private static final TextColor X_DARK_GREEN = TextColor.color(0x062B06);
    private static final TextColor X_MID_GREEN = TextColor.color(0x0F5A12);
    private static final TextColor X_BRIGHT_GREEN = TextColor.color(0x3CFF50);
    private static final String GLITCH_CHARS = "#%&@$?!<>/\\|01\u2591\u2592\u2593";
    private static final String[] BLOCKS = {"\u2588", "\u2593", "\u2592", "\u2588\u2588"};
    private static final Sound[] GLITCH_SOUNDS = {
            Sound.BLOCK_NOTE_BLOCK_BIT, Sound.BLOCK_NOTE_BLOCK_SNARE, Sound.BLOCK_NOTE_BLOCK_HAT,
            Sound.ENTITY_ENDERMAN_SCREAM, Sound.ENTITY_ENDERMAN_STARE, Sound.ENTITY_WARDEN_HEARTBEAT,
            Sound.ENTITY_ELDER_GUARDIAN_CURSE, Sound.BLOCK_SCULK_SHRIEKER_SHRIEK,
            Sound.ENTITY_GHAST_SCREAM, Sound.BLOCK_REDSTONE_TORCH_BURNOUT
    };

    public FreezeManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isFrozen(Player p) {
        Long until = frozenUntil.get(p.getUniqueId());
        return until != null && System.currentTimeMillis() < until;
    }

    public void freeze(Player victim, int ticks) {
        freeze(victim, ticks, false);
    }

    /**
     * @param xGlitch true for an X-tier freeze: dark green glitching screen, glitchy sound and the
     *                "FIND him before he kills them all" message instead of the plain black + beeps.
     */
    public void freeze(Player victim, int ticks, boolean xGlitch) {
        UUID id = victim.getUniqueId();
        frozenUntil.put(id, System.currentTimeMillis() + ticks * 50L);
        if (xGlitch) glitching.add(id); else glitching.remove(id);

        applyBlackout(victim, ticks);
        victim.setVelocity(new Vector(0, 0, 0));
        if (!xGlitch) victim.sendActionBar(Component.text("YOU ARE FROZEN", NamedTextColor.RED));

        final int period = xGlitch ? 2 : 5; // glitch frames need to flicker fast
        new BukkitRunnable() {
            int elapsed = 0;

            @Override
            public void run() {
                if (!victim.isOnline() || !isFrozen(victim)) {
                    endBlackout(victim);
                    cancel();
                    return;
                }
                if (xGlitch) {
                    glitchFrame(victim);
                } else {
                    // Beeping: every 0.5s, then rapid beeps for the final second.
                    boolean finalSecond = elapsed >= ticks - 20;
                    if (elapsed % 10 == 0 || finalSecond) {
                        victim.playSound(victim.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 2f);
                    }
                }
                // re-apply if a totem pop / something cleared it
                if (!victim.hasPotionEffect(PotionEffectType.BLINDNESS)) {
                    applyBlackout(victim, ticks - elapsed);
                }
                elapsed += period;
                if (elapsed >= ticks) {
                    frozenUntil.remove(id);
                    endBlackout(victim);
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 0L, period);
    }

    /**
     * One flicker frame of the X-tier freeze. Vanilla can only tint the screen with HUD text, so the
     * black blindness screen gets dark green glitch bars (title + subtitle) and a glitching message.
     */
    private void glitchFrame(Player victim) {
        ThreadLocalRandom r = ThreadLocalRandom.current();

        // --- dark green bars: a random run of block characters, random shade, flickering ---
        StringBuilder bar = new StringBuilder();
        int blocks = 24 + r.nextInt(12);
        for (int i = 0; i < blocks; i++) bar.append(BLOCKS[r.nextInt(BLOCKS.length)]);
        TextColor barColor = r.nextInt(4) == 0 ? X_MID_GREEN : X_DARK_GREEN;
        Component title = Component.text(bar.toString(), barColor);

        // --- the message, with random characters glitching in and out ---
        StringBuilder msg = new StringBuilder();
        for (char c : X_MESSAGE.toCharArray()) {
            if (c != ' ' && r.nextInt(100) < 14) msg.append(GLITCH_CHARS.charAt(r.nextInt(GLITCH_CHARS.length())));
            else msg.append(c);
        }
        Component subtitle = Component.text(msg.toString(), r.nextInt(5) == 0 ? X_MID_GREEN : X_BRIGHT_GREEN);

        victim.showTitle(Title.title(title, subtitle,
                Title.Times.times(Duration.ZERO, Duration.ofMillis(300), Duration.ZERO)));
        victim.sendActionBar(Component.text(msg.reverse().toString(), X_BRIGHT_GREEN));

        // --- glitchy sound: random sound, random pitch, sometimes a stuttering double hit ---
        int hits = r.nextInt(3) == 0 ? 2 : 1;
        for (int i = 0; i < hits; i++) {
            Sound s = GLITCH_SOUNDS[r.nextInt(GLITCH_SOUNDS.length)];
            float pitch = 0.5f + r.nextFloat() * 1.5f;
            victim.playSound(victim.getLocation(), s, SoundCategory.MASTER, 0.6f + r.nextFloat() * 0.4f, pitch);
        }
    }

    /**
     * Blindness only goes fully black while it has more than 1s left (it fades out in the last
     * second), so it is given extra time and removed by hand when the freeze ends.
     */
    private void applyBlackout(Player victim, int ticksLeft) {
        victim.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS,
                Math.max(ticksLeft, 1) + 60, 0, false, false, false));
    }

    private void endBlackout(Player victim) {
        victim.removePotionEffect(PotionEffectType.BLINDNESS);
        if (glitching.remove(victim.getUniqueId())) {
            victim.clearTitle();
            victim.sendActionBar(Component.empty());
        }
    }

    /** Plugin shutting down: unfreeze everyone. */
    public void shutdown() {
        for (UUID id : new ArrayList<>(frozenUntil.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) endBlackout(p);
        }
        frozenUntil.clear();
    }

    // ---------- What a frozen player may still use ----------

    private boolean allowedWhileFrozen(ItemStack item) {
        if (item == null) return false;
        Material m = item.getType();
        if (m == Material.GOLDEN_APPLE || m == Material.ENCHANTED_GOLDEN_APPLE) return true;
        if (m == Material.POTION || m == Material.SPLASH_POTION || m == Material.LINGERING_POTION) {
            if (!(item.getItemMeta() instanceof PotionMeta meta)) return false;
            PotionType base = meta.getBasePotionType();
            if (base == PotionType.HEALING || base == PotionType.STRONG_HEALING) return true;
            return meta.hasCustomEffect(PotionEffectType.INSTANT_HEALTH);
        }
        return false;
    }

    // ---------- Freeze enforcement ----------

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!isFrozen(e.getPlayer())) return;
        Location from = e.getFrom();
        Location to = e.getTo();
        if (to == null) return;
        if (from.getX() == to.getX() && from.getZ() == to.getZ() && to.getY() <= from.getY()) return;

        // Block walking/jumping, but allow falling and looking around
        double y = Math.min(to.getY(), from.getY());
        e.setTo(new Location(from.getWorld(), from.getX(), y, from.getZ(), to.getYaw(), to.getPitch()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && isFrozen(p)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (!isFrozen(e.getPlayer())) return;

        Action a = e.getAction();
        boolean rightClick = a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK;
        if (rightClick && allowedWhileFrozen(e.getItem())) {
            // let them eat / drink / throw, but never open chests or doors with it
            e.setUseInteractedBlock(Event.Result.DENY);
            return;
        }
        e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (isFrozen(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (isFrozen(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        frozenUntil.remove(e.getPlayer().getUniqueId());
        endBlackout(e.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        frozenUntil.remove(e.getEntity().getUniqueId());
        endBlackout(e.getEntity());
    }
}
