package me.tierranks;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Shows coloured [S] / [A] / ... tags in chat, tab and above heads. */
public class TagListener implements Listener {

    private final RankManager ranks;
    private final TagManager tags;

    public TagListener(RankManager ranks, TagManager tags) {
        this.ranks = ranks;
        this.tags = tags;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        ranks.onJoin(event.getPlayer());
        if (ranks.get(event.getPlayer()) == Rank.X) event.joinMessage(null); // X-tier is secret
        tags.refresh(event.getPlayer());
        ranks.applyStats(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (ranks.get(event.getPlayer()) == Rank.X) event.quitMessage(null);
        tags.forget(event.getPlayer());
    }

    @EventHandler
    public void onChat(AsyncChatEvent event) {
        event.renderer(ChatRenderer.viewerUnaware((source, name, message) -> {
            Rank r = ranks.get(source);
            // 'name' is the display name, already coloured in the tier colour
            Component prefix = r == Rank.X
                    ? Component.empty() // X-tier: no tag, scrambled black name
                    : r.tag().append(Component.space());
            return Component.empty()
                    .append(prefix)
                    .append(name).append(Component.text(": ")).append(message);
        }));
    }
}
