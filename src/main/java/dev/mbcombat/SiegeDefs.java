package dev.mbcombat;

import org.bukkit.Material;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Опис облогової техніки: з яких блоків вона складається (BlockDisplay), які в неї групи рухомих частин
 * і які хітбокси (Interaction). Система координат: початок у центрі основи на землі, +Z - напрямок пострілу.
 */
final class SiegeDefs {
    private SiegeDefs() {
    }

    enum Kind { ARM, BALLISTA, BOMBARD, RAM, TOWER }

    enum Role {
        CONTROL, ROTATE_L, ROTATE_R, ELEV_UP, ELEV_DOWN, LOAD, CRANK, LATCH, FIRE, MOVE, PULL, TAMP, BRIDGE, CLIMB_UP, CLIMB_DOWN
    }

    enum GType { ROT, SLIDE, FOLLOW, SCALE }

    static final class Part {
        final String group;
        final Material mat;
        final Vector3f center;
        final Quaternionf rot;
        final Vector3f size;
        final boolean loadedOnly;
        /** Ключ моделі в текстурпаку (матеріал + розміри) та масштаб відображення. */
        final String key;
        final int k;

        /** Запечена частина (готова модель з текстурпаку): ключ і масштаб задані явно. */
        Part(String group, String key, int k, Vector3f center, Quaternionf rot, boolean loadedOnly) {
            this.group = group;
            this.mat = null;
            this.center = center;
            this.rot = rot;
            this.size = new Vector3f(1, 1, 1);
            this.loadedOnly = loadedOnly;
            this.key = key;
            this.k = k;
        }

        Part(String group, Material mat, Vector3f center, Quaternionf rot, Vector3f size, boolean loadedOnly) {
            this(group, mat, center, rot, size, loadedOnly, null);
        }

        Part(String group, Material mat, Vector3f center, Quaternionf rot, Vector3f size, boolean loadedOnly, String keyOverride) {
            this.key = keyOverride != null ? keyOverride : String.format(java.util.Locale.ROOT, "%s:%.3f:%.3f:%.3f", mat.name(), size.x, size.y, size.z);
            this.k = (int) Math.max(1, Math.ceil(Math.max(size.x, Math.max(size.y, size.z)) / 2.9));
            this.group = group;
            this.mat = mat;
            this.center = center;
            this.rot = rot;
            this.size = size;
            this.loadedOnly = loadedOnly;
        }
    }

    static final class Group {
        final String name;
        final GType type;
        String var;
        Vector3f pivot = new Vector3f();
        Vector3f axis = new Vector3f(1, 0, 0);
        String parent;
        String follow;
        Vector3f point = new Vector3f();

        Group(String name, GType type) {
            this.name = name;
            this.type = type;
        }
    }

    static final class Box {
        final Role role;
        final Vector3f center;
        final Vector3f size;

        Box(Role role, Vector3f center, Vector3f size) {
            this.role = role;
            this.center = center;
            this.size = size;
        }
    }

    static final class Def {
        final String id;
        final String name;
        final Kind kind;
        final int cmd;
        final List<Part> parts = new ArrayList<>();
        final Map<String, Group> groups = new LinkedHashMap<>();
        final List<Box> boxes = new ArrayList<>();
        // параметри
        double pickupSeconds = 15;
        double crankSeconds = 10;
        int pushers = 1;
        double moveSpeed = 0.04;
        double rotateStep = 1.5;
        double footprint = 1.5;
        double height = 3;
        Vector3f seat;
        double turnRate = 0.6;     // градусів за тік при керуванні поглядом
        // важільна зброя
        double armFrom = 60;       // кут "після пострілу"
        double armTo = -50;        // кут "натягнуто"
        boolean needsLatch;
        int fireDelay = 6;
        Vector3f launchPoint = new Vector3f();
        String launchGroup;
        double speed = 2.4;
        double elevation = 45;
        double elevMin = -5;
        double elevMax = 30;
        double elevDefault = 5;
        String ammo = "stone";
        String desc = "";

        Def(String id, String name, Kind kind, int cmd) {
            this.id = id;
            this.name = name;
            this.kind = kind;
            this.cmd = cmd;
        }
    }

    // ===================== конструктор =====================

    private static final class B {
        final Def d;

        B(Def d) {
            this.d = d;
        }

        B beam(String g, Material m, double x1, double y1, double z1, double x2, double y2, double z2, double t) {
            return beam(g, m, x1, y1, z1, x2, y2, z2, t, false);
        }

        B beam(String g, Material m, double x1, double y1, double z1, double x2, double y2, double z2, double t, boolean loaded) {
            Vector3f a = new Vector3f((float) x1, (float) y1, (float) z1);
            Vector3f b = new Vector3f((float) x2, (float) y2, (float) z2);
            Vector3f dir = new Vector3f(b).sub(a);
            float len = dir.length();
            Vector3f c = new Vector3f(a).add(b).mul(0.5f);
            Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), dir.normalize());
            d.parts.add(new Part(g, m, c, q, new Vector3f((float) t, len, (float) t), loaded));
            return this;
        }

        B box(String g, Material m, double cx, double cy, double cz, double sx, double sy, double sz) {
            return box(g, m, cx, cy, cz, sx, sy, sz, false);
        }

        B box(String g, Material m, double cx, double cy, double cz, double sx, double sy, double sz, boolean loaded) {
            d.parts.add(new Part(g, m, new Vector3f((float) cx, (float) cy, (float) cz), new Quaternionf(),
                    new Vector3f((float) sx, (float) sy, (float) sz), loaded));
            return this;
        }

        /** Блок із поворотом навколо X та Z (градуси). */
        B rbox(String g, Material m, double cx, double cy, double cz, double sx, double sy, double sz, double rxDeg, double rzDeg) {
            Quaternionf q = new Quaternionf().rotateX((float) Math.toRadians(rxDeg)).rotateZ((float) Math.toRadians(rzDeg));
            d.parts.add(new Part(g, m, new Vector3f((float) cx, (float) cy, (float) cz), q, new Vector3f((float) sx, (float) sy, (float) sz), false));
            return this;
        }

        /** Модельне колесо (вісь вздовж X, радіус r). */
        B wheel(Material m, double cx, double cy, double cz, double r) {
            d.parts.add(new Part(null, IRON, new Vector3f((float) cx, (float) cy, (float) cz), new Quaternionf(),
                    new Vector3f(0.3f, (float) (2 * r), (float) (2 * r)), false,
                    String.format(java.util.Locale.ROOT, "WHEEL:%.3f", r)));
            return this;
        }

        B rot(String name, String var, double px, double py, double pz, double ax, double ay, double az, String parent) {
            Group g = new Group(name, GType.ROT);
            g.var = var;
            g.pivot.set((float) px, (float) py, (float) pz);
            g.axis.set((float) ax, (float) ay, (float) az);
            g.parent = parent;
            d.groups.put(name, g);
            return this;
        }

        B slide(String name, String var, double ax, double ay, double az, String parent) {
            Group g = new Group(name, GType.SLIDE);
            g.var = var;
            g.axis.set((float) ax, (float) ay, (float) az);
            g.parent = parent;
            d.groups.put(name, g);
            return this;
        }

        B follow(String name, String of, double px, double py, double pz) {
            Group g = new Group(name, GType.FOLLOW);
            g.follow = of;
            g.point.set((float) px, (float) py, (float) pz);
            d.groups.put(name, g);
            return this;
        }

        B hb(Role r, double cx, double cy, double cz, double sx, double sy, double sz) {
            d.boxes.add(new Box(r, new Vector3f((float) cx, (float) cy, (float) cz), new Vector3f((float) sx, (float) sy, (float) sz)));
            return this;
        }

        B seat(double x, double y, double z) {
            d.seat = new Vector3f((float) x, (float) y, (float) z);
            return this;
        }
    }

    private static final Material WOOD = Material.DARK_OAK_PLANKS;
    private static final Material LOG = Material.DARK_OAK_LOG;
    private static final Material SPRUCE = Material.SPRUCE_PLANKS;
    private static final Material IRON = Material.IRON_BLOCK;
    private static final Material STONE = Material.STONE_BRICKS;
    private static final Material COBBLE = Material.COBBLESTONE;
    private static final Material HAY = Material.HAY_BLOCK;
    private static final Material CLOTH = Material.WHITE_WOOL;
    private static final Material RED = Material.RED_WOOL;
    private static final Material BLACK = Material.BLACKSTONE;
    private static final Material BIRCH = Material.STRIPPED_BIRCH_LOG;

    static final Map<String, Def> ALL = new LinkedHashMap<>();

    static {
        add(trebuchet());
        add(catapult());
        add(onager());
        add(ram());
        add(tower());
        add(ballista());
        add(bombard());
    }

    private static void add(Def d) {
        ALL.put(d.id, d);
    }

    // ===================== требушет =====================

    private static Def trebuchet() {
        Def d = new Def("trebuchet", "Требушет", Kind.ARM, 2001);
        B b = new B(d);
        d.pickupSeconds = 30;
        d.crankSeconds = 12;
        d.pushers = 2;
        d.moveSpeed = 0.03;
        d.rotateStep = 1.0;
        d.footprint = 2.6;
        d.height = 10.8;
        d.armFrom = 80;
        d.armTo = -50;
        d.needsLatch = true;
        d.fireDelay = 6;
        d.launchGroup = "arm";
        d.launchPoint = new Vector3f(0, 5.6f, -5.2f);
        d.speed = 3.0;
        d.elevation = 45;
        d.desc = "Далекий постріл каменем";
        b.rot("arm", "arm", 0, 5.6, 0, 1, 0, 0, null);
        b.follow("cw", "arm", 0, 5.6, 1.4);
        b.follow("sling", "arm", 0, 5.6, -5.2);
        b.rot("crank", "crank", 1.4, 1.2, -4.2, 1, 0, 0, null);
        // основа: два товсті лонжерони та поперечини
        b.beam(null, LOG, -1.0, 0.3, -5.0, -1.0, 0.3, 3.8, 0.5).beam(null, LOG, 1.0, 0.3, -5.0, 1.0, 0.3, 3.8, 0.5);
        b.beam(null, WOOD, -1.0, 0.3, -4.2, 1.0, 0.3, -4.2, 0.4).beam(null, WOOD, -1.0, 0.3, 0, 1.0, 0.3, 0, 0.4).beam(null, WOOD, -1.0, 0.3, 3.4, 1.0, 0.3, 3.4, 0.4);
        // високі А-подібні рами: розставлені ноги сходяться у вершині
        for (int sx = -1; sx <= 1; sx += 2) {
            b.beam(null, LOG, sx * 1.0, 0.3, -2.7, sx * 0.55, 5.6, 0, 0.5);
            b.beam(null, LOG, sx * 1.0, 0.3, 2.7, sx * 0.55, 5.6, 0, 0.5);
            b.beam(null, WOOD, sx * 0.9, 2.2, -1.5, sx * 0.9, 2.2, 1.5, 0.3);
            b.beam(null, WOOD, sx * 0.75, 3.8, -0.9, sx * 0.75, 3.8, 0.9, 0.25);
            b.beam(null, WOOD, sx * 0.95, 0.5, -2.2, sx * 0.62, 4.0, 0.3, 0.18);
        }
        b.beam(null, WOOD, -0.9, 2.2, 0, 0.9, 2.2, 0, 0.3);
        b.beam(null, IRON, -1.2, 5.6, 0, 1.2, 5.6, 0, 0.3);
        b.box(null, IRON, -0.75, 5.6, 0, 0.18, 0.6, 0.6).box(null, IRON, 0.75, 5.6, 0, 0.18, 0.6, 0.6);
        // довгий важіль
        b.beam("arm", LOG, 0, 5.6, -5.2, 0, 5.6, 1.6, 0.42);
        b.box("arm", IRON, 0, 5.6, 0, 0.55, 0.6, 0.6);
        b.box("arm", IRON, 0, 5.6, -5.2, 0.5, 0.5, 0.5);
        b.box("arm", IRON, 0, 5.6, 1.6, 0.5, 0.5, 0.5);
        // противага: великий кам'яний короб на мотузках
        b.beam("cw", WOOD, -0.65, 5.6, 1.4, -0.65, 4.2, 1.4, 0.1).beam("cw", WOOD, 0.65, 5.6, 1.4, 0.65, 4.2, 1.4, 0.1);
        b.box("cw", WOOD, 0, 4.15, 1.4, 1.6, 0.18, 1.5);
        b.box("cw", STONE, 0, 3.2, 1.4, 1.7, 1.7, 1.5);
        b.box("cw", BLACK, 0, 2.3, 1.4, 1.75, 0.2, 1.55);
        // праща з каменем
        b.beam("sling", CLOTH, -0.25, 5.6, -5.2, -0.25, 4.5, -5.2, 0.06).beam("sling", CLOTH, 0.25, 5.6, -5.2, 0.25, 4.5, -5.2, 0.06);
        b.box("sling", HAY, 0, 4.4, -5.2, 0.8, 0.22, 0.8);
        b.box("sling", COBBLE, 0, 4.78, -5.2, 0.6, 0.6, 0.6, true);
        // лебідка
        b.beam(null, LOG, -1.1, 1.2, -4.2, 1.1, 1.2, -4.2, 0.45);
        b.box(null, WOOD, -1.15, 0.7, -4.2, 0.3, 1.0, 0.3).box(null, WOOD, 1.15, 0.7, -4.2, 0.3, 1.0, 0.3);
        b.beam("crank", WOOD, 1.4, 0.4, -4.2, 1.4, 2.0, -4.2, 0.15).beam("crank", WOOD, 1.4, 1.2, -5.0, 1.4, 1.2, -3.4, 0.15);
        b.box("crank", IRON, 1.4, 1.2, -4.2, 0.3, 0.3, 0.3);
        // стопор-важіль
        b.beam(null, WOOD, -1.5, 0.3, -3.4, -1.5, 1.3, -3.4, 0.2);
        b.beam(null, IRON, -1.5, 0.6, -3.2, -1.5, 1.5, -3.5, 0.15);
        b.beam(null, IRON, -1.5, 1.5, -3.5, -1.3, 1.3, -4.1, 0.1);
        b.box(null, IRON, -1.3, 1.3, -4.1, 0.2, 0.5, 0.4);
        // сидіння, ручки повороту та штовхальна балка
        b.box(null, IRON, -1.4, 0.55, 3.3, 0.3, 0.3, 0.3).box(null, IRON, 1.4, 0.55, 3.3, 0.3, 0.3, 0.3);
        b.beam(null, WOOD, -1.0, 1.0, -5.0, 1.0, 1.0, -5.0, 0.2);
        b.beam(null, WOOD, -1.0, 0.3, -5.0, -1.0, 1.0, -5.0, 0.2).beam(null, WOOD, 1.0, 0.3, -5.0, 1.0, 1.0, -5.0, 0.2);
        // хітбокси
        b.hb(Role.CRANK, 1.4, 1.2, -4.2, 0.6, 1.5, 1.5);
        b.hb(Role.LATCH, -1.5, 1.2, -4.0, 0.5, 0.8, 0.5);
        b.hb(Role.LOAD, 0, 0.65, -3.35, 1.1, 1.0, 1.1);
        b.hb(Role.FIRE, -1.5, 1.0, -3.3, 0.5, 1.2, 0.6);
        b.hb(Role.ROTATE_L, 1.4, 0.55, 3.3, 0.5, 0.5, 0.5).hb(Role.ROTATE_R, -1.4, 0.55, 3.3, 0.5, 0.5, 0.5);
        b.hb(Role.MOVE, 0, 1.0, -5.0, 1.2, 0.6, 0.5);
        return d;
    }

    // ===================== катапульта =====================

    private static Def catapult() {
        Def d = new Def("catapult", "Катапульта", Kind.ARM, 2002);
        B b = new B(d);
        d.pickupSeconds = 25;
        d.crankSeconds = 10;
        d.pushers = 1;
        d.moveSpeed = 0.04;
        d.rotateStep = 1.5;
        d.footprint = 2.0;
        d.height = 3.0;
        d.armFrom = 65;
        d.armTo = -12;
        d.needsLatch = false;
        d.fireDelay = 3;
        d.launchGroup = "arm";
        d.launchPoint = new Vector3f(0, 1.7f, -3.2f);
        d.speed = 1.9;
        d.elevation = 40;
        d.seat = new Vector3f(0, 0.85f, -1.2f);
        d.desc = "Постріл середньої дальності";
        b.rot("arm", "arm", 0, 1.5, 0.3, 1, 0, 0, null);
        b.rot("crank", "crank", 1.45, 1.0, -2.6, 1, 0, 0, null);
        b.beam(null, LOG, -1.2, 0.35, -3.4, -1.2, 0.35, 2.2, 0.35).beam(null, LOG, 1.2, 0.35, -3.4, 1.2, 0.35, 2.2, 0.35);
        b.box(null, WOOD, 0, 0.35, -3.3, 2.5, 0.3, 0.35).box(null, WOOD, 0, 0.35, 0.3, 2.5, 0.3, 0.35).box(null, WOOD, 0, 0.35, 2.1, 2.5, 0.3, 0.35);
        for (int sx = -1; sx <= 1; sx += 2) {
            b.beam(null, LOG, sx * 1.2, 0.35, 0.3, sx * 1.2, 2.2, 0.3, 0.35);
            b.beam(null, WOOD, sx * 1.2, 0.35, -1.4, sx * 1.2, 1.9, 0.3, 0.22);
            b.beam(null, WOOD, sx * 1.2, 0.35, 2.0, sx * 1.2, 1.9, 0.3, 0.22);
            b.box(null, LOG, sx * 1.5, 0.45, -2.9, 0.25, 0.9, 0.9).box(null, LOG, sx * 1.5, 0.45, 1.6, 0.25, 0.9, 0.9);
        }
        b.beam(null, IRON, -1.25, 1.5, 0.3, 1.25, 1.5, 0.3, 0.26);
        b.box(null, HAY, 0, 2.2, 0.7, 2.4, 0.35, 0.4);
        // важіль з ковшем
        b.beam("arm", LOG, 0, 1.5, -3.2, 0, 1.5, 0.6, 0.3);
        b.box("arm", WOOD, 0, 1.45, -3.2, 0.9, 0.15, 0.9);
        b.box("arm", WOOD, -0.42, 1.62, -3.2, 0.1, 0.3, 0.9).box("arm", WOOD, 0.42, 1.62, -3.2, 0.1, 0.3, 0.9);
        b.box("arm", WOOD, 0, 1.62, -3.62, 0.9, 0.3, 0.1).box("arm", WOOD, 0, 1.62, -2.78, 0.9, 0.3, 0.1);
        b.box("arm", COBBLE, 0, 1.8, -3.2, 0.5, 0.5, 0.5, true);
        // лебідка
        b.beam(null, LOG, -1.3, 1.0, -2.6, 1.3, 1.0, -2.6, 0.3);
        b.beam("crank", WOOD, 1.55, 0.4, -2.6, 1.55, 1.6, -2.6, 0.13).beam("crank", WOOD, 1.55, 1.0, -3.2, 1.55, 1.0, -2.0, 0.13);
        b.beam(null, IRON, -1.4, 0.45, -1.7, -1.4, 1.35, -1.9, 0.13);
        b.box(null, WOOD, 0, 0.8, -1.2, 0.8, 0.14, 0.7);
        b.beam(null, WOOD, -0.9, 0.9, 2.25, 0.9, 0.9, 2.25, 0.18);
        b.beam(null, WOOD, -0.9, 0.35, 2.25, -0.9, 0.9, 2.25, 0.18).beam(null, WOOD, 0.9, 0.35, 2.25, 0.9, 0.9, 2.25, 0.18);
        b.box(null, IRON, -1.45, 0.5, 2.1, 0.3, 0.3, 0.3).box(null, IRON, 1.45, 0.5, 2.1, 0.3, 0.3, 0.3);
        for (int sx = -1; sx <= 1; sx += 2) {
            b.wheel(LOG, sx * 1.55, 0.6, -2.6, 0.6).wheel(LOG, sx * 1.55, 0.6, 1.5, 0.6);
            b.beam(null, WOOD, sx * 1.2, 0.5, -2.8, sx * 1.2, 1.9, 0.3, 0.14);
        }
        b.beam(null, CLOTH, 0, 1.45, -3.2, 0, 1.0, -2.6, 0.05);
        b.box(null, COBBLE, -1.0, 0.25, 2.8, 0.5, 0.5, 0.5).box(null, COBBLE, -0.45, 0.25, 2.8, 0.5, 0.5, 0.5).box(null, COBBLE, -0.72, 0.7, 2.8, 0.5, 0.5, 0.5);
        b.box(null, WOOD, 0, 0.35, -1.2, 2.5, 0.3, 0.35).beam(null, WOOD, 0, 0.35, -1.2, 0, 0.75, -1.2, 0.3);
        b.hb(Role.CRANK, 1.55, 1.0, -2.6, 0.5, 1.4, 1.4);
        b.hb(Role.LOAD, 0, 1.0, -3.13, 1.1, 0.9, 1.1);
        b.hb(Role.FIRE, -1.4, 0.9, -1.8, 0.5, 1.2, 0.6);
        b.hb(Role.CONTROL, 0, 0.9, -1.2, 0.9, 0.9, 0.9);
        b.hb(Role.ROTATE_L, 1.45, 0.5, 2.1, 0.5, 0.5, 0.5).hb(Role.ROTATE_R, -1.45, 0.5, 2.1, 0.5, 0.5, 0.5);
        b.hb(Role.MOVE, 0, 0.9, 2.25, 2.0, 0.6, 0.5);
        return d;
    }

    // ===================== онагр =====================

    private static Def onager() {
        Def d = new Def("onager", "Онагр", Kind.ARM, 2003);
        B b = new B(d);
        d.pickupSeconds = 25;
        d.crankSeconds = 10;
        d.pushers = 1;
        d.moveSpeed = 0.035;
        d.rotateStep = 1.2;
        d.footprint = 2.0;
        d.height = 3.0;
        d.armFrom = 78;
        d.armTo = -8;
        d.needsLatch = false;
        d.fireDelay = 3;
        d.launchGroup = "arm";
        d.launchPoint = new Vector3f(0, 1.55f, -3.6f);
        d.speed = 2.1;
        d.elevation = 38;
        d.seat = new Vector3f(0, 0.85f, -1.5f);
        d.desc = "Потужніший за катапульту";
        b.rot("arm", "arm", 0, 1.2, 0, 1, 0, 0, null);
        b.rot("crank", "crank", -1.5, 0.9, -3.3, 1, 0, 0, null);
        b.beam(null, LOG, -1.1, 0.3, -4.0, -1.1, 0.3, 2.2, 0.4).beam(null, LOG, 1.1, 0.3, -4.0, 1.1, 0.3, 2.2, 0.4);
        b.box(null, WOOD, 0, 0.3, -3.8, 2.4, 0.3, 0.4).box(null, WOOD, 0, 0.3, 0.0, 2.4, 0.3, 0.4).box(null, WOOD, 0, 0.3, 2.0, 2.4, 0.3, 0.4);
        for (int sx = -1; sx <= 1; sx += 2) {
            b.box(null, LOG, sx * 1.1, 1.0, 0, 0.45, 1.5, 0.9);          // стійки торсіону
            b.box(null, HAY, sx * 0.72, 1.2, 0, 0.5, 0.7, 0.7);            // пучки жил
            b.box(null, LOG, sx * 1.1, 0.5, 0.0, 0.3, 0.3, 1.0);
            b.box(null, LOG, sx * 1.4, 0.45, -3.3, 0.25, 0.9, 0.9).box(null, LOG, sx * 1.4, 0.45, 1.5, 0.25, 0.9, 0.9);
            b.beam(null, WOOD, sx * 1.1, 0.4, 1.9, sx * 1.1, 2.3, 0.9, 0.2);
        }
        b.box(null, HAY, 0, 2.3, 0.9, 2.0, 0.5, 0.5);
        b.beam(null, IRON, -1.0, 1.2, 0, 1.0, 1.2, 0, 0.22);
        // довгий важіль із ложкою
        b.beam("arm", LOG, 0, 1.2, -3.6, 0, 1.2, 0.5, 0.32);
        b.box("arm", WOOD, 0, 1.18, -3.6, 0.8, 0.15, 0.8);
        b.box("arm", WOOD, -0.38, 1.33, -3.6, 0.1, 0.3, 0.8).box("arm", WOOD, 0.38, 1.33, -3.6, 0.1, 0.3, 0.8);
        b.box("arm", WOOD, 0, 1.33, -3.98, 0.8, 0.3, 0.1).box("arm", WOOD, 0, 1.33, -3.22, 0.8, 0.3, 0.1);
        b.box("arm", COBBLE, 0, 1.5, -3.6, 0.5, 0.5, 0.5, true);
        // лебідка
        b.beam(null, LOG, -1.8, 0.9, -3.3, -1.1, 0.9, -3.3, 0.3);
        b.beam("crank", WOOD, -1.75, 0.3, -3.3, -1.75, 1.5, -3.3, 0.13).beam("crank", WOOD, -1.75, 0.9, -3.9, -1.75, 0.9, -2.7, 0.13);
        b.beam(null, IRON, 1.4, 0.4, -2.4, 1.4, 1.3, -2.6, 0.13);
        b.box(null, WOOD, 0, 0.8, -1.5, 0.8, 0.14, 0.7);
        b.beam(null, WOOD, -0.9, 0.9, 2.25, 0.9, 0.9, 2.25, 0.18);
        b.beam(null, WOOD, -0.9, 0.3, 2.25, -0.9, 0.9, 2.25, 0.18).beam(null, WOOD, 0.9, 0.3, 2.25, 0.9, 0.9, 2.25, 0.18);
        b.box(null, WOOD, 0, 0.3, -1.5, 2.4, 0.3, 0.4).beam(null, WOOD, 0, 0.3, -1.5, 0, 0.75, -1.5, 0.3);
        b.box(null, IRON, -1.4, 0.5, 1.9, 0.3, 0.3, 0.3).box(null, IRON, 1.4, 0.5, 1.9, 0.3, 0.3, 0.3);
        for (int sx = -1; sx <= 1; sx += 2) {
            b.wheel(WOOD, sx * 1.55, 0.75, 1.5, 0.75);
            b.rbox(null, LOG, sx * 1.1, 0.5, -4.1, 0.4, 0.4, 1.0, -30, 0);
        }
        b.beam(null, CLOTH, -0.3, 1.2, -3.6, -0.3, 0.95, -3.0, 0.05).beam(null, CLOTH, 0.3, 1.2, -3.6, 0.3, 0.95, -3.0, 0.05);
        b.box(null, STONE, 0, 0.25, 1.2, 0.8, 0.5, 0.8);
        b.hb(Role.CRANK, -1.75, 0.9, -3.3, 0.5, 1.4, 1.4);
        b.hb(Role.LOAD, 0, 0.85, -3.55, 1.1, 0.9, 1.1);
        b.hb(Role.FIRE, 1.4, 0.9, -2.5, 0.5, 1.2, 0.6);
        b.hb(Role.CONTROL, 0, 0.9, -1.5, 0.9, 0.9, 0.9);
        b.hb(Role.ROTATE_L, 1.4, 0.5, 1.9, 0.5, 0.5, 0.5).hb(Role.ROTATE_R, -1.4, 0.5, 1.9, 0.5, 0.5, 0.5);
        b.hb(Role.MOVE, 0, 0.9, 2.25, 2.0, 0.6, 0.5);
        return d;
    }

    // ===================== таран =====================

    private static Def ram() {
        Def d = new Def("ram", "Таран", Kind.RAM, 2004);
        B b = new B(d);
        d.pickupSeconds = 30;
        d.pushers = 2;
        d.moveSpeed = 0.03;
        d.rotateStep = 1.0;
        d.footprint = 2.2;
        d.height = 3.6;
        d.desc = "Пробиває стіни";
        b.rot("log", "swing", 0, 3.0, 0, 1, 0, 0, null);
        for (int sx = -1; sx <= 1; sx += 2) {
            b.box(null, LOG, sx * 1.75, 0.5, -2.5, 0.3, 1.0, 1.0).box(null, LOG, sx * 1.75, 0.5, 2.5, 0.3, 1.0, 1.0);
            b.beam(null, LOG, sx * 1.6, 0.4, -3.4, sx * 1.6, 0.4, 3.4, 0.3);
            b.beam(null, LOG, sx * 1.55, 0.5, -3.3, sx * 1.55, 3.0, -3.3, 0.3);
            b.beam(null, LOG, sx * 1.55, 0.5, 3.3, sx * 1.55, 3.0, 3.3, 0.3);
            b.box(null, SPRUCE, sx * 1.6, 1.6, 0, 0.2, 1.6, 6.4);
            b.box(null, WOOD, sx * 1.65, 3.05, 0, 0.35, 0.3, 7.0);
        }
        b.box(null, SPRUCE, 0, 3.25, 0, 3.4, 0.25, 7.2);
        b.box(null, WOOD, 0, 3.5, 0, 0.4, 0.25, 7.2);
        b.box(null, WOOD, 0, 0.3, 0, 3.0, 0.2, 6.8);
        b.beam(null, IRON, -0.6, 3.0, 0, 0.6, 3.0, 0, 0.2);
        b.beam(null, WOOD, -0.35, 3.0, -1.3, -0.35, 3.0, 1.5, 0.2).beam(null, WOOD, 0.35, 3.0, -1.3, 0.35, 3.0, 1.5, 0.2);
        // колода, що гойдається, на ланцюгах
        b.beam("log", IRON, -0.35, 3.0, -1.0, -0.35, 1.8, -1.0, 0.08).beam("log", IRON, 0.35, 3.0, -1.0, 0.35, 1.8, -1.0, 0.08);
        b.beam("log", IRON, -0.35, 3.0, 1.2, -0.35, 1.8, 1.2, 0.08).beam("log", IRON, 0.35, 3.0, 1.2, 0.35, 1.8, 1.2, 0.08);
        b.beam("log", LOG, 0, 1.55, -2.0, 0, 1.55, 2.3, 0.6);
        b.box("log", IRON, 0, 1.55, 2.45, 0.8, 0.8, 0.35);
        b.box("log", RED, 0, 1.91, 0.1, 0.9, 0.12, 0.5);
        b.beam(null, WOOD, -1.55, 1.1, -3.5, 1.55, 1.1, -3.5, 0.2);
        b.box(null, IRON, -1.9, 0.6, 3.3, 0.3, 0.3, 0.3).box(null, IRON, 1.9, 0.6, 3.3, 0.3, 0.3, 0.3);
        for (int sx = -1; sx <= 1; sx += 2) {
            b.wheel(LOG, sx * 1.9, 0.5, -2.4, 0.5).wheel(LOG, sx * 1.9, 0.5, 2.4, 0.5);
            b.rbox(null, SPRUCE, sx * 0.95, 3.85, 0, 2.1, 0.16, 7.4, 0, -sx * 24.0);
            b.box(null, RED, sx * 1.72, 1.9, -1.9, 0.08, 1.0, 0.9).box(null, CLOTH, sx * 1.72, 1.9, -0.9, 0.08, 1.0, 0.9).box(null, RED, sx * 1.72, 1.9, 0.1, 0.08, 1.0, 0.9).box(null, CLOTH, sx * 1.72, 1.9, 1.1, 0.08, 1.0, 0.9).box(null, RED, sx * 1.72, 1.9, 2.1, 0.08, 1.0, 0.9);
        }
        b.box(null, WOOD, 0, 4.05, 0, 0.3, 0.2, 7.4);
        b.box("log", IRON, 0, 1.55, -2.1, 0.75, 0.75, 0.3);
        b.box("log", IRON, 0, 1.55, 0.1, 0.68, 0.68, 0.14).box("log", IRON, 0, 1.55, 1.4, 0.68, 0.68, 0.14);
        b.hb(Role.PULL, 0, 1.0, -2.1, 1.1, 1.2, 0.8);
        b.hb(Role.MOVE, 0, 1.0, -3.7, 2.8, 1.2, 0.6);
        b.hb(Role.ROTATE_L, 1.9, 0.6, 3.3, 0.5, 0.5, 0.5).hb(Role.ROTATE_R, -1.9, 0.6, 3.3, 0.5, 0.5, 0.5);
        return d;
    }

    // ===================== облогова вежа =====================

    private static Def tower() {
        Def d = new Def("tower", "Облогова вежа", Kind.TOWER, 2005);
        B b = new B(d);
        d.pickupSeconds = 45;
        d.pushers = 2;
        d.moveSpeed = 0.025;
        d.rotateStep = 0.8;
        d.footprint = 2.2;
        d.height = 10.5;
        d.desc = "Драбина ззаду, міст зверху";
        b.rot("bridge", "bridge", 0, 8.7, 1.5, 1, 0, 0, null);
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                b.beam(null, LOG, sx * 1.4, 0.4, sz * 1.4, sx * 1.4, 8.8, sz * 1.4, 0.35);
                b.box(null, LOG, sx * 1.6, 0.5, sz * 1.1, 0.3, 1.0, 1.0);
            }
            b.box(null, SPRUCE, sx * 1.45, 4.7, 0, 0.15, 8.5, 2.9);
            b.box(null, WOOD, sx * 1.45, 9.25, 0, 0.15, 0.8, 3.0);
        }
        b.box(null, SPRUCE, 0, 4.7, 1.45, 2.9, 8.5, 0.15);
        b.box(null, WOOD, -1.0, 9.25, -1.45, 1.0, 0.8, 0.15).box(null, WOOD, 1.0, 9.25, -1.45, 1.0, 0.8, 0.15);
        b.box(null, WOOD, 0, 0.35, 0, 3.0, 0.2, 3.0);
        b.box(null, WOOD, 0, 3.0, 0, 3.0, 0.2, 3.0).box(null, WOOD, 0, 6.0, 0, 3.0, 0.2, 3.0).box(null, WOOD, 0, 8.6, 0, 3.0, 0.2, 3.0);
        b.box(null, RED, 0, 7.5, 1.55, 1.4, 1.6, 0.06);
        // драбина ззаду
        b.beam(null, LOG, -0.45, 0.4, -1.35, -0.45, 8.6, -1.35, 0.1).beam(null, LOG, 0.45, 0.4, -1.35, 0.45, 8.6, -1.35, 0.1);
        for (int i = 0; i < 12; i++) b.box(null, WOOD, 0, 0.8 + i * 0.68, -1.35, 0.9, 0.08, 0.08);
        // підйомний міст (у відкритому положенні лежить горизонтально вперед)
        b.box("bridge", SPRUCE, 0, 8.7, 2.8, 2.6, 0.15, 2.6);
        b.box("bridge", WOOD, -1.25, 8.85, 2.8, 0.1, 0.2, 2.6).box("bridge", WOOD, 1.25, 8.85, 2.8, 0.1, 0.2, 2.6);
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) b.wheel(LOG, sx * 1.75, 0.7, sz * 1.0, 0.7);
            b.beam(null, WOOD, sx * 1.55, 0.6, -1.3, sx * 1.55, 8.4, 1.3, 0.14).beam(null, WOOD, sx * 1.55, 0.6, 1.3, sx * 1.55, 8.4, -1.3, 0.14);
        }
        for (int i = -1; i <= 1; i++) {
            if (i != 0) b.box(null, WOOD, i * 1.0, 9.85, -1.45, 0.55, 0.45, 0.2);
            b.box(null, WOOD, -1.45, 9.85, i * 1.0, 0.2, 0.45, 0.55).box(null, WOOD, 1.45, 9.85, i * 1.0, 0.2, 0.45, 0.55);
        }
        b.box(null, RED, -0.8, 5.2, 1.55, 0.7, 0.9, 0.06).box(null, CLOTH, 0.8, 5.2, 1.55, 0.7, 0.9, 0.06).box(null, CLOTH, -0.8, 2.2, 1.55, 0.7, 0.9, 0.06).box(null, RED, 0.8, 2.2, 1.55, 0.7, 0.9, 0.06);
        b.box(null, HAY, 0, 1.0, 1.7, 2.6, 0.6, 0.5);
        b.hb(Role.MOVE, 0, 1.0, -1.9, 3.0, 1.4, 0.6);
        b.hb(Role.CLIMB_UP, 0, 4.5, -1.45, 0.8, 8.2, 0.5);
        b.hb(Role.CLIMB_DOWN, 0, 9.2, -0.9, 1.2, 1.4, 1.2);
        b.hb(Role.BRIDGE, 0, 9.2, 1.2, 2.2, 1.2, 0.6);
        b.hb(Role.ROTATE_L, 1.9, 0.5, -1.9, 0.5, 0.5, 0.5).hb(Role.ROTATE_R, -1.9, 0.5, -1.9, 0.5, 0.5, 0.5);
        return d;
    }

    // ===================== баліста =====================

    private static Def ballista() {
        Def d = new Def("ballista", "Баліста", Kind.BALLISTA, 2006);
        B b = new B(d);
        d.pickupSeconds = 15;
        d.crankSeconds = 10;
        d.pushers = 1;
        d.moveSpeed = 0.05;
        d.rotateStep = 2.0;
        d.footprint = 1.6;
        d.height = 2.4;
        d.speed = 3.5;
        d.elevMin = -8;
        d.elevMax = 25;
        d.elevDefault = 2;
        d.ammo = "bolt";
        d.turnRate = 0.7;
        d.seat = new Vector3f(0, 0.75f, -3.3f);
        d.launchPoint = new Vector3f(0, 2.05f, 1.6f);
        d.desc = "Точний постріл болтом";
        b.rot("top", "elev", 0, 1.75, 0, -1, 0, 0, null);
        b.rot("limbR", "limb", 0.3, 1.8, 1.0, 0, 1, 0, "top");
        b.rot("limbL", "limb", -0.3, 1.8, 1.0, 0, -1, 0, "top");
        b.slide("string", "draw", 0, 0, -1, "top");
        b.rot("crank", "crank", 0.45, 1.8, -1.9, 1, 0, 0, "top");
        // триніг: центральна стійка та три ноги
        b.beam(null, LOG, 0, 0.1, 0, 0, 1.7, 0, 0.45);
        b.beam(null, LOG, 0, 1.1, 0, 1.3, 0.05, 0.9, 0.25).beam(null, LOG, 0, 1.1, 0, -1.3, 0.05, 0.9, 0.25).beam(null, LOG, 0, 1.1, 0, 0, 0.05, -1.5, 0.25);
        b.box(null, IRON, 1.3, 0.12, 0.9, 0.3, 0.25, 0.3).box(null, IRON, -1.3, 0.12, 0.9, 0.3, 0.25, 0.3).box(null, IRON, 0, 0.12, -1.5, 0.3, 0.25, 0.3);
        b.box(null, IRON, 0, 1.7, 0, 0.7, 0.2, 0.7);
        // довге ложе
        b.beam("top", LOG, 0, 1.8, -2.4, 0, 1.8, 2.0, 0.28);
        b.beam("top", IRON, 0, 1.97, -1.0, 0, 1.97, 1.9, 0.09);
        b.box("top", WOOD, 0, 1.75, 1.0, 0.7, 0.4, 0.5);
        b.box("top", IRON, 0, 1.8, 1.9, 0.35, 0.35, 0.3);
        // тонкі широкі плечі лука
        b.beam("limbR", LOG, 0.3, 1.8, 1.0, 2.55, 1.8, 1.5, 0.17);
        b.beam("limbL", LOG, -0.3, 1.8, 1.0, -2.55, 1.8, 1.5, 0.17);
        b.rot("strR", "strang", 0, 1.8, 1.5, 0, 1, 0, "string");
        b.rot("strL", "strangL", 0, 1.8, 1.5, 0, 1, 0, "string");
        b.beam("strR", CLOTH, 0, 1.8, 1.5, 2.5, 1.8, 1.5, 0.05);
        b.beam("strL", CLOTH, 0, 1.8, 1.5, -2.5, 1.8, 1.5, 0.05);
        b.box("string", IRON, 0, 1.92, 1.5, 0.15, 0.15, 0.15);
        b.beam("string", BIRCH, 0, 2.08, 1.5, 0, 2.08, 3.0, 0.08, true);
        // ворот на задньому кінці ложа
        b.beam("crank", IRON, -0.3, 1.8, -1.9, 0.5, 1.8, -1.9, 0.25);
        b.beam("crank", WOOD, 0.45, 1.1, -1.9, 0.45, 2.5, -1.9, 0.12).beam("crank", WOOD, 0.45, 1.8, -2.6, 0.45, 1.8, -1.2, 0.12);
        // спуск, ручки підйому, сидіння
        b.beam("top", IRON, -0.2, 1.5, -1.0, -0.2, 1.9, -0.7, 0.12);
        b.beam(null, WOOD, -0.2, 1.05, 0.2, -0.9, 1.05, 0.2, 0.14).beam(null, WOOD, -0.9, 0.8, 0.2, -0.9, 1.3, 0.2, 0.14);
        b.box(null, IRON, -0.9, 1.3, 0.2, 0.25, 0.25, 0.25).box(null, WOOD, -0.9, 0.8, 0.2, 0.25, 0.25, 0.25);
        b.box(null, WOOD, 0, 0.7, -3.3, 0.8, 0.14, 0.8);
        b.beam(null, LOG, 0, 0.0, -3.3, 0, 0.7, -3.3, 0.2);
        b.hb(Role.CONTROL, 0, 0.7, -3.3, 0.9, 1.0, 0.9);
        b.hb(Role.CRANK, 0.45, 1.8, -1.9, 0.6, 1.3, 1.3);
        b.hb(Role.LOAD, 0, 2.05, 0.9, 0.8, 0.5, 0.8);
        b.hb(Role.FIRE, -0.3, 1.7, -0.85, 0.4, 0.5, 0.5);
        b.hb(Role.ELEV_UP, -0.9, 1.3, 0.2, 0.4, 0.4, 0.4).hb(Role.ELEV_DOWN, -0.9, 0.8, 0.2, 0.4, 0.4, 0.4);
        b.hb(Role.ROTATE_L, 1.3, 0.2, 0.9, 0.45, 0.45, 0.45).hb(Role.ROTATE_R, -1.3, 0.2, 0.9, 0.45, 0.45, 0.45);
        b.hb(Role.MOVE, 0, 0.2, -1.5, 0.5, 0.5, 0.5);
        return d;
    }

    // ===================== бомбарда =====================

    private static Def bombard() {
        Def d = new Def("bombard", "Бомбарда", Kind.BOMBARD, 2007);
        B b = new B(d);
        d.pickupSeconds = 20;
        d.crankSeconds = 8;     // час утрамбовування
        d.pushers = 1;
        d.moveSpeed = 0.035;
        d.rotateStep = 1.5;
        d.footprint = 1.6;
        d.height = 2.4;
        d.speed = 3.0;
        d.elevMin = -5;
        d.elevMax = 30;
        d.elevDefault = 8;
        d.ammo = "ball";
        d.turnRate = 0.5;
        d.seat = new Vector3f(0, 0.85f, -3.1f);
        d.launchPoint = new Vector3f(0, 1.35f, 2.1f);
        d.desc = "Вибухові ядра";
        b.rot("elev", "elev", 0, 1.3, -0.9, -1, 0, 0, null);
        b.slide("barrel", "recoil", 0, 0, -1, "elev");
        b.slide("rod", "rod", 0, 0, 1, "barrel");
        // лафет
        b.box(null, WOOD, 0, 0.55, -0.2, 1.5, 0.4, 4.2);
        for (int sx = -1; sx <= 1; sx += 2) {
            b.box(null, WOOD, sx * 0.8, 0.95, -0.2, 0.2, 0.8, 4.2);
            b.box(null, LOG, sx * 1.05, 0.6, 1.2, 0.25, 1.2, 1.2).box(null, LOG, sx * 1.05, 0.6, -1.4, 0.25, 1.2, 1.2);
        }
        b.beam(null, LOG, 0, 0.35, -0.2, 0, 0.35, -2.4, 0.3);
        b.beam(null, IRON, -0.9, 1.0, -0.9, 0.9, 1.0, -0.9, 0.2);
        // ствол
        b.box("barrel", BLACK, 0, 1.35, 0.4, 0.85, 0.85, 3.2);
        b.box("barrel", IRON, 0, 1.35, 2.0, 1.05, 1.05, 0.3);
        b.box("barrel", IRON, 0, 1.35, -0.6, 0.95, 0.95, 0.15).box("barrel", IRON, 0, 1.35, 0.5, 0.95, 0.95, 0.15).box("barrel", IRON, 0, 1.35, 1.4, 0.95, 0.95, 0.15);
        b.box("barrel", BLACK, 0, 1.35, -1.35, 0.95, 0.95, 0.35);
        b.box("barrel", IRON, 0, 1.85, -1.3, 0.18, 0.18, 0.18);
        b.box("barrel", Material.COAL_BLOCK, 0, 1.35, 2.25, 0.6, 0.6, 0.35, true);
        b.beam("rod", WOOD, 0.62, 1.55, -0.6, 0.62, 1.55, 1.7, 0.12);
        b.box("rod", IRON, 0.62, 1.55, 1.75, 0.2, 0.2, 0.15);
        // ручки підйому та повороту
        b.box(null, IRON, -0.95, 1.2, -1.4, 0.25, 0.25, 0.25).box(null, WOOD, -0.95, 0.8, -1.4, 0.25, 0.25, 0.25);
        b.box(null, IRON, 0.9, 0.45, -1.6, 0.25, 0.25, 0.25).box(null, IRON, -0.9, 0.45, -1.6, 0.25, 0.25, 0.25);
        b.box(null, WOOD, 0, 0.7, -3.1, 0.8, 0.14, 0.8);
        b.beam(null, LOG, 0, 0.0, -3.1, 0, 0.7, -3.1, 0.2);
        for (int sx = -1; sx <= 1; sx += 2) {
            b.wheel(LOG, sx * 1.05, 0.65, 1.2, 0.65).wheel(LOG, sx * 1.05, 0.65, -1.4, 0.65);
        }
        b.rbox(null, WOOD, 0, 0.95, -1.2, 0.9, 0.3, 1.1, 14, 0);
        b.box(null, Material.COAL_BLOCK, -1.4, 0.25, 2.6, 0.5, 0.5, 0.5).box(null, Material.COAL_BLOCK, -0.8, 0.25, 2.6, 0.5, 0.5, 0.5).box(null, Material.COAL_BLOCK, -1.1, 0.7, 2.6, 0.5, 0.5, 0.5);
        b.box(null, WOOD, 1.2, 0.3, 2.5, 0.6, 0.6, 0.6).box(null, BLACK, 1.2, 0.65, 2.5, 0.5, 0.15, 0.5);
        b.hb(Role.CONTROL, 0, 0.7, -3.1, 0.9, 1.0, 0.9);
        b.hb(Role.LOAD, 0, 1.4, 2.1, 1.0, 1.0, 0.7);
        b.hb(Role.TAMP, 0.62, 1.55, 0.5, 0.45, 0.45, 1.8);
        b.hb(Role.FIRE, 0, 1.9, -1.3, 0.5, 0.5, 0.5);
        b.hb(Role.ELEV_UP, -0.95, 1.2, -1.4, 0.4, 0.4, 0.4).hb(Role.ELEV_DOWN, -0.95, 0.8, -1.4, 0.4, 0.4, 0.4);
        b.hb(Role.ROTATE_L, 0.9, 0.45, -1.6, 0.4, 0.4, 0.4).hb(Role.ROTATE_R, -0.9, 0.45, -1.6, 0.4, 0.4, 0.4);
        b.hb(Role.MOVE, 0, 0.35, -2.2, 0.6, 0.5, 0.6);
        return d;
    }
}
