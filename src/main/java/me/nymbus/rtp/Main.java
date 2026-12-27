package me.nymbus.rtp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class Main extends JavaPlugin {

    private RtpManager rtp;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        rtp = new RtpManager(this);
        getServer().getPluginManager().registerEvents(rtp, this);
        PluginCommand command = getCommand("rtp");
        if (command != null) command.setExecutor(rtp);
    }

    @Override
    public void onDisable() {
        if (rtp != null) rtp.refundAll();
    }

    static Component color(String text) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(text);
    }
}
