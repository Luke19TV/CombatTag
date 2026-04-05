package com.smp.combattag;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class CombatTag extends JavaPlugin implements Listener {

    private long combatDurationMs = 10_000; // default 10 seconds

    private final Map<UUID, Long> tagExpiry = new HashMap<>();
    private BukkitTask countdownTask;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        saveDefaultConfig();
        combatDurationMs = getConfig().getLong("duration-seconds", 10) * 1000;

        // Runs every tick to update action bar countdown
        countdownTask = getServer().getScheduler().runTaskTimer(this, () -> {
            long now = System.currentTimeMillis();
            Iterator<Map.Entry<UUID, Long>> it = tagExpiry.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, Long> entry = it.next();
                long remaining = entry.getValue() - now;
                if (remaining <= 0) {
                    it.remove();
                    Player player = getServer().getPlayer(entry.getKey());
                    if (player != null && player.isOnline()) {
                        player.sendActionBar(Component.text("Combat tag expired", NamedTextColor.GREEN));
                    }
                    continue;
                }

                Player player = getServer().getPlayer(entry.getKey());
                if (player == null || !player.isOnline()) {
                    it.remove();
                    continue;
                }

                double seconds = remaining / 1000.0;
                player.sendActionBar(
                        Component.text(String.format("Combat: %.1fs", seconds), NamedTextColor.RED));
            }
        }, 0L, 2L); // every 2 ticks (0.1s) for smooth updates
    }

    @Override
    public void onDisable() {
        if (countdownTask != null) {
            countdownTask.cancel();
        }
        tagExpiry.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        Player attacker = resolvePlayer(event.getDamageSource().getCausingEntity());
        Player victim = event.getEntity() instanceof Player p ? p : null;

        if (attacker != null && victim != null && !attacker.equals(victim)) {
            tagPlayer(attacker);
            tagPlayer(victim);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        if (event.getPlayer().isOp()) return;
        if (!isTagged(event.getPlayer())) return;

        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        if (cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || cause == PlayerTeleportEvent.TeleportCause.DISMOUNT
                || cause == PlayerTeleportEvent.TeleportCause.EXIT_BED) {
            return;
        }

        event.setCancelled(true);
        event.getPlayer().sendMessage(
                Component.text("You cannot teleport while in combat!", NamedTextColor.RED));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerCommandPreprocess(PlayerCommandPreprocessEvent event) {
        if (event.getPlayer().isOp()) return;
        if (!isTagged(event.getPlayer())) return;

        String cmd = event.getMessage().toLowerCase().split(" ")[0].substring(1);
        if (isTeleportCommand(cmd)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(
                    Component.text("You cannot use teleport commands while in combat!", NamedTextColor.RED));
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (isTagged(player)) {
            if (!player.isOp()) {
                player.setHealth(0);
            }
            tagExpiry.remove(player.getUniqueId());
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.isOp()) {
            sender.sendMessage(Component.text("You must be an operator to use this command.", NamedTextColor.RED));
            return true;
        }

        if (args.length != 1) {
            sender.sendMessage(Component.text("Usage: /" + label + " <seconds>", NamedTextColor.RED));
            return true;
        }

        try {
            int seconds = Integer.parseInt(args[0]);
            if (seconds < 1 || seconds > 300) {
                sender.sendMessage(Component.text("Duration must be between 1 and 300 seconds.", NamedTextColor.RED));
                return true;
            }
            combatDurationMs = seconds * 1000L;
            getConfig().set("duration-seconds", seconds);
            saveConfig();
            sender.sendMessage(Component.text("Combat tag duration set to " + seconds + " seconds.", NamedTextColor.GREEN));
        } catch (NumberFormatException e) {
            sender.sendMessage(Component.text("Invalid number: " + args[0], NamedTextColor.RED));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && sender.isOp()) {
            return List.of("3", "5", "10", "15", "20");
        }
        return List.of();
    }

    private void tagPlayer(Player player) {
        UUID uuid = player.getUniqueId();
        boolean firstTag = !tagExpiry.containsKey(uuid);
        tagExpiry.put(uuid, System.currentTimeMillis() + combatDurationMs);

        if (firstTag) {
            player.sendMessage(
                    Component.text("You are now in combat! Do not log out.", NamedTextColor.RED));
        }
    }

    private boolean isTagged(Player player) {
        Long expiry = tagExpiry.get(player.getUniqueId());
        return expiry != null && expiry > System.currentTimeMillis();
    }

    private Player resolvePlayer(org.bukkit.entity.Entity entity) {
        if (entity instanceof Player p) return p;
        if (entity instanceof org.bukkit.entity.Projectile proj
                && proj.getShooter() instanceof Player p) return p;
        return null;
    }

    private boolean isTeleportCommand(String cmd) {
        return cmd.equals("tp") || cmd.equals("tpa") || cmd.equals("tpaccept")
                || cmd.equals("tpahere") || cmd.equals("home") || cmd.equals("sethome")
                || cmd.equals("spawn") || cmd.equals("warp") || cmd.equals("back")
                || cmd.equals("rtp") || cmd.equals("tpyes")
                || cmd.startsWith("cmi ") && cmd.contains("tp")
                || cmd.equals("ehome") || cmd.equals("espawn");
    }
}
