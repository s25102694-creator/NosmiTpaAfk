package ru.nosmiworld.nosmitpaafk;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NosmiTpaAfk extends JavaPlugin implements CommandExecutor, Listener {

    private static class TpaRequest {
        final UUID senderId;
        final UUID targetId;
        final long expiresAt;

        TpaRequest(UUID senderId, UUID targetId) {
            this.senderId = senderId;
            this.targetId = targetId;
            this.expiresAt = System.currentTimeMillis() + 60_000L;
        }
    }

    // Ключ: UUID получателя запроса -> входящий запрос
    private final Map<UUID, TpaRequest> incomingRequests = new HashMap<>();

    // Точки выделения АФК-бассейна для админов
    private final Map<UUID, Location> pos1Map = new HashMap<>();
    private final Map<UUID, Location> pos2Map = new HashMap<>();

    private Location poolMin;
    private Location poolMax;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!getConfig().contains("give-command")) {
            getConfig().set("give-command", "nosmiki give %player% %amount%");
            saveConfig();
        }
        loadPoolRegion();

        for (String cmd : new String[]{"tpa", "tpaccept", "tpdeny", "tpacancel", "afkpool"}) {
            if (getCommand(cmd) != null) {
                getCommand(cmd).setExecutor(this);
            }
        }
        Bukkit.getPluginManager().registerEvents(this, this);
        startAfkPoolTask();
    }

    // Перехват команд поверх Essentials
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent e) {
        String msg = e.getMessage().trim();
        String[] parts = msg.split("\\s+");
        if (parts.length == 0) return;

        String raw = parts[0].toLowerCase();
        if (raw.contains(":")) {
            raw = raw.substring(raw.indexOf(':') + 1);
        }

        String[] args = new String[Math.max(0, parts.length - 1)];
        if (parts.length > 1) {
            System.arraycopy(parts, 1, args, 0, parts.length - 1);
        }

        switch (raw) {
            case "/tpa", "/etpa" -> {
                e.setCancelled(true);
                handleTpa(e.getPlayer(), args);
            }
            case "/tpaccept", "/etpaccept", "/tpyes", "/etpyes" -> {
                e.setCancelled(true);
                handleTpAccept(e.getPlayer());
            }
            case "/tpdeny", "/etpdeny", "/tpno", "/etpno" -> {
                e.setCancelled(true);
                handleTpDeny(e.getPlayer());
            }
            case "/tpacancel", "/etpacancel" -> {
                e.setCancelled(true);
                handleTpaCancel(e.getPlayer());
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Команда доступна только игрокам!");
            return true;
        }
        switch (cmd.getName().toLowerCase()) {
            case "tpa" -> handleTpa(p, args);
            case "tpaccept" -> handleTpAccept(p);
            case "tpdeny" -> handleTpDeny(p);
            case "tpacancel" -> handleTpaCancel(p);
            case "afkpool" -> handleAfkPoolCmd(p, args);
        }
        return true;
    }
    private void handleTpa(Player sender, String[] args) {
        if (!sender.hasPermission("nosmitpa.use")) {
            sender.sendMessage(color("&#FF3333✖ &cУ вас нет прав на телепортацию!"));
            return;
        }
        if (args.length < 1) {
            sender.sendMessage(color("&#FF6A00&l[TPA] &fИспользование: &#FFD700/tpa <ник игрока>"));
            return;
        }

        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null || !target.isOnline()) {
            sender.sendMessage(color("&#FF3333✖ &cИгрок &#FFD700" + args[0] + " &cне найден в сети!"));
            return;
        }
        if (target.equals(sender)) {
            sender.sendMessage(color("&#FF3333✖ &cНельзя отправить запрос самому себе!"));
            return;
        }

        incomingRequests.put(target.getUniqueId(), new TpaRequest(sender.getUniqueId(), target.getUniqueId()));

        sender.sendMessage(color("&#FF6A00&l[TPA] &fЗапрос на телепортацию отправлен игроку &#FFD700" + target.getName() + "&f! &7(60 сек.)"));
        sender.playSound(sender.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);

        // Красивое сообщение с кликабельными кнопками как на FunTime
        target.sendMessage(Component.empty());
        target.sendMessage(Component.text("╔════════════════════════════════════╗", NamedTextColor.GOLD));
        target.sendMessage(Component.text("  Игрок ", NamedTextColor.WHITE)
                .append(Component.text(sender.getName(), NamedTextColor.YELLOW, TextDecoration.BOLD))
                .append(Component.text(" хочет телепортироваться к вам!", NamedTextColor.WHITE)));

        Component acceptBtn = Component.text("  [✔ ПРИНЯТЬ]", NamedTextColor.GREEN, TextDecoration.BOLD)
                .clickEvent(ClickEvent.runCommand("/tpaccept"))
                .hoverEvent(HoverEvent.showText(Component.text("Нажмите, чтобы принять телепортацию", NamedTextColor.GREEN)));

        Component denyBtn = Component.text("    [✖ ОТКЛОНИТЬ]", NamedTextColor.RED, TextDecoration.BOLD)
                .clickEvent(ClickEvent.runCommand("/tpdeny"))
                .hoverEvent(HoverEvent.showText(Component.text("Нажмите, чтобы отклонить запрос", NamedTextColor.RED)));

        target.sendMessage(acceptBtn.append(denyBtn));
        target.sendMessage(Component.text("╚════════════════════════════════════╝", NamedTextColor.GOLD));
        target.sendMessage(Component.empty());
        target.playSound(target.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.4f);
    }

    private void handleTpAccept(Player target) {
        TpaRequest req = incomingRequests.remove(target.getUniqueId());
        if (req == null || System.currentTimeMillis() > req.expiresAt) {
            target.sendMessage(color("&#FF3333✖ &cУ вас нет активных запросов на телепортацию!"));
            return;
        }

        Player sender = Bukkit.getPlayer(req.senderId);
        if (sender == null || !sender.isOnline()) {
            target.sendMessage(color("&#FF3333✖ &cИгрок уже вышел с сервера!"));
            return;
        }

        sender.teleport(target.getLocation());
        sender.sendMessage(color("&#55FF55✔ &fВы телепортированы к игроку &#FFD700" + target.getName() + "&f!"));
        target.sendMessage(color("&#55FF55✔ &fВы приняли запрос от &#FFD700" + sender.getName() + "&f!"));
        sender.playSound(sender.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 1.0f);
        target.playSound(target.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.3f);
    }

    private void handleTpDeny(Player target) {
        TpaRequest req = incomingRequests.remove(target.getUniqueId());
        if (req == null || System.currentTimeMillis() > req.expiresAt) {
            target.sendMessage(color("&#FF3333✖ &cУ вас нет активных запросов на телепортацию!"));
            return;
        }

        Player sender = Bukkit.getPlayer(req.senderId);
        if (sender != null && sender.isOnline()) {
            sender.sendMessage(color("&#FF3333✖ &fИгрок &#FFD700" + target.getName() + " &cотклонил ваш запрос на телепортацию."));
            sender.playSound(sender.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1.0f);
        }
        target.sendMessage(color("&#FF6A00&l[TPA] &cВы отклонили запрос на телепортацию."));
    }

    private void handleTpaCancel(Player sender) {
        UUID foundTarget = null;
        for (Map.Entry<UUID, TpaRequest> entry : incomingRequests.entrySet()) {
            if (entry.getValue().senderId.equals(sender.getUniqueId())) {
                foundTarget = entry.getKey();
                break;
            }
        }
        if (foundTarget == null) {
            sender.sendMessage(color("&#FF3333✖ &cУ вас нет отправленных запросов!"));
            return;
        }
        incomingRequests.remove(foundTarget);
        sender.sendMessage(color("&#FF6A00&l[TPA] &fВы отменили запрос на телепортацию."));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        incomingRequests.remove(id);
        incomingRequests.entrySet().removeIf(entry -> entry.getValue().senderId.equals(id));
    }

    // --- АФК-БАССЕЙН ---
    private void handleAfkPoolCmd(Player p, String[] args) {
        if (!p.hasPermission("nosmiafk.admin")) {
            p.sendMessage(color("&#FF3333✖ &cУ вас нет прав!"));
            return;
        }
        if (args.length == 0) {
            p.sendMessage(color("&#FF6A00&l[АФК-Бассейн] &fКоманды настройки:"));
            p.sendMessage(color("&e/afkpool pos1 &7— первая точка зоны"));
            p.sendMessage(color("&e/afkpool pos2 &7— вторая точка зоны"));
            p.sendMessage(color("&e/afkpool save &7— сохранить зону бассейна"));
            return;
        }

        switch (args[0].toLowerCase()) {
            case "pos1" -> {
                pos1Map.put(p.getUniqueId(), p.getLocation().getBlock().getLocation());
                p.sendMessage(color("&#55FF55✔ &fПервая точка АФК-бассейна установлена!"));
            }
            case "pos2" -> {
                pos2Map.put(p.getUniqueId(), p.getLocation().getBlock().getLocation());
                p.sendMessage(color("&#55FF55✔ &fВторая точка АФК-бассейна установлена!"));
            }
            case "save" -> {
                Location l1 = pos1Map.get(p.getUniqueId());
                Location l2 = pos2Map.get(p.getUniqueId());
                if (l1 == null || l2 == null || !l1.getWorld().equals(l2.getWorld())) {
                    p.sendMessage(color("&#FF3333✖ &cСначала выделите обе точки (/afkpool pos1 и pos2) в одном мире!"));
                    return;
                }
                getConfig().set("pool.world", l1.getWorld().getName());
                getConfig().set("pool.x1", Math.min(l1.getBlockX(), l2.getBlockX()));
                getConfig().set("pool.y1", Math.min(l1.getBlockY(), l2.getBlockY()));
                getConfig().set("pool.z1", Math.min(l1.getBlockZ(), l2.getBlockZ()));
                getConfig().set("pool.x2", Math.max(l1.getBlockX(), l2.getBlockX()));
                getConfig().set("pool.y2", Math.max(l1.getBlockY(), l2.getBlockY()));
                getConfig().set("pool.z2", Math.max(l1.getBlockZ(), l2.getBlockZ()));
                saveConfig();
                loadPoolRegion();
                p.sendMessage(color("&#55FF55✔ &fЗона АФК-бассейна успешно сохранена! Награда: &#FFD70020-100 ✪ &fраз в 5 сек."));
            }
        }
    }

    private void loadPoolRegion() {
        String wName = getConfig().getString("pool.world");
        if (wName == null) return;
        World w = Bukkit.getWorld(wName);
        if (w == null) return;
        poolMin = new Location(w, getConfig().getInt("pool.x1"), getConfig().getInt("pool.y1"), getConfig().getInt("pool.z1"));
        poolMax = new Location(w, getConfig().getInt("pool.x2"), getConfig().getInt("pool.y2"), getConfig().getInt("pool.z2"));
    }

    private boolean isInsidePool(Location loc) {
        if (poolMin == null || poolMax == null || loc.getWorld() == null) return false;
        if (!loc.getWorld().equals(poolMin.getWorld())) return false;
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();
        return x >= poolMin.getBlockX() && x <= poolMax.getBlockX()
                && y >= poolMin.getBlockY() && y <= poolMax.getBlockY()
                && z >= poolMin.getBlockZ() && z <= poolMax.getBlockZ();
    }

    private void startAfkPoolTask() {
        new BukkitRunnable() {
            @Override
            public void run() {
                if (poolMin == null || poolMax == null) return;
                String cmdTemplate = getConfig().getString("give-command", "nosmiki give %player% %amount%");

                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getGameMode() != GameMode.SURVIVAL) continue;
                    if (!isInsidePool(p.getLocation())) continue;

                    int amount = ThreadLocalRandom.current().nextInt(20, 101);
                    String cmd = cmdTemplate
                            .replace("%player%", p.getName())
                            .replace("%amount%", String.valueOf(amount));

                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                    p.sendActionBar(color("&#FFD700+ " + amount + " ✪ &7(Награда за АФК-бассейн)"));
                    p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.4f, 1.6f);
                    p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, p.getLocation().add(0, 1.2, 0), 6, 0.4, 0.4, 0.4, 0);
                }
            }
        }.runTaskTimer(this, 100L, 100L); // 100 тиков = 5 секунд
    }
        Matcher matcher = HEX_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String hex = matcher.group(1);
            StringBuilder rep = new StringBuilder("§x");
            for (char c : hex.toCharArray()) {
                rep.append('§').append(c);
            }
            matcher.appendReplacement(sb, rep.toString());
        }
        matcher.appendTail(sb);
        return ChatColor.translateAlternateColorCodes('&', sb.toString());
    }
}

    private static final Pattern HEX_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");

    public static String color(String text) {
