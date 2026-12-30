package dev.mbcombat;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Один корабель у світі: сутності, фізика руху, керування, гармати, пошкодження. */
final class ShipMachine {
    private static final int ACTIVE = 6;      // тіків після останнього кліку, коли утримання ще діє
    private static final int FRAME = 3;

    private static final class Hold {
        ShipDefs.SRole role;
        int idx;
        long start, last;
    }

    final MbCombat plugin;
    final ShipManager mgr;
    final ShipDefs.Ship def;
    final World world;
    double x, y, z;
    float yaw;
    double v;
    double hp;
    double sailTarget, sailCur;
    private double rowSm;
    boolean anchored;
    double helm;
    int sailColor = 0xF2F2F2;
    int accentColor = 0xB02E26;
    boolean sinking;
    double sinkP;
    final UUID uid = UUID.randomUUID();

    private final Map<String, Double> vars = new HashMap<>();
    final List<ItemDisplay> disp = new ArrayList<>();
    final List<Interaction> hit = new ArrayList<>();
    final List<ArmorStand> seats = new ArrayList<>();
    private final Map<UUID, Pad> pads = new HashMap<>();
    private boolean padWatch;
    private double ax, ay, az;

    private final int nc;
    final int[] cstage;
    private final long[] cfuse;
    private final double[] ctamp;
    private final double[] crec;
    private final UUID[] cowner;
    final String[] ctype;
    private final Map<UUID, Hold> holds = new HashMap<>();
    private final Map<UUID, Long> pickStart = new HashMap<>();
    private long oarL = -100, oarR = -100;
    private double phaseL, phaseR, anchorY, bobT, bobAmp;
    private int sigHash = Integer.MIN_VALUE;
    private boolean forceRender = true;
    private boolean catchUp;
    private boolean reanchor;
    private long lastBump;
    private double lastX, lastZ;
    private float lastYaw;
    private boolean entitiesMoved = true;

    ShipMachine(MbCombat plugin, ShipManager mgr, ShipDefs.Ship def, Location at, float yaw) {
        this.plugin = plugin;
        this.mgr = mgr;
        this.def = def;
        this.world = at.getWorld();
        this.x = at.getX();
        this.y = at.getY();
        this.z = at.getZ();
        this.yaw = yaw;
        this.hp = def.hp * mgr.hpMult();
        this.nc = def.cannons.size();
        cstage = new int[nc];
        cfuse = new long[nc];
        ctamp = new double[nc];
        crec = new double[nc];
        cowner = new UUID[nc];
        ctype = new String[nc];
        Arrays.fill(cfuse, -1);
        lastX = x;
        lastZ = z;
        lastYaw = yaw;
    }

    // ===================== геометрія =====================

    Location toWorld(Vector3f v) {
        return toWorld(v, x, y, z, yaw);
    }

    static Location toWorldAt(World w, Vector3f v, double x, double y, double z, float yaw) {
        double r = Math.toRadians(yaw);
        double c = Math.cos(r), s = Math.sin(r);
        return new Location(w, x + v.x * c - v.z * s, y + v.y, z + v.x * s + v.z * c);
    }

    private Location toWorld(Vector3f v, double x, double y, double z, float yaw) {
        return toWorldAt(world, v, x, y, z, yaw);
    }

    Vector3f toLocal(double wx, double wy, double wz) {
        double r = Math.toRadians(yaw);
        double c = Math.cos(r), s = Math.sin(r);
        double dx = wx - x, dz = wz - z;
        return new Vector3f((float) (dx * c + dz * s), (float) (wy - y), (float) (-dx * s + dz * c));
    }

    private Vector wdir(Vector3f d) {
        double r = Math.toRadians(yaw);
        double c = Math.cos(r), s = Math.sin(r);
        return new Vector(d.x * c - d.z * s, 0, d.x * s + d.z * c);
    }

    /** Чи точка (світові координати) всередині корпусу (для влучань снарядів). */
    boolean contains(Vector p, double inflate) {
        if (sinking) return false;
        Vector3f l = toLocal(p.getX(), p.getY(), p.getZ());
        return Math.abs(l.x) <= def.beam / 2 + inflate && Math.abs(l.z) <= def.length / 2 + inflate
                && l.y >= -0.7 - inflate && l.y <= def.deckY + 2.4 + inflate;
    }

    /** Висота палуби під точкою (локальні координати) або NaN. */
    private double deckTop(double lx, double lz, double ly) {
        double best = Double.NaN;
        for (ShipDefs.Deck d : def.decks) {
            if (lx < d.x0 - 0.35 || lx > d.x1 + 0.35 || lz < d.z0 - 0.35 || lz > d.z1 + 0.35) continue;
            if (d.top > ly + 0.7) continue;
            if (Double.isNaN(best) || d.top > best) best = d.top;
        }
        return best;
    }

    private boolean onDeck(Player p) {
        Vector3f l = toLocal(p.getLocation().getX(), p.getLocation().getY(), p.getLocation().getZ());
        return Math.abs(l.x) <= def.beam / 2 + 0.4 && Math.abs(l.z) <= def.length / 2 + 0.4 && l.y >= -0.4 && l.y <= def.deckY + 5;
    }

    private static boolean waterAt(Block b) {
        Material m = b.getType();
        if (m == Material.WATER || m == Material.BUBBLE_COLUMN || m == Material.KELP || m == Material.KELP_PLANT
                || m == Material.SEAGRASS || m == Material.TALL_SEAGRASS) return true;
        return b.getBlockData() instanceof org.bukkit.block.data.Waterlogged w && w.isWaterlogged();
    }

    /** Чи може корабель стояти в такому положенні (вода під корпусом, вільно над водою). */
    boolean fits(double nx, double nz, float nyaw) {
        double L = def.length, B = def.beam;
        double[][] pts = {
                {0, L / 2 - 0.3}, {0, -L / 2 + 0.3}, {0, 0}, {0, L / 4}, {0, -L / 4},
                {B * 0.38, 0}, {-B * 0.38, 0}, {B * 0.36, L / 4}, {-B * 0.36, L / 4}, {B * 0.36, -L / 4}, {-B * 0.36, -L / 4},
                {B * 0.2, L / 2 - 1.0}, {-B * 0.2, L / 2 - 1.0}, {B * 0.3, -L / 2 + 1.0}, {-B * 0.3, -L / 2 + 1.0}};
        for (double[] p : pts) {
            Location l = toWorldAt(world, new Vector3f((float) p[0], 0, (float) p[1]), nx, y, nz, nyaw);
            if (!world.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) return false;
            if (!waterAt(world.getBlockAt(l.getBlockX(), (int) Math.floor(y - 0.35 - def.lift), l.getBlockZ())) && !waterAt(world.getBlockAt(l.getBlockX(), (int) Math.floor(y - 0.35), l.getBlockZ()))) return false;
            for (double h : new double[]{0.6, 1.7}) {
                Block b = world.getBlockAt(l.getBlockX(), (int) Math.floor(y + h), l.getBlockZ());
                if (!b.isPassable() && !waterAt(b)) return false;
            }
        }
        return true;
    }

    // ===================== створення =====================

    private void applyVars() {
        vars.put("sail", 0.08 + 0.92 * sailCur);
        vars.put("trim", 0.0);
        vars.put("wheel", helm * 270);
        vars.put("tiller", helm * 28);
        vars.put("rudder", helm * 28);
        vars.put("anchorY", anchorY);
        vars.put("rowL", 0.0);
        vars.put("rowR", 0.0);
        for (int i = 0; i < nc; i++) vars.put("rec" + i, crec[i]);
    }

    void spawn() {
        remove();
        applyVars();
        sailCur = sailTarget;
        anchorY = anchored ? 1.6 : 0;
        ax = x;
        ay = y;
        az = z;
        Location base = new Location(world, x, y, z);
        for (SiegeDefs.Part p : def.parts) {
            final ItemStack partItem = partItem(p.key);
            ItemDisplay d = world.spawn(base, ItemDisplay.class, bd -> {
                bd.setItemStack(partItem);
                bd.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                bd.setPersistent(false);
                bd.addScoreboardTag("mbship");
                bd.addScoreboardTag("mbsiege");
                bd.setDisplayWidth(70f);
                bd.setDisplayHeight(40f);
                bd.setViewRange(mgr.viewRange());
                bd.setInterpolationDuration(FRAME);
                bd.setInterpolationDelay(0);
            });
            disp.add(d);
        }
        for (ShipDefs.SBox b : def.boxes) {
            Location l = toWorld(b.center);
            float w = Math.max(b.size.x, b.size.z);
            float h = b.size.y;
            l.setY(l.getY() - h / 2.0);
            Interaction in = world.spawn(l, Interaction.class, i -> {
                i.setInteractionWidth(w);
                i.setInteractionHeight(h);
                i.setResponsive(true);
                i.setPersistent(false);
                i.addScoreboardTag("mbship");
                i.addScoreboardTag("mbsiege");
            });
            hit.add(in);
        }
        for (ShipDefs.Seat s : def.seats) {
            Location sl = toWorld(s.pos);
            sl.setY(sl.getY() + mgr.siege.seatOffset());
            sl.setYaw(yaw);
            ArmorStand a = world.spawn(sl, ArmorStand.class, as -> {
                as.setMarker(true);
                as.setInvisible(true);
                as.setGravity(false);
                as.setSmall(true);
                as.setInvulnerable(true);
                as.setPersistent(false);
                as.addScoreboardTag("mbship");
                as.addScoreboardTag("mbsiege");
            });
            seats.add(a);
        }
        forceRender = true;
        render(true);
    }

    private boolean activeNow = true;
    private long activeCheck = -100;

    /** Корабель тікає тільки коли гравець у радіусі `ships.active-chunks` чанків (враховуючи півдовжини корабля). */
    boolean isActive(long tick) {
        if (tick - activeCheck >= 10) {
            activeCheck = tick;
            boolean now = nearPlayer(mgr.activeChunks() * 16.0 + def.length / 2);
            if (!now && activeNow) removeAllPads();
            activeNow = now;
        }
        return activeNow;
    }

    private boolean nearPlayer(double radius) {
        double r2 = radius * radius;
        for (Player p : world.getPlayers()) {
            double dx = p.getLocation().getX() - x, dz = p.getLocation().getZ() - z;
            if (dx * dx + dz * dz <= r2) return true;
        }
        return false;
    }

    /** Опора під ногами одного гравця: n×n невидимих човнів (або шалкерів) на рівні палуби. */
    private static final class Pad {
        final List<Entity> tiles = new ArrayList<>();
        double lx, lz, top;
        long last;
    }

    private int padN() {
        return mgr.padSize();
    }

    private double padSp() {
        return mgr.floorBoats() ? Math.min(mgr.floorSpacing(), 1.36) : mgr.floorCarts() ? Math.min(mgr.floorSpacing(), 0.95) : mgr.floorSpacing();
    }

    private Entity makeTile(Location at) {
        if (mgr.floorCarts()) {
            return world.spawn(at, org.bukkit.entity.Minecart.class, mc -> {
                mc.setGravity(false);
                mc.setSilent(true);
                mc.setInvulnerable(true);
                mc.setPersistent(false);
                mc.setSlowWhenEmpty(false);
                mc.addScoreboardTag("mbship");
                mc.addScoreboardTag("mbsiege");
                mc.addScoreboardTag("mbfloor");
            });
        }
        if (mgr.floorBoats()) {
            org.bukkit.entity.Boat.Type bt = mgr.floorBoatType();
            return world.spawn(at, org.bukkit.entity.Boat.class, bo -> {
                bo.setBoatType(bt);
                bo.setGravity(false);
                bo.setSilent(true);
                bo.setInvulnerable(true);
                bo.setPersistent(false);
                bo.setWorkOnLand(true);
                bo.addScoreboardTag("mbship");
                bo.addScoreboardTag("mbsiege");
                bo.addScoreboardTag("mbfloor");
            });
        }
        return world.spawn(at, Shulker.class, sh -> {
            sh.setAI(false);
            sh.setSilent(true);
            sh.setGravity(false);
            sh.setInvulnerable(true);
            sh.setInvisible(true);
            sh.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY, Integer.MAX_VALUE, 0, false, false, false));
            sh.setPersistent(false);
            sh.setCollidable(true);
            sh.setColor(org.bukkit.DyeColor.BLACK);
            sh.addScoreboardTag("mbship");
            sh.addScoreboardTag("mbsiege");
            sh.addScoreboardTag("mbfloor");
        });
    }

    private void placePad(Pad pd, boolean zeroVel) {
        int n = padN();
        double sp = padSp();
        boolean boats = mgr.floorBoats();
        double dyT = boats ? 0.5625 : mgr.floorCarts() ? 0.7 : 1.0;
        int i = 0;
        for (int a = 0; a < n; a++) {
            for (int b = 0; b < n; b++) {
                double tx = pd.lx + (a - (n - 1) / 2.0) * sp;
                double tz = pd.lz + (b - (n - 1) / 2.0) * sp;
                Location at = toWorld(new Vector3f((float) tx, (float) (pd.top - dyT), (float) tz));
                if (i < pd.tiles.size()) {
                    Entity e = pd.tiles.get(i);
                    if (e.isValid()) {
                        e.teleport(at);
                        if (zeroVel) e.setVelocity(new Vector(0, 0, 0));
                    }
                } else {
                    pd.tiles.add(makeTile(at));
                }
                i++;
            }
        }
    }

    private void removePad(Pad pd) {
        for (Entity e : pd.tiles) if (e != null) e.remove();
        pd.tiles.clear();
    }

    private void removeAllPads() {
        for (Pad pd : pads.values()) removePad(pd);
        pads.clear();
    }

    /** Опори під гравцями: з'являються тільки під тими, хто на палубі; висота = палуба (стрибок опору не піднімає). */
    private void updatePads(long tick, boolean moved) {
        if (sinking) return;
        if (tick % 10 == (uid.hashCode() & 7) || padWatch && pads.isEmpty() && tick % 10 == 0) padWatch = nearPlayer(def.length / 2 + 10);
        if (!padWatch && pads.isEmpty()) return;
        if (padWatch && tick % 2 == 0) {
            for (Player p : world.getPlayers()) {
                if (p.getVehicle() != null || p.isFlying() || p.isDead() || pads.containsKey(p.getUniqueId()) || !onDeck(p)) continue;
                Vector3f l = toLocal(p.getLocation().getX(), p.getLocation().getY(), p.getLocation().getZ());
                double top = deckTop(l.x, l.z, l.y);
                if (Double.isNaN(top) || l.y > top + 1.6) continue;
                Pad pd = new Pad();
                pd.lx = l.x;
                pd.lz = l.z;
                pd.top = top;
                pd.last = tick;
                pads.put(p.getUniqueId(), pd);
                placePad(pd, true);
            }
        }
        for (var it = pads.entrySet().iterator(); it.hasNext(); ) {
            var en = it.next();
            Pad pd = en.getValue();
            Player p = org.bukkit.Bukkit.getPlayer(en.getKey());
            boolean ok = p != null && p.isOnline() && p.getWorld() == world && p.getVehicle() == null && !p.isFlying() && !p.isDead() && onDeck(p);
            if (!ok) {
                if (p == null || tick - pd.last > 12) {
                    removePad(pd);
                    it.remove();
                }
                continue;
            }
            pd.last = tick;
            Vector3f l = toLocal(p.getLocation().getX(), p.getLocation().getY(), p.getLocation().getZ());
            boolean changed = false;
            if (Math.abs(l.x - pd.lx) > 0.3 || Math.abs(l.z - pd.lz) > 0.3) {
                pd.lx = l.x;
                pd.lz = l.z;
                changed = true;
            }
            // висоту оновлюємо тільки коли гравець на землі/біля палуби - у стрибку опора лишається на палубі
            if (l.y <= pd.top + 0.2) {
                double top = deckTop(l.x, l.z, l.y);
                if (!Double.isNaN(top) && Math.abs(top - pd.top) > 0.01) {
                    pd.top = top;
                    changed = true;
                }
            }
            if (changed || (moved && (mgr.padUpdate() <= 1 || tick % mgr.padUpdate() == 0))) placePad(pd, tick % 4 == 0);
            else if (tick % 8 == 0) for (Entity e : pd.tiles) e.setVelocity(new Vector(0, 0, 0));
        }
    }

    private ItemStack partItem(String key) {
        if (!key.startsWith("SAIL")) return mgr.siege.partItem(key);
        Integer cmd = SiegePartIds.CMD.get(key);
        ItemStack it = new ItemStack(Material.LEATHER_HORSE_ARMOR);
        org.bukkit.inventory.meta.LeatherArmorMeta m = (org.bukkit.inventory.meta.LeatherArmorMeta) it.getItemMeta();
        if (cmd != null) m.setCustomModelData(cmd);
        m.setColor(org.bukkit.Color.fromRGB(key.startsWith("SAIL2:") ? accentColor : sailColor));
        it.setItemMeta(m);
        return it;
    }

    private boolean hasAccent() {
        for (SiegeDefs.Part pt : def.parts) if (pt.key.startsWith("SAIL2:")) return true;
        return false;
    }

    private void dyeSail(Player p, ItemStack hand, boolean accent) {
        if (accent && !hasAccent()) {
            say(p, "no-accent", "На цьому вітрилі немає візерунка");
            return;
        }
        String n = hand.getType().name();
        org.bukkit.DyeColor dc;
        try {
            dc = org.bukkit.DyeColor.valueOf(n.substring(0, n.length() - 4));
        } catch (IllegalArgumentException ex) {
            return;
        }
        int rgb = dc.getColor().asRGB();
        if (dc == org.bukkit.DyeColor.WHITE) rgb = 0xF2F2F2;
        if (rgb == (accent ? accentColor : sailColor)) {
            say(p, "sail-same-color", "Вітрило вже такого кольору");
            return;
        }
        if (p.getGameMode() != org.bukkit.GameMode.CREATIVE) hand.setAmount(hand.getAmount() - 1);
        if (accent) accentColor = rgb;
        else sailColor = rgb;
        String pre = accent ? "SAIL2:" : "SAIL:";
        for (int i = 0; i < def.parts.size() && i < disp.size(); i++) {
            SiegeDefs.Part pt = def.parts.get(i);
            if (pt.key.startsWith(pre) && disp.get(i).isValid()) disp.get(i).setItemStack(partItem(pt.key));
        }
        world.playSound(toWorld(new Vector3f(0, 2f, 0)), Sound.ITEM_DYE_USE, 1f, 1f);
        say(p, "sail-dyed", "Вітрило пофарбовано");
        mgr.save();
    }

    void remove() {
        for (Entity e : disp) if (e != null) e.remove();
        for (Entity e : hit) if (e != null) e.remove();
        removeAllPads();
        for (ArmorStand a : seats) {
            if (a == null) continue;
            a.eject();
            a.remove();
        }
        disp.clear();
        hit.clear();
        seats.clear();
    }

    boolean alive() {
        if (disp.isEmpty()) return false;
        for (ItemDisplay d : disp) if (!d.isValid()) return false;
        for (Interaction i : hit) if (!i.isValid()) return false;
        for (ArmorStand a : seats) if (!a.isValid()) return false;
        return true;
    }

    // ===================== відображення =====================

    private Matrix4f groupMatrix(String name) {
        if (name == null) return new Matrix4f();
        SiegeDefs.Group g = def.groups.get(name);
        if (g == null) return new Matrix4f();
        Matrix4f parent = groupMatrix(g.parent);
        double val = vars.getOrDefault(g.var, 0.0);
        switch (g.type) {
            case SLIDE:
                return parent.translate(g.axis.x * (float) val, g.axis.y * (float) val, g.axis.z * (float) val);
            case SCALE:
                return parent.translate(g.pivot)
                        .scale(1f + (float) (val - 1) * g.axis.x, 1f + (float) (val - 1) * g.axis.y, 1f + (float) (val - 1) * g.axis.z)
                        .translate(-g.pivot.x, -g.pivot.y, -g.pivot.z);
            default:
                return parent.translate(g.pivot).rotate((float) Math.toRadians(val), g.axis).translate(-g.pivot.x, -g.pivot.y, -g.pivot.z);
        }
    }

    private double windRel() {
        double d = mgr.windYaw() - yaw;
        while (d > 180) d -= 360;
        while (d < -180) d += 360;
        return d;
    }

    private void updateVars() {
        vars.put("sail", 0.08 + 0.92 * sailCur);
        vars.put("trim", -Math.max(-55, Math.min(55, windRel() * 0.5)));
        vars.put("wheel", helm * 270);
        vars.put("tiller", helm * 28);
        vars.put("rudder", helm * 28);
        vars.put("anchorY", anchorY);
        for (int i = 0; i < def.oarsPerSide; i++) {
        }
        vars.put("rowL", 24 * Math.sin(phaseL));
        vars.put("rowR", -24 * Math.sin(phaseR));
        for (int i = 0; i < nc; i++) vars.put("rec" + i, crec[i]);
    }

    /** Малювання: displays стоять у якорі, а зсув і поворот передаються матрицею (плавно, без телепортів). */
    private void render(boolean force) {
        updateVars();
        bobT += 1;
        double roll = Math.toRadians(1.3 * bobAmp * Math.sin(bobT / 17.0)) + Math.toRadians(sinkP * 28);
        double pitch = Math.toRadians(0.9 * bobAmp * Math.sin(bobT / 23.0)) + Math.toRadians(sinkP * 10);
        double dy = -sinkP * (def.deckY + 2.5);
        if (Math.abs(x - ax) > 10 || Math.abs(z - az) > 10) reanchor = true;
        double[] key = {x, y, z, yaw, vars.get("sail"), vars.get("trim"), helm, phaseL, phaseR, anchorY, roll, pitch, dy};
        int h = Arrays.hashCode(Arrays.stream(key).mapToLong(d -> Math.round(d * 40)).toArray()) * 31 + Arrays.hashCode(crec);
        if (!force && !forceRender && h == sigHash && !reanchor) return;
        sigHash = h;
        forceRender = false;
        int dur = catchUp ? 0 : mgr.renderInterval();
        catchUp = false;
        if (reanchor) {
            ax = x;
            ay = y;
            az = z;
            Location base = new Location(world, x, y, z);
            for (ItemDisplay d : disp) if (d.isValid()) d.teleport(base);
            reanchor = false;
            dur = 0;
        }
        Matrix4f base = new Matrix4f().translate((float) (x - ax), (float) (y - ay + dy), (float) (z - az))
                .rotateY((float) -Math.toRadians(yaw)).rotateX((float) pitch).rotateZ((float) roll);
        Map<String, Matrix4f> cache = new HashMap<>();
        for (int i = 0; i < def.parts.size() && i < disp.size(); i++) {
            SiegeDefs.Part p = def.parts.get(i);
            ItemDisplay d = disp.get(i);
            if (!d.isValid()) continue;
            Matrix4f gm = p.group == null ? new Matrix4f() : cache.computeIfAbsent(p.group, this::groupMatrix);
            Matrix4f m = new Matrix4f(base).mul(gm).translate(p.center).rotate(p.rot);
            if (p.loadedOnly && !cannonLoaded(p.group)) m.scale(0f, 0f, 0f);
            else m.scale(p.k);
            d.setInterpolationDuration(dur);
            d.setInterpolationDelay(0);
            d.setTransformationMatrix(m);
        }
    }

    private boolean cannonLoaded(String group) {
        if (group == null || !group.startsWith("c")) return false;
        try {
            int i = Integer.parseInt(group.substring(1));
            return i < nc && cstage[i] >= 3;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private boolean viewed = true;
    private boolean wasAsleep;

    private double viewBlocks() {
        return mgr.viewRange() * 64.0 + def.length / 2 + 8;
    }

    private void reposition() {
        for (int i = 0; i < hit.size() && i < def.boxes.size(); i++) {
            Interaction in = hit.get(i);
            if (!in.isValid()) continue;
            ShipDefs.SBox b = def.boxes.get(i);
            Location l = toWorld(b.center);
            l.setY(l.getY() - b.size.y / 2.0);
            in.teleport(l);
        }
        for (int i = 0; i < seats.size() && i < def.seats.size(); i++) {
            ArmorStand a = seats.get(i);
            if (!a.isValid()) continue;
            Location sl = toWorld(def.seats.get(i).pos);
            sl.setY(sl.getY() + mgr.siege.seatOffset());
            sl.setYaw(yaw);
            try {
                a.teleport(sl, TeleportFlag.EntityState.RETAIN_PASSENGERS);
            } catch (Throwable t) {
                List<Entity> pass = new ArrayList<>(a.getPassengers());
                for (Entity e : pass) a.removePassenger(e);
                a.teleport(sl);
                for (Entity e : pass) a.addPassenger(e);
            }
        }
    }

    // ===================== тік =====================

    private double sailSeconds() {
        return mgr.sailSeconds();
    }

    void tick(long tick) {
        if (!world.isChunkLoaded((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4)) return;
        if (sinking) {
            tickSink(tick);
            return;
        }
        // утримання
        for (var it = holds.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Hold h = e.getValue();
            if (tick - h.last > mgr.grace()) {
                it.remove();
                continue;
            }
            if (tick - h.last > ACTIVE) continue;
            switch (h.role) {
                case HELM_L -> helm = Math.max(-1, helm - 0.022);
                case HELM_R -> helm = Math.min(1, helm + 0.022);
                case HELM_C -> helm += Math.signum(-helm) * Math.min(Math.abs(helm), 0.05);
                case SAIL_UP -> sailTarget = Math.min(1, sailTarget + 1.0 / (sailSeconds() * 20));
                case SAIL_DOWN -> sailTarget = Math.max(0, sailTarget - 1.0 / (sailSeconds() * 20));
                case OAR_L -> oarL = tick;
                case OAR_R -> oarR = tick;
                default -> {
                }
            }
        }
        pickStart.keySet().removeIf(u -> {
            Hold h = holds.get(u);
            return h == null || tick - h.last > mgr.grace();
        });
        // парус
        if (sailCur < sailTarget) sailCur = Math.min(sailTarget, sailCur + 1.0 / (sailSeconds() * 20));
        else if (sailCur > sailTarget) sailCur = Math.max(sailTarget, sailCur - 1.0 / (sailSeconds() * 20));
        // якір
        double ay2 = anchored ? 1.6 : 0;
        if (anchorY < ay2) anchorY = Math.min(ay2, anchorY + 0.08);
        else if (anchorY > ay2) anchorY = Math.max(ay2, anchorY - 0.08);

        // швидкість
        double max = def.maxSpeed * mgr.speedMult();
        double sailT = 0;
        if (def.hasSail) {
            double d = Math.toRadians(windRel());
            double wf = def.sailFloor + (1 - def.sailFloor) * Math.pow((1 + Math.cos(d)) / 2, 0.7);
            sailT = max * sailCur * wf;
        }
        double rowT = 0;
        double rowTarget = 0;
        boolean rowingL = false, rowingR = false;
        double torque = 0;
        Player hs = helmSitter();
        int seated = 0;
        for (ArmorStand st : seats) if (!st.getPassengers().isEmpty()) seated++;
        // кораблі з веслами: стерновий на місці біля керма керує поглядом і підгрібає сам
        if (def.oarsPerSide > 0 && hs != null) {
            double diff = hs.getLocation().getYaw() - yaw;
            while (diff > 180) diff -= 360;
            while (diff < -180) diff += 360;
            double tgt = Math.max(-1, Math.min(1, diff / 40.0));
            helm += Math.max(-0.12, Math.min(0.12, tgt - helm));
        }
        if (def.directOars) {
            rowingL = tick - oarL <= ACTIVE;
            rowingR = tick - oarR <= ACTIVE;
            double frac = (rowingL ? 0.5 : 0) + (rowingR ? 0.5 : 0);
            if (hs != null) {
                double auto = Math.min(0.6, 0.45 + 0.05 * Math.min(3, seated - 1));
                frac = Math.min(1.0, frac + auto);
                rowingL = rowingR = true;
            } else {
                if (rowingL && !rowingR) torque = 1;
                if (rowingR && !rowingL) torque = -1;
            }
            rowTarget = frac;
        } else if (def.oarsPerSide > 0) {
            int tot = 0, occ = 0;
            for (int i = 0; i < def.seats.size(); i++) {
                if (!def.seats.get(i).rower) continue;
                tot++;
                if (i < seats.size() && !seats.get(i).getPassengers().isEmpty()) occ++;
            }
            double eff = (hs != null ? 0.35 : 0) + (tot > 0 ? (double) occ / tot * (hs != null ? 0.65 : 1.0) : 0);
            if (eff > 0) {
                rowTarget = Math.min(1, eff);
                rowingL = rowingR = true;
            }
        }
        // згладжуємо веслування, щоб уривчасті кліки (пінг) не давали ривків швидкості
        rowSm += (rowTarget - rowSm) * 0.12;
        if (rowSm < 0.002) rowSm = 0;
        rowT = max * (def.directOars ? 0.75 : 0.85) * rowSm;
        if (rowSm > 0.05) { rowingL = rowingR = rowingL || rowingR; }
        double target = anchored ? 0 : Math.min(max, sailT + rowT);
        double dv = target - v;
        v += Math.max(-0.02, Math.min(def.accel * mgr.accelMult(), dv));
        if (v < 0.002 && target == 0) v = 0;
        // повороти
        double sf = Math.min(1.0, v / (0.45 * max));
        double rate = helm * def.turnRate * sf + torque * def.turnRate * 0.8 * (rowingL != rowingR ? 1 : 0);
        double dyaw = rate * mgr.turnMult();
        // весла
        if (rowingL) phaseL += 0.16 + v * 1.1;
        else phaseL *= 0.9;
        if (rowingR) phaseR += 0.16 + v * 1.1;
        else phaseR *= 0.9;
        if (!def.directOars && rowingL) phaseR = phaseL;
        // біля нуля синусоїда при згасанні
        bobAmp += ((v > 0.02 ? Math.min(1, v / 0.12) : 0) - bobAmp) * 0.08;

        // рух
        double nyaw = yaw + dyaw;
        Vector f = new Vector(-Math.sin(Math.toRadians(nyaw)), 0, Math.cos(Math.toRadians(nyaw)));
        double nx = x + f.getX() * v, nz = z + f.getZ() * v;
        List<Player> carry = new ArrayList<>();
        List<Vector3f> loc = new ArrayList<>();
        boolean wantMove = v > 0.0005 || Math.abs(dyaw) > 0.0005;
        if (wantMove || tick % 10 == 0) {
            for (Player p : world.getPlayers()) {
                if (p.getVehicle() != null || p.isFlying()) continue;
                if (!onDeck(p)) continue;
                carry.add(p);
                loc.add(toLocal(p.getLocation().getX(), p.getLocation().getY(), p.getLocation().getZ()));
            }
        }
        boolean moved = false;
        if (v > 0.0005 || Math.abs(dyaw) > 0.0005) {
            if (fits(nx, nz, (float) nyaw)) {
                x = nx;
                z = nz;
                yaw = (float) nyaw;
                moved = true;
            } else if (Math.abs(dyaw) > 0 && fits(x, z, (float) nyaw) && v < 0.02) {
                yaw = (float) nyaw;
                moved = true;
            } else if (fits(nx, nz, yaw)) {
                x = nx;
                z = nz;
                moved = true;
            } else {
                if (v > 0.12 && tick - lastBump > 20) {
                    lastBump = tick;
                    world.playSound(toWorld(new Vector3f(0, 0.5f, (float) (def.length / 2))), Sound.BLOCK_WOOD_HIT, 1.4f, 0.6f);
                }
                v = 0;
            }
        }
        if (yaw > 180) yaw -= 360;
        if (yaw < -180) yaw += 360;
        if (moved) {
            // переносимо гравців разом із кораблем
            for (int i = 0; i < carry.size(); i++) {
                Player p = carry.get(i);
                Vector3f l = loc.get(i);
                double dt0 = deckTop(l.x, l.z, l.y);
                if (!Double.isNaN(dt0) && l.y < dt0 && l.y > dt0 - 1.1) l.y = (float) dt0;
                p.setFallDistance(0);
                Location nl = toWorld(l);
                nl.setYaw(p.getLocation().getYaw());
                nl.setPitch(p.getLocation().getPitch());
                if (nl.distanceSquared(p.getLocation()) > 1e-6) p.teleport(nl);
            }
            reposition();
        }
        if (!moved && tick % 4 == 0) {
            for (Player p : world.getPlayers()) {
                if (p.getVehicle() != null || p.isFlying() || !onDeck(p)) continue;
                Vector3f l = toLocal(p.getLocation().getX(), p.getLocation().getY(), p.getLocation().getZ());
                double dt0 = deckTop(l.x, l.z, l.y);
                if (!Double.isNaN(dt0) && l.y < dt0 - 0.02 && l.y > dt0 - 1.1) {
                    l.y = (float) dt0;
                    Location nl = toWorld(l);
                    nl.setYaw(p.getLocation().getYaw());
                    nl.setPitch(p.getLocation().getPitch());
                    p.teleport(nl);
                    p.setFallDistance(0);
                }
            }
        }
        // гармати
        for (int i = 0; i < nc; i++) {
            if (crec[i] > 0) crec[i] = Math.max(0, crec[i] - 0.035);
            if (cfuse[i] >= 0) {
                Location mz = toWorld(new Vector3f(def.cannons.get(i).pos).add(def.cannons.get(i).dir().mul(0.95f)));
                world.spawnParticle(Particle.SMOKE_NORMAL, mz, 1, 0.05, 0.05, 0.05, 0.005);
                if (tick >= cfuse[i]) {
                    cfuse[i] = -1;
                    fireCannon(i);
                }
            }
        }
        updatePads(tick, moved);
        // оновлення моделей - рідше, і лише якщо хтось дивиться
        if (tick % 20 == (uid.hashCode() & 7)) viewed = nearPlayer(viewBlocks());
        if (viewed) {
            if (wasAsleep) {
                wasAsleep = false;
                catchUp = true;
                forceRender = true;
            }
            if ((tick + (uid.hashCode() & 7)) % mgr.renderInterval() == 0) render(false);
        } else {
            wasAsleep = true;
        }
        if (tick % 10 == 0) hud(carry);
        if (v > 0.15 && tick % 6 == 0) {
            Location bow = toWorld(new Vector3f(0, 0.1f, (float) (def.length / 2 - 0.4)));
            world.spawnParticle(Particle.WATER_SPLASH, bow, 6, def.beam * 0.2, 0.1, 0.2, 0.05);
        }
    }

    private void hud(List<Player> onboard) {
        if (!mgr.hud()) return;
        double ws = Math.toRadians(windRel());
        String[] arr = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
        // стрілка: напрямок, куди дме вітер відносно носа (↑ = у ніс, тобто назад -> тут показуємо відносно корабля)
        int a = (int) Math.round(Math.toDegrees(ws) / 45.0);
        a = ((a % 8) + 8) % 8;
        double d = Math.abs(Math.toDegrees(ws));
        String kind = d < 45 ? "попутний" : d < 135 ? "боковий" : "зустрічний";
        StringBuilder bar = new StringBuilder();
        if (def.hasHelm || def.tiller) {
            int pos = (int) Math.round((helm + 1) / 2 * 8);
            for (int i = 0; i <= 8; i++) bar.append(i == pos ? "◆" : (i == 4 ? "|" : "-"));
        }
        String s = String.format(java.util.Locale.ROOT, "&e%.1f бл/с  &f%s  &bвітер %s %s  &7HP %d/%d",
                v * 20, def.hasSail ? "парус " + Math.round(sailCur * 100) + "%" : "", arr[a], kind, (int) hp, (int) (def.hp * mgr.hpMult()));
        if (bar.length() > 0) s += "  &6кермо [" + bar + "]";
        if (anchored) s += "  &c⚓";
        Component c = net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().deserialize(s);
        for (Player p : onboard) plugin.msg(p, c);
        for (ArmorStand st : seats) for (Entity e : st.getPassengers()) if (e instanceof Player p && !onboard.contains(p)) plugin.msg(p, c);
    }

    // ===================== клік =====================

    void click(Player p, ShipDefs.SRole role, int idx, long tick, ItemStack hand) {
        if (sinking) return;
        if (def.hasSail && role != ShipDefs.SRole.CANNON) {
            ItemStack off = p.getInventory().getItemInOffHand();
            if (off != null && off.getType().name().endsWith("_DYE")) {
                dyeSail(p, off, true);
                return;
            }
            if (hand != null && hand.getType().name().endsWith("_DYE")) {
                dyeSail(p, hand, false);
                return;
            }
        }
        // підняття: Shift + утримання
        if (p.isSneaking() && role != ShipDefs.SRole.SEAT) {
            pickup(p, tick);
            return;
        }
        Hold h = holds.get(p.getUniqueId());
        boolean cont = h != null && h.role == role && h.idx == idx && tick - h.last <= mgr.grace();
        long dt = cont ? Math.max(1, tick - h.last) : 4;
        if (!cont) {
            h = new Hold();
            h.role = role;
            h.idx = idx;
            h.start = tick;
        }
        h.last = tick;
        holds.put(p.getUniqueId(), h);
        switch (role) {
            case SEAT -> sit(p, idx);
            case ANCHOR -> {
                if (!cont) {
                    anchored = !anchored;
                    world.playSound(toWorld(def.anchorPos), Sound.BLOCK_CHAIN_PLACE, 1.4f, 0.6f);
                    say(p, anchored ? "anchor-down" : "anchor-up", anchored ? "Якір скинуто" : "Якір піднято");
                }
            }
            case BOARD -> {
                if (!cont) board(p);
            }
            case CANNON -> cannon(p, idx, dt, cont, hand);
            case SAIL_UP, SAIL_DOWN -> {
                if (!def.hasSail) return;
                if (!cont) say(p, role == ShipDefs.SRole.SAIL_UP ? "sail-up" : "sail-down", role == ShipDefs.SRole.SAIL_UP ? "Тягнемо фал: парус іде вгору (тримайте ПКМ)" : "Травимо шкот: парус згортається (тримайте ПКМ)");
            }
            case HELM_L, HELM_R, HELM_C, OAR_L, OAR_R -> {
                if (!cont && (role == ShipDefs.SRole.OAR_L || role == ShipDefs.SRole.OAR_R)) say(p, "oars-hint", "Тримайте ПКМ на веслі: гребіть, обидва - вперед, одне - поворот");
            }
        }
    }

    private void say(Player p, String key, String def, Object... kv) {
        mgr.tip(p, mgr.text(key, def, NamedTextColor.YELLOW, kv));
    }

    private Player helmSitter() {
        if (def.helmSeat < 0 || def.helmSeat >= seats.size()) return null;
        for (Entity e : seats.get(def.helmSeat).getPassengers()) if (e instanceof Player p) return p;
        return null;
    }

    private void sit(Player p, int idx) {
        if (idx < 0 || idx >= seats.size()) return;
        ArmorStand a = seats.get(idx);
        if (a.getPassengers().contains(p)) {
            a.removePassenger(p);
            return;
        }
        if (!a.getPassengers().isEmpty()) {
            say(p, "seat-busy", "Місце зайняте");
            return;
        }
        a.addPassenger(p);
        if (idx == def.helmSeat) {
            if (def.oarsPerSide > 0) say(p, "helm-seat-oars", "Ви стернові: куди дивитесь - туди повертає корабель, веслування само (більше людей на місцях - швидше)");
            else say(p, "helm-seat", "Ви біля керма: ПКМ по штурвалу/румпелю - повернути. Shift - встати");
        } else if (def.seats.get(idx).rower) say(p, "rower-hint", "Ви гребець: чим більше гребців, тим швидше. Shift - встати");
    }

    private void board(Player p) {
        Location l = toWorld(new Vector3f(0, (float) def.deckY, 0.0f));
        l.setYaw(p.getLocation().getYaw());
        l.setPitch(p.getLocation().getPitch());
        p.teleport(l);
        world.playSound(l, Sound.BLOCK_LADDER_STEP, 1f, 1f);
    }

    // ----- гармати -----

    private void cannon(Player p, int i, long dt, boolean cont, ItemStack hand) {
        if (i < 0 || i >= nc) return;
        String ammo = SiegeManager.ammoId(hand, mgr.siege);
        Location mz = toWorld(def.cannons.get(i).pos);
        switch (cstage[i]) {
            case 0 -> {
                if (cont) return;
                if (!"powder".equals(ammo)) {
                    say(p, "need-powder", "Спершу засипте порох");
                    return;
                }
                hand.setAmount(hand.getAmount() - 1);
                cstage[i] = 1;
                ctamp[i] = 0;
                world.playSound(mz, Sound.BLOCK_SAND_PLACE, 0.9f, 0.8f);
                say(p, "powder-in", "Порох засипано. Утрамбуйте (тримайте ПКМ)");
            }
            case 1 -> {
                ctamp[i] += dt;
                double need = mgr.tampTicks();
                double pr = Math.min(1, ctamp[i] / need);
                if (!cont || (long) (ctamp[i]) % 8 < dt) world.playSound(mz, Sound.BLOCK_GRAVEL_HIT, 0.8f, 0.7f);
                mgr.progress(p, mgr.text("tamp", "Утрамбовування: {pct}%", NamedTextColor.GOLD, "pct", (int) (pr * 100)));
                if (pr >= 1) {
                    cstage[i] = 2;
                    world.playSound(mz, Sound.BLOCK_ANVIL_PLACE, 0.6f, 1.4f);
                    say(p, "tamped", "Готово. Покладіть ядро");
                }
            }
            case 2 -> {
                if (cont) return;
                if (!SiegeManager.cannonAccepts(ammo)) {
                    say(p, "need-ball", "Потрібне ядро, грецький вогонь або дріб");
                    return;
                }
                ctype[i] = ammo;
                hand.setAmount(hand.getAmount() - 1);
                cstage[i] = 3;
                forceRender = true;
                world.playSound(mz, Sound.BLOCK_STONE_PLACE, 1f, 0.8f);
                say(p, "cannon-ready", "Гармату заряджено. ПКМ порожньою рукою - вогонь");
            }
            default -> {
                if (cont) return;
                if (ammo != null) {
                    say(p, "already-loaded", "Вже заряджено");
                    return;
                }
                if (cfuse[i] >= 0) return;
                cowner[i] = p.getUniqueId();
                cfuse[i] = Bukkit_tick() + (long) mgr.fuseTicks();
                world.playSound(mz, Sound.ENTITY_TNT_PRIMED, 1f, 1.2f);
                say(p, "fuse", "Вогонь!");
            }
        }
    }

    private static long Bukkit_tick() {
        return org.bukkit.Bukkit.getCurrentTick();
    }

    private void fireCannon(int i) {
        if (cstage[i] < 3) return;
        cstage[i] = 0;
        ctamp[i] = 0;
        forceRender = true;
        crec[i] = 0.5;
        ShipDefs.Cannon c = def.cannons.get(i);
        Vector3f d = c.dir();
        Location from = toWorld(new Vector3f(c.pos).add(new Vector3f(d).mul(1.0f)));
        Vector dir = wdir(d);
        Vector vel = dir.multiply(mgr.cannonSpeed());
        vel.setY(0.07);
        vel.add(new Vector(-Math.sin(Math.toRadians(yaw)), 0, Math.cos(Math.toRadians(yaw))).multiply(v * 0.5));
        mgr.siege.launchFrom(world, cowner[i], this, from, vel, ctype[i] == null ? "ball" : ctype[i], 0.012);
        world.playSound(from, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 1.3f);
        world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, from, 14, 0.2, 0.2, 0.2, 0.02);
        world.spawnParticle(Particle.FLAME, from, 8, 0.1, 0.1, 0.1, 0.03);
    }

    // ===================== пошкодження =====================

    void damage(double dmg, UUID src) {
        if (sinking) return;
        hp -= dmg;
        Location l = toWorld(new Vector3f(0, 1f, 0));
        world.playSound(l, Sound.BLOCK_WOOD_BREAK, 1.6f, 0.6f);
        world.spawnParticle(Particle.BLOCK_CRACK, l, 25, def.beam * 0.3, 0.4, def.length * 0.2, 0.1, Material.DARK_OAK_PLANKS.createBlockData());
        if (hp <= 0) startSink(src);
        else if (hp < def.hp * mgr.hpMult() * 0.35) world.spawnParticle(Particle.SMOKE_LARGE, l, 6, 0.4, 0.3, 0.4, 0.01);
    }

    private void startSink(UUID src) {
        sinking = true;
        v = 0;
        removeAllPads();
        mgr.removeHits(this);
        for (Entity e : hit) e.remove();
        hit.clear();
        for (ArmorStand a : seats) a.eject();
        for (Player p : world.getPlayers()) {
            if (toLocal(p.getLocation().getX(), p.getLocation().getY(), p.getLocation().getZ()).lengthSquared() < 900) {
                mgr.tip(p, mgr.text("sunk", "{name} тоне!", NamedTextColor.RED, "name", mgr.nameOf(def)));
            }
        }
        world.playSound(toWorld(new Vector3f(0, 1, 0)), Sound.ENTITY_GENERIC_EXPLODE, 2f, 0.5f);
        mgr.save();
    }

    private void tickSink(long tick) {
        sinkP += 1.0 / (mgr.sinkSeconds() * 20);
        if (tick % 3 == 0) {
            Location l = toWorld(new Vector3f(0, 0.2f, 0));
            world.spawnParticle(Particle.BUBBLE_COLUMN_UP, l, 12, def.beam * 0.3, 0.2, def.length * 0.25, 0.05);
            if (tick % 12 == 0) world.playSound(l, Sound.BLOCK_BUBBLE_COLUMN_BUBBLE_POP, 1f, 0.7f);
        }
        render(false);
        if (sinkP >= 1) mgr.finishSink(this);
    }

    // ===================== піднімання =====================

    private void pickup(Player p, long tick) {
        for (Player q : world.getPlayers()) {
            if (onDeck(q) && !q.equals(p) || (q.getVehicle() instanceof ArmorStand a && seats.contains(a) && !q.equals(p))) {
                say(p, "ship-occupied", "На борту хтось є");
                return;
            }
        }
        Long st = pickStart.get(p.getUniqueId());
        Hold h = holds.get(p.getUniqueId());
        if (st == null || h == null || tick - h.last > mgr.grace()) {
            st = tick;
            pickStart.put(p.getUniqueId(), st);
        }
        if (h == null) {
            h = new Hold();
            h.role = ShipDefs.SRole.BOARD;
            holds.put(p.getUniqueId(), h);
        }
        h.last = tick;
        double need = mgr.pickupSeconds() * 20 * mgr.pickupMult();
        double pr = (tick - st) / need;
        mgr.progress(p, mgr.text("ship-pickup", "Піднімаємо корабель: {pct}%", NamedTextColor.GOLD, "pct", (int) Math.min(100, pr * 100)));
        if (pr >= 1) mgr.pickedUp(this, p);
    }

    // ===================== збереження =====================

    Map<String, Object> save() {
        Map<String, Object> m = new HashMap<>();
        m.put("type", def.id);
        m.put("world", world.getName());
        m.put("x", x);
        m.put("y", y);
        m.put("z", z);
        m.put("yaw", (double) yaw);
        m.put("hp", hp);
        m.put("sail", sailTarget);
        m.put("helm", helm);
        m.put("sailColor", sailColor);
        m.put("accentColor", accentColor);
        return m;
    }
}
