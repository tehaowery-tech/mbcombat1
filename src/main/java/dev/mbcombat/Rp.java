package dev.mbcombat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.File;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Рольові команди: /me /do /try /w /s /b /roll /report /f /fb /rp. */
public final class Rp implements CommandExecutor, Listener {
    private static final String[][] HINTS = {
            {"me", "Дія від першої особи: /me <дія>"},
            {"do", "Опис обставин / відповідь на дію: /do <текст>"},
            {"try", "Спроба дії з шансом успіху: /try <дія>"},
            {"w", "Пошепки, чути лише поруч: /w <текст>"},
            {"b", "Позаігровий (OOC) локальний чат: /b <текст>"},
            {"s", "Крик, чути далеко: /s <текст>"},
            {"roll", "Кидок кубика: /roll [макс] або /roll 2d6"},
            {"report", "Повідомлення адміністрації: /report <текст>"},
            {"f", "Чат своєї команди: /f <текст>"},
            {"fb", "Позаігровий чат команди: /fb <текст>"},
    };

    private final MbCombat plugin;
    private final War war;
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public Rp(MbCombat plugin, War war) {
        this.plugin = plugin;
        this.war = war;
        loadReports();
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    private double range(String key, double def) {
        return cfg().getDouble("rp.range." + key, def);
    }

    /** Клікабельний рядок підказок: клік вставляє команду в поле чату. */
    public Component hintLine() {
        Component c = Component.text("RP: ", NamedTextColor.GOLD, TextDecoration.BOLD);
        for (String[] h : HINTS) {
            c = c.append(Component.text("/" + h[0], NamedTextColor.AQUA)
                    .clickEvent(ClickEvent.suggestCommand("/" + h[0] + " "))
                    .hoverEvent(HoverEvent.showText(Component.text(h[1], NamedTextColor.YELLOW))))
                    .append(Component.text("  ", NamedTextColor.DARK_GRAY));
        }
        return c;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (p.hasPermission("mbcombat.admin") && openCount() > 0) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) p.sendMessage(Component.text("Відкритих репортів: " + openCount() + " (/reports)", NamedTextColor.GOLD));
            }, 60L);
        }
        if (!cfg().getBoolean("rp.hint-on-join", true)) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) p.sendMessage(hintLine());
        }, 40L);
    }

    private void local(Player from, double radius, Component msg) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (radius < 0 || (p.getWorld() == from.getWorld() && p.getLocation().distance(from.getLocation()) <= radius)) {
                p.sendMessage(msg);
            }
        }
    }

    // ===== журнал репортів =====
    private static final class Report {
        int id;
        String time, name, world, text;
        double x, y, z;
        boolean open = true;
    }

    private final List<Report> reports = new ArrayList<>();
    private int nextId = 1;
    private File reportFile;

    private void loadReports() {
        reportFile = new File(plugin.getDataFolder(), "reports.yml");
        reports.clear();
        if (!reportFile.exists()) return;
        var y = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(reportFile);
        var sec = y.getConfigurationSection("reports");
        if (sec == null) return;
        for (String k : sec.getKeys(false)) {
            var c = sec.getConfigurationSection(k);
            if (c == null) continue;
            Report r = new Report();
            r.id = Integer.parseInt(k);
            r.time = c.getString("time", "");
            r.name = c.getString("name", "?");
            r.world = c.getString("world", "");
            r.x = c.getDouble("x");
            r.y = c.getDouble("y");
            r.z = c.getDouble("z");
            r.text = c.getString("text", "");
            r.open = c.getBoolean("open", true);
            reports.add(r);
            nextId = Math.max(nextId, r.id + 1);
        }
    }

    private void saveReports() {
        var y = new org.bukkit.configuration.file.YamlConfiguration();
        for (Report r : reports) {
            String b = "reports." + r.id + ".";
            y.set(b + "time", r.time);
            y.set(b + "name", r.name);
            y.set(b + "world", r.world);
            y.set(b + "x", r.x);
            y.set(b + "y", r.y);
            y.set(b + "z", r.z);
            y.set(b + "text", r.text);
            y.set(b + "open", r.open);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(reportFile);
        } catch (java.io.IOException ex) {
            plugin.getLogger().warning("Не вдалося зберегти reports.yml: " + ex.getMessage());
        }
    }

    private int openCount() {
        int n = 0;
        for (Report r : reports) if (r.open) n++;
        return n;
    }

    private void addReport(Player p, String text) {
        Report r = new Report();
        r.id = nextId++;
        r.time = LocalDateTime.now().format(TS);
        r.name = p.getName();
        var l = p.getLocation();
        r.world = l.getWorld().getName();
        r.x = l.getX();
        r.y = l.getY();
        r.z = l.getZ();
        r.text = text;
        reports.add(r);
        saveReports();
        Component c = Component.text("[Репорт #" + r.id + "] " + r.name + ": " + text, NamedTextColor.GOLD)
                .clickEvent(ClickEvent.runCommand("/reports tp " + r.id))
                .hoverEvent(HoverEvent.showText(Component.text("Клік: телепорт до місця репорту", NamedTextColor.YELLOW)));
        int n = 0;
        for (Player a : Bukkit.getOnlinePlayers()) {
            if (a.hasPermission("mbcombat.admin")) {
                a.sendMessage(c);
                n++;
            }
        }
        p.sendMessage(Component.text("Репорт #" + r.id + " записано" + (n > 0 ? " і надіслано адміністрації." : ". Адміністраторів онлайн немає, вони побачать його пізніше."), NamedTextColor.GREEN));
    }

    /** /reports [list|tp <id>|close <id>|open] - журнал репортів для адмінів. */
    private boolean reportsCmd(CommandSender sender, String[] args) {
        if (!sender.hasPermission("mbcombat.admin")) {
            sender.sendMessage(Component.text("Немає прав.", NamedTextColor.RED));
            return true;
        }
        String sub = args.length > 0 ? args[0].toLowerCase() : "list";
        if (sub.equals("tp") || sub.equals("close") || sub.equals("reopen")) {
            Report r = null;
            try {
                int id = Integer.parseInt(args[1]);
                for (Report x : reports) if (x.id == id) r = x;
            } catch (Exception ex) {
                // нижче
            }
            if (r == null) {
                sender.sendMessage(Component.text("Репорт не знайдено. Використання: /reports " + sub + " <номер>", NamedTextColor.RED));
                return true;
            }
            if (sub.equals("tp")) {
                if (!(sender instanceof Player a)) {
                    sender.sendMessage("Тільки для гравців.");
                    return true;
                }
                var w = Bukkit.getWorld(r.world);
                if (w == null) {
                    sender.sendMessage(Component.text("Світ " + r.world + " не завантажений.", NamedTextColor.RED));
                    return true;
                }
                a.teleport(new org.bukkit.Location(w, r.x, r.y, r.z));
                sender.sendMessage(Component.text("Телепорт до репорту #" + r.id + ".", NamedTextColor.GREEN));
            } else {
                r.open = sub.equals("reopen");
                saveReports();
                sender.sendMessage(Component.text("Репорт #" + r.id + (r.open ? " відкрито знову." : " закрито."), NamedTextColor.GREEN));
            }
            return true;
        }
        boolean all = sub.equals("all");
        int shown = 0;
        for (int i = reports.size() - 1; i >= 0 && shown < 15; i--) {
            Report r = reports.get(i);
            if (!all && !r.open) continue;
            shown++;
            Component c = Component.text("#" + r.id + " " + r.time + " " + r.name + ": " + r.text,
                    r.open ? NamedTextColor.GOLD : NamedTextColor.DARK_GRAY)
                    .clickEvent(ClickEvent.runCommand("/reports tp " + r.id))
                    .hoverEvent(HoverEvent.showText(Component.text("Клік: телепорт. Закрити: /reports close " + r.id, NamedTextColor.YELLOW)));
            sender.sendMessage(c);
        }
        if (shown == 0) sender.sendMessage(Component.text("Відкритих репортів немає. (/reports all показує і закриті)", NamedTextColor.GRAY));
        return true;
    }

    private static String join(String[] a) {
        return String.join(" ", a).trim();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String name = cmd.getName().toLowerCase();
        if (name.equals("reports")) return reportsCmd(sender, args);
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Тільки для гравців.");
            return true;
        }
        if (!cfg().getBoolean("rp.enabled", true)) {
            p.sendMessage(Component.text("RP-команди вимкнені.", NamedTextColor.RED));
            return true;
        }
        if (name.equals("rp")) {
            p.sendMessage(hintLine());
            return true;
        }
        String text = join(args);
        if (name.equals("roll")) return roll(p, args);
        if (text.isEmpty()) {
            String usage = "";
            for (String[] h : HINTS) if (h[0].equals(name)) usage = h[1];
            p.sendMessage(Component.text(usage, NamedTextColor.RED));
            return true;
        }
        String who = p.getName();
        switch (name) {
            case "me" -> local(p, range("me", 30), Component.text("* " + who + " " + text, NamedTextColor.LIGHT_PURPLE));
            case "do" -> local(p, range("do", 30), Component.text("* " + text + " (" + who + ")", NamedTextColor.GREEN));
            case "try" -> {
                boolean ok = ThreadLocalRandom.current().nextDouble() < cfg().getDouble("rp.try-chance", 0.5);
                local(p, range("try", 30), Component.text("* " + who + " " + text + " ", NamedTextColor.LIGHT_PURPLE)
                        .append(ok ? Component.text("[Вдало]", NamedTextColor.GREEN) : Component.text("[Невдало]", NamedTextColor.RED)));
            }
            case "w" -> local(p, range("whisper", 3), Component.text(who + " шепоче: " + text, NamedTextColor.GRAY, TextDecoration.ITALIC));
            case "s" -> local(p, range("shout", 60), Component.text(who + " кричить: " + text.toUpperCase(), NamedTextColor.RED));
            case "b" -> local(p, range("ooc", 20), Component.text("(( " + who + ": " + text + " ))", NamedTextColor.GRAY));
            case "report" -> addReport(p, text);
            case "f", "fb" -> {
                List<Player> mates = war.teammates(p);
                if (mates == null) {
                    p.sendMessage(Component.text("Ви не в команді.", NamedTextColor.RED));
                    return true;
                }
                Component c = name.equals("f")
                        ? Component.text("[Команда] " + who + ": " + text, NamedTextColor.AQUA)
                        : Component.text("[Команда OOC] (( " + who + ": " + text + " ))", NamedTextColor.DARK_AQUA);
                for (Player m : mates) m.sendMessage(c);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean roll(Player p, String[] args) {
        int dice = 1, sides = 100;
        try {
            if (args.length > 0) {
                String a = args[0].toLowerCase();
                if (a.contains("d")) {
                    String[] s = a.split("d", 2);
                    dice = s[0].isEmpty() ? 1 : Integer.parseInt(s[0]);
                    sides = Integer.parseInt(s[1]);
                } else sides = Integer.parseInt(a);
            }
        } catch (NumberFormatException ex) {
            p.sendMessage(Component.text("Приклад: /roll, /roll 20, /roll 2d6", NamedTextColor.RED));
            return true;
        }
        if (dice < 1 || dice > 20 || sides < 2 || sides > 1000) {
            p.sendMessage(Component.text("Дозволено 1–20 кубиків та 2–1000 граней.", NamedTextColor.RED));
            return true;
        }
        int sum = 0;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < dice; i++) {
            int r = ThreadLocalRandom.current().nextInt(1, sides + 1);
            sum += r;
            if (i > 0) sb.append('+');
            sb.append(r);
        }
        String res = dice == 1 ? String.valueOf(sum) : sb + " = " + sum;
        local(p, range("roll", 30), Component.text("* " + p.getName() + " кидає " + dice + "d" + sides + ": ", NamedTextColor.LIGHT_PURPLE)
                .append(Component.text(res, NamedTextColor.GOLD, TextDecoration.BOLD)));
        return true;
    }
}
