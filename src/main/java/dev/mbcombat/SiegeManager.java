package dev.mbcombat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/** Предмети, меню, розміщення, події та снаряди облогової техніки. */
public final class SiegeManager implements Listener {
    private static final class Hit {
        final SiegeMachine m;
        final SiegeDefs.Role role;

        Hit(SiegeMachine m, SiegeDefs.Role role) {
            this.m = m;
            this.role = role;
        }
    }

    private static final class Proj {
        BlockDisplay disp;
        Vector pos, vel;
        String type;
        UUID owner;
        Object src;
        int age;
        double gravity;
        boolean stuck;
        int stuckTicks;
        long volley;
    }

    private long volleySeq = 0, curVolley = 0;
    private final Map<Long, Map<UUID, Boolean>> volleys = new HashMap<>();

    private static final class Menu implements InventoryHolder {
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private static final String[] AMMO = {"stone", "ball", "powder", "bolt", "greek", "grape", "lime"};
    private static final int[] AMMO_CMD = {2101, 2102, 2103, 2104, 2105, 2106, 2108};

    /** Які снаряди приймає машина: метальні - камінь/вогонь/туша/вапно, бомбарда - ядро/вогонь/дріб, баліста - болт. */
    static boolean accepts(SiegeDefs.Kind k, String a) {
        if (a == null) return false;
        return switch (k) {
            case ARM -> a.equals("stone") || a.equals("greek") || a.equals("lime");
            case BALLISTA -> a.equals("bolt");
            case BOMBARD -> a.equals("ball") || a.equals("greek") || a.equals("grape");
            default -> false;
        };
    }

    static boolean cannonAccepts(String a) {
        return a != null && (a.equals("ball") || a.equals("greek") || a.equals("grape"));
    }

    static SiegeManager inst;

    private static final class Zone {
        World w;
        Location c;
        int ttl;
        String type;
        UUID owner;
        final List<org.bukkit.block.Block> fires = new ArrayList<>();
    }

    /** Чи заборонено вогню поширюватись у цій точці (біля свіжого шару грецького вогню). */
    private boolean fireProtected(org.bukkit.block.Block b) {
        if (plugin.getConfig().getBoolean("siege.greek-spread", false)) return false;
        double r = d("greek-radius", 5) + 3;
        for (Zone z : zones) {
            if (z.w != b.getWorld()) continue;
            double dx = b.getX() + 0.5 - z.c.getX(), dz = b.getZ() + 0.5 - z.c.getZ();
            if (dx * dx + dz * dz <= r * r && Math.abs(b.getY() - z.c.getY()) <= 5) return true;
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFireSpread(org.bukkit.event.block.BlockSpreadEvent e) {
        if (e.getSource().getType() == Material.FIRE && fireProtected(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBurn(org.bukkit.event.block.BlockBurnEvent e) {
        if (fireProtected(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onIgnite(org.bukkit.event.block.BlockIgniteEvent e) {
        if (e.getCause() == org.bukkit.event.block.BlockIgniteEvent.IgniteCause.SPREAD && fireProtected(e.getBlock())) e.setCancelled(true);
    }

    private final List<Zone> zones = new ArrayList<>();

    private final MbCombat plugin;
    private final NamespacedKey idKey;
    private final NamespacedKey uidKey;
    private final Random rnd = new Random();
    private final List<SiegeMachine> machines = new ArrayList<>();
    private final Map<UUID, Hit> hits = new HashMap<>();
    private final List<Proj> projs = new ArrayList<>();
    private final Map<UUID, Long> lastLeft = new HashMap<>();
    ShipManager ships;
    private BukkitTask task;
    private long tick;
    private File file;

    SiegeManager(MbCombat plugin) {
        this.plugin = plugin;
        this.idKey = new NamespacedKey(plugin, "siege");
        this.uidKey = new NamespacedKey(plugin, "siege_uid");
    }

    // ===================== налаштування =====================

    private double d(String k, double def) {
        return plugin.getConfig().getDouble("siege." + k, def);
    }

    /** Множник дальності відображення моделей: чанки * 16 / 64 (базова дальність дисплея 64 блоки). */
    float viewRange() {
        double chunks = Math.max(2.0, Math.min(32.0, d("view-range-chunks", 10)));
        return (float) (chunks * 16.0 / 64.0);
    }

    double ladderRange() {
        return Math.max(0.5, d("ladder-range", 1.3));
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("siege.enabled", true);
    }

    double seatOffset() {
        return d("seat-y-offset", 0.35);
    }

    double turnMult() {
        return d("turn-mult", 1.0);
    }

    double rotateMult() {
        return d("rotate-mult", 1.0);
    }

    double moveMult() {
        return d("move-mult", 1.0);
    }

    double pickupMult() {
        return d("pickup-mult", 1.0);
    }

    double crankMult() {
        return d("crank-mult", 1.0);
    }

    double fuseTicks() {
        return d("bombard-fuse-ticks", 60);
    }

    double speedMult() {
        return d("speed-mult", 1.0);
    }

    double ramDamage() {
        return d("ram-damage", 24);
    }

    boolean ramBreak() {
        return plugin.getConfig().getBoolean("siege.ram-break-blocks", true);
    }

    double ramMaxResistance() {
        return d("ram-max-resistance", 6);
    }

    boolean pickupRequiresSneak() {
        return plugin.getConfig().getBoolean("siege.pickup-requires-sneak", true);
    }

    // ===================== предмети =====================

    ItemStack machineItem(SiegeDefs.Def def) {
        ItemStack it = new ItemStack(Material.STICK);
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text(nameOf(def), NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(Component.text(descOf(def), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        m.setCustomModelData(def.cmd);
        m.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, def.id);
        m.getPersistentDataContainer().set(uidKey, PersistentDataType.STRING, UUID.randomUUID().toString());
        it.setItemMeta(m);
        return it;
    }

    static String ammoName(String id) {
        String def = switch (id) {
            case "stone" -> "Камінь для катапульти";
            case "ball" -> "Чавунне ядро";
            case "powder" -> "Вибухова суміш (порох)";
            case "bolt" -> "Болт для баліст";
            case "greek" -> "Грецький вогонь";
            case "grape" -> "Дріб (картеч)";
            case "lime" -> "Негашене вапно";
            default -> id;
        };
        if (inst == null) return def;
        return inst.plugin.getConfig().getString("siege.ammo-names." + id, def);
    }

    static String ammoLore(String id) {
        String def = switch (id) {
            case "greek" -> "Шар вогню, горить і на воді. Метальні машини, бомбарда, гармати";
            case "grape" -> "Хмара шроту. Бомбарда і гармати";
            case "lime" -> "Осліплює і сповільнює. Метальні машини";
            case "stone" -> "Метальні машини";
            case "ball" -> "Бомбарда і гармати";
            case "bolt" -> "Баліста";
            default -> "Боєприпас";
        };
        if (inst == null) return def;
        return inst.plugin.getConfig().getString("siege.ammo-lore." + id, def);
    }

    ItemStack ammoItem(String id, int amount) {
        int idx = 0;
        for (int i = 0; i < AMMO.length; i++) if (AMMO[i].equals(id)) idx = i;
        ItemStack it = new ItemStack(Material.STICK, amount);
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text(ammoName(id), NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(Component.text(ammoLore(id), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        m.setCustomModelData(AMMO_CMD[idx]);
        m.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, "ammo:" + id);
        it.setItemMeta(m);
        return it;
    }

    private static String rawId(ItemStack it, SiegeManager mgr) {
        if (it == null || it.getType() != Material.STICK || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(mgr.idKey, PersistentDataType.STRING);
    }

    static String ammoId(ItemStack it, SiegeManager mgr) {
        String r = rawId(it, mgr);
        if (r != null && r.startsWith("ammo:")) return r.substring(5);
        return null;
    }

    private SiegeDefs.Def defOf(ItemStack it) {
        String r = rawId(it, this);
        if (r == null || r.startsWith("ammo:")) return null;
        return SiegeDefs.ALL.get(r);
    }

    /** Текст із конфігу (siege.text.<key>), підтримує {змінні} та кольори через &. */
    Component text(String key, String def, NamedTextColor color, Object... kv) {
        String s = plugin.getConfig().getString("siege.text." + key, def);
        for (int i = 0; i + 1 < kv.length; i += 2) s = s.replace("{" + kv[i] + "}", String.valueOf(kv[i + 1]));
        return Component.text("", color).append(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().deserialize(s));
    }

    String nameOf(SiegeDefs.Def def) {
        return plugin.getConfig().getString("siege.names." + def.id, def.name);
    }

    String descOf(SiegeDefs.Def def) {
        return plugin.getConfig().getString("siege.descriptions." + def.id, def.desc);
    }

    /** Скільки тіків без кліку ще вважається утриманням (захист від лагів). */
    long grace() {
        return (long) d("hold-grace-ticks", 15);
    }

    /** Текстова підказка/помилка (siege.messages). */
    void tip(Player p, Component c) {
        if (plugin.getConfig().getBoolean("siege.messages", true)) plugin.msg(p, c);
    }

    /** Шкала прогресу: піднімання, ворот, утрамбовування, замах (siege.progress-messages). */
    void progress(Player p, Component c) {
        if (plugin.getConfig().getBoolean("siege.progress-messages", true)) plugin.msg(p, c);
    }

    ItemStack partItem(String key) {
        Integer cmd = SiegePartIds.CMD.get(key);
        ItemStack it = new ItemStack(Material.STICK);
        ItemMeta m = it.getItemMeta();
        if (cmd != null) m.setCustomModelData(cmd);
        it.setItemMeta(m);
        return it;
    }

    // ===================== меню =====================

    void openMenu(Player p) {
        Menu h = new Menu();
        Inventory inv = Bukkit.createInventory(h, 27, text("menu-title", "Облогова техніка", NamedTextColor.WHITE));
        h.inv = inv;
        int[] slots = {1, 2, 3, 4, 5, 6, 7};
        int i = 0;
        for (SiegeDefs.Def d : SiegeDefs.ALL.values()) inv.setItem(slots[i++], machineItem(d));
        if (ships != null) {
            int[] ss = {9, 10, 11, 12, 13, 14, 15, 16};
            int si = 0;
            for (ShipDefs.Ship sh : ShipDefs.ALL.values()) if (si < ss.length) inv.setItem(ss[si++], ships.shipItem(sh));
        }
        for (int k = 0; k < AMMO.length; k++) inv.setItem(19 + k, ammoItem(AMMO[k], 1));
        p.openInventory(inv);
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() == null || !(e.getClickedInventory().getHolder() instanceof Menu)) return;
        ItemStack it = e.getCurrentItem();
        if (it == null || it.getType().isAir()) return;
        SiegeDefs.Def d = defOf(it);
        ItemStack give;
        ShipDefs.Ship sd = ships == null ? null : ships.shipOf(it);
        if (sd != null) give = ships.shipItem(sd);
        else if (d != null) give = machineItem(d);
        else {
            String a = ammoId(it, this);
            if (a == null) return;
            give = ammoItem(a, e.isShiftClick() ? 64 : 16);
        }
        p.getInventory().addItem(give).values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
    }

    @EventHandler
    public void onMenuDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    // ===================== життєвий цикл =====================

    void start() {
        inst = this;
        file = new File(plugin.getDataFolder(), "siege.yml");
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) if (e.getScoreboardTags().contains("mbsiege")) e.remove();
        }
        load();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    void shutdown() {
        if (task != null) task.cancel();
        save();
        for (SiegeMachine m : new ArrayList<>(machines)) m.remove();
        for (Proj p : projs) if (p.disp != null) p.disp.remove();
        projs.clear();
        hits.clear();
        machines.clear();
    }

    private void register(SiegeMachine m) {
        m.spawn();
        for (int i = 0; i < m.hit.size(); i++) hits.put(m.hit.get(i).getUniqueId(), new Hit(m, m.def.boxes.get(i).role));
    }

    private void unregister(SiegeMachine m) {
        for (var in : m.hit) hits.remove(in.getUniqueId());
        m.remove();
        machines.remove(m);
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        var list = y.getMapList("machines");
        for (Map<?, ?> m : list) {
            try {
                SiegeDefs.Def def = SiegeDefs.ALL.get(String.valueOf(m.get("type")));
                World w = Bukkit.getWorld(String.valueOf(m.get("world")));
                if (def == null || w == null) continue;
                Location l = new Location(w, ((Number) m.get("x")).doubleValue(), ((Number) m.get("y")).doubleValue(), ((Number) m.get("z")).doubleValue());
                SiegeMachine sm = new SiegeMachine(plugin, this, def, l, ((Number) m.get("yaw")).floatValue());
                sm.armed = Boolean.TRUE.equals(m.get("armed"));
                sm.latched = Boolean.TRUE.equals(m.get("latched"));
                sm.loaded = Boolean.TRUE.equals(m.get("loaded"));
                sm.stage = ((Number) m.get("stage")).intValue();
                if (m.get("ammo") != null) sm.ammo = String.valueOf(m.get("ammo"));
                sm.elev = ((Number) m.get("elev")).doubleValue();
                sm.bridgeOpen = Boolean.TRUE.equals(m.get("bridge"));
                machines.add(sm);
                register(sm);
            } catch (Exception ex) {
                plugin.getLogger().warning("siege.yml: пропущено запис: " + ex.getMessage());
            }
        }
    }

    void save() {
        if (file == null) return;
        YamlConfiguration y = new YamlConfiguration();
        List<Map<String, Object>> out = new ArrayList<>();
        for (SiegeMachine m : machines) out.add(m.save());
        y.set("machines", out);
        try {
            y.save(file);
        } catch (Exception ex) {
            plugin.getLogger().warning("Не вдалося зберегти siege.yml: " + ex.getMessage());
        }
    }

    void pickedUp(SiegeMachine m, Player p) {
        List<ItemStack> give = new ArrayList<>();
        give.add(machineItem(m.def));
        switch (m.def.kind) {
            case ARM -> {
                if (m.loaded) give.add(ammoItem(m.ammo == null ? "stone" : m.ammo, 1));
            }
            case BALLISTA -> {
                if (m.loaded) give.add(ammoItem("bolt", 1));
            }
            case BOMBARD -> {
                if (m.stage >= 1) give.add(ammoItem("powder", 1));
                if (m.stage >= 3) give.add(ammoItem(m.ammo == null ? "ball" : m.ammo, 1));
            }
            default -> {
            }
        }
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1f, 0.7f);
        unregister(m);
        for (ItemStack it : give) p.getInventory().addItem(it).values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
        tip(p, text("picked-up", "Машину піднято", NamedTextColor.GREEN));
        save();
    }

    // ===================== тік =====================

    private void tick() {
        tick = Bukkit.getCurrentTick();
        for (SiegeMachine m : new ArrayList<>(machines)) {
            m.tick(tick);
        }
        if (tick % 40 == 0) {
            for (SiegeMachine m : new ArrayList<>(machines)) {
                if (!m.alive() && m.world.isChunkLoaded((int) Math.floor(m.x) >> 4, (int) Math.floor(m.z) >> 4)) {
                    for (var in : m.hit) hits.remove(in.getUniqueId());
                    register(m);
                }
            }
        }
        if (tick % 10 == 0 && plugin.getConfig().getBoolean("siege.hints", true)) hints();
        tickProjectiles();
        tickZones();
        if (tick % 6000 == 0) save();
    }

    private void hints() {
        for (SiegeMachine m : machines) {
            SiegeDefs.Role r = m.nextRole();
            if (r == null) continue;
            Location c = m.boxCenter(r);
            if (c == null) continue;
            for (Player p : m.world.getPlayers()) {
                if (p.getLocation().distanceSquared(c) < 100) p.spawnParticle(Particle.END_ROD, c, 1, 0.05, 0.05, 0.05, 0.0);
            }
        }
    }

    // ===================== розміщення =====================

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlace(PlayerInteractEvent e) {
        if (!enabled()) return;
        if (e.getAction() == Action.LEFT_CLICK_AIR || e.getAction() == Action.LEFT_CLICK_BLOCK) {
            leftClick(e.getPlayer());
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        ItemStack it = e.getItem();
        SiegeDefs.Def def = defOf(it);
        if (def == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (!p.hasPermission("mbcombat.siege.use")) {
            tip(p, text("no-permission", "Немає дозволу", NamedTextColor.RED));
            return;
        }
        Block b = e.getClickedBlock().getRelative(e.getBlockFace());
        Location at = new Location(p.getWorld(), b.getX() + 0.5, b.getY(), b.getZ() + 0.5);
        float yaw = Math.round(p.getLocation().getYaw() / 15f) * 15f;
        SiegeMachine m = new SiegeMachine(plugin, this, def, at, yaw);
        if (!hasSpace(m)) {
            tip(p, text("no-space", "Недостатньо місця", NamedTextColor.RED));
            return;
        }
        it.setAmount(it.getAmount() - 1);
        machines.add(m);
        register(m);
        p.getWorld().playSound(at, Sound.BLOCK_WOOD_PLACE, 1.5f, 0.6f);
        save();
        tip(p, text("placed", "{name} встановлено", NamedTextColor.GREEN, "name", nameOf(def)));
    }

    private boolean hasSpace(SiegeMachine m) {
        double r = m.def.footprint / 2.0;
        for (double dx = -r; dx <= r; dx += 0.75) {
            for (double dz = -r; dz <= r; dz += 0.75) {
                for (double h = 0.5; h <= Math.min(2.5, m.def.height); h += 1.0) {
                    if (!m.world.getBlockAt((int) Math.floor(m.x + dx), (int) Math.floor(m.y + h), (int) Math.floor(m.z + dz)).isPassable()) return false;
                }
            }
        }
        return true;
    }

    // ===================== кліки по хітбоксах =====================

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEntityEvent e) {
        Hit h = hits.get(e.getRightClicked().getUniqueId());
        if (h == null) return;
        e.setCancelled(true);
        if (e instanceof PlayerInteractAtEntityEvent) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        if (!p.hasPermission("mbcombat.siege.use")) return;
        h.m.click(p, h.role, Bukkit.getCurrentTick(), p.getInventory().getItemInMainHand());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onHitBox(EntityDamageByEntityEvent e) {
        Hit h = hits.get(e.getEntity().getUniqueId());
        if (h == null) return;
        e.setCancelled(true);
        if (e.getDamager() instanceof Player p) leftClick(p);
    }

    private void leftClick(Player p) {
        long now = Bukkit.getCurrentTick();
        Long last = lastLeft.get(p.getUniqueId());
        if (last != null && now - last < 4) return;
        for (SiegeMachine m : machines) {
            if (m.rider != null && m.rider.equals(p.getUniqueId())) {
                if (now - m.riderSince < 12) return; // клік, яким сіли, не повинен стріляти
                lastLeft.put(p.getUniqueId(), now);
                m.fire(p);
                return;
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastLeft.remove(e.getPlayer().getUniqueId());
        for (SiegeMachine m : machines) {
            if (m.rider != null && m.rider.equals(e.getPlayer().getUniqueId()) && m.seat != null) {
                m.seat.removePassenger(e.getPlayer());
                m.rider = null;
            }
        }
    }

    // ===================== снаряди =====================

    void launch(SiegeMachine m, Location from, Vector vel, String type, double spread) {
        launchFrom(m.world, m.rider, m, from, vel, type, spread);
    }

    void launchFrom(World w, UUID owner, Object src, Location from, Vector vel, String type, double spread) {
        if (type.equals("grape")) {
            int n = (int) d("grape-pellets", 14);
            double sp = d("grape-spread", 0.10);
            curVolley = ++volleySeq;
            if (volleys.size() > 64) volleys.clear();
            for (int i = 0; i < n; i++) launchFrom(w, owner, src, from.clone(), vel.clone().multiply(d("grape-speed-mult", 0.85)), "pellet", sp);
            curVolley = 0;
            return;
        }
        if (spread > 0) {
            vel.add(new Vector(rnd.nextGaussian(), rnd.nextGaussian() * 0.5, rnd.nextGaussian()).multiply(spread * vel.length()));
        }
        Proj pr = new Proj();
        pr.type = type;
        pr.volley = curVolley;
        pr.pos = from.toVector();
        pr.vel = vel;
        pr.owner = owner;
        pr.src = src;
        pr.gravity = type.equals("bolt") ? 0.03 : type.equals("pellet") ? 0.035 : 0.05;
        Material mat = switch (type) {
            case "ball", "pellet" -> Material.COAL_BLOCK;
            case "bolt" -> Material.STRIPPED_BIRCH_LOG;
            case "greek" -> Material.MAGMA_BLOCK;
            case "lime" -> Material.WHITE_CONCRETE_POWDER;
            default -> Material.COBBLESTONE;
        };
        pr.disp = w.spawn(from, BlockDisplay.class, bd -> {
            bd.setBlock(mat.createBlockData());
            bd.setPersistent(false);
            bd.addScoreboardTag("mbsiege");
            bd.setDisplayWidth(4f);
            bd.setDisplayHeight(4f);
            bd.setViewRange(2f);
        });
        orient(pr);
        projs.add(pr);
    }

    private void orient(Proj p) {
        org.joml.Matrix4f mx = new org.joml.Matrix4f();
        if (p.type.equals("bolt")) {
            org.joml.Vector3f dir = new org.joml.Vector3f((float) p.vel.getX(), (float) p.vel.getY(), (float) p.vel.getZ());
            if (dir.lengthSquared() > 1e-6) {
                dir.normalize();
                // болт лежить уздовж Y: довжина 1.4, товщина 0.1
                mx.rotate(new Quaternionf().rotationTo(new org.joml.Vector3f(0, 1, 0), dir)).scale(0.1f, 1.4f, 0.1f).translate(-0.5f, -0.5f, -0.5f);
            }
        } else if (p.type.equals("pellet")) {
            mx.scale(0.14f).translate(-0.5f, -0.5f, -0.5f);
        } else if (p.type.equals("ball")) {
            mx.scale(0.55f).translate(-0.5f, -0.5f, -0.5f);
        } else {
            mx.scale(0.5f).translate(-0.5f, -0.5f, -0.5f);
        }
        p.disp.setTransformationMatrix(mx);
    }

    private void tickProjectiles() {
        for (int i = projs.size() - 1; i >= 0; i--) {
            Proj p = projs.get(i);
            if (!p.disp.isValid()) {
                projs.remove(i);
                continue;
            }
            p.age++;
            if (p.stuck) {
                if (--p.stuckTicks <= 0) {
                    p.disp.remove();
                    projs.remove(i);
                }
                continue;
            }
            World w = p.disp.getWorld();
            if (ships != null) {
                ShipMachine hitShip = ships.shipAt(p.pos, w, p.src, p.age);
                if (hitShip != null) {
                    impact(p, p.pos.toLocation(w), null);
                    p.disp.remove();
                    projs.remove(i);
                    continue;
                }
            }
            p.vel.setY(p.vel.getY() - p.gravity);
            p.vel.multiply(0.995);
            double dist = p.vel.length();
            Location from = p.pos.toLocation(w);
            RayTraceResult r = dist > 1e-6 ? w.rayTrace(from, p.vel.clone().normalize(), dist, FluidCollisionMode.NEVER, true, 0.25,
                    en -> en instanceof LivingEntity && !(en instanceof org.bukkit.entity.ArmorStand) && !(en instanceof org.bukkit.entity.Shulker)
                            && !en.getUniqueId().equals(p.owner)) : null;
            if (r != null) {
                Vector hp = r.getHitPosition();
                impact(p, hp.toLocation(w), r.getHitEntity());
                if (p.type.equals("bolt") && r.getHitEntity() == null) {
                    p.pos = hp;
                    p.disp.teleport(hp.toLocation(w));
                    p.stuck = true;
                    p.stuckTicks = 100;
                    continue;
                }
                p.disp.remove();
                projs.remove(i);
                continue;
            }
            p.pos.add(p.vel);
            if (p.age > (p.type.equals("pellet") ? 40 : 400) || p.pos.getY() < w.getMinHeight() - 10) {
                p.disp.remove();
                projs.remove(i);
                continue;
            }
            p.disp.teleport(p.pos.toLocation(w));
            if (p.type.equals("bolt") && p.age % 2 == 0) orient(p);
            if (p.type.equals("greek")) w.spawnParticle(Particle.FLAME, p.pos.toLocation(w), 3, 0.08, 0.08, 0.08, 0.01);
            else if (p.type.equals("lime")) w.spawnParticle(Particle.CLOUD, p.pos.toLocation(w), 1, 0.05, 0.05, 0.05, 0.01);
            else if (!p.type.equals("bolt") && !p.type.equals("pellet")) w.spawnParticle(Particle.SMOKE_NORMAL, p.pos.toLocation(w), 1, 0, 0, 0, 0);
        }
    }

    private void cloud(World w, Location at, float radius, int ticks, org.bukkit.Color color, Particle particle, org.bukkit.potion.PotionEffect... effects) {
        w.spawn(at, org.bukkit.entity.AreaEffectCloud.class, c -> {
            c.setRadius(radius);
            c.setDuration(ticks);
            c.setRadiusPerTick(-radius / ticks * 0.6f);
            c.setColor(color);
            c.setParticle(particle);
            c.setReapplicationDelay(20);
            c.setPersistent(false);
            c.addScoreboardTag("mbsiege");
            for (org.bukkit.potion.PotionEffect e : effects) c.addCustomEffect(e, true);
        });
    }

    private void tickZones() {
        for (int i = zones.size() - 1; i >= 0; i--) {
            Zone z = zones.get(i);
            z.ttl--;
            if (z.ttl == 0) {
                // шар догорів: прибираємо вогонь, що лишився (щоб не залишав пожеж)
                for (org.bukkit.block.Block fb : z.fires) if (fb.getType() == Material.FIRE) fb.setType(Material.AIR);
                z.fires.clear();
            }
            if (z.ttl <= -100 || z.w == null) {
                zones.remove(i);
                continue;
            }
            if (z.ttl <= 0) continue;
            double zr = d("greek-radius", 5);
            if (z.ttl % 4 == 0) {
                int n = (int) Math.min(40, 6 + zr * 3);
                for (int k = 0; k < n; k++) {
                    double a2 = rnd.nextDouble() * Math.PI * 2, rr = Math.sqrt(rnd.nextDouble()) * zr;
                    z.w.spawnParticle(Particle.FLAME, z.c.clone().add(Math.cos(a2) * rr, 0.15, Math.sin(a2) * rr), 1, 0.1, 0.05, 0.1, 0.01);
                }
                z.w.spawnParticle(Particle.SMOKE_NORMAL, z.c.clone().add(0, 0.6, 0), 3, zr * 0.4, 0.3, zr * 0.4, 0.01);
            }
            if (z.ttl % 10 == 0) {
                double r = zr;
                Player ow = z.owner == null ? null : Bukkit.getPlayer(z.owner);
                for (Entity en : z.w.getNearbyEntities(z.c, r, 2, r)) {
                    if (en instanceof LivingEntity le && !(en instanceof org.bukkit.entity.ArmorStand) && !(en instanceof org.bukkit.entity.Shulker)) {
                        if (le.getLocation().distanceSquared(z.c) <= r * r) le.setFireTicks((int) d("greek-ignite-ticks", 200) / 2);
                    }
                }
                if (ships != null) ships.hitAt(z.c, ships.dmg("greek-burn"), null, z.owner);
                z.w.playSound(z.c, Sound.BLOCK_FIRE_AMBIENT, 1.0f, 0.8f);
            }
        }
    }

    private void impact(Proj p, Location at, Entity hitEntity) {
        World w = at.getWorld();
        boolean breakBlocks = plugin.getConfig().getBoolean("siege.block-damage", true);
        Player owner = p.owner == null ? null : Bukkit.getPlayer(p.owner);
        switch (p.type) {
            case "bolt" -> {
                w.playSound(at, Sound.ENTITY_ARROW_HIT, 1.2f, 0.7f);
                if (hitEntity instanceof LivingEntity le) {
                    double dmg = d("bolt-damage", 16);
                    if (owner != null) le.damage(dmg, owner);
                    else le.damage(dmg);
                    le.setVelocity(p.vel.clone().normalize().multiply(0.6).setY(0.2));
                }
            }
            case "ball" -> w.createExplosion(at, (float) d("ball-power", 3.5), false, breakBlocks, owner);
            case "pellet" -> {
                w.playSound(at, Sound.ENTITY_ARROW_HIT, 0.5f, 1.4f);
                w.spawnParticle(Particle.CRIT, at, 3, 0.05, 0.05, 0.05, 0.05);
                if (hitEntity instanceof LivingEntity le) {
                    double dmg = d("pellet-damage", 4);
                    boolean kill = false;
                    if (p.volley != 0) {
                        Map<UUID, Boolean> vm = volleys.computeIfAbsent(p.volley, k -> new HashMap<>());
                        Boolean roll = vm.get(le.getUniqueId());
                        if (roll == null) {
                            roll = rnd.nextDouble() < d("grape-kill-chance", 0.5);
                            vm.put(le.getUniqueId(), roll);
                            kill = roll;
                        }
                    }
                    if (kill) {
                        dmg = 10000;
                        if (le instanceof Player) w.spawnParticle(Particle.CRIT, at, 12, 0.3, 0.5, 0.3, 0.1);
                    }
                    if (owner != null) le.damage(dmg, owner);
                    else le.damage(dmg);
                }
            }
            case "greek" -> {
                w.playSound(at, Sound.ITEM_FIRECHARGE_USE, 1.8f, 0.6f);
                w.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.0f, 1.3f);
                double r = d("greek-radius", 5);
                int ign = (int) d("greek-ignite-ticks", 200);
                int pn = (int) Math.min(300, 40 + r * r * 4);
                for (int k = 0; k < pn; k++) {
                    double a2 = rnd.nextDouble() * Math.PI * 2, rr = Math.sqrt(rnd.nextDouble()) * r;
                    w.spawnParticle(Particle.FLAME, at.clone().add(Math.cos(a2) * rr, 0.2, Math.sin(a2) * rr), 1, 0.1, 0.1, 0.1, 0.01);
                }
                for (Entity en : w.getNearbyEntities(at, r, r, r)) {
                    if (en instanceof LivingEntity le && !(en instanceof org.bukkit.entity.ArmorStand) && !(en instanceof org.bukkit.entity.Shulker)) {
                        if (le.getLocation().distanceSquared(at) > r * r) continue;
                        le.setFireTicks(ign);
                        double dm = d("greek-damage", 5);
                        if (dm > 0) {
                            if (owner != null) le.damage(dm, owner);
                            else le.damage(dm);
                        }
                    }
                }
                final List<org.bukkit.block.Block> fireBlocks = new ArrayList<>();
                if (breakBlocks) {
                    // шар вогню: вогонь на кожній вільній поверхні в колі
                    double dens = Math.max(0, Math.min(1, d("greek-fire-density", 0.7)));
                    int ri = (int) Math.ceil(r);
                    for (int dx = -ri; dx <= ri; dx++) {
                        for (int dz = -ri; dz <= ri; dz++) {
                            if (dx * dx + dz * dz > r * r || rnd.nextDouble() > dens) continue;
                            for (int dy = 3; dy >= -3; dy--) {
                                org.bukkit.block.Block b = at.clone().add(dx, dy, dz).getBlock();
                                if (b.getType().isAir() && b.getRelative(0, -1, 0).getType().isSolid()) {
                                    b.setType(Material.FIRE);
                                    fireBlocks.add(b);
                                    break;
                                }
                            }
                        }
                    }
                }
                Zone z = new Zone();
                z.w = w;
                z.c = at.clone();
                z.ttl = (int) (d("greek-seconds", 12) * 20);
                z.type = "greek";
                z.owner = p.owner;
                z.fires.addAll(fireBlocks);
                zones.add(z);
            }
            case "lime" -> {
                w.playSound(at, Sound.BLOCK_POWDER_SNOW_BREAK, 1.6f, 0.6f);
                w.spawnParticle(Particle.CLOUD, at, 50, 1.0, 0.5, 1.0, 0.02);
                cloud(w, at, (float) d("lime-radius", 4.5), (int) (d("lime-seconds", 7) * 20), org.bukkit.Color.WHITE, Particle.CLOUD,
                        new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.BLINDNESS, (int) d("lime-blind-ticks", 100), 0),
                        new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SLOW, (int) d("lime-slow-ticks", 100), (int) d("lime-slow-level", 1)));
            }
            default -> w.createExplosion(at, (float) d("stone-power", 2.0), false, breakBlocks, owner);
        }
        if (ships != null) ships.projectileImpact(at, p.type, p.src, p.owner, p.age);
    }
}
