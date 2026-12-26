package tv.duel;

import net.minecraft.core.particles.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.Vec3;
import java.util.WeakHashMap;

/** Native particles only. Cap the optional detail, never a gameplay action, in a crowded battle. */
public final class Signals {
    static final int LEAF = 0x49FF56, GOLD = 0xFFDA42, VIOLET = 0x9540FF, BLUE = 0x54D9FF;
    private static final class Budget { long epoch=-1; int left; String mode="normal"; long sent; }
    private static final WeakHashMap<ServerLevel,Budget> budgets = new WeakHashMap<>();
    public static void mode(ServerLevel l,String mode) {
        var b=budgets.computeIfAbsent(l,k->new Budget());
        b.mode=mode;
        b.epoch=-1;
    }
    public static long sent(ServerLevel l) {
        var b=budgets.get(l);
        return b==null?0:b.sent;
    }
    private static boolean reserve(ServerLevel l, int cost) {
        var b = budgets.computeIfAbsent(l, k -> new Budget());
        long time = l.getServer().getTickCount() / 4;
        if (b.epoch != time) {
            b.epoch = time;
            b.left = switch (b.mode) { case "off" -> 0; case "lite" -> 64; default -> 256; };
        }
        if (b.left < cost) return false;
        b.left -= cost;
        b.sent+=cost;
        return true;
    }
    static Vec3 center(Entity m) { return m.position().add(0, m.getBbHeight() * .60, 0); }
    static Vec3 hand(Mob v, Entity to) {
        Vec3 f = center(to).subtract(center(v)).multiply(1,0,1).normalize();
        double right = v.getMainArm() == HumanoidArm.RIGHT ? .28 : -.28;
        return center(v).add(f.scale(.46)).add(-f.z * right, .09, f.x * right);
    }
    private static void dot(ServerLevel l, Vec3 p, int rgb, float size) {
        l.sendParticles(new DustParticleOptions(rgb, size),p.x,p.y,p.z,1,0,0,0,0);
    }
    static void trail(ServerLevel l,Vec3 pos,int rgb) {
        if (reserve(l,1)) dot(l,pos,rgb,1.02f);
    }
    static void burst(ServerLevel l, ParticleOptions effect, Vec3 p, int count) {
        if (reserve(l,1)) l.sendParticles(effect,p.x,p.y,p.z,count,.22,.15,.22,.06);
    }
    static void crumbs(ServerLevel l, Item item, Vec3 p) {
        burst(l,new ItemParticleOption(ParticleTypes.ITEM,item),p,10);
    }
    static void ray(ServerLevel l, Mob from, Entity to, int primary, int accent) {
        Vec3 a = hand(from,to), b = center(to);
        if (!reserve(l,11)) return;
        for (int n=0; n<3; n++) {
            Vec3 end = b.add(0,n*.16,0);
            l.sendParticles(new TrailParticleOption(end,0xFF000000 | (n == 1 ? accent : primary), 6+n),
                    a.x,a.y,a.z,4,.09,.12,.09,0);
        }
        for (int i=0; i<8; i++) {
            double t = i/8.;
            dot(l, a.lerp(b,t).add(0,.20*Math.sin(t*Math.PI),0), i%3==0 ? accent : primary, .94f);
        }
    }
    static void plus(ServerLevel l, LivingEntity m) {
        Vec3 p = m.position().add(0,m.getBbHeight()+.59,0);
        burst(l,ParticleTypes.HAPPY_VILLAGER,center(m),7);
        if (!reserve(l,13)) return;
        dot(l,p,0xFFF88A,1.55f);
        for (int i : new int[]{-2,-1,1,2}) {
            double s = i*.203;
            dot(l,p.add(0,s,0),LEAF,1.28f);
            dot(l,p.add(s,0,0),LEAF,1.27f);
            dot(l,p.add(0,0,s),LEAF,1.27f);
        }
    }
    static void ring(ServerLevel l, Vec3 origin) {
        Vec3 p = origin.add(0,.65,0);
        burst(l,ParticleTypes.WITCH,p,15);
        if (!reserve(l,60)) return;
        for (int i=0; i<30; i++) {
            double angle = i * Math.PI/15;
            Vec3 unit = new Vec3(Math.cos(angle),0,Math.sin(angle));
            Vec3 q = p.add(unit.scale(2.95)).add(0,-.43,0);
            int rgb = (i%3==0 ? 0xF5B6FF : VIOLET);
            dot(l, p.add(unit.scale(.90)), rgb, 1.15f);
            Vec3 a = p.add(unit.scale(.55));
            l.sendParticles(new TrailParticleOption(q, 0xFF000000 | rgb, 8),a.x,a.y,a.z,2,.02,.04,.02,0);
        }
    }
    static void rim(ServerLevel l, Vec3 origin, double radius, int n) {
        if (!reserve(l,n)) return;
        for (int i=0; i<n; i++) {
            double a = 2*Math.PI*i/n;
            dot(l,origin.add(Math.cos(a)*radius,.31,Math.sin(a)*radius),i%4==0 ? 0xDE91FF : 0x803CFF,1.48f);
        }
    }
    static void tether(ServerLevel l, Mob from, Entity hook) {
        Vec3 a = hand(from,hook), b = center(hook);
        int n = Math.min(32,(int)(a.distanceTo(b)*4));
        if (!reserve(l,n)) return;
        for (int i=0; i<n; i++) {
            double t = i/(double)n;
            dot(l,a.lerp(b,t).add(0,-.18*Math.sin(t*Math.PI),0),0xD8E6EC,.68f);
        }
    }
    static void halo(ServerLevel l,Entity e,double radius,double y,int rgb,int n) {
        if (!reserve(l,n)) return;
        for(int i=0;i<n;i++){
            double a=i*2*Math.PI/n;
            dot(l,e.position().add(radius*Math.cos(a),y,radius*Math.sin(a)),rgb,1.32f);
        }
    }
}
