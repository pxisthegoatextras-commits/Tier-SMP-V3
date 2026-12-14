package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class AbilityListener implements Listener {

    // ====== TWEAK THESE TO BALANCE ======
    // A - Crit Frenzy
    private static final int    A_CRITS_NEEDED = 30;           // crits to trigger the frenzy
    private static final long   A_CRIT_WINDOW_MS = 15_000;     // crit counter resets if you go this long without a crit
    private static final long   A_FRENZY_MS = 7_000;           // every hit is a crit for this long
    private static final double A_CRIT_MULTIPLIER = 1.5;       // vanilla crit damage

    // S - Combo Strength + Shield Breaker
    private static final int    S_COMBO_HITS = 5;
    private static final long   S_COMBO_WINDOW_MS = 3_000;     // max gap between hits to keep the combo
    private static final int    S_STRENGTH_TICKS = 140;        // 7s
    private static final long   S_STRENGTH_MS = 7_000;
    private static final int    S_STRENGTH_AMPLIFIER = 2;      // Strength III

    private static final int    S_STUNS_NEEDED = 5;            // shield stuns on the same target (S and X tier)
    private static final long   S_STUN_WINDOW_MS = 20_000;     // stun count resets if you stall
    private static final int    S_FREEZE_TICKS = 100;          // 5s
    // =====================================

    private final JavaPlugin plugin;
    private final RankManager ranks;
    private final InvisManager invis;
    private final ActiveAbilities actives;
    private final FreezeManager freeze;

    private final Map<UUID, Integer> comboCount = new HashMap<>();
    private final Map<UUID, Long> lastComboHit = new HashMap<>();
    private final Map<UUID, Long> strengthUntil = new HashMap<>();
    private final Map<UUID, Long> strengthReadyAt = new HashMap<>();
    private final Map<String, Integer> stunCount = new HashMap<>();   // key = attacker:victim
    private final Map<String, Long> lastStun = new HashMap<>();
    private final Map<UUID, Long> freezeReadyAt = new HashMap<>();
    private final Map<UUID, Integer> critCount = new HashMap<>();
    private final Map<UUID, Long> lastCrit = new HashMap<>();
    private final Map<UUID, Long> frenzyUntil = new HashMap<>();
    private final Map<String, Long> cooldownByKey = new HashMap<>();

    public AbilityListener(JavaPlugin plugin, RankManager ranks, InvisManager invis,
                           ActiveAbilities actives, FreezeManager freeze) {
        this.plugin = plugin;
        this.ranks = ranks;
        this.invis = invis;
        this.actives = actives;
        this.freeze = freeze;
    }

    // ---------- Attacker abilities (B, A, S) ----------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent event) {
        if (actives.isDealingAbilityDamage()) return; // active abilities don't feed passives
        if (!(event.getDamager() instanceof Player player)) return;
        if (!(event.getEntity() instanceof LivingEntity)) return;

        UUID id = player.getUniqueId();
        boolean crit = isCrit(player);
        long now = System.currentTimeMillis();

        // a player can hold several powers (X-tier picks), so run each one's passive
        // X-tier always has S-tier's combo (5-hit Strength III) and shield-stun freeze too
        boolean isX = ranks.get(player) == Rank.X;
        Set<Rank> passives = EnumSet.noneOf(Rank.class);
        passives.addAll(ranks.powers(player));
        if (isX) passives.add(Rank.S);

        for (Rank rank : passives) switch (rank) {
            case F -> { } // F's power is the Shift+F pull (see ActiveAbilities)

            case A -> {
                if (now < frenzyUntil.getOrDefault(id, 0L)) {
                    // Frenzy: every hit counts as a crit
                    if (!crit) event.setDamage(event.getDamage() * A_CRIT_MULTIPLIER);
                    event.getEntity().getWorld().spawnParticle(Particle.CRIT,
                            event.getEntity().getLocation().add(0, 1, 0), 15, 0.3, 0.4, 0.3, 0.2);
                    if (!crit) player.getWorld().playSound(player.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 1f);
                } else if (crit) {
                    Long last = lastCrit.get(id);
                    if (last != null && now - last > A_CRIT_WINDOW_MS) critCount.put(id, 0);
                    lastCrit.put(id, now);

                    int crits = critCount.merge(id, 1, Integer::sum);
                    if (crits >= A_CRITS_NEEDED) {
                        critCount.put(id, 0);
                        frenzyUntil.put(id, now + A_FRENZY_MS);
                        player.sendActionBar(Component.text("CRIT FRENZY! Every hit crits for 7s", NamedTextColor.LIGHT_PURPLE));
                        player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.6f, 1.6f);
                        player.getWorld().spawnParticle(Particle.CRIT,
                                player.getLocation().add(0, 1, 0), 40, 0.5, 0.8, 0.5, 0.3);
                    } else {
                        player.sendActionBar(Component.text("Crits: " + crits + "/" + A_CRITS_NEEDED,
                                NamedTextColor.LIGHT_PURPLE));
                    }
                }
            }

            case S -> {
                // --- Shield Breaker: 5 shield stuns on the same target = freeze ---
                if (event.getEntity() instanceof Player victim && victim.isBlocking() && isAxe(player)) {
                    handleShieldStun(player, victim, now, isX);
                }

                // --- Combo Strength: 5-hit combo = Strength III for 7s ---
                if (now < strengthUntil.getOrDefault(id, 0L)) {
                    // Strength is active, nothing to count
                } else if (now >= strengthReadyAt.getOrDefault(id, 0L)) {
                    Long last = lastComboHit.get(id);
                    if (last != null && now - last > S_COMBO_WINDOW_MS) comboCount.put(id, 0);
                    lastComboHit.put(id, now);

                    int hits = comboCount.merge(id, 1, Integer::sum);
                    if (hits >= S_COMBO_HITS) {
                        comboCount.put(id, 0);
                        strengthUntil.put(id, now + S_STRENGTH_MS);
                        strengthReadyAt.put(id, now + S_STRENGTH_MS + actives.cooldownMs(player, "s-strength-recharge", 20));
                        player.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH,
                                S_STRENGTH_TICKS, S_STRENGTH_AMPLIFIER));
                        player.sendActionBar(Component.text("5-HIT COMBO! Strength III for 7s", NamedTextColor.GOLD));
                        player.playSound(player.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 1f, 0.7f);
                        player.getWorld().spawnParticle(Particle.FLAME,
                                player.getLocation().add(0, 1, 0), 40, 0.5, 0.8, 0.5, 0.05);
                    } else {
                        player.sendActionBar(Component.text("Combo: " + hits + "/" + S_COMBO_HITS,
                                NamedTextColor.YELLOW));
                    }
                }
            }

            default -> { }
        }
    }

    // ---------- Defender abilities (F, D) ----------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamaged(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;

        if (ranks.has(player, Rank.C) && event.getCause() == EntityDamageEvent.DamageCause.FALL) {
            event.setCancelled(true); // C-tier never takes fall damage
        }
    }

    // ---------- Helpers ----------

    /** Vanilla-style crit check: falling, not on ground, not sprinting, full charge, etc. */
    private boolean isCrit(Player p) {
        return p.getFallDistance() > 0.0F
                && !p.isOnGround()
                && !p.isClimbing()
                && !p.isInWater()
                && !p.isSprinting()
                && !p.isInsideVehicle()
                && !p.hasPotionEffect(PotionEffectType.BLINDNESS)
                && p.getAttackCooldown() >= 0.9F;
    }

    private boolean isAxe(Player p) {
        return Tag.ITEMS_AXES.isTagged(p.getInventory().getItemInMainHand().getType());
    }

    /** Counts shield stuns (axe hit on a blocking player). 5 on the same target = freeze. */
    private void handleShieldStun(Player attacker, Player victim, long now, boolean xFreeze) {
        UUID a = attacker.getUniqueId();
        if (now < freezeReadyAt.getOrDefault(a, 0L)) return; // freeze is on cooldown

        String key = a + ":" + victim.getUniqueId();
        Long last = lastStun.get(key);
        if (last != null && now - last > S_STUN_WINDOW_MS) stunCount.put(key, 0);
        lastStun.put(key, now);

        int stuns = stunCount.merge(key, 1, Integer::sum);
        if (stuns >= S_STUNS_NEEDED) {
            stunCount.remove(key);
            lastStun.remove(key);
            freezeReadyAt.put(a, now + S_FREEZE_TICKS * 50L + actives.cooldownMs(attacker, "s-freeze", 30));
            freeze.freeze(victim, S_FREEZE_TICKS, xFreeze); // X-tier gets the green glitch freeze
            attacker.sendActionBar(Component.text(victim.getName() + " is FROZEN!", NamedTextColor.GOLD));
            attacker.playSound(attacker.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.5f);
        } else {
            attacker.sendActionBar(Component.text("Shield stuns: " + stuns + "/" + S_STUNS_NEEDED,
                    NamedTextColor.YELLOW));
        }
    }

    /** Returns true (and starts the cooldown) if the ability is ready. */
    private boolean offCooldown(UUID id, String abilityKey, long now, long cooldownMs) {
        String key = id + ":" + abilityKey;
        Long last = cooldownByKey.get(key);
        if (last != null && now - last < cooldownMs) return false;
        cooldownByKey.put(key, now);
        return true;
    }

    private void clearState(Player p) {
        UUID id = p.getUniqueId();
        comboCount.remove(id);
        lastComboHit.remove(id);
        strengthUntil.remove(id);
        strengthReadyAt.remove(id);
        freezeReadyAt.remove(id);
        critCount.remove(id);
        lastCrit.remove(id);
        frenzyUntil.remove(id);
        stunCount.keySet().removeIf(k -> k.startsWith(id.toString()));
        lastStun.keySet().removeIf(k -> k.startsWith(id.toString()));
        cooldownByKey.keySet().removeIf(k -> k.startsWith(id.toString()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        clearState(event.getPlayer());
        invis.forget(event.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        // Potion effects are wiped on death, so reset the invis toggle too
        invis.disable(event.getEntity());
    }
}
