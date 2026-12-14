package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** /tier menu - a paged GUI showing everyone's tier (online and offline). */
public class TierMenu implements Listener {

    private static final int PER_PAGE = 45;
    private static final int PREV = 45, INFO = 49, NEXT = 53;

    private final JavaPlugin plugin;
    private final RankManager ranks;

    public TierMenu(JavaPlugin plugin, RankManager ranks) {
        this.plugin = plugin;
        this.ranks = ranks;
    }

    private static class Holder implements InventoryHolder {
        final int page;
        Inventory inv;
        Holder(int page) { this.page = page; }
        @Override public Inventory getInventory() { return inv; }
    }

    private record Entry(UUID id, String name, Rank rank, boolean online) { }

    private List<Entry> collect(Player viewer) {
        boolean admin = viewer.hasPermission("tierranks.admin");
        Set<UUID> ids = new HashSet<>(ranks.knownIds());
        for (OfflinePlayer op : Bukkit.getOfflinePlayers()) ids.add(op.getUniqueId());
        for (Player p : Bukkit.getOnlinePlayers()) ids.add(p.getUniqueId());

        List<Entry> list = new ArrayList<>();
        for (UUID id : ids) {
            Player online = Bukkit.getPlayer(id);
            String name = online != null ? online.getName() : Bukkit.getOfflinePlayer(id).getName();
            if (name == null) name = ranks.savedName(id);
            if (name == null) continue;
            if (ranks.get(id) == Rank.X && !admin && !id.equals(viewer.getUniqueId())) continue; // secret tier
            list.add(new Entry(id, name, ranks.get(id), online != null));
        }
        // S first ... ? last, online players first inside a tier, then A-Z
        list.sort(Comparator.<Entry>comparingInt(e -> -e.rank().ordinal())
                .thenComparing(e -> !e.online())
                .thenComparing(e -> e.name().toLowerCase()));
        return list;
    }

    public void open(Player viewer, int page) {
        List<Entry> all = collect(viewer);
        int pages = Math.max(1, (all.size() + PER_PAGE - 1) / PER_PAGE);
        page = Math.max(0, Math.min(page, pages - 1));

        Holder holder = new Holder(page);
        Inventory inv = Bukkit.createInventory(holder, 54,
                Component.text("Tier Ranks", NamedTextColor.GOLD, TextDecoration.BOLD));
        holder.inv = inv;

        int start = page * PER_PAGE;
        for (int i = 0; i < PER_PAGE && start + i < all.size(); i++) {
            inv.setItem(i, head(all.get(start + i)));
        }

        if (page > 0) inv.setItem(PREV, button(Material.ARROW, "Previous page", NamedTextColor.YELLOW));
        if (page < pages - 1) inv.setItem(NEXT, button(Material.ARROW, "Next page", NamedTextColor.YELLOW));
        ItemStack info = button(Material.PAPER, "Page " + (page + 1) + "/" + pages, NamedTextColor.WHITE);
        ItemMeta im = info.getItemMeta();
        im.lore(List.of(Component.text(all.size() + " players", NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false)));
        info.setItemMeta(im);
        inv.setItem(INFO, info);

        viewer.openInventory(inv);
    }

    private ItemStack head(Entry e) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(e.id()));
        Rank r = e.rank();

        meta.displayName(r.tag().append(Component.space())
                .append(Component.text(e.name(), r.color()).decoration(TextDecoration.BOLD, false))
                .decoration(TextDecoration.ITALIC, false));

        List<Component> lore = new ArrayList<>();
        lore.add(line("Tier: ", Component.text(r == Rank.NONE ? "? (unranked)" : r.name(), r.color())));
        if (r != Rank.NONE) {
            lore.add(line("Passive: ", Component.text(r.abilityName(), r.color())));
            lore.add(line("Active (F): ", Component.text(r.activeName(), r.color())));
        }
        lore.add(e.online()
                ? Component.text("Online", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false)
                : Component.text("Offline", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private Component line(String label, Component value) {
        return Component.text(label, NamedTextColor.GRAY).append(value)
                .decoration(TextDecoration.ITALIC, false);
    }

    private ItemStack button(Material m, String text, NamedTextColor color) {
        ItemStack item = new ItemStack(m);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(text, color).decoration(TextDecoration.ITALIC, false));
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder holder)) return;
        e.setCancelled(true); // read-only menu
        if (!(e.getWhoClicked() instanceof Player viewer)) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;

        int slot = e.getSlot();
        if (slot == PREV && holder.page > 0) {
            Bukkit.getScheduler().runTask(plugin, () -> open(viewer, holder.page - 1));
        } else if (slot == NEXT) {
            Bukkit.getScheduler().runTask(plugin, () -> open(viewer, holder.page + 1));
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }
}
