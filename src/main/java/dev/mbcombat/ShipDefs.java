package dev.mbcombat;

import org.bukkit.Material;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Опис кораблів. Система координат: початок - центр корабля на ватерлінії, +Z - ніс, +X - лівий борт.
 * Корпус генерується процедурно сегментами; рухомі частини (парус, штурвал, стерно, весла, гармати, якір)
 * описані групами, як і в облогової техніки.
 */
final class ShipDefs {
    private ShipDefs() {
    }

    enum SRole { HELM_L, HELM_R, HELM_C, SAIL_UP, SAIL_DOWN, ANCHOR, CANNON, SEAT, OAR_L, OAR_R, BOARD }

    static final class Seat {
        final Vector3f pos;
        final boolean rower;

        Seat(Vector3f pos, boolean rower) {
            this.pos = pos;
            this.rower = rower;
        }
    }

    static final class Cannon {
        final Vector3f pos;
        final float yaw; // 0 = вперед, 90 = ліворуч (+X), -90 = праворуч

        Cannon(Vector3f pos, float yaw) {
            this.pos = pos;
            this.yaw = yaw;
        }

        Vector3f dir() {
            double r = Math.toRadians(yaw);
            return new Vector3f((float) Math.sin(r), 0, (float) Math.cos(r));
        }
    }

    static final class SBox {
        final SRole role;
        final int idx;
        final Vector3f center;
        final Vector3f size;

        SBox(SRole role, int idx, Vector3f center, Vector3f size) {
            this.role = role;
            this.idx = idx;
            this.center = center;
            this.size = size;
        }
    }

    /** Майданчик, по якому ходять (шалкери): локальні координати верху підлоги. */
    static final class Deck {
        final float x0, x1, z0, z1, top;

        Deck(float x0, float x1, float z0, float z1, float top) {
            this.x0 = x0;
            this.x1 = x1;
            this.z0 = z0;
            this.z1 = z1;
            this.top = top;
        }
    }

    static final class Ship {
        final String id;
        final String name;
        final int cmd;
        final List<SiegeDefs.Part> parts = new ArrayList<>();
        final Map<String, SiegeDefs.Group> groups = new LinkedHashMap<>();
        final List<SBox> boxes = new ArrayList<>();
        final List<Seat> seats = new ArrayList<>();
        final List<Cannon> cannons = new ArrayList<>();
        final List<Deck> decks = new ArrayList<>();
        double length, beam, deckY;
        double hp = 100;
        double maxSpeed = 0.3;
        double turnRate = 1.2;      // градусів/тік при повністю повернутому стерні й повній швидкості
        double accel = 0.012;
        double lift = 0;            // підйом над водою при спавні
        double sailFloor = 0.15;    // ефективність вітрила проти вітру (0.15 = прямі, 0.4 = косі)
        boolean hasSail;
        boolean tiller;             // румпель замість штурвала
        int helmSeat = -1;             // індекс місця стернового (-1 = немає)
        boolean hasHelm = true;
        int oarsPerSide;
        boolean directOars;         // весла керуються напряму (човни); інакше - гребці на лавках
        int oarCount;
        String desc = "";
        float boardX;               // де хітбокси трапу
        Vector3f helmPos = new Vector3f();
        Vector3f anchorPos = new Vector3f();
        Vector3f oarVarsNote = new Vector3f();

        Ship(String id, String name, int cmd) {
            this.id = id;
            this.name = name;
            this.cmd = cmd;
        }

        /** Півширина корпусу на висоті палуби в точці z. */
        double halfWidth(double z, double bowSharp, double sternSharp) {
            return 0;
        }

        /** Точки підлоги (нижня грань шалкера) з кроком spacing. */
        List<Vector3f> floorPoints(double spacing) {
            List<Vector3f> out = new ArrayList<>();
            for (Deck d : decks) {
                int nz = Math.max(1, (int) Math.floor((d.z1 - d.z0) / spacing) + 1);
                int nx = Math.max(1, (int) Math.floor((d.x1 - d.x0) / spacing) + 1);
                for (int iz = 0; iz < nz; iz++) {
                    float z = nz == 1 ? (d.z0 + d.z1) / 2 : d.z0 + (d.z1 - d.z0) * iz / (nz - 1);
                    for (int ix = 0; ix < nx; ix++) {
                        float x = nx == 1 ? (d.x0 + d.x1) / 2 : d.x0 + (d.x1 - d.x0) * ix / (nx - 1);
                        out.add(new Vector3f(x, d.top - 1f, z));
                    }
                }
            }
            return out;
        }
    }

    static final Map<String, Ship> ALL = new LinkedHashMap<>();

    private static final Material HULL = Material.DARK_OAK_PLANKS;
    private static final Material DECK = Material.SPRUCE_PLANKS;
    private static final Material LOG = Material.DARK_OAK_LOG;
    private static final Material BIRCH = Material.STRIPPED_BIRCH_LOG;
    private static final Material CLOTH = Material.WHITE_WOOL;
    private static final Material RED = Material.RED_WOOL;
    private static final Material BLACK = Material.BLACKSTONE;
    private static final Material IRON = Material.IRON_BLOCK;
    private static final Material HAY = Material.HAY_BLOCK;
    private static final Material COAL = Material.COAL_BLOCK;

    private static final Material OAK = Material.OAK_PLANKS;
    private static final Material GOLD = Material.GOLD_BLOCK;
    private static final Material GLOW = Material.GLOWSTONE;
    private static final Material BARREL = Material.BARREL;

    // ===================== будівельник =====================

    private static final class S {
        final Ship s;
        final double L, B, dy;
        final double bowSharp, sternSharp;
        double sheerRise = 0.2;
        double bulwark = 0.55;

        S(Ship s, double L, double B, double dy, double bowSharp, double sternSharp) {
            this.s = s;
            this.L = L;
            this.B = B;
            this.dy = dy;
            this.bowSharp = bowSharp;
            this.sternSharp = sternSharp;
            s.length = L;
            s.beam = B;
            s.deckY = dy;
        }

        static float rs(double v) {
            return (float) (v < 0.3 ? Math.round(v * 100) / 100.0 : Math.round(v * 20) / 20.0);
        }

        static float rp(double v) {
            return (float) (Math.round(v * 100) / 100.0);
        }

        private float[] tabW, tabT;

        private static double lerp(float[] a, double L, double z) {
            double f = (z + L / 2) / 0.5;
            if (f <= 0) return a[0];
            if (f >= a.length - 1) return a[a.length - 1];
            int i = (int) f;
            double u = f - i;
            return a[i] * (1 - u) + a[i + 1] * u;
        }

        double width(double z) {
            if (tabW == null && !tabLoaded) {
                tabLoaded = true;
                tabW = ShipHullData.W.get(s.id);
                tabT = ShipHullData.TOP.get(s.id);
            }
            if (tabW != null) return Math.max(0.3, 2 * lerp(tabW, L, z));
            double t = z / (L / 2);
            double w;
            if (t >= 0) w = taper(t, bowSharp);
            else w = taper(-t, sternSharp);
            return B * w;
        }

        double hw(double z) {
            return width(z) / 2;
        }

        private static double taper(double t, double sharp) {
            double s0 = 0.38;
            if (t <= s0) return 1;
            double u = Math.min(1, (t - s0) / (1 - s0));
            double w = Math.sqrt(Math.max(0, 1 - u * u));
            w = 1 - (1 - w) * sharp;
            return Math.max(0.16, w);
        }

        double sheer(double z) {
            double t = Math.abs(z) / (L / 2);
            double u = Math.max(0, (t - 0.35) / 0.65);
            return sheerRise * u * u;
        }

        private boolean tabLoaded;

        double top(double z) {
            width(z);
            if (tabT != null) return lerp(tabT, L, z);
            return dy + bulwark + sheer(z);
        }

        S box(String g, Material m, double cx, double cy, double cz, double sx, double sy, double sz) {
            s.parts.add(new SiegeDefs.Part(g, m, new Vector3f(rp(cx), rp(cy), rp(cz)), new Quaternionf(), new Vector3f(rs(sx), rs(sy), rs(sz)), false));
            return this;
        }

        S lbox(String g, Material m, double cx, double cy, double cz, double sx, double sy, double sz) {
            s.parts.add(new SiegeDefs.Part(g, m, new Vector3f(rp(cx), rp(cy), rp(cz)), new Quaternionf(), new Vector3f(rs(sx), rs(sy), rs(sz)), true));
            return this;
        }

        /** Полотно вітрила (фарбується барвником). */
        S sailBox(String g, double cx, double cy, double cz, double sx, double sy, double sz) {
            Vector3f size = new Vector3f(rs(sx), rs(sy), rs(sz));
            String key = String.format(java.util.Locale.ROOT, "SAIL:%.3f:%.3f:%.3f", size.x, size.y, size.z);
            s.parts.add(new SiegeDefs.Part(g, CLOTH, new Vector3f(rp(cx), rp(cy), rp(cz)), new Quaternionf(), size, false, key));
            return this;
        }

        /** Візерунок на вітрилі (хрест, смуги): фарбується барвником з іншої руки. */
        S accentBox(String g, double cx, double cy, double cz, double sx, double sy, double sz) {
            Vector3f size = new Vector3f(rs(sx), rs(sy), rs(sz));
            String key = String.format(java.util.Locale.ROOT, "SAIL2:%.3f:%.3f:%.3f", size.x, size.y, size.z);
            s.parts.add(new SiegeDefs.Part(g, CLOTH, new Vector3f(rp(cx), rp(cy), rp(cz)), new Quaternionf(), size, false, key));
            return this;
        }

        S qbox(String g, Material m, double cx, double cy, double cz, double sx, double sy, double sz, double ryDeg, double rzDeg) {
            Quaternionf q = new Quaternionf().rotateY((float) Math.toRadians(ryDeg)).rotateZ((float) Math.toRadians(rzDeg));
            s.parts.add(new SiegeDefs.Part(g, m, new Vector3f(rp(cx), rp(cy), rp(cz)), q, new Vector3f(rs(sx), rs(sy), rs(sz)), false));
            return this;
        }

        S beam(String g, Material m, double x1, double y1, double z1, double x2, double y2, double z2, double t) {
            Vector3f a = new Vector3f(rp(x1), rp(y1), rp(z1));
            Vector3f b = new Vector3f(rp(x2), rp(y2), rp(z2));
            Vector3f dir = new Vector3f(b).sub(a);
            float len = dir.length();
            Vector3f c = new Vector3f(a).add(b).mul(0.5f);
            Quaternionf q = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), dir.normalize());
            s.parts.add(new SiegeDefs.Part(g, m, c, q, new Vector3f(rs(t), rs(len), rs(t)), false));
            return this;
        }

        S rope(double x1, double y1, double z1, double x2, double y2, double z2) {
            return beam(null, CLOTH, x1, y1, z1, x2, y2, z2, 0.05);
        }

        S rot(String name, String var, double px, double py, double pz, double ax, double ay, double az, String parent) {
            SiegeDefs.Group g = new SiegeDefs.Group(name, SiegeDefs.GType.ROT);
            g.var = var;
            g.pivot.set((float) px, (float) py, (float) pz);
            g.axis.set((float) ax, (float) ay, (float) az);
            g.parent = parent;
            s.groups.put(name, g);
            return this;
        }

        S slide(String name, String var, double ax, double ay, double az) {
            SiegeDefs.Group g = new SiegeDefs.Group(name, SiegeDefs.GType.SLIDE);
            g.var = var;
            g.axis.set((float) ax, (float) ay, (float) az);
            s.groups.put(name, g);
            return this;
        }

        S scale(String name, String var, double px, double py, double pz, double ax, double ay, double az, String parent) {
            SiegeDefs.Group g = new SiegeDefs.Group(name, SiegeDefs.GType.SCALE);
            g.var = var;
            g.pivot.set((float) px, (float) py, (float) pz);
            g.axis.set((float) ax, (float) ay, (float) az);
            g.parent = parent;
            s.groups.put(name, g);
            return this;
        }

        S hb(SRole r, int idx, double cx, double cy, double cz, double sx, double sy, double sz) {
            s.boxes.add(new SBox(r, idx, new Vector3f((float) cx, (float) cy, (float) cz), new Vector3f((float) sx, (float) sy, (float) sz)));
            return this;
        }

        // ----- корпус: закритий, з профілем (днище - борт - планшир) і підйомом на кінцях -----

        S hull(Material planks, Material deck) {
            width(0);
            if (tabW != null) return this; // корпус запечений із моделі (див. ShipVisuals)
            double midHalf = 0.38 * L / 2;
            section(planks, deck, -midHalf, midHalf);
            int n = Math.max(2, (int) Math.round((L / 2 - midHalf) / 1.15));
            double sl = (L / 2 - midHalf) / n;
            for (int i = 0; i < n; i++) {
                section(planks, deck, midHalf + i * sl, midHalf + (i + 1) * sl);
                section(planks, deck, -midHalf - (i + 1) * sl, -midHalf - i * sl);
            }
            // кіль
            box(null, planks, 0, -0.58, 0, 0.3, 0.2, L * 0.97);
            // закриття носа
            double zb = L / 2;
            double tb = top(zb);
            box(null, planks, 0, (tb - 0.5) / 2, zb - 0.1, width(zb) * 0.92 + 0.1, tb + 0.5, 0.22);
            // закриття корми (транец) або загострений ахтерштевень
            double zs = -L / 2;
            double ts = top(zs);
            box(null, planks, 0, (ts - 0.5) / 2, zs + 0.1, width(zs) * 0.92 + 0.1, ts + 0.5, 0.22);
            // форштевень і ахтерштевень (із нахилом)
            beam(null, planks, 0, -0.5, zb - 0.55, 0, tb + 0.2, zb + 0.1, 0.26);
            beam(null, planks, 0, -0.5, zs + 0.55, 0, ts + 0.2, zs - 0.1, 0.26);
            return this;
        }

        private void section(Material planks, Material deck, double z0, double z1) {
            double zc = (z0 + z1) / 2, seg = z1 - z0;
            double hw = hw(zc);
            double wa = width(z0), wb = width(z1);
            double top = top(zc);
            double[] f = {0.30, 0.80, 0.97, 1.03};
            double[] yy = {-0.5, -0.05, dy, top};
            for (int sx = -1; sx <= 1; sx += 2) {
                double phi = Math.toDegrees(Math.atan2(sx * (wb - wa) / 2, seg));
                for (int k = 0; k < 3; k++) {
                    double x0 = f[k] * hw, x1 = f[k + 1] * hw;
                    double dyk = yy[k + 1] - yy[k];
                    double len = Math.hypot(x1 - x0, dyk);
                    double tilt = Math.toDegrees(Math.atan2(x1 - x0, dyk));
                    qbox(null, planks, sx * (x0 + x1) / 2, (yy[k] + yy[k + 1]) / 2, zc, 0.16, len + 0.04, seg * 1.1 + 0.02, phi, -sx * tilt);
                }
                qbox(null, OAK, sx * hw * 1.03, top + 0.04, zc, 0.22, 0.1, seg * 1.1 + 0.02, phi, 0);
            }
            box(null, planks, 0, -0.45, zc, 2 * f[0] * hw + 0.3, 0.14, seg * 1.06 + 0.02);
            box(null, deck, 0, dy - 0.06, zc, 2 * f[2] * hw - 0.08, 0.12, seg + 0.02);
        }

        /** Смуги дошок на палубі. */
        S deckStrips(double z0, double z1, double top, double maxHalf) {
            double zc = (z0 + z1) / 2;
            for (double x = -maxHalf; x <= maxHalf + 0.01; x += 0.6) box(null, HULL, x, top + 0.02, zc, 0.05, 0.04, z1 - z0);
            return this;
        }

        S stanchions(double z0, double z1, double step) {
            for (double z = z0; z <= z1 + 0.01; z += step) {
                double h = hw(z) * 1.03;
                for (int sx = -1; sx <= 1; sx += 2) box(null, OAK, sx * h, top(z) + 0.28, z, 0.1, 0.5, 0.1);
            }
            return this;
        }

        S gunport(double z, double sx) {
            double h = hw(z);
            box(null, BLACK, sx * (h * 0.99 + 0.06), dy + 0.3, z, 0.06, 0.45, 0.6);
            box(null, GOLD, sx * (h * 0.99 + 0.07), dy + 0.58, z, 0.05, 0.06, 0.7);
            return this;
        }

        S lantern(double x, double y, double z) {
            box(null, IRON, x, y - 0.14, z, 0.18, 0.05, 0.18);
            box(null, GLOW, x, y, z, 0.2, 0.22, 0.2);
            box(null, IRON, x, y + 0.14, z, 0.24, 0.05, 0.24);
            return this;
        }

        S barrel(double x, double z, double base) {
            box(null, BARREL, x, base + 0.35, z, 0.55, 0.7, 0.55);
            return this;
        }

        S crate(double x, double z, double base, double sz) {
            box(null, OAK, x, base + sz / 2, z, sz, sz, sz);
            box(null, HULL, x, base + sz / 2, z, sz + 0.04, 0.06, sz + 0.04);
            return this;
        }

        S coil(double x, double z, double base) {
            box(null, CLOTH, x, base + 0.05, z, 0.4, 0.1, 0.4);
            box(null, Material.DARK_OAK_PLANKS, x, base + 0.05, z, 0.1, 0.12, 0.1);
            return this;
        }

        S pennant(double x, double y, double z, boolean red) {
            beam(null, LOG, x, y, z, x, y + 0.9, z, 0.07);
            box(null, red ? RED : GOLD, x, y + 0.75, z - 0.45, 0.04, 0.35, 0.9);
            return this;
        }

        S shrouds(double mz, double topY, double spread) {
            for (int sx = -1; sx <= 1; sx += 2) {
                double h = hw(mz) * 1.0 + 0.1;
                for (int j = -1; j <= 1; j += 2) rope(0, topY, mz, sx * h, dy + 0.5, mz + j * spread);
            }
            return this;
        }

        S crowsNest(double z, double y) {
            box(null, OAK, 0, y, z, 1.0, 0.12, 1.0);
            for (int sx = -1; sx <= 1; sx += 2) {
                box(null, HULL, sx * 0.5, y + 0.25, z, 0.06, 0.4, 1.0);
                box(null, HULL, 0, y + 0.25, z + sx * 0.5, 1.0, 0.4, 0.06);
            }
            return this;
        }

        /** Ліхтарі, вікна та оздоби на надбудові. */
        S window(double x, double y, double z, double sx, double sy, double sz) {
            box(null, BLACK, x, y, z, sx, sy, sz);
            box(null, GOLD, x, y + sy / 2 + 0.04, z, sx + (sx > sz ? 0.1 : 0), 0.05, sz + (sz > sx ? 0.1 : 0));
            return this;
        }

        S walk(double z0, double z1, double top, double margin) {
            double wmin = Math.min(width(z0), width(z1));
            double hw = Math.max(0.0, wmin / 2 - margin);
            s.decks.add(new Deck((float) -hw, (float) hw, (float) z0, (float) z1, (float) top));
            return this;
        }

        S mast(double z, double baseY, double topY, double t) {
            beam(null, LOG, 0, baseY, z, 0, topY, z, t);
            box(null, LOG, 0, baseY + 0.15, z, t + 0.3, 0.3, t + 0.3);
            box(null, IRON, 0, baseY + 0.45, z, t + 0.08, 0.08, t + 0.08);
            box(null, IRON, 0, topY - 0.05, z, t + 0.08, 0.08, t + 0.08);
            return this;
        }

        S squareSail(int i, double z, double yardY, double w, double h, boolean cross, boolean stripes) {
            String y = "yard" + i, sl = "sail" + i;
            rot(y, "trim", 0, yardY, z, 0, 1, 0, null);
            scale(sl, "sail", 0, yardY, z, 0, 1, 0, y);
            beam(y, LOG, -w / 2 - 0.4, yardY, z, w / 2 + 0.4, yardY, z, 0.16);
            box(y, IRON, -w / 2 - 0.4, yardY, z, 0.12, 0.2, 0.2);
            box(y, IRON, w / 2 + 0.4, yardY, z, 0.12, 0.2, 0.2);
            if (stripes) {
                int n = 6;
                double sw = w / n;
                for (int k = 0; k < n; k++) {
                    if (k % 2 == 0) accentBox(sl, -w / 2 + sw * (k + 0.5), yardY - h / 2 - 0.05, z, sw, h, 0.08);
                    else sailBox(sl, -w / 2 + sw * (k + 0.5), yardY - h / 2 - 0.05, z, sw, h, 0.08);
                }
            } else {
                sailBox(sl, 0, yardY - h / 2 - 0.05, z, w, h, 0.08);
                // рифи-линви
                for (int k = 1; k <= 2; k++) box(sl, CLOTH, 0, yardY - h * k / 3, z, w, 0.04, 0.12);
            }
            if (cross) {
                for (int side = -1; side <= 1; side += 2) {
                    accentBox(sl, 0, yardY - h / 2 - 0.05, z + side * 0.06, w * 0.16, h * 0.86, 0.04);
                    accentBox(sl, 0, yardY - h * 0.45, z + side * 0.06, w * 0.7, h * 0.16, 0.04);
                }
            }
            return this;
        }

        /** Латинське вітрило: нахилений рей і трикутне полотно зі смуг. */
        S lateen(int i, double z, double yLow, double yHigh, double len) {
            String y = "yard" + i, sl = "sail" + i;
            double zLow = z - len * 0.45, zHigh = z + len * 0.55;
            rot(y, "trim", 0, yHigh, z, 0, 1, 0, null);
            scale(sl, "sail", 0, yHigh, z, 0, 1, 0, y);
            beam(y, LOG, 0, yLow, zLow, 0, yHigh, zHigh, 0.14);
            int bands = 6;
            double bh = (yHigh - yLow) / bands;
            for (int j = 0; j < bands; j++) {
                double yc = yHigh - (j + 0.5) * bh;
                double zy = zLow + (zHigh - zLow) * (yc - yLow) / (yHigh - yLow);
                double l = Math.max(0.5, zy - zLow - 0.1);
                sailBox(sl, 0, yc - 0.05, zLow + 0.05 + l / 2, 0.08, bh, l);
            }
            return this;
        }

        S rudder(double z) {
            z = -L / 2 + 0.75;
            rot("rudder", "rudder", 0, -0.1, z, 0, 1, 0, null);
            box("rudder", HULL, 0, -0.1, z - 0.45, 0.12, 1.1, 0.8);
            box("rudder", IRON, 0, 0.35, z - 0.05, 0.16, 0.08, 0.16);
            box("rudder", IRON, 0, -0.45, z - 0.05, 0.16, 0.08, 0.16);
            return this;
        }

        /** Бортове стернове весло (правий борт), як у вікінгів. */
        S sideRudder(double z) {
            double x = -(hw(z) + 0.12);
            rot("rudder", "rudder", x, 0.2, z, 0, 1, 0, null);
            box("rudder", HULL, x, -0.2, z - 0.35, 0.1, 1.3, 0.7);
            beam("rudder", LOG, x, -0.5, z, x, dy + 0.9, z, 0.14);
            box(null, IRON, x + 0.1, dy + 0.35, z, 0.1, 0.1, 0.35);
            rot("tiller", "tiller", x, dy + 0.9, z, 0, 1, 0, null);
            beam("tiller", BIRCH, x, dy + 0.9, z, x + 1.1, dy + 0.9, z, 0.12);
            box("tiller", LOG, x + 1.1, dy + 0.95, z, 0.2, 0.2, 0.2);
            s.tiller = true;
            s.helmPos.set((float) (x + 0.7), (float) (dy + 0.9), (float) z);
            hb(SRole.HELM_L, 0, x + 0.7, dy + 0.9, z + 0.45, 0.7, 0.8, 0.7);
            hb(SRole.HELM_R, 0, x + 0.7, dy + 0.9, z - 0.45, 0.7, 0.8, 0.7);
            hb(SRole.HELM_C, 0, x + 0.2, dy + 0.9, z, 0.5, 0.8, 0.5);
            return this;
        }

        S wheel(double z, double base) {
            double cy = base + 1.05;
            beam(null, LOG, 0, base, z, 0, base + 0.75, z, 0.25);
            box(null, GOLD, 0, base + 0.05, z, 0.5, 0.1, 0.5);
            rot("wheel", "wheel", 0, cy, z, 0, 0, 1, null);
            Quaternionf q = new Quaternionf().rotateY((float) Math.toRadians(90));
            s.parts.add(new SiegeDefs.Part("wheel", IRON, new Vector3f(0, rp(cy), rp(z)), q, new Vector3f(0.3f, 1.0f, 1.0f), false, "WHEEL:0.500"));
            s.helmPos.set(0, (float) cy, (float) z);
            hb(SRole.HELM_L, 0, 0.5, cy, z, 0.6, 1.4, 0.7);
            hb(SRole.HELM_R, 0, -0.5, cy, z, 0.6, 1.4, 0.7);
            hb(SRole.HELM_C, 0, 0, cy, z, 0.4, 0.7, 0.7);
            return this;
        }

        S tiller(double z) {
            double py = dy + 0.45;
            rot("tiller", "tiller", 0, py, z, 0, 1, 0, null);
            beam("tiller", BIRCH, 0, py, z, 0, py, z + 1.5, 0.14);
            box("tiller", LOG, 0, py + 0.1, z + 1.5, 0.22, 0.22, 0.22);
            box(null, IRON, 0, py - 0.15, z, 0.25, 0.1, 0.25);
            s.tiller = true;
            s.helmPos.set(0, (float) py, (float) (z + 1.5));
            hb(SRole.HELM_L, 0, 0.5, py, z + 1.1, 0.7, 0.8, 0.8);
            hb(SRole.HELM_R, 0, -0.5, py, z + 1.1, 0.7, 0.8, 0.8);
            hb(SRole.HELM_C, 0, 0, py, z + 0.5, 0.5, 0.8, 0.6);
            return this;
        }

        /** Фал і шкот: мотузки з боків біля щогли. Права - тягнути вгору (розправити), ліва - потравити (згорнути). */
        private double pendingSail = Double.NaN;

        S sailControl(double z) {
            pendingSail = z;
            return this;
        }

        private boolean sailFree(double x, double z, double top) {
            for (SBox b : s.boxes) {
                if (b.role == SRole.SAIL_UP || b.role == SRole.SAIL_DOWN) continue;
                if (b.role != SRole.SEAT && b.role != SRole.CANNON && b.role != SRole.HELM_L && b.role != SRole.HELM_R
                        && b.role != SRole.HELM_C && b.role != SRole.OAR_L && b.role != SRole.OAR_R) continue;
                if (Math.abs(b.center.x - x) < (b.size.x + 0.9) / 2 + 0.05 && Math.abs(b.center.z - z) < (b.size.z + 0.9) / 2 + 0.05
                        && Math.abs(b.center.y - (top + 1.0)) < (b.size.y + 2.0) / 2) return false;
            }
            return true;
        }

        /** Викликається в кінці: ставить фал і шкот там, де вони не заважають сидінням, гарматам і керму. */
        Ship finish() {
            if (!Double.isNaN(pendingSail)) {
                double z = pendingSail;
                double[] offs = {0, -0.5, 0.5, -1.0, 1.0, -1.5, 1.5, -2.0, 2.0, -2.5, 2.5, -3.0, 3.0};
                double zz = z - 0.6, hwx = 0.5, top = dy;
                for (double o : offs) {
                    zz = z - 0.6 + o;
                    hwx = Math.max(0.5, hw(zz) - 0.5);
                    top = topAt(hwx, zz);
                    if (sailFree(hwx, zz, top) && sailFree(-hwx, zz, top)) break;
                }
                for (int sd = -1; sd <= 1; sd += 2) {
                    double x = sd * hwx;
                    box(null, LOG, x, top + 0.45, zz, 0.16, 0.9, 0.16);
                    box(null, IRON, x, top + 0.9, zz, 0.3, 0.08, 0.08);
                    rope(sd * 0.25, top + 2.9, z, x, top + 0.92, zz);
                    box(null, sd > 0 ? RED : CLOTH, x, top + 1.25, zz, 0.12, 0.12, 0.12);
                }
                hb(SRole.SAIL_UP, 0, hwx, top + 1.0, zz, 0.9, 2.0, 0.9);
                hb(SRole.SAIL_DOWN, 0, -hwx, top + 1.0, zz, 0.9, 2.0, 0.9);
                pendingSail = Double.NaN;
            }
            return s;
        }

        /** Висота палуби під точкою (найвища з уже доданих). */
        double topAt(double x, double z) {
            double t = dy;
            for (Deck d : s.decks) {
                if (x >= d.x0 - 0.2 && x <= d.x1 + 0.2 && z >= d.z0 - 0.2 && z <= d.z1 + 0.2 && d.top > t) t = d.top;
            }
            return t;
        }

        S seat(double x, double z, boolean rower) {
            double top = topAt(x, z);
            box(null, OAK, x, top + 0.38, z, 0.85, 0.1, 0.5);
            box(null, LOG, x - 0.3, top + 0.18, z, 0.1, 0.3, 0.4).box(null, LOG, x + 0.3, top + 0.18, z, 0.1, 0.3, 0.4);
            s.seats.add(new Seat(new Vector3f(rp(x), (float) (top + 0.43), rp(z)), rower));
            hb(SRole.SEAT, s.seats.size() - 1, x, top + 0.6, z, 0.92, 0.95, 0.92);
            return this;
        }

        /** Сидіння стернового біля керма (на ньому можна сидіти й керувати). */
        S helmSeat(double x, double z) {
            seat(x, z, false);
            s.helmSeat = s.seats.size() - 1;
            return this;
        }

        S cannon(double x, double z, double yawDeg, double baseY) {
            int i = s.cannons.size();
            Cannon c = new Cannon(new Vector3f(rp(x), (float) (baseY + 0.55), rp(z)), (float) yawDeg);
            s.cannons.add(c);
            Vector3f d = c.dir();
            String g = "c" + i;
            slide(g, "rec" + i, -d.x, 0, -d.z);
            Vector3f p = c.pos;
            beam(g, BLACK, p.x - d.x * 0.5, p.y, p.z - d.z * 0.5, p.x + d.x * 0.75, p.y, p.z + d.z * 0.75, 0.38);
            box(g, IRON, p.x + d.x * 0.7, p.y, p.z + d.z * 0.7, d.x != 0 ? 0.12 : 0.5, 0.5, d.z != 0 ? 0.12 : 0.5);
            box(g, GOLD, p.x + d.x * 0.1, p.y, p.z + d.z * 0.1, d.x != 0 ? 0.1 : 0.44, 0.44, d.z != 0 ? 0.1 : 0.44);
            box(g, IRON, p.x - d.x * 0.52, p.y, p.z - d.z * 0.52, 0.28, 0.28, 0.28);
            lbox(g, COAL, p.x + d.x * 0.62, p.y, p.z + d.z * 0.62, 0.3, 0.3, 0.3);
            box(null, HULL, p.x, baseY + 0.12, p.z, Math.abs(d.x) > 0.5 ? 1.2 : 0.8, 0.24, Math.abs(d.z) > 0.5 ? 1.2 : 0.8);
            box(null, LOG, p.x, baseY + 0.3, p.z, Math.abs(d.x) > 0.5 ? 0.7 : 0.5, 0.2, Math.abs(d.z) > 0.5 ? 0.7 : 0.5);
            // ядра біля гармати
            box(null, COAL, p.x - d.z * 0.7, baseY + 0.15, p.z + d.x * 0.7, 0.28, 0.28, 0.28);
            hb(SRole.CANNON, i, p.x, p.y, p.z, 1.25, 1.0, 1.25);
            return this;
        }

        /** Рядок весел з обох бортів. Групи oL{i}/oR{i} гойдаються змінними rowL/rowR. */
        S oars(int perSide, double z0, double z1) {
            s.oarsPerSide = perSide;
            double oy = dy + 0.5;
            for (int i = 0; i < perSide; i++) {
                double z = perSide == 1 ? (z0 + z1) / 2 : z0 + (z1 - z0) * i / (perSide - 1);
                double hw = hw(z);
                for (int side = 1; side >= -1; side -= 2) {
                    String g = (side > 0 ? "oL" : "oR") + i;
                    box(null, IRON, side * hw, oy + 0.02, z, 0.12, 0.12, 0.12);
                    rot(g, side > 0 ? "rowL" : "rowR", side * hw, oy, z, 0, 1, 0, null);
                    beam(g, BIRCH, side * (hw - 0.65), oy + 0.12, z, side * (hw + 1.7), oy - 0.45, z, 0.1);
                    box(g, OAK, side * (hw + 1.95), oy - 0.55, z, 0.55, 0.05, 0.28);
                }
            }
            s.oarCount = perSide;
            return this;
        }
    }

    static {
        add(fishing());
        add(knarr());
        add(longship());
        add(cog());
        add(dromon());
        add(galley());
        add(galleon());
        if (!Boolean.getBoolean("mb.nobake")) ShipVisuals.apply(ALL);
    }

    private static void add(Ship s) {
        ALL.put(s.id, s);
    }

    // ===================== кораблі =====================

    private static Ship fishing() {
        Ship s = new Ship("fishing", "Рибальський човен", 2202);
        s.lift = 0.5;
        S b = new S(s, 7.0, 2.7, 0.45, 0.85, 0.4);
        b.sheerRise = 0.5;
        b.bulwark = 0.6;
        s.hp = 75;
        s.maxSpeed = 0.30;
        s.turnRate = 2.0;
        s.hasSail = true;
        s.sailFloor = 0.38;
        s.directOars = true;
        s.desc = "Малий, з вітрилом і веслами";
        b.hull(HULL, DECK);
        b.walk(-2.8, 2.5, 0.45, 0.35);
        b.deckStrips(-2.8, 2.5, 0.45, 0.9);
        b.mast(0.9, 0.45, 4.8, 0.22);
        b.lateen(0, 0.9, 1.7, 4.6, 3.4);
        b.shrouds(0.9, 4.0, 0.4);
        b.rope(0, 4.7, 0.9, 0, 1.2, 3.4);
        b.sailControl(0.9);
        b.tiller(-3.0);
        b.rudder(-3.5);
        b.helmSeat(0, -0.9).seat(0.9, 0.7, false).seat(-0.9, 0.7, false).seat(0.0, 1.9, false);
        // улов, сіті, ящики
        b.crate(0.85, -1.9, 0.45, 0.6).crate(-0.85, -1.9, 0.45, 0.5);
        b.barrel(0.9, -2.5, 0.45).barrel(-0.9, -2.5, 0.45);
        b.box(null, HAY, 0, 0.6, 2.4, 0.9, 0.3, 0.7);
        b.coil(-0.9, 2.2, 0.45);
        b.rot("oL0", "rowL", 1.3, 0.95, 0.4, 0, 1, 0, null);
        b.rot("oR0", "rowR", -1.3, 0.95, 0.4, 0, 1, 0, null);
        b.box(null, IRON, 1.3, 0.95, 0.4, 0.12, 0.12, 0.12).box(null, IRON, -1.3, 0.95, 0.4, 0.12, 0.12, 0.12);
        b.beam("oL0", BIRCH, 0.7, 1.0, 0.4, 3.0, 0.5, 0.4, 0.1).box("oL0", OAK, 3.2, 0.45, 0.4, 0.55, 0.05, 0.28);
        b.beam("oR0", BIRCH, -0.7, 1.0, 0.4, -3.0, 0.5, 0.4, 0.1).box("oR0", OAK, -3.2, 0.45, 0.4, 0.55, 0.05, 0.28);
        s.oarsPerSide = 1;
        b.hb(SRole.OAR_L, 0, 1.55, 0.9, 0.4, 0.9, 0.8, 0.9);
        b.hb(SRole.OAR_R, 0, -1.55, 0.9, 0.4, 0.9, 0.8, 0.9);
        return b.finish();
    }

    private static Ship knarr() {
        Ship s = new Ship("knarr", "Кнарр", 2203);
        s.lift = 0.15;
        S b = new S(s, 11.0, 4.6, 0.8, 0.85, 0.85);
        b.sheerRise = 0.7;
        b.bulwark = 0.6;
        s.hp = 150;
        s.maxSpeed = 0.24;
        s.turnRate = 1.3;
        s.hasSail = true;
        s.sailFloor = 0.2;
        s.desc = "Вантажний торговий корабель";
        b.hull(HULL, DECK);
        b.walk(-4.4, 4.2, 0.8, 0.5);
        b.deckStrips(-4.4, 4.2, 0.8, 1.8);
        b.stanchions(-4.0, 4.0, 2.0);
        b.mast(0.4, 0.8, 8.2, 0.32);
        b.squareSail(0, 0.4, 7.6, 4.8, 4.4, false, false);
        b.shrouds(0.4, 7.2, 0.5);
        b.rope(0, 8.1, 0.4, 0, 1.6, 5.5).rope(0, 8.1, 0.4, 0, 1.6, -5.5);
        b.sailControl(0.4);
        b.sideRudder(-4.4);
        // вантаж: клітки, бочки, ящики
        for (int i = -1; i <= 1; i += 2) {
            b.barrel(i * 1.3, -2.1, 0.8).barrel(i * 0.7, -2.5, 0.8).crate(i * 1.5, -3.2, 0.8, 0.6);
            b.crate(i * 1.2, 2.8, 0.8, 0.7);
            b.beam(null, BIRCH, i * 1.2 - 0.5, 0.8, 1.2 - 0.5, i * 1.2 - 0.5, 2.1, 1.2 - 0.5, 0.08);
            b.beam(null, BIRCH, i * 1.2 + 0.5, 0.8, 1.2 - 0.5, i * 1.2 + 0.5, 2.1, 1.2 - 0.5, 0.08);
            b.beam(null, BIRCH, i * 1.2 - 0.5, 0.8, 1.2 + 0.5, i * 1.2 - 0.5, 2.1, 1.2 + 0.5, 0.08);
            b.beam(null, BIRCH, i * 1.2 + 0.5, 0.8, 1.2 + 0.5, i * 1.2 + 0.5, 2.1, 1.2 + 0.5, 0.08);
            b.box(null, BIRCH, i * 1.2, 2.1, 1.2, 1.15, 0.1, 1.15);
            b.box(null, BIRCH, i * 1.2, 1.45, 1.2, 1.12, 0.06, 0.06).box(null, BIRCH, i * 1.2, 1.45, 1.2, 0.06, 0.06, 1.12);
            b.box(null, HAY, i * 1.2, 0.95, 1.2, 0.9, 0.3, 0.9);
        }
        b.coil(0, 3.3, 0.8).coil(0.6, -3.6, 0.8);
        b.helmSeat(0.2, -3.4).seat(1.3, -3.0, false).seat(-1.3, -3.0, false).seat(0, 3.4, false);
        b.hb(SRole.BOARD, 0, 2.2, 0.9, 0.0, 0.9, 1.4, 1.6);
        b.hb(SRole.BOARD, 1, -2.2, 0.9, 0.0, 0.9, 1.4, 1.6);
        return b.finish();
    }

    private static Ship longship() {
        Ship s = new Ship("longship", "Драккар", 2204);
        s.lift = 0.4;
        S b = new S(s, 14.0, 3.4, 0.55, 1.0, 1.0);
        b.sheerRise = 0.9;
        b.bulwark = 0.5;
        s.hp = 140;
        s.maxSpeed = 0.46;
        s.turnRate = 1.6;
        s.hasSail = true;
        s.sailFloor = 0.15;
        s.desc = "Довгий і швидкий, веслярський";
        b.hull(HULL, DECK);
        // голова дракона на носі
        // хвіст на кормі
        b.walk(-5.9, 5.8, 0.55, 0.4);
        b.deckStrips(-5.9, 5.8, 0.55, 1.2);
        b.stanchions(-5.5, 5.5, 2.75);
        b.mast(0.2, 0.55, 7.8, 0.3);
        b.box(null, LOG, 0, 0.85, 0.2, 0.9, 0.3, 1.4);
        b.squareSail(0, 0.2, 7.2, 5.4, 4.8, false, true);
        b.shrouds(0.2, 6.6, 0.4);
        b.rope(0, 7.7, 0.2, 0, 1.4, 6.9).rope(0, 7.7, 0.2, 0, 1.2, -6.9);
        b.pennant(0, 7.8, 0.2, true);
        b.sailControl(0.2);
        b.sideRudder(-5.2);
        b.oars(6, -3.9, 3.9);
        for (double z : new double[]{-3.0, -1.5, 1.8, 3.2}) {
            b.seat(0.85, z, true);
            b.seat(-0.85, z, true);
        }
        b.helmSeat(0.2, -4.1).seat(0, 4.5, false);
        // щити по бортах
        for (int i = 0; i < 7; i++) {
            double z = -4.5 + i * 1.5;
            double hw = b.hw(z);
            Material m1 = i % 2 == 0 ? RED : CLOTH;
            b.box(null, m1, hw + 0.1, 1.05, z, 0.08, 0.62, 0.62).box(null, m1, -hw - 0.1, 1.05, z, 0.08, 0.62, 0.62);
            b.box(null, IRON, hw + 0.15, 1.05, z, 0.05, 0.14, 0.14).box(null, IRON, -hw - 0.15, 1.05, z, 0.05, 0.14, 0.14);
        }
        // скрині гребців
        b.box(null, OAK, 0, 0.8, 3.9, 0.8, 0.5, 0.6).box(null, OAK, 0, 0.8, -3.9, 0.8, 0.5, 0.6);
        b.coil(0.6, 4.5, 0.55).barrel(-0.6, 4.6, 0.55);
        return b.finish();
    }

    private static Ship cog() {
        Ship s = new Ship("cog", "Когг", 2205);
        s.lift = 0.05;
        S b = new S(s, 12.5, 4.6, 0.9, 0.7, 0.35);
        b.sheerRise = 0.25;
        b.bulwark = 0.9;
        s.hp = 200;
        s.maxSpeed = 0.22;
        s.turnRate = 1.0;
        s.hasSail = true;
        s.sailFloor = 0.18;
        s.desc = "Важкий торговий, з гарматами";
        b.hull(HULL, DECK);
        double ct = 0.9 + 1.0;
        // кормова надбудова
        b.box(null, DECK, 0, ct - 0.06, -4.2, b.width(-4.2) - 0.2, 0.12, 3.0);
        for (int sx = -1; sx <= 1; sx += 2) {
            b.box(null, HULL, sx * (b.width(-4.2) / 2 - 0.1), 1.45, -4.2, 0.14, 1.1, 3.0);
            b.box(null, OAK, sx * (b.width(-4.2) / 2 - 0.1), 2.05, -4.2, 0.2, 0.1, 3.0);
        }
        b.box(null, HULL, 0, 1.45, -2.75, b.width(-3.0) - 0.2, 1.1, 0.14);
        b.box(null, OAK, 0, 2.05, -2.75, b.width(-3.0) - 0.1, 0.1, 0.2);
        b.window(0.9, 1.5, -5.75, 0.6, 0.4, 0.06).window(-0.9, 1.5, -5.75, 0.6, 0.4, 0.06).window(0.0, 1.5, -5.75, 0.6, 0.4, 0.06);
        b.beam(null, LOG, 1.4, 0.9, -5.4, 1.4, 2.5, -5.4, 0.12).beam(null, LOG, -1.4, 0.9, -5.4, -1.4, 2.5, -5.4, 0.12);
        // носова надбудова
        b.box(null, DECK, 0, ct - 0.06, 4.6, b.width(4.6) - 0.2, 0.12, 2.2);
        b.box(null, HULL, 0, 1.45, 3.5, b.width(3.8) - 0.3, 1.1, 0.14);
        b.box(null, OAK, 0, 2.05, 3.5, b.width(3.8) - 0.2, 0.1, 0.2);
        s.decks.add(new Deck(-1.0f, 1.0f, -5.4f, -3.2f, (float) ct));
        s.decks.add(new Deck(-0.7f, 0.7f, 4.0f, 5.0f, (float) ct));
        b.walk(-2.3, 3.0, 0.9, 0.5);
        b.deckStrips(-2.3, 3.0, 0.9, 1.8);
        b.stanchions(-2.0, 3.0, 2.5);
        // бушприт
        b.beam(null, LOG, 0, 1.9, 5.5, 0, 2.7, 7.4, 0.2);
        b.mast(0.3, 0.9, 9.2, 0.36);
        b.squareSail(0, 0.3, 8.6, 5.6, 5.2, true, false);
        b.crowsNest(0.3, 8.9);
        b.shrouds(0.3, 8.4, 0.5);
        b.rope(0, 9.1, 0.3, 0, 2.3, 6.9).rope(0, 9.1, 0.3, 0, 2.3, -5.5);
        b.pennant(0, 9.2, 0.3, true);
        b.sailControl(0.3);
        b.wheel(-4.9, ct);
        b.rudder(-6.4);
        b.cannon(1.6, -0.8, 90, 0.9).cannon(-1.6, -0.8, -90, 0.9).cannon(1.6, 1.6, 90, 0.9).cannon(-1.6, 1.6, -90, 0.9);
        for (double z : new double[]{-0.8, 1.6}) {
            b.gunport(z, 1).gunport(z, -1);
        }
        // вантаж
        b.box(null, HAY, 0.0, 1.25, 2.1, 0.9, 0.7, 0.9).barrel(-0.9, -2.1, 0.9).barrel(-0.4, -2.3, 0.9).crate(0.9, -2.0, 0.9, 0.6);
        b.beam(null, BIRCH, -1.0, 0.9, 0.2, -1.0, 1.9, 0.2, 0.08).beam(null, BIRCH, 1.0, 0.9, 0.2, 1.0, 1.9, 0.2, 0.08);
        b.coil(0.6, 2.4, 0.9);
        b.helmSeat(0, -3.9).seat(1.0, -3.2, false).seat(-1.0, -3.2, false).seat(0, 4.5, false);
        b.hb(SRole.BOARD, 0, 2.5, 1.0, 1.4, 0.9, 1.4, 1.6);
        b.hb(SRole.BOARD, 1, -2.5, 1.0, 1.4, 0.9, 1.4, 1.6);
        return b.finish();
    }

    private static Ship dromon() {
        Ship s = new Ship("dromon", "Дромон", 2206);
        s.lift = 0.3;
        S b = new S(s, 17.0, 3.7, 0.65, 1.0, 0.6);
        b.sheerRise = 0.6;
        b.bulwark = 0.5;
        s.hp = 230;
        s.maxSpeed = 0.36;
        s.turnRate = 1.1;
        s.hasSail = true;
        s.sailFloor = 0.4;
        s.desc = "Візантійський: таран, весла, вітрила";
        b.hull(HULL, DECK);
        // таран із бронзовим наконечником
        b.beam(null, IRON, 0, 0.05, 8.2, 0, 0.05, 9.9, 0.4);
        b.box(null, GOLD, 0, 0.05, 10.05, 0.55, 0.55, 0.3);
        b.beam(null, LOG, 0, 0.1, 8.3, 0, 0.9, 8.6, 0.2);
        // високий вигнутий ахтерштевень
        b.walk(-7.0, 7.0, 0.65, 0.4);
        b.deckStrips(-7.0, 7.0, 0.65, 1.2);
        b.stanchions(-7.5, 7.5, 2.5);
        // носова платформа
        b.box(null, DECK, 0, 1.53, 6.5, b.width(6.5) - 0.3, 0.12, 2.2);
        b.box(null, HULL, 0, 1.2, 5.4, b.width(5.5) - 0.5, 0.6, 0.12);
        s.decks.add(new Deck(-0.6f, 0.6f, 6.0f, 7.0f, 1.59f));
        b.mast(1.8, 0.65, 8.4, 0.3);
        b.lateen(0, 1.8, 2.6, 8.2, 6.0);
        b.mast(-3.4, 0.65, 6.4, 0.26);
        b.lateen(1, -3.4, 2.2, 6.2, 4.4);
        b.shrouds(1.8, 7.2, 0.5).shrouds(-3.4, 5.6, 0.5);
        b.rope(0, 8.3, 1.8, 0, 1.6, 8.2).rope(0, 8.3, 1.8, 0, 1.4, -3.4);
        b.pennant(0, 8.4, 1.8, true).pennant(0, 6.4, -3.4, false);
        b.sailControl(1.8);
        b.tiller(-7.2);
        b.rudder(-8.3);
        b.oars(8, -5.6, 5.6);
        for (int i = 0; i < 4; i++) {
            double z = -3.6 + i * 2.4;
            b.seat(1.0, z, true);
            b.seat(-1.0, z, true);
        }
        b.helmSeat(0, -5.0).seat(0, 4.4, false);
        // тент на кормі
        for (int sx = -1; sx <= 1; sx += 2) for (int sz = -1; sz <= 1; sz += 2) b.beam(null, LOG, sx * 1.2, 0.65, -6.0 + sz * 0.9, sx * 1.2, 2.2, -6.0 + sz * 0.9, 0.1);
        b.box(null, RED, 0, 2.3, -6.0, 2.8, 0.08, 2.2);
        b.box(null, CLOTH, 0, 2.31, -6.0, 0.8, 0.08, 2.2);
        // щити по бортах
        for (int i = 0; i < 6; i++) {
            double z = -5 + i * 2.0;
            double hw = b.hw(z);
            b.box(null, i % 2 == 0 ? RED : GOLD, hw + 0.1, 1.05, z, 0.08, 0.55, 0.55).box(null, i % 2 == 0 ? RED : GOLD, -hw - 0.1, 1.05, z, 0.08, 0.55, 0.55);
        }
        b.cannon(0.0, 6.5, 0, 1.59);
        b.barrel(0.5, 3.0, 0.65).crate(-0.5, 3.4, 0.65, 0.5);
        b.hb(SRole.BOARD, 0, 1.9, 0.9, -1.0, 0.9, 1.4, 1.6);
        b.hb(SRole.BOARD, 1, -1.9, 0.9, -1.0, 0.9, 1.4, 1.6);
        return b.finish();
    }

    private static Ship galley() {
        Ship s = new Ship("galley", "Галера", 2207);
        s.lift = 0.35;
        S b = new S(s, 19.0, 3.2, 0.6, 1.0, 0.8);
        b.sheerRise = 0.55;
        b.bulwark = 0.45;
        s.hp = 170;
        s.maxSpeed = 0.42;
        s.turnRate = 1.0;
        s.hasSail = true;
        s.sailFloor = 0.3;
        s.desc = "Дуже довга, швидка на веслах";
        b.hull(HULL, DECK);
        // ростр і шпорон
        b.beam(null, IRON, 0, 0.1, 9.0, 0, 0.1, 10.6, 0.35);
        b.box(null, GOLD, 0, 0.1, 10.7, 0.5, 0.5, 0.25);
        b.beam(null, LOG, 0, 0.6, 9.3, 0, 1.6, 9.9, 0.18);
        b.walk(-8.0, 8.0, 0.6, 0.3);
        b.deckStrips(-8.0, 8.0, 0.6, 1.0);
        b.stanchions(-8.5, 8.5, 2.8);
        b.mast(0.5, 0.6, 7.6, 0.28);
        b.lateen(0, 0.5, 2.4, 7.4, 5.0);
        b.shrouds(0.5, 6.4, 0.5);
        b.rope(0, 7.5, 0.5, 0, 1.4, 9.0).rope(0, 7.5, 0.5, 0, 1.4, -8.6);
        b.pennant(0, 7.6, 0.5, true);
        b.sailControl(0.5);
        b.tiller(-8.2);
        b.rudder(-9.2);
        b.oars(10, -6.6, 6.6);
        for (int i = 0; i < 5; i++) {
            double z = -4.6 + i * 2.3;
            b.seat(0.8, z, true);
            b.seat(-0.8, z, true);
        }
        b.helmSeat(0, -5.6).seat(0, -3.2, false);
        // центральний місток уздовж палуби
        b.box(null, OAK, 0, 0.8, -1.0, 0.6, 0.1, 9.0);
        // кормовий навіс
        for (int sx = -1; sx <= 1; sx += 2) for (int sz = -1; sz <= 1; sz += 2) b.beam(null, LOG, sx * 1.0, 0.6, -6.4 + sz * 0.9, sx * 1.0, 2.1, -6.4 + sz * 0.9, 0.1);
        b.box(null, RED, 0, 2.2, -6.4, 2.4, 0.08, 2.2);
        b.cannon(0.0, 6.6, 0, 0.6);
        b.barrel(0.7, 7.4, 0.6).crate(-0.7, 7.5, 0.6, 0.5).coil(0.6, 3.6, 0.6);
        b.hb(SRole.BOARD, 0, 1.7, 0.9, -1.0, 0.9, 1.4, 1.6);
        b.hb(SRole.BOARD, 1, -1.7, 0.9, -1.0, 0.9, 1.4, 1.6);
        return b.finish();
    }

    private static Ship galleon() {
        Ship s = new Ship("galleon", "Галеон", 2208);
        S b = new S(s, 22.0, 6.4, 1.1, 0.85, 0.3);
        b.sheerRise = 0.5;
        b.bulwark = 0.9;
        s.hp = 420;
        s.maxSpeed = 0.20;
        s.turnRate = 0.7;
        s.hasSail = true;
        s.sailFloor = 0.22;
        s.accel = 0.007;
        s.desc = "Величезний бойовий корабель";
        b.hull(HULL, DECK);
        double ct = 1.1 + 1.0;
        // кормова надбудова: стінки повторюють звуження корпусу
        for (double z = -8.75; z < -4.7; z += 0.5) {
            double zz = z + 0.25;
            double hwz = b.hw(zz) - 0.12;
            b.box(null, DECK, 0, ct - 0.06, zz, 2 * hwz, 0.12, 0.56);
            for (int sx = -1; sx <= 1; sx += 2) {
                b.box(null, HULL, sx * hwz, 1.65, zz, 0.14, 1.1, 0.56);
                b.box(null, OAK, sx * hwz, 2.25, zz, 0.2, 0.1, 0.56);
            }
        }
        double zt = -8.95, wt = b.hw(zt) - 0.12;
        b.box(null, HULL, 0, 1.65, zt, 2 * wt, 1.1, 0.14);
        b.box(null, OAK, 0, 2.25, zt, 2 * wt + 0.1, 0.1, 0.2);
        b.box(null, HULL, 0, 1.65, -4.7, b.width(-4.8) - 0.2, 1.1, 0.14);
        b.box(null, OAK, 0, 2.25, -4.7, b.width(-4.8) - 0.1, 0.1, 0.2);
        for (int k = -1; k <= 1; k++) b.window(k * 0.75, 1.7, zt - 0.08, 0.5, 0.4, 0.04);
        b.box(null, GOLD, 0, 2.05, zt - 0.08, 2 * wt - 0.3, 0.07, 0.04).box(null, GOLD, 0, 1.3, zt - 0.08, 2 * wt - 0.3, 0.07, 0.04);
        // носова надбудова
        b.box(null, DECK, 0, ct - 0.06, 7.4, b.width(7.4) - 0.2, 0.12, 3.0);
        b.box(null, HULL, 0, 1.65, 5.9, b.width(6.0) - 0.3, 1.1, 0.14);
        b.box(null, OAK, 0, 2.25, 5.9, b.width(6.0) - 0.2, 0.1, 0.2);
        s.decks.add(new Deck(-1.3f, 1.3f, -8.8f, -5.0f, (float) ct));
        s.decks.add(new Deck(-1.0f, 1.0f, 6.9f, 8.0f, (float) ct));
        b.walk(-4.4, 5.4, 1.1, 0.6);
        b.deckStrips(-4.4, 5.4, 1.1, 2.4);
        b.stanchions(-4.0, 5.0, 2.5);
        // бушприт і носова фігура
        b.beam(null, LOG, 0, 2.2, 9.5, 0, 3.4, 12.2, 0.28);
        b.box(null, GOLD, 0, 2.3, 11.3, 0.4, 0.6, 0.5);
        b.rope(0, 3.4, 12.0, 0, 1.4, 10.5);
        b.mast(3.8, 1.1, 11.2, 0.4);
        b.squareSail(0, 3.8, 10.6, 6.4, 5.4, false, false);
        b.crowsNest(3.8, 11.5);
        b.mast(-0.2, 1.1, 12.8, 0.42);
        b.squareSail(1, -0.2, 12.2, 7.2, 6.0, true, false);
        b.crowsNest(-0.2, 12.5);
        b.mast(-5.2, ct, 9.6, 0.3);
        b.lateen(2, -5.2, 4.2, 9.2, 4.4);
        b.shrouds(3.8, 10.4, 0.6).shrouds(-0.2, 11.6, 0.6).shrouds(-5.2, 8.8, 0.5);
        b.rope(0, 11.0, 3.8, 0, 3.4, 12.0).rope(0, 12.7, -0.2, 0, 11.0, 3.8).rope(0, 12.7, -0.2, 0, 9.4, -5.2);
        b.pennant(0, 12.8, -0.2, true).pennant(0, 11.2, 3.8, false);
        b.sailControl(-0.2);
        b.wheel(-7.6, ct);
        b.rudder(0);
        b.cannon(2.4, -2.6, 90, 1.1).cannon(-2.4, -2.6, -90, 1.1);
        b.cannon(2.5, -0.6, 90, 1.1).cannon(-2.5, -0.6, -90, 1.1);
        b.cannon(2.4, 1.4, 90, 1.1).cannon(-2.4, 1.4, -90, 1.1);
        b.cannon(0.0, 8.0, 0, ct);
        for (double z : new double[]{-2.6, -0.6, 1.4}) b.gunport(z, 1).gunport(z, -1);
        b.box(null, HAY, 1.2, 1.5, 3.6, 0.9, 0.9, 0.9).crate(-1.2, 3.6, 1.1, 0.8).barrel(1.2, 2.4, 1.1).barrel(-1.2, 2.5, 1.1).barrel(0.4, 2.6, 1.1);
        b.coil(0.8, 4.6, 1.1);
        b.helmSeat(0, -8.3).seat(1.2, -6.4, false).seat(-1.2, -6.4, false).seat(0, 6.5, false);
        b.hb(SRole.BOARD, 0, 3.4, 1.3, 2.8, 0.9, 1.6, 1.6);
        b.hb(SRole.BOARD, 1, -3.4, 1.3, 2.8, 0.9, 1.6, 1.6);
        return b.finish();
    }
}
