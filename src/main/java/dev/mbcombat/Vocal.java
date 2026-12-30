package dev.mbcombat;

import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Тихі голосові звуки гравців: дихання, важке дихання в бою, слабкий стогін від болю. */
public final class Vocal implements Listener {
    private static final class St {
        long lastCombat = -100000;
        long nextIdle;
        long nextHeavy;
        long nextLow;
        long lastPain = -100000;
    }

    private final MbCombat plugin;
    private final Map<UUID, St> states = new HashMap<>();
    private long now;

    public Vocal(MbCombat plugin) {
        this.plugin = plugin;
    }

    private St st(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), k -> {
            St s = new St();
            ThreadLocalRandom r = ThreadLocalRandom.current();
            s.nextIdle = now + r.nextInt(40, 200);
            return s;
        });
    }

    private Sound sound(String path, Sound def) {
        try {
            return Sound.valueOf(plugin.getConfig().getString("vocal." + path + ".sound", def.name()).toUpperCase());
        } catch (IllegalArgumentException e) {
            return def;
        }
    }

    private void play(Player p, String path, Sound def, float vol, float pitch) {
        FileConfiguration c = plugin.getConfig();
        if (!c.getBoolean("vocal." + path + ".enabled", true)) return;
        float v = (float) c.getDouble("vocal." + path + ".volume", vol);
        float pt = (float) c.getDouble("vocal." + path + ".pitch", pitch);
        float jitter = 0.92f + ThreadLocalRandom.current().nextFloat() * 0.16f;
        p.getWorld().playSound(p.getLocation(), sound(path, def), SoundCategory.PLAYERS, v, pt * jitter);
    }

    /** Викликається щотіка. */
    public void tick(long tick) {
        now = tick;
        FileConfiguration c = plugin.getConfig();
        if (!c.getBoolean("vocal.enabled", true)) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int combatWindow = Math.max(20, c.getInt("vocal.combat-seconds", 8) * 20);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead() || !plugin.isActive(p) || p.isSwimming() || p.isInWater()) continue;
            St s = st(p);
            boolean combat = now - s.lastCombat < combatWindow;
            double maxHp = p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH) == null ? 20.0
                    : p.getAttribute(org.bukkit.attribute.Attribute.GENERIC_MAX_HEALTH).getValue();
            if (combat) {
                if (now >= s.nextHeavy) {
                    play(p, "heavy-breath", Sound.ENTITY_PLAYER_BREATH, 0.22f, 0.9f);
                    s.nextHeavy = now + r.nextInt(22, 36);
                }
            } else if (now >= s.nextIdle) {
                play(p, "idle-breath", Sound.ENTITY_PLAYER_BREATH, 0.10f, 0.75f);
                s.nextIdle = now + r.nextInt(120, 260);
            }
            if (p.getHealth() < maxHp * 0.3 && now >= s.nextLow) {
                play(p, "low-health", Sound.ENTITY_PLAYER_BREATH, 0.20f, 0.65f);
                s.nextLow = now + r.nextInt(40, 70);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!plugin.getConfig().getBoolean("vocal.enabled", true)) return;
        Player attacker = null;
        if (e.getDamager() instanceof Player p) attacker = p;
        else if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p) attacker = p;
        if (attacker != null) st(attacker).lastCombat = now;
        if (e.getEntity() instanceof Player victim) {
            St s = st(victim);
            s.lastCombat = now;
            if (now - s.lastPain >= 20 && e.getFinalDamage() > 0.5) {
                s.lastPain = now;
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (victim.isOnline() && !victim.isDead()) play(victim, "pain", Sound.ENTITY_PLAYER_HURT, 0.18f, 1.45f);
                }, 4L);
            }
        }
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        states.remove(e.getPlayer().getUniqueId());
    }
}
