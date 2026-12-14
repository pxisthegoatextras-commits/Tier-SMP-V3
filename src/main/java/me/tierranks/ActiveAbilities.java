package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.SoundStop;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Active abilities. Press F (swap-hands key) or use /ability.
 */
public class ActiveAbilities implements Listener {

    // ====== TWEAK THESE TO BALANCE ======
    private static final double F_BLIND_RANGE = 20.0;
    private static final int  F_BLIND_TICKS = 80;             // 4s
    // F - Pull (shift+F)
    private static final int  F_PULL_TICKS = 140;             // 7s
    private static final double F_PULL_RANGE = 30.0;
    private static final double F_PULL_POWER = 0.45;          // pull speed per tick
    private static final double F_PULL_STOP_DISTANCE = 1.5;   // stops dragging when this close
    private static final double D_DASH_POWER = 2.3;           // was 1.5
    // D - Shove (shift+F)
    private static final double D_SHOVE_RANGE = 8.0;
    private static final double D_SHOVE_DAMAGE = 2.0;         // 1 heart, ignores armor/Protection
    private static final double D_SHOVE_POWER = 1.8;
    private static final double B_RADIUS = 5.0;
    private static final double B_DAMAGE_LOW = 2.0;           // 1 heart
    private static final double B_DAMAGE_HIGH = 5.0;          // 2.5 hearts
    private static final double B_DAMAGE_HIGH_CHANCE = 0.5;   // luck roll for the big blast

    // B - Lava Chicken (shift+F)
    private static final int  B_LAVA_SECONDS = 15;
    private static final int  B_LAVA_INTERVAL_TICKS = 30;     // damage tick every 1.5 s
    private static final double B_LAVA_DAMAGE = 2.0;          // 1 heart per tick, true damage (ignores armor/Protection)
    private static final double B_LAVA_RADIUS = 6.0;
    private static final boolean B_LAVA_HURTS_SELF = false;   // true = the B player takes the damage instead of nearby enemies
    private static final String B_LAVA_DEFAULT_SOUND = "minecraft:music_disc.pigstep";
    private static final double A_BLINK_DISTANCE = 5.0;
    private static final double S_RANGE = 40.0;               // laser length in blocks
    private static final int  S_LASER_SECONDS = 5;            // how long the beam stays on
    private static final double S_LASER_DAMAGE = 2.0;         // 1 heart per second -> 5 hearts over 5s, true damage
    private static final double S_LASER_RADIUS = 0.22;        // thickness of the 3D beam tube
    private static final long C_DURATION_MS = 10_000;
    private static final double C_SCALE = 0.5;
    // =====================================

    private final JavaPlugin plugin;
    private final RankManager ranks;
    private final InvisManager invis;
    private final TierPoints points;
    private final Map<String, Long> lastUsed = new HashMap<>(); // key = uuid:rank
    private final Map<UUID, Long> shrunkUntil = new HashMap<>();
    private final Map<UUID, Long> shoveReadyAt = new HashMap<>();
    private final Map<UUID, Long> lavaReadyAt = new HashMap<>();
    private final Map<UUID, BukkitTask> lavaTasks = new HashMap<>();
    private final Map<UUID, Key> lavaSounds = new HashMap<>();
    private final Map<UUID, Long> pullReadyAt = new HashMap<>();
    private final Map<UUID, BukkitTask> pullTasks = new HashMap<>();
    private final Map<UUID, BukkitTask> laserTasks = new HashMap<>();

    /** Set only while the laser is applying its true damage (see onLaserDamage). */
    private Player laserSource = null;
    private double laserAmount = 0;

    /** True while an ability is dealing damage, so passives (Bloodlust, Overdrive...) ignore it. */
    private boolean dealingAbilityDamage = false;

    public ActiveAbilities(JavaPlugin plugin, RankManager ranks, InvisManager invis, TierPoints points) {
        this.plugin = plugin;
        this.ranks = ranks;
        this.invis = invis;
        this.points = points;
    }

    /**
     * Cooldown (ms) for this player's power:
     *  - X-tier: always cooldowns.x-tier from config.yml (default 120s = 2 minutes) for every power
     *  - everyone else: cooldowns.<key> from config.yml, made longer the fewer tier points they have
     */
    public long cooldownMs(Player p, String key, double defaultSeconds) {
        if (ranks.get(p) == Rank.X) return Cooldowns.ms(plugin, "x-tier", 120);
        double mult = points.cooldownMultiplier(p.getUniqueId());
        return Math.round(Cooldowns.ms(plugin, key, defaultSeconds) * mult);
    }

    private long cd(Player p, String key, double defaultSeconds) {
        return cooldownMs(p, key, defaultSeconds);
    }

    public boolean isDealingAbilityDamage() {
        return dealingAbilityDamage;
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent event) {
        Player p = event.getPlayer();
        Rank rank = ranks.activeRank(p);
        if (rank == null) return; // players without powers swap hands normally
        // The swap is NOT cancelled, so F still moves the item to your offhand
        trigger(p, rank, p.isSneaking());
    }

    /** Uses a power's active ability. shift = the Shift+F version (F Pull, B Lava Chicken, D Shove). */
    public void trigger(Player p, Rank rank, boolean shift) {
        if (shift && rank == Rank.F) {
            pull(p);          // F: shift+F = Pull
        } else if (shift && rank == Rank.B) {
            lavaChicken(p);   // B: shift+F = Lava Chicken
        } else if (shift && rank == Rank.D) {
            shove(p);         // D: shift+F = Shove
        } else {
            use(p, rank);     // plain F = normal active ability
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        String prefix = event.getPlayer().getUniqueId() + ":";
        lastUsed.keySet().removeIf(k -> k.startsWith(prefix));
        unshrink(event.getPlayer());
        stopLava(event.getPlayer());
        stopPull(event.getPlayer());
        stopLaser(event.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        unshrink(event.getEntity());
        stopLava(event.getEntity());
        stopLaser(event.getEntity());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        // Safety net: if the server crashed mid-shrink, a C-tier player could be stuck small
        Player p = event.getPlayer();
        AttributeInstance scale = p.getAttribute(Attribute.SCALE);
        if (ranks.has(p, Rank.C) && scale != null && scale.getBaseValue() != 1.0) {
            scale.setBaseValue(1.0);
        }
    }

    /** Plain F: uses the active ability of your bound / default power. */
    public void use(Player p) {
        Rank rank = ranks.activeRank(p);
        if (rank == null) {
            p.sendMessage(Component.text("You have no abilities.", NamedTextColor.RED));
            return;
        }
        use(p, rank);
    }

    public void use(Player p, Rank rank) {
        if (!ranks.has(p, rank)) return;

        long now = System.currentTimeMillis();
        long cooldown = cooldownFor(p, rank);
        String cdKey = p.getUniqueId() + ":" + rank.name();
        long last = lastUsed.getOrDefault(cdKey, 0L);
        if (now - last < cooldown) {
            long secs = (cooldown - (now - last) + 999) / 1000;
            p.sendActionBar(Component.text(rank.activeName() + " recharging: " + secs + "s", NamedTextColor.RED));
            return;
        }

        boolean used = switch (rank) {
            case NONE, X -> false;
            case F -> blind(p);
            case D -> dash(p);
            case C -> shrink(p);
            case B -> shockwave(p);
            case A -> blink(p);
            case S -> laser(p);
        };

        if (used) {
            lastUsed.put(cdKey, now);
            p.sendActionBar(Component.text(rank.activeName().toUpperCase() + "!", rank.color()));
        }
    }

    private long cooldownFor(Player p, Rank rank) {
        return switch (rank) {
            case NONE, X -> 0L;
            case F -> cd(p, "f-blind", 60);
            case D -> cd(p, "d-dash", 30);
            case C -> cd(p, "c-shrink", 30);
            case B -> cd(p, "b-shockwave", 25);
            case A -> cd(p, "a-blink", 30);
            case S -> cd(p, "s-laser", 85);
        };
    }

    // ---------- F: Blind ----------
    private boolean blind(Player p) {
        Location eye = p.getEyeLocation();
        RayTraceResult res = p.getWorld().rayTraceEntities(eye, eye.getDirection(), F_BLIND_RANGE, 0.6,
                e -> e instanceof LivingEntity le && !e.equals(p) && valid(le));
        if (res == null || !(res.getHitEntity() instanceof LivingEntity target)) {
            p.sendActionBar(Component.text("No target in sight", NamedTextColor.RED));
            return false;
        }
        // Blindness fades out in its last second, so give it extra time and remove it by hand at 4s
        target.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, F_BLIND_TICKS + 60, 0, false, false, false));
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (target.isValid()) target.removePotionEffect(PotionEffectType.BLINDNESS);
        }, F_BLIND_TICKS);

        target.getWorld().spawnParticle(Particle.SQUID_INK, target.getLocation().add(0, 1.6, 0), 25, 0.3, 0.3, 0.3, 0.02);
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_SQUID_SQUIRT, 1f, 0.8f);
        if (target instanceof Player tp) tp.sendActionBar(Component.text("You were blinded!", NamedTextColor.DARK_GRAY));
        return true;
    }

    // ---------- D: Shove (shift+F) ----------
    private void shove(Player p) {
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        long readyAt = shoveReadyAt.getOrDefault(id, 0L);
        if (now < readyAt) {
            p.sendActionBar(Component.text("Shove recharging: " + ((readyAt - now + 999) / 1000) + "s", NamedTextColor.RED));
            return;
        }
        Location eye = p.getEyeLocation();
        RayTraceResult res = p.getWorld().rayTraceEntities(eye, eye.getDirection(), D_SHOVE_RANGE, 0.6,
                e -> e instanceof LivingEntity le && !e.equals(p) && valid(le));
        if (res == null || !(res.getHitEntity() instanceof LivingEntity target)) {
            p.sendActionBar(Component.text("No target in sight", NamedTextColor.RED));
            return;
        }
        shoveReadyAt.put(id, now + cd(p, "d-shove", 75));

        trueHurt(target, D_SHOVE_DAMAGE, p);
        Vector push = target.getLocation().toVector().subtract(p.getLocation().toVector());
        push.setY(0);
        if (push.lengthSquared() < 0.01) push = p.getLocation().getDirection().setY(0);
        push.normalize().multiply(D_SHOVE_POWER).setY(0.5);
        target.setVelocity(push);

        target.getWorld().spawnParticle(Particle.CLOUD, target.getLocation().add(0, 1, 0), 20, 0.3, 0.4, 0.3, 0.08);
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1f, 0.8f);
        p.sendActionBar(Component.text("SHOVE!", NamedTextColor.GREEN));
    }

    /** Used when a rank changes: stop any running ability effects. */
    public void resetState(Player p) {
        unshrink(p);
        stopLava(p);
        stopPull(p);
        stopLaser(p);
    }

    /** Plugin shutting down: put everyone back to normal. */
    public void shutdown() {
        for (Player p : new ArrayList<>(plugin.getServer().getOnlinePlayers())) {
            unshrink(p);
            stopLava(p);
            stopPull(p);
            stopLaser(p);
        }
    }

    // ---------- F: Pull (shift+F) ----------
    private void pull(Player p) {
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        if (pullTasks.containsKey(id)) return;
        long readyAt = pullReadyAt.getOrDefault(id, 0L);
        if (now < readyAt) {
            p.sendActionBar(Component.text("Pull recharging: " + ((readyAt - now + 999) / 1000) + "s", NamedTextColor.RED));
            return;
        }
        Location eye = p.getEyeLocation();
        RayTraceResult res = p.getWorld().rayTraceEntities(eye, eye.getDirection(), F_PULL_RANGE, 0.6,
                e -> e instanceof LivingEntity le && !e.equals(p) && valid(le));
        if (res == null || !(res.getHitEntity() instanceof LivingEntity target)) {
            p.sendActionBar(Component.text("No target in sight", NamedTextColor.RED));
            return;
        }
        pullReadyAt.put(id, now + cd(p, "f-pull", 85));
        p.sendActionBar(Component.text("PULL!", NamedTextColor.GRAY));
        if (target instanceof Player tp) tp.sendActionBar(Component.text("You are being pulled!", NamedTextColor.GRAY));
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1f, 0.7f);

        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, new Runnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!p.isOnline() || p.isDead() || !target.isValid() || target.isDead()
                        || !target.getWorld().equals(p.getWorld()) || ticks >= F_PULL_TICKS) {
                    stopPull(p);
                    return;
                }
                ticks++;
                Vector dir = p.getLocation().add(0, 0.5, 0).toVector().subtract(target.getLocation().toVector());
                double dist = dir.length();
                if (dist > F_PULL_STOP_DISTANCE) {
                    dir.normalize().multiply(Math.min(F_PULL_POWER, dist / 2));
                    if (dir.getY() < 0.1 && target.isOnGround()) dir.setY(0.1); // small hop so they slide instead of snagging
                    target.setVelocity(dir);
                }
                if (ticks % 4 == 0) {
                    target.getWorld().spawnParticle(Particle.CRIT, target.getLocation().add(0, 1, 0), 4, 0.25, 0.4, 0.25, 0.02);
                }
            }
        }, 1L, 1L);
        pullTasks.put(id, task);
    }

    /** Stops an active Pull. Safe to call any time. */
    public void stopPull(Player p) {
        BukkitTask task = pullTasks.remove(p.getUniqueId());
        if (task != null) task.cancel();
    }

    // ---------- B: Lava Chicken (shift+F) ----------
    private void lavaChicken(Player p) {
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        if (lavaTasks.containsKey(id)) return;
        long readyAt = lavaReadyAt.getOrDefault(id, 0L);
        if (now < readyAt) {
            long secs = (readyAt - now + 999) / 1000;
            p.sendActionBar(Component.text("Lava Chicken recharging: " + secs + "s", NamedTextColor.RED));
            return;
        }
        lavaReadyAt.put(id, now + cd(p, "b-lava-chicken", 95));

        // The song: set lava-chicken.sound in config.yml to a custom sound from your resource pack
        Key soundKey = Key.key(plugin.getConfig().getString("lava-chicken.sound", B_LAVA_DEFAULT_SOUND));
        lavaSounds.put(id, soundKey);
        p.getWorld().playSound(net.kyori.adventure.sound.Sound.sound(soundKey,
                net.kyori.adventure.sound.Sound.Source.RECORD, 2f, 1f), p);
        p.sendActionBar(Component.text("LAVA CHICKEN!", NamedTextColor.GOLD));

        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, new Runnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!p.isOnline() || p.isDead() || ticks >= B_LAVA_SECONDS * 20) {
                    stopLava(p);
                    return;
                }
                ticks += B_LAVA_INTERVAL_TICKS;
                Location loc = p.getLocation().add(0, 1, 0);
                p.getWorld().spawnParticle(Particle.LAVA, loc, 12, B_LAVA_RADIUS / 3, 0.5, B_LAVA_RADIUS / 3);
                p.getWorld().spawnParticle(Particle.FLAME, loc, 25, B_LAVA_RADIUS / 3, 0.4, B_LAVA_RADIUS / 3, 0.02);

                if (B_LAVA_HURTS_SELF) {
                    hurt(p, B_LAVA_DAMAGE, p);
                } else {
                    for (Entity e : p.getNearbyEntities(B_LAVA_RADIUS, B_LAVA_RADIUS, B_LAVA_RADIUS)) {
                        if (e instanceof LivingEntity target && valid(target)) {
                            trueHurt(target, B_LAVA_DAMAGE, p);
                        }
                    }
                }
            }
        }, 0L, B_LAVA_INTERVAL_TICKS);
        lavaTasks.put(id, task);
    }

    /** Stops Lava Chicken (task + song). Safe to call any time. */
    public void stopLava(Player p) {
        UUID id = p.getUniqueId();
        BukkitTask task = lavaTasks.remove(id);
        if (task != null) task.cancel();
        Key key = lavaSounds.remove(id);
        if (key != null && task != null && p.isOnline()) {
            p.getWorld().stopSound(SoundStop.named(key));
        }
    }

    // ---------- D: Dash ----------
    private boolean dash(Player p) {
        Vector v = p.getLocation().getDirection();
        v.setY(Math.max(v.getY() * 0.4, 0.25));
        v.normalize().multiply(D_DASH_POWER);
        p.setVelocity(v);
        p.setFallDistance(0);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1f, 1.2f);
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation().add(0, 0.5, 0), 20, 0.3, 0.2, 0.3, 0.05);
        return true;
    }

    // ---------- B: Shockwave ----------
    private boolean shockwave(Player p) {
        int hit = 0;
        // luck roll: 1 heart or 2.5 hearts, true damage (same for everyone hit by this blast)
        boolean big = ThreadLocalRandom.current().nextDouble() < B_DAMAGE_HIGH_CHANCE;
        double damage = big ? B_DAMAGE_HIGH : B_DAMAGE_LOW;
        double hearts = damage * points.damageMultiplier(p.getUniqueId()) / 2.0;
        String heartText = (hearts == Math.rint(hearts) ? String.valueOf((int) hearts) : String.format("%.1f", hearts))
                + (hearts == 1.0 ? " heart" : " hearts");
        for (Entity e : p.getNearbyEntities(B_RADIUS, 3, B_RADIUS)) {
            if (!(e instanceof LivingEntity target) || !valid(target)) continue;

            trueHurt(target, damage, p);

            Vector push = target.getLocation().toVector().subtract(p.getLocation().toVector());
            push.setY(0);
            if (push.lengthSquared() < 0.01) push = new Vector(0, 0, 1);
            push.normalize().multiply(1.4).setY(0.5);
            target.setVelocity(push);
            hit++;
        }
        if (hit == 0) {
            p.sendActionBar(Component.text("No enemies nearby", NamedTextColor.RED));
            return false;
        }
        Location loc = p.getLocation().add(0, 0.3, 0);
        p.getWorld().spawnParticle(Particle.EXPLOSION, loc, 1);
        p.getWorld().spawnParticle(Particle.CLOUD, loc, 60, B_RADIUS / 2, 0.2, B_RADIUS / 2, 0.1);
        p.getWorld().playSound(loc, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1.2f);
        // next tick, so it isn't overwritten by the generic "SHOCKWAVE!" bar
        plugin.getServer().getScheduler().runTask(plugin, () ->
                p.sendActionBar(Component.text("SHOCKWAVE! " + heartText,
                        big ? NamedTextColor.RED : NamedTextColor.AQUA)));
        return true;
    }

    // ---------- A: Blink ----------
    private boolean blink(Player p) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection();
        RayTraceResult res = p.rayTraceBlocks(A_BLINK_DISTANCE);
        double dist = res == null
                ? A_BLINK_DISTANCE
                : Math.max(0, eye.toVector().distance(res.getHitPosition()) - 0.6);

        Location dest = null;
        for (double d = dist; d >= 1.0; d -= 0.5) {
            Location c = p.getLocation().add(dir.clone().multiply(d));
            if (c.getBlock().isPassable() && c.clone().add(0, 1, 0).getBlock().isPassable()) {
                dest = c;
                break;
            }
        }
        if (dest == null) {
            p.sendActionBar(Component.text("Blocked!", NamedTextColor.RED));
            return false;
        }

        Location from = p.getLocation().add(0, 1, 0);
        p.getWorld().spawnParticle(Particle.PORTAL, from, 40, 0.3, 0.5, 0.3, 0.5);
        p.teleport(dest);
        p.setFallDistance(0);
        p.getWorld().spawnParticle(Particle.REVERSE_PORTAL, dest.clone().add(0, 1, 0), 40, 0.3, 0.5, 0.3, 0.1);
        p.getWorld().playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
        return true;
    }

    // ---------- S: Laser Cannon ----------
    /** Starts a 5s beam that auto-locks onto the nearest player and deals 1 heart of true damage every second. */
    private boolean laser(Player p) {
        UUID id = p.getUniqueId();
        if (laserTasks.containsKey(id)) return false;

        World startWorld = p.getWorld();
        startWorld.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.2f, 2.0f);

        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, new Runnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!p.isOnline() || p.isDead() || ticks >= S_LASER_SECONDS * 20) {
                    stopLaser(p);
                    return;
                }
                fireLaserBeam(p, ticks % 20 == 0, ticks); // 1 heart once per second: at 0s,1s,2s,3s,4s
                ticks += 2;
            }
        }, 0L, 2L);
        laserTasks.put(id, task);
        return true;
    }

    /** Stops an active laser. Safe to call any time. */
    public void stopLaser(Player p) {
        BukkitTask task = laserTasks.remove(p.getUniqueId());
        if (task != null) task.cancel();
    }

    /** Nearest valid player in range with a clear line of sight (so you never have to aim), or null. */
    private Player nearestLaserTarget(Player p) {
        Location eye = p.getEyeLocation();
        Player best = null;
        double bestDist = S_RANGE;
        for (Player other : p.getWorld().getPlayers()) {
            if (other.equals(p) || !other.isOnline() || other.isDead() || !valid(other)) continue;
            Location chest = other.getLocation().add(0, other.getHeight() * 0.6, 0);
            double d = eye.distance(chest);
            if (d >= bestDist) continue;
            Vector to = chest.toVector().subtract(eye.toVector());
            RayTraceResult block = p.getWorld().rayTraceBlocks(eye, to.clone().normalize(), d,
                    FluidCollisionMode.NEVER, true);
            if (block != null) continue; // wall in the way
            best = other;
            bestDist = d;
        }
        return best;
    }

    /** Draws a 3D beam and optionally damages what it hits. Auto-aims at the nearest player; falls back to your look direction. */
    private void fireLaserBeam(Player p, boolean damage, int tick) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        World world = p.getWorld();

        Player locked = nearestLaserTarget(p);
        if (locked != null) {
            Location chest = locked.getLocation().add(0, locked.getHeight() * 0.6, 0);
            dir = chest.toVector().subtract(eye.toVector()).normalize();
        }
        final Vector d = dir;

        RayTraceResult res = world.rayTrace(eye, d, S_RANGE, FluidCollisionMode.NEVER, true, 0.3,
                e -> e instanceof LivingEntity le && !e.equals(p) && valid(le));

        double length = S_RANGE;
        Vector hitPos = eye.toVector().add(d.clone().multiply(S_RANGE));
        LivingEntity target = null;
        if (res != null) {
            hitPos = res.getHitPosition();
            length = eye.toVector().distance(hitPos);
            if (res.getHitEntity() instanceof LivingEntity le) target = le;
        }

        // Two vectors at right angles to the beam, so we can build rings around it (that makes it 3D)
        Vector ref = Math.abs(d.getY()) > 0.95 ? new Vector(1, 0, 0) : new Vector(0, 1, 0);
        Vector u = d.clone().crossProduct(ref).normalize();
        Vector v = d.clone().crossProduct(u).normalize();

        Location start = eye.clone().add(d.clone().multiply(1.0)).subtract(0, 0.15, 0);
        Particle.DustOptions core = new Particle.DustOptions(Color.fromRGB(255, 0, 0), 1.4f);
        Particle.DustOptions shell = new Particle.DustOptions(Color.fromRGB(255, 70, 70), 1.0f);
        Particle.DustOptions glow = new Particle.DustOptions(Color.fromRGB(255, 160, 160), 0.8f);

        double spin = tick * 0.35;
        int steps = (int) (length / 0.5);
        for (int i = 0; i < steps; i++) {
            double dist = i * 0.5;
            Location c = start.clone().add(d.clone().multiply(dist));
            world.spawnParticle(Particle.DUST, c, 1, 0, 0, 0, 0, core, true); // solid core down the middle

            // ring of 6 points around the beam = the tube
            for (int k = 0; k < 6; k++) {
                double a = k * (Math.PI / 3);
                Vector off = u.clone().multiply(Math.cos(a) * S_LASER_RADIUS)
                        .add(v.clone().multiply(Math.sin(a) * S_LASER_RADIUS));
                world.spawnParticle(Particle.DUST, c.clone().add(off), 1, 0, 0, 0, 0, shell, true);
            }

            // spinning double helix around the tube
            double a2 = spin + dist * 1.4;
            double r2 = S_LASER_RADIUS * 2.0;
            for (int h = 0; h < 2; h++) {
                double aa = a2 + h * Math.PI;
                Vector off = u.clone().multiply(Math.cos(aa) * r2).add(v.clone().multiply(Math.sin(aa) * r2));
                world.spawnParticle(Particle.DUST, c.clone().add(off), 1, 0, 0, 0, 0, glow, true);
            }
            if (i % 6 == 0) world.spawnParticle(Particle.END_ROD, c, 1, 0.02, 0.02, 0.02, 0.0, null, true); // shine
        }

        Location end = hitPos.toLocation(world);
        world.spawnParticle(Particle.FLAME, end, 10, 0.3, 0.3, 0.3, 0.05, null, true);

        if (damage) {
            // Laser sound + "bomb" at the end of the beam (visual + sound only, no block damage)
            world.playSound(p.getLocation(), Sound.ENTITY_GUARDIAN_ATTACK, 1.5f, 2.0f);
            world.playSound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1.0f, 2.0f);
            world.spawnParticle(Particle.EXPLOSION, end, 2, 0.2, 0.2, 0.2, 0, null, true);
            world.playSound(end, Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 1.4f);
            if (target != null) trueHurt(target, S_LASER_DAMAGE, p);
        }
    }

    /** Laser damage ignores armor, Protection and Resistance so it is always the rolled amount. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLaserDamage(EntityDamageByEntityEvent e) {
        if (laserSource == null || !laserSource.equals(e.getDamager())) return;
        boolean blocked = e.isApplicable(DamageModifier.BLOCKING) && e.getDamage(DamageModifier.BLOCKING) != 0;
        e.setDamage(DamageModifier.BASE, laserAmount);
        for (DamageModifier m : DamageModifier.values()) {
            if (m == DamageModifier.BASE || m == DamageModifier.ABSORPTION) continue;
            if (!e.isApplicable(m)) continue;
            e.setDamage(m, 0);
        }
        // a raised shield still stops the beam
        if (blocked) e.setDamage(DamageModifier.BLOCKING, -laserAmount);
    }

    private void trueHurt(LivingEntity target, double amount, Player source) {
        amount *= points.damageMultiplier(source.getUniqueId()); // fewer tier points = weaker powers
        dealingAbilityDamage = true;
        laserSource = source;
        laserAmount = amount;
        try {
            target.setNoDamageTicks(0); // don't let a recent hit eat the laser damage
            target.damage(amount, source);
        } finally {
            dealingAbilityDamage = false;
            laserSource = null;
            laserAmount = 0;
        }
    }

    // ---------- C: Shrink ----------
    private boolean shrink(Player p) {
        AttributeInstance scale = p.getAttribute(Attribute.SCALE);
        if (scale == null) {
            p.sendActionBar(Component.text("Shrink isn't supported on this server version", NamedTextColor.RED));
            return false;
        }
        UUID id = p.getUniqueId();
        long until = System.currentTimeMillis() + C_DURATION_MS;
        shrunkUntil.put(id, until);

        scale.setBaseValue(C_SCALE);
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, (int) (C_DURATION_MS / 50), 0));
        p.getWorld().spawnParticle(Particle.POOF, p.getLocation().add(0, 0.5, 0), 20, 0.3, 0.3, 0.3, 0.05);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 2f);

        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            Long current = shrunkUntil.get(id);
            if (current != null && current == until) unshrink(p);
        }, C_DURATION_MS / 50);
        return true;
    }

    /** Returns a shrunk player to normal size. Safe to call any time. */
    public void unshrink(Player p) {
        shrunkUntil.remove(p.getUniqueId());
        AttributeInstance scale = p.getAttribute(Attribute.SCALE);
        if (scale != null && scale.getBaseValue() == C_SCALE) {
            scale.setBaseValue(1.0);
            if (p.isOnline()) {
                p.getWorld().spawnParticle(Particle.POOF, p.getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.05);
            }
        }
    }

    // ---------- Helpers ----------

    private boolean valid(LivingEntity e) {
        if (e instanceof ArmorStand) return false;
        if (e instanceof AbstractVillager) return false; // villagers & wandering traders are never hurt by powers
        if (e instanceof Player op) {
            GameMode gm = op.getGameMode();
            return gm != GameMode.SPECTATOR && gm != GameMode.CREATIVE;
        }
        return true;
    }

    private void hurt(LivingEntity target, double amount, Player source) {
        dealingAbilityDamage = true;
        try {
            target.damage(amount, source);
        } finally {
            dealingAbilityDamage = false;
        }
    }
}
