package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The craftable Tier Point item.
 *
 *   Recipe:   D G D      D = diamond block, G = gold block, T = totem of undying
 *             G T G
 *             D G D
 *
 * Right-click it to turn it into +1 tier point (max 5, see TierPoints).
 * When a player with at least 1 point dies, they lose 1 point and a Tier Point item drops where they died.
 */
public class TierPointItems implements Listener {

    private final JavaPlugin plugin;
    private final TierPoints points;
    private final NamespacedKey itemKey;
    private final NamespacedKey recipeKey;
    private final Map<UUID, Long> lastRedeem = new HashMap<>();

    public TierPointItems(JavaPlugin plugin, TierPoints points) {
        this.plugin = plugin;
        this.points = points;
        this.itemKey = new NamespacedKey(plugin, "tier_point_item");
        this.recipeKey = new NamespacedKey(plugin, "tier_point_recipe");
        registerRecipe();
    }

    // ---------- the item ----------

    public ItemStack create(int amount) {
        ItemStack item = new ItemStack(Material.NETHER_STAR, amount);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Tier Point", NamedTextColor.GOLD, TextDecoration.BOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("Right-click to gain +1 tier point", NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false),
                Component.text("(max " + TierPoints.MAX_POINTS + ")", NamedTextColor.DARK_GRAY)
                        .decoration(TextDecoration.ITALIC, false)));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    public boolean isTierPoint(ItemStack item) {
        if (item == null || item.getType() != Material.NETHER_STAR || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    // ---------- the recipe ----------

    private void registerRecipe() {
        Bukkit.removeRecipe(recipeKey); // so /reload doesn't throw "duplicate recipe"
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, create(1));
        recipe.shape("DGD", "GTG", "DGD");
        recipe.setIngredient('D', Material.DIAMOND_BLOCK);
        recipe.setIngredient('G', Material.GOLD_BLOCK);
        recipe.setIngredient('T', Material.TOTEM_OF_UNDYING);
        Bukkit.addRecipe(recipe);
        for (Player p : Bukkit.getOnlinePlayers()) p.discoverRecipe(recipeKey);
    }

    public void shutdown() {
        Bukkit.removeRecipe(recipeKey);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        event.getPlayer().discoverRecipe(recipeKey); // shows up in the recipe book
    }

    /** A Tier Point is a nether star underneath, so stop it being used in nether-star recipes (beacon etc). */
    @EventHandler
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        if (event.getRecipe() instanceof Keyed k && k.getKey().equals(recipeKey)) return;
        for (ItemStack ing : event.getInventory().getMatrix()) {
            if (isTierPoint(ing)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    // ---------- redeeming ----------

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        EquipmentSlot hand = event.getHand();
        if (hand == null) return;
        Player p = event.getPlayer();
        ItemStack held = p.getInventory().getItem(hand);
        if (!isTierPoint(held)) return;

        // it's ours: don't also place/open/use anything
        event.setUseItemInHand(Event.Result.DENY);
        event.setUseInteractedBlock(Event.Result.DENY);

        // main hand and off hand can both fire for one click
        long now = System.currentTimeMillis();
        if (now - lastRedeem.getOrDefault(p.getUniqueId(), 0L) < 150) return;
        lastRedeem.put(p.getUniqueId(), now);

        UUID id = p.getUniqueId();
        if (points.get(id) >= TierPoints.MAX_POINTS) {
            p.sendActionBar(Component.text("You already have the max of " + TierPoints.MAX_POINTS
                    + " tier points", NamedTextColor.RED));
            return;
        }

        int left = held.getAmount() - 1;
        if (left <= 0) {
            p.getInventory().setItem(hand, null);
        } else {
            ItemStack rest = held.clone();
            rest.setAmount(left);
            p.getInventory().setItem(hand, rest);
        }

        int now5 = points.add(id, 1);
        p.sendActionBar(Component.text("+1 Tier Point! You are now " + now5 + "x", NamedTextColor.GOLD));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.4f);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastRedeem.remove(event.getPlayer().getUniqueId());
    }

    // ---------- dying ----------

    /** Die with 1+ points: lose one point and it drops on the floor as an item anyone can pick up. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        Player dead = event.getEntity();
        UUID id = dead.getUniqueId();
        if (points.get(id) <= 0) return;

        int left = points.add(id, -1);
        dead.getWorld().dropItemNaturally(dead.getLocation(), create(1));
        dead.sendMessage(Component.text("You died and lost a tier point. You are now " + left + "x.",
                NamedTextColor.RED));
    }
}
