package dev.mbcombat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/** Кораблі: предмети, установка на воду, події, вітер, збереження. */
public final class ShipManager implements Listener {
    private static final class Hit {
        final ShipMachine m;
        final ShipDefs.SRole role;
        final int idx;

        Hit(ShipMachine m, ShipDefs.SRole role, int idx) {
            this.m = m;
            this.role = role;
            this.idx = idx;
        }
    }

    private final MbCombat plugin;
    final SiegeManager siege;
    private final NamespacedKey idKey;
    private final NamespacedKey uidKey;
    private final List<ShipMachine> ships = new ArrayList<>();
    private final Map<UUID, Hit> hits = new HashMap<>();
    private final Random rnd = new Random();
    private BukkitTask task;
    private File file;
    private double wind;
    private double windDrift;
    private long tick;

    ShipManager(MbCombat plugin, SiegeManager siege) {
        this.plugin = plugin;
        this.siege = siege;
        this.idKey = new NamespacedKey(plugin, "siege");
        this.uidKey = new NamespacedKey(plugin, "siege_uid");
        this.wind = rnd.nextDouble() * 360 - 180;
    }

    // ===================== налаштування =====================

    private double d(String k, double def) {
        return plugin.getConfig().getDouble("ships." + k, def);
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("ships.enabled", true);
    }

    boolean hud() {
        return plugin.getConfig().getBoolean("ships.hud", true);
    }

    double hpMult() {
        return d("hp-mult", 1.0);
    }

    double speedMult() {
        return d("speed-mult", 1.0);
    }

    double accelMult() {
        return d("accel-mult", 1.0);
    }

    double turnMult() {
        return d("turn-mult", 1.0);
    }

    double floorSpacing() {
        return Math.max(1.05, Math.min(1.6, d("floor-spacing", 1.3)));
    }

    /** Радіус (у чанках) навколо корабля, у якому має бути гравець, щоб корабель працював. */
    int activeChunks() {
        return (int) Math.max(1, d("active-chunks", 2));
    }

    /** Як часто (у тіках) рухати опору під час руху корабля; 1 = щотіку (плавніше), 2 = вдвічі менше телепортів. */
    int padUpdate() {
        return (int) Math.max(1, Math.min(3, d("pad-update-ticks", 1)));
    }

    int padSize() {
        return (int) Math.max(2, Math.min(4, d("pad-size", 3)));
    }

    /** true = підлога з невидимих човнів (надійніше), false = шалкери. */
    boolean floorBoats() {
        String m = floorMode();
        return m.equals("boat");
    }

    boolean floorCarts() {
        return floorMode().equals("minecart");
    }

    String floorMode() {
        String m = plugin.getConfig().getString("ships.floor-entity", "boat").toLowerCase();
        return m.equals("shulker") || m.equals("minecart") ? m : "boat";
    }

    org.bukkit.entity.Boat.Type floorBoatType() {
        try {
            return org.bukkit.entity.Boat.Type.valueOf(plugin.getConfig().getString("ships.floor-boat-type", "MANGROVE").toUpperCase());
        } catch (IllegalArgumentException ex) {
            return org.bukkit.entity.Boat.Type.MANGROVE;
        }
    }

    /** Човни-опори не штовхають одне одного й інших. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFloorCollide(org.bukkit.event.vehicle.VehicleEntityCollisionEvent e) {
        if (e.getVehicle().getScoreboardTags().contains("mbfloor")) {
            e.setCancelled(true);
            e.setCollisionCancelled(true);
            e.setPickupCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFloorUse(PlayerInteractEntityEvent e) {
        if (e.getRightClicked().getScoreboardTags().contains("mbfloor")) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFloorEnter(org.bukkit.event.vehicle.VehicleEnterEvent e) {
        if (e.getVehicle().getScoreboardTags().contains("mbfloor")) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onFloorDamage(org.bukkit.event.vehicle.VehicleDamageEvent e) {
        if (e.getVehicle().getScoreboardTags().contains("mbfloor")) e.setCancelled(true);
    }

    double sailSeconds() {
        return Math.max(1, d("sail-seconds", 8));
    }

    double tampTicks() {
        return Math.max(1, d("tamp-seconds", 3)) * 20;
    }

    double fuseTicks() {
        return d("cannon-fuse-ticks", 35);
    }

    double cannonSpeed() {
        return d("cannon-speed", 2.2);
    }

    double pickupSeconds() {
        return Math.max(5, d("pickup-seconds", 120));
    }

    int renderInterval() {
        return (int) Math.max(1, Math.min(6, d("render-interval", 3)));
    }

    double sinkSeconds() {
        return Math.max(2, d("sink-seconds", 12));
    }

    double pickupMult() {
        return siege.pickupMult();
    }

    float viewRange() {
        double chunks = Math.max(2.0, Math.min(32.0, d("view-range-chunks", 8)));
        return (float) (chunks * 16.0 / 64.0);
    }

    long grace() {
        return siege.grace();
    }

    /** Куди дме вітер (yaw), якщо вітер вимкнено - завжди попутний. */
    double windYaw() {
        return plugin.getConfig().getBoolean("ships.wind", true) ? wind : 0;
    }

    Component text(String key, String def, NamedTextColor color, Object... kv) {
        String s = plugin.getConfig().getString("ships.text." + key, def);
        for (int i = 0; i + 1 < kv.length; i += 2) s = s.replace("{" + kv[i] + "}", String.valueOf(kv[i + 1]));
        return Component.text("", color).append(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().deserialize(s));
    }

    void tip(Player p, Component c) {
        siege.tip(p, c);
    }

    void progress(Player p, Component c) {
        siege.progress(p, c);
    }

    String nameOf(ShipDefs.Ship s) {
        return plugin.getConfig().getString("ships.names." + s.id, s.name);
    }

    String descOf(ShipDefs.Ship s) {
        return plugin.getConfig().getString("ships.descriptions." + s.id, s.desc);
    }

    double dmg(String type) {
        return switch (type) {
            case "ram" -> d("damage.ram", 35);
            case "ball" -> d("damage.ball", 60);
            case "bolt" -> d("damage.bolt", 8);
            case "greek" -> d("damage.greek", 20);
            case "greek-burn" -> d("damage.greek-burn", 3);
            case "lime" -> 0;
            case "pellet" -> d("damage.pellet", 3);
            default -> d("damage.stone", 25);
        };
    }

    // ===================== предмети =====================

    ItemStack shipItem(ShipDefs.Ship s) {
        ItemStack it = new ItemStack(Material.STICK);
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text(nameOf(s), NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(Component.text(descOf(s), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        m.setCustomModelData(s.cmd);
        m.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, "ship:" + s.id);
        m.getPersistentDataContainer().set(uidKey, PersistentDataType.STRING, UUID.randomUUID().toString());
        it.setItemMeta(m);
        return it;
    }

    ShipDefs.Ship shipOf(ItemStack it) {
        if (it == null || it.getType() != Material.STICK || !it.hasItemMeta()) return null;
        String r = it.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
        if (r == null || !r.startsWith("ship:")) return null;
        return ShipDefs.ALL.get(r.substring(5));
    }

    // ===================== життєвий цикл =====================

    void start() {
        file = new File(plugin.getDataFolder(), "ships.yml");
        load();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    void shutdown() {
        if (task != null) task.cancel();
        save();
        for (ShipMachine m : new ArrayList<>(ships)) m.remove();
        ships.clear();
        hits.clear();
    }

    private void register(ShipMachine m) {
        m.spawn();
        for (int i = 0; i < m.hit.size(); i++) {
            ShipDefs.SBox b = m.def.boxes.get(i);
            hits.put(m.hit.get(i).getUniqueId(), new Hit(m, b.role, b.idx));
        }
    }

    void removeHits(ShipMachine m) {
        for (var in : m.hit) hits.remove(in.getUniqueId());
    }

    private void unregister(ShipMachine m) {
        removeHits(m);
        m.remove();
        ships.remove(m);
    }

    int removeNear(Location at, double radius, boolean all) {
        int n = 0;
        for (ShipMachine m : new ArrayList<>(ships)) {
            if (!all && (m.world != at.getWorld() || Math.hypot(m.x - at.getX(), m.z - at.getZ()) > radius)) continue;
            unregister(m);
            n++;
        }
        save();
        return n;
    }

    int countNear(Location at, double radius) {
        int n = 0;
        for (ShipMachine m : ships) if (m.world == at.getWorld() && Math.hypot(m.x - at.getX(), m.z - at.getZ()) <= radius) n++;
        return n;
    }

    void finishSink(ShipMachine m) {
        unregister(m);
        save();
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (Map<?, ?> m : y.getMapList("ships")) {
            try {
                ShipDefs.Ship def = ShipDefs.ALL.get(String.valueOf(m.get("type")));
                World w = Bukkit.getWorld(String.valueOf(m.get("world")));
                if (def == null || w == null) continue;
                Location l = new Location(w, ((Number) m.get("x")).doubleValue(), ((Number) m.get("y")).doubleValue(), ((Number) m.get("z")).doubleValue());
                ShipMachine sm = new ShipMachine(plugin, this, def, l, ((Number) m.get("yaw")).floatValue());
                if (m.get("hp") instanceof Number n) sm.hp = n.doubleValue();
                if (m.get("sail") instanceof Number n) sm.sailTarget = n.doubleValue();
                if (m.get("helm") instanceof Number n) sm.helm = n.doubleValue();
                if (m.get("sailColor") instanceof Number n) sm.sailColor = n.intValue();
                if (m.get("accentColor") instanceof Number n) sm.accentColor = n.intValue();
                ships.add(sm);
                register(sm);
            } catch (Exception ex) {
                plugin.getLogger().warning("ships.yml: пропущено запис: " + ex.getMessage());
            }
        }
    }

    void save() {
        if (file == null) return;
        YamlConfiguration y = new YamlConfiguration();
        List<Map<String, Object>> out = new ArrayList<>();
        for (ShipMachine m : ships) if (!m.sinking) out.add(m.save());
        y.set("ships", out);
        try {
            y.save(file);
        } catch (Exception ex) {
            plugin.getLogger().warning("Не вдалося зберегти ships.yml: " + ex.getMessage());
        }
    }

    void pickedUp(ShipMachine m, Player p) {
        List<ItemStack> give = new ArrayList<>();
        give.add(shipItem(m.def));
        for (int i = 0; i < m.cstage.length; i++) {
            if (m.cstage[i] >= 1) give.add(siege.ammoItem("powder", 1));
            if (m.cstage[i] >= 3) give.add(siege.ammoItem(m.ctype[i] == null ? "ball" : m.ctype[i], 1));
        }
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1f, 0.7f);
        unregister(m);
        for (ItemStack it : give) p.getInventory().addItem(it).values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
        tip(p, text("ship-picked-up", "Корабель піднято", NamedTextColor.GREEN));
        save();
    }

    private void tick() {
        tick = Bukkit.getCurrentTick();
        windDrift += (rnd.nextDouble() - 0.5) * 0.0008 * d("wind-change", 1.0);
        windDrift = Math.max(-0.06, Math.min(0.06, windDrift * 0.999));
        wind += windDrift;
        if (wind > 180) wind -= 360;
        if (wind < -180) wind += 360;
        for (ShipMachine m : new ArrayList<>(ships)) if (m.sinking || m.isActive(tick)) m.tick(tick);
        if (tick % 40 == 0) {
            for (ShipMachine m : new ArrayList<>(ships)) {
                if (m.sinking) continue;
                if (!m.alive() && m.world.isChunkLoaded((int) Math.floor(m.x) >> 4, (int) Math.floor(m.z) >> 4)) {
                    removeHits(m);
                    register(m);
                }
            }
        }
        if (tick % 6000 == 0) save();
    }

    // ===================== попадання снарядів =====================

    /** Корабель, у корпус якого потрапив снаряд (src - корабель-стрілець, перші тіки його ігноруємо). */
    ShipMachine shipAt(Vector pos, World w, Object src, int age) {
        for (ShipMachine m : ships) {
            if (m.world != w || m.sinking) continue;
            if (m == src && age < 25) continue;
            if (m.contains(pos, 0.2)) return m;
        }
        return null;
    }

    /** Нанести шкоду кораблям поблизу точки (вибух, таран). */
    void hitAt(Location at, double dmg, Object src, UUID owner) {
        for (ShipMachine m : new ArrayList<>(ships)) {
            if (m.world != at.getWorld() || m.sinking) continue;
            if (m == src) continue;
            if (m.contains(at.toVector(), 1.5)) m.damage(dmg, owner);
        }
    }

    void projectileImpact(Location at, String type, Object src, UUID owner, int age) {
        for (ShipMachine m : new ArrayList<>(ships)) {
            if (m.world != at.getWorld() || m.sinking) continue;
            if (m == src && age < 25) continue;
            double dd = dmg(type);
            if (dd > 0 && m.contains(at.toVector(), 1.5)) m.damage(dd, owner);
        }
    }

    // ===================== установка та кліки =====================

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlace(PlayerInteractEvent e) {
        if (!enabled()) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        ItemStack it = e.getItem();
        ShipDefs.Ship def = shipOf(it);
        if (def == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (!p.hasPermission("mbcombat.siege.use")) {
            tip(p, text("no-permission", "Немає дозволу", NamedTextColor.RED));
            return;
        }
        RayTraceResult r = p.rayTraceBlocks(7, FluidCollisionMode.ALWAYS);
        if (r == null || r.getHitBlock() == null || r.getHitBlock().getType() != Material.WATER) {
            tip(p, text("need-water", "Корабель ставиться на воду", NamedTextColor.RED));
            return;
        }
        double wy = r.getHitBlock().getY() + 0.85 + def.lift;
        Location at = new Location(p.getWorld(), r.getHitPosition().getX(), wy, r.getHitPosition().getZ());
        float yaw = Math.round(p.getLocation().getYaw() / 15f) * 15f;
        ShipMachine m = new ShipMachine(plugin, this, def, at, yaw);
        if (!m.fits(at.getX(), at.getZ(), yaw)) {
            tip(p, text("no-space-ship", "Недостатньо води для цього корабля", NamedTextColor.RED));
            return;
        }
        for (ShipMachine o : ships) {
            if (o.world == m.world && Math.hypot(o.x - m.x, o.z - m.z) < (o.def.length + def.length) * 0.35) {
                tip(p, text("no-space-ship", "Недостатньо води для цього корабля", NamedTextColor.RED));
                return;
            }
        }
        it.setAmount(it.getAmount() - 1);
        ships.add(m);
        register(m);
        p.getWorld().playSound(at, Sound.BLOCK_WOOD_PLACE, 1.5f, 0.6f);
        save();
        tip(p, text("ship-placed", "{name} спущено на воду (якір скинуто)", NamedTextColor.GREEN, "name", nameOf(def)));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEntityEvent e) {
        Hit h = hits.get(e.getRightClicked().getUniqueId());
        if (h == null) return;
        e.setCancelled(true);
        if (e instanceof PlayerInteractAtEntityEvent) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        if (!p.hasPermission("mbcombat.siege.use")) return;
        h.m.click(p, h.role, h.idx, Bukkit.getCurrentTick(), p.getInventory().getItemInMainHand());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onHitBox(EntityDamageByEntityEvent e) {
        if (hits.containsKey(e.getEntity().getUniqueId())) e.setCancelled(true);
    }
}
