package me.nymbus.rtp;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * /rtp: меню, цены и КД. Сам телепорт делает BetterRTP.
 * Деньги возвращаются, если телепорт не произошёл.
 */
final class RtpManager implements CommandExecutor, Listener {

    private static final List<String> BYPASS = List.of("betterrtp.use", "betterrtp.location",
            "betterrtp.world.*", "betterrtp.bypass.cooldown", "betterrtp.bypass.delay",
            "betterrtp.bypass.economy", "betterrtp.bypass.hunger");

    private record Pending(Player player, String mode, double price, BukkitTask timeout) {
    }

    private final Main plugin;
    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Map<String, Long> cooldowns = new HashMap<>();

    RtpManager(Main plugin) {
        this.plugin = plugin;
    }

    private void say(Player p, String text) {
        p.sendMessage(Main.color("&8[&c&lRTP&8] &f" + text));
        p.sendActionBar(Main.color(text));
    }

    private Economy economy() {
        RegisteredServiceProvider<Economy> provider =
                plugin.getServer().getServicesManager().getRegistration(Economy.class);
        return provider == null ? null : provider.getProvider();
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")
                && sender.hasPermission("nymbusrtp.admin")) {
            plugin.reloadConfig();
            sender.sendMessage("NymbusRTP: config.yml перезагружен.");
            return true;
        }
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Только для игроков.");
            return true;
        }
        if (args.length == 0) {
            plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(),
                    "dm open rtp_menu " + p.getName());
            return true;
        }
        String mode = args[0].toLowerCase(Locale.ROOT);
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("rtp." + mode);
        if (args.length != 1 || section == null) {
            say(p, "&7Используйте &f/rtp near&7, &fmedium &7или &ffar");
            return true;
        }
        teleport(p, mode, section);
        return true;
    }

    private void teleport(Player p, String mode, ConfigurationSection section) {
        p.closeInventory();
        if (pending.containsKey(p.getUniqueId())) {
            say(p, "&eТелепорт уже выполняется.");
            return;
        }
        long left = cooldowns.getOrDefault(p.getUniqueId() + mode, 0L) - System.currentTimeMillis();
        if (left > 0) {
            say(p, "&cПодождите ещё &f" + (left + 999) / 1000 + " сек.");
            return;
        }
        Command rtp = betterRtp();
        if (rtp == null) {
            say(p, "&cRTP временно недоступен.");
            plugin.getLogger().severe("Команда BetterRTP не найдена.");
            return;
        }

        double price = Math.max(0, section.getDouble("price"));
        if (price > 0) {
            Economy economy = economy();
            if (economy == null) {
                say(p, "&cЭкономика недоступна.");
                return;
            }
            if (!economy.has(p, price)) {
                say(p, "&cНе хватает денег. Нужно &f" + economy.format(price));
                return;
            }
            if (!economy.withdrawPlayer(p, price).transactionSuccess()) {
                say(p, "&cОшибка оплаты, деньги не списаны.");
                return;
            }
        }

        BukkitTask timeout = plugin.getServer().getScheduler().runTaskLater(plugin,
                () -> fail(p.getUniqueId()), 20L * 40);
        pending.put(p.getUniqueId(), new Pending(p, mode, price, timeout));
        say(p, "&7Ищем безопасное место...");

        // Права BetterRTP выдаются только на время запуска команды.
        PermissionAttachment attachment = p.addAttachment(plugin);
        try {
            BYPASS.forEach(node -> attachment.setPermission(node, true));
            String location = section.getString("location", "nymbus_" + mode);
            rtp.execute(p, "rtp", new String[]{"location", location});
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Ошибка BetterRTP: " + e.getMessage());
            fail(p.getUniqueId());
        } finally {
            p.removeAttachment(attachment);
        }
    }

    private Command betterRtp() {
        for (Command command : plugin.getServer().getCommandMap().getKnownCommands().values()) {
            if (fromBetterRtp(command) && (command.getName().equalsIgnoreCase("rtp")
                    || command.getName().equalsIgnoreCase("betterrtp"))) {
                return command;
            }
        }
        return null;
    }

    private boolean fromBetterRtp(Command command) {
        return command instanceof PluginIdentifiableCommand owned
                && owned.getPlugin().getName().equalsIgnoreCase("BetterRTP");
    }

    /** /rtp и команды BetterRTP ведут сюда, иначе оплату можно обойти. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommandLine(PlayerCommandPreprocessEvent e) {
        String[] parts = e.getMessage().substring(1).split(" ", 2);
        String label = parts[0].toLowerCase(Locale.ROOT);
        Command typed = plugin.getServer().getCommandMap().getCommand(label);
        boolean better = typed != null && fromBetterRtp(typed);
        if (!label.equals("rtp") && !better) return;
        if (better && !label.equals("rtp") && e.getPlayer().hasPermission("nymbusrtp.admin")) return;
        e.setMessage("/nymbusrtp:rtp" + (parts.length > 1 ? " " + parts[1] : ""));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        PlayerTeleportEvent.TeleportCause cause = e.getCause();
        if (cause != PlayerTeleportEvent.TeleportCause.PLUGIN
                && cause != PlayerTeleportEvent.TeleportCause.COMMAND
                && cause != PlayerTeleportEvent.TeleportCause.UNKNOWN) {
            return;
        }
        // Мелкие поправки позиции другими плагинами не считаются.
        if (e.getFrom().getWorld().equals(e.getTo().getWorld())
                && e.getFrom().distanceSquared(e.getTo()) < 256) {
            return;
        }
        Pending done = pending.remove(e.getPlayer().getUniqueId());
        if (done == null) return;
        done.timeout().cancel();
        long seconds = plugin.getConfig().getLong("rtp." + done.mode() + ".cooldown");
        cooldowns.put(e.getPlayer().getUniqueId() + done.mode(),
                System.currentTimeMillis() + seconds * 1000);
    }

    private void fail(UUID id) {
        Pending failed = pending.remove(id);
        if (failed == null) return;
        failed.timeout().cancel();
        Economy economy = economy();
        if (failed.price() > 0 && (economy == null
                || !economy.depositPlayer(failed.player(), failed.price()).transactionSuccess())) {
            plugin.getLogger().severe("Не возвращены " + failed.price() + " игроку " + failed.player().getName());
        } else if (failed.player().isOnline()) {
            say(failed.player(), "&cТелепорт не удался" + (failed.price() > 0 ? ", деньги возвращены." : "."));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        fail(e.getPlayer().getUniqueId());
    }

    void refundAll() {
        new ArrayList<>(pending.keySet()).forEach(this::fail);
    }
}
