package tv.duel;

import java.util.HashSet;
import java.util.WeakHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.phys.*;

/** Native movement clips against terrain. Sweep that exact segment independently on each leg. */
public final class CompassFlight {
    private static final double SPEED=.78;
    private static final WeakHashMap<Snowball,CompassFlight> flying=new WeakHashMap<>();
    private final HashSet<Integer> contacts=new HashSet<>();
    private final int outbound;
    private final Vec3 away;
    private Vec3 start;
    private boolean returning;

    private CompassFlight(Vec3 direction) {
        away=direction.normalize();
        outbound=(int)Math.ceil(Math.clamp(direction.length()+5.8,7.5,18)/SPEED);
    }
    static void launch(ServerLevel level,Villager v,Snowball disc,LivingEntity target) {
        Vec3 release=Signals.center(v);
        Vec3 aim=Signals.center(target).subtract(release);
        double lead=Math.min(5,aim.length()*.50);
        var flight=new CompassFlight(aim.add(target.getDeltaMovement().multiply(lead,0,lead)));
        disc.setNoGravity(true);
        disc.setPos(release);
        disc.setDeltaMovement(flight.away.scale(SPEED));
        if (!level.addFreshEntity(disc)) return;
        flying.put(disc,flight);
        Teams.state(v).disc=disc.getId();
        Teams.compassOut(v,true);
        v.playSound(SoundEvents.SNOWBALL_THROW,.64f,.80f);
    }
    static boolean ignores(Snowball disc,Entity other) {
        var f=flying.get(disc);
        return f==null || f.contacts.contains(other.getId());
    }
    private void turn(Snowball p) {
        contacts.clear();
        returning=true;
        p.playSound(SoundEvents.TRIDENT_RETURN,.38f,1.48f);
    }
    private static void end(Snowball p,boolean caught) {
        flying.remove(p);
        if (p.getOwner() instanceof Villager v) {
            var s=Teams.find(v);
            if (s!=null && s.disc==p.getId()) {
                s.disc=-1;
                Teams.compassOut(v,false);
                if (caught) v.playSound(SoundEvents.ITEM_PICKUP,.36f,1.26f);
            }
        }
        p.discard();
    }
    public static void fly(ServerLevel l,Snowball p) {
        var f=flying.get(p);
        Villager v=Throws.caster(p);
        if (v==null || f==null || p.tickCount>54 || Teams.gearRole(v)!=Job.CARTOGRAPHER
                || Teams.find(v)==null || Teams.find(v).disc!=p.getId()) {
            end(p,false); return;
        }
        if (!f.returning && p.tickCount>=f.outbound) f.turn(p);
        Vec3 velocity;
        if (f.returning) {
            Vec3 home=Signals.center(v).subtract(p.position());
            if (home.lengthSqr()<.81) { end(p,true);return; }
            velocity=home.normalize().scale(SPEED);
        } else {
            // Bank through the turnaround. Turning on a missed throw does not require a target.
            int remaining=f.outbound-p.tickCount;
            double up=remaining<=2?.14:0;
            velocity=f.away.scale(remaining<=2?.48:SPEED).add(0,up,0);
        }
        f.start=p.position();
        p.setDeltaMovement(velocity);p.needsSync=true;
        if ((p.tickCount&1)==0) Signals.trail(l,p.position(),f.returning?0xFFA949:0x52E3F2);
    }
    public static void sweep(ServerLevel l,Snowball p) {
        var f=flying.get(p);
        if (f==null || f.start==null) return;
        Vec3 from=f.start,to=p.position();
        f.start=null;
        // Include segments that start just inside the hit box, even on an exact tick boundary.
        var hits=l.getEntitiesOfClass(LivingEntity.class,new AABB(from,to).inflate(.14),
                x->x.isAlive() && !x.isSpectator() && !Throws.ignores(p,x));
        if (hits.size()>1) hits.sort(java.util.Comparator.comparingDouble(e->e.distanceToSqr(from)));
        for (var b:hits) {
            AABB box=b.getBoundingBox().inflate(.14);
            Vec3 point=box.contains(from) ? from : box.clip(from,to).orElse(null);
            if (point==null) continue;
            hit(l,p,new EntityHitResult(b,point));
            if (p.isRemoved()) break;
        }
    }
    static void hit(ServerLevel l,Snowball p,HitResult result) {
        CompassFlight f=flying.get(p);
        Villager v=Throws.caster(p);
        if (v==null || f==null) { end(p,false);return; }
        if (result instanceof EntityHitResult h && h.getEntity() instanceof LivingEntity b) {
            if (Throws.ignores(p,b)) return;
            if (Teams.rule(v,b)==1) { end(p,false);return; }
            f.contacts.add(b.getId());
            if (b.hurtServer(l,v.damageSources().thrown(p,v),2.5f)) {
                Signals.burst(l,ParticleTypes.ELECTRIC_SPARK,result.getLocation(),5);
                b.playSound(SoundEvents.AMETHYST_BLOCK_CHIME,.68f,f.returning?1.48f:1.09f);
            }
            return;
        }
        sweep(l,p);
        if (p.isRemoved()) return;
        // Restore a small clearance on this side of the wall. A blocked return cannot phase through.
        Signals.burst(l,ParticleTypes.CRIT,p.position(),4);
        if (f.returning) { end(p,false);return; }
        p.setPos(p.position().subtract(p.getDeltaMovement().normalize().scale(.08)));
        f.turn(p);
    }
}
