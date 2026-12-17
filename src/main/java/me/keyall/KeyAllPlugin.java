
package me.keyall;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public class KeyAllPlugin extends JavaPlugin implements TabExecutor {

    private FileConfiguration messages;
    private ScheduledTask autoTask;

    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile long nextAutoRunAt;
    private long autoIntervalMillis = 60 * 60 * 1000L;

    private KeyAllExpansion expansion;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        if (!new File(getDataFolder(), "messages.yml").exists()) {
            saveResource("messages.yml", false);
        }

        loadMessages();

        if (getCommand("keyall") != null) {
            getCommand("keyall").setExecutor(this);
            getCommand("keyall").setTabCompleter(this);
        }

        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            expansion = new KeyAllExpansion();
            expansion.register();
            getLogger().info("PlaceholderAPI destegi aktif.");
        } else {
            getLogger().warning("PlaceholderAPI bulunamadi! Sayaç placeholder'i kullanilamaz.");
        }

        setupAuto();

        getLogger().info("KeyAll aktif (Folia destekli).");
    }

    @Override
    public void onDisable() {
        if (autoTask != null) {
            autoTask.cancel();
        }

        if (expansion != null) {
            expansion.unregister();
        }
    }

    // -------------------------------------------------- yukleme

    private void loadMessages() {
        messages = YamlConfiguration.loadConfiguration(
                new File(getDataFolder(), "messages.yml")
        );
    }

    private void reloadAll() {
        reloadConfig();
        loadMessages();
        setupAuto();
    }

    private void setupAuto() {
        if (autoTask != null) {
            autoTask.cancel();
            autoTask = null;
        }

        if (!getConfig().getBoolean("settings.auto.enabled", false)) {
            nextAutoRunAt = 0L;
            return;
        }

        long minutes = Math.max(
                1,
                getConfig().getLong("settings.auto.interval-minutes", 60)
        );

        autoIntervalMillis = minutes * 60L * 1000L;
        nextAutoRunAt = System.currentTimeMillis() + autoIntervalMillis;

        autoTask = Bukkit.getGlobalRegionScheduler().runAtFixedRate(
                this,
                task -> checkAuto(),
                20L,
                20L
        );

        getLogger().info(
                "Otomatik KeyAll aktif: her " + minutes + " dakikada."
        );
    }

    private void checkAuto() {
        if (nextAutoRunAt <= 0L) return;

        if (System.currentTimeMillis() < nextAutoRunAt) return;

        if (running.get()) return;

        String profile = getConfig().getString(
                "settings.auto.profile",
                "siradan"
        );

        giveAll(profile, msg("auto-sender"), true);
    }

    // -------------------------------------------------- mesaj

    private String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s == null ? "" : s);
    }

    private String msg(String path, String... pairs) {
        String s = messages.getString(
                path,
                "&cMesaj bulunamadi: " + path
        );

        for (int i = 0; i + 1 < pairs.length; i += 2) {
            s = s.replace(pairs[i], pairs[i + 1]);
        }

        return color(s);
    }

    private void send(CommandSender to, String path, String... pairs) {
        to.sendMessage(
                color(messages.getString("prefix", "")) + msg(path, pairs)
        );
    }

    // -------------------------------------------------- dagitim

    private void giveAll(String profileName, String senderName) {
        giveAll(profileName, senderName, false);
    }

    private void giveAll(
            String profileName,
            String senderName,
            boolean automatic
    ) {
        ConfigurationSection profile =
                getConfig().getConfigurationSection("profiles." + profileName);

        if (profile == null) {
            getLogger().warning("Profil bulunamadi: " + profileName);

            if (automatic) {
                nextAutoRunAt = System.currentTimeMillis() + autoIntervalMillis;
            }

            return;
        }

        if (!running.compareAndSet(false, true)) return;

        List<Player> targets = new ArrayList<>();

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.hasPermission("keyall.exempt")) {
                targets.add(p);
            }
        }

        if (targets.isEmpty()) {
            running.set(false);

            if (automatic) {
                nextAutoRunAt = System.currentTimeMillis() + autoIntervalMillis;
            }

            return;
        }

        final String display = color(
                profile.getString("display-name", profileName)
        );

        final List<String> commands = profile.getStringList("commands");

        final int gap = Math.max(
                1,
                getConfig().getInt("settings.ticks-between-players", 2)
        );

        final ConsoleCommandSender console = Bukkit.getConsoleSender();

        Bukkit.broadcastMessage(
                color(messages.getString("prefix", ""))
                        + msg(
                        "broadcast-start",
                        "%sender%", senderName,
                        "%key%", display,
                        "%count%", String.valueOf(targets.size())
                )
        );

        for (int i = 0; i < targets.size(); i++) {
            final Player player = targets.get(i);
            final boolean last = i == targets.size() - 1;

            long delay = 1L + (long) i * gap;

            Bukkit.getGlobalRegionScheduler().runDelayed(
                    this,
                    task -> {
                        if (player.isOnline()) {
                            for (String cmd : commands) {
                                String run = cmd
                                        .replace("%player%", player.getName())
                                        .replace("%profile%", profileName);

                                Bukkit.dispatchCommand(console, run);
                            }

                            player.getScheduler().run(
                                    this,
                                    t -> notifyPlayer(player, profile, display),
                                    null
                            );
                        }

                        if (last) {
                            running.set(false);

                            Bukkit.broadcastMessage(
                                    color(messages.getString("prefix", ""))
                                            + msg("broadcast-finish", "%key%", display)
                            );

                            if (automatic) {
                                nextAutoRunAt =
                                        System.currentTimeMillis() + autoIntervalMillis;

                                getLogger().info(
                                        "Otomatik KeyAll tamamlandi. Sonraki dagitim "
                                                + "bir saat sonra."
                                );
                            }
                        }
                    },
                    delay
            );
        }
    }

    private void notifyPlayer(
            Player player,
            ConfigurationSection profile,
            String display
    ) {
        player.sendMessage(
                color(messages.getString("prefix", ""))
                        + msg("player-received", "%key%", display)
        );

        String soundName = profile.getString("sound", "");

        if (!soundName.isEmpty()) {
            try {
                Sound sound = Sound.valueOf(
                        soundName.toUpperCase(Locale.ROOT)
                );

                player.playSound(
                        player.getLocation(),
                        sound,
                        (float) profile.getDouble("sound-volume", 1.0),
                        (float) profile.getDouble("sound-pitch", 1.0)
                );

            } catch (IllegalArgumentException ignored) {
                getLogger().warning("Gecersiz ses: " + soundName);
            }
        }

        if (profile.getBoolean("title.enabled", false)) {
            String title = color(
                    profile.getString("title.title", "")
            );

            String sub = color(
                    profile.getString("title.subtitle", "")
                            .replace("%key%", display)
            );

            player.sendTitle(title, sub, 10, 40, 10);
        }
    }

    // -------------------------------------------------- placeholder

    private String getRemainingTime() {
        if (nextAutoRunAt <= 0L) {
            return "00:00:00";
        }

        long remaining = Math.max(
                0L,
                nextAutoRunAt - System.currentTimeMillis()
        );

        long seconds = remaining / 1000L;

        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long secs = seconds % 60L;

        return String.format(
                Locale.ROOT,
                "%02d:%02d:%02d",
                hours,
                minutes,
                secs
        );
    }

    private class KeyAllExpansion extends PlaceholderExpansion {

        @Override
        public String getIdentifier() {
            return "keyall";
        }

        @Override
        public String getAuthor() {
            return "KeyAll";
        }

        @Override
        public String getVersion() {
            return getPlugin().getDescription().getVersion();
        }

        @Override
        public boolean persist() {
            return true;
        }

        @Override
        public String onRequest(OfflinePlayer player, String params) {
            if (params.equalsIgnoreCase("time")) {
                return getRemainingTime();
            }

            return null;
        }
    }

    // -------------------------------------------------- komut

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {
        if (args.length == 0) {
            send(sender, "usage");
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);

        if (sub.equals("reload")) {
            if (!sender.hasPermission("keyall.reload")) {
                send(sender, "no-permission");
                return true;
            }

            reloadAll();
            send(sender, "reloaded");
            return true;
        }

        if (!sender.hasPermission("keyall.use")) {
            send(sender, "no-permission");
            return true;
        }

        if (sub.equals("list")) {
            ConfigurationSection profiles =
                    getConfig().getConfigurationSection("profiles");

            send(sender, "list-header");

            if (profiles != null) {
                for (String key : profiles.getKeys(false)) {
                    String display = profiles.getString(
                            key + ".display-name",
                            key
                    );

                    sender.sendMessage(
                            msg(
                                    "list-entry",
                                    "%profile%", key,
                                    "%display%", color(display)
                            )
                    );
                }
            }

            return true;
        }

        String profileName = args[0];

        if (!getConfig().isConfigurationSection(
                "profiles." + profileName
        )) {
            send(sender, "unknown-profile", "%profile%", profileName);
            return true;
        }

        if (Bukkit.getOnlinePlayers().isEmpty()) {
            send(sender, "no-players");
            return true;
        }

        if (running.get()) {
            send(sender, "already-running");
            return true;
        }

        giveAll(profileName, sender.getName());
        return true;
    }

    @Override
    public List<String> onTabComplete(
            CommandSender sender,
            Command command,
            String alias,
            String[] args
    ) {
        List<String> out = new ArrayList<>();

        if (args.length != 1) return out;

        List<String> options = new ArrayList<>();
        options.add("list");

        if (sender.hasPermission("keyall.reload")) {
            options.add("reload");
        }

        ConfigurationSection profiles =
                getConfig().getConfigurationSection("profiles");

        if (profiles != null) {
            options.addAll(profiles.getKeys(false));
        }

        String typed = args[0].toLowerCase(Locale.ROOT);

        for (String o : options) {
            if (o.toLowerCase(Locale.ROOT).startsWith(typed)) {
                out.add(o);
            }
        }

        return out;
    }
}
