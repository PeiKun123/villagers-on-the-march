package tv.duel;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.throwableitemprojectile.IceBall;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.*;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import static tv.duel.Teams.*;

/** Vanilla tracked item projectiles. Block collisions stop a cast. A miss never creates loot. */
public final class Throws {
    private static final String LOCAL="fq_patrol";
    private static final String RATION="fq_village_ration";
    static void markArrow(AbstractArrow arrow, LivingEntity victim) {
        arrow.addTag(LOCAL);
        arrow.addTag("fq_victim_"+victim.getUUID());
        arrow.pickup=AbstractArrow.Pickup.DISALLOWED;
    }
    public static boolean ignoreArrow(AbstractArrow arrow,Entity target) {
        if (!arrow.entityTags().contains(LOCAL)) return false;
        return !(arrow.getOwner() instanceof Villager v) || !(target instanceof LivingEntity b)
                || !Village.against(v,b) || !arrow.entityTags().contains("fq_victim_"+b.getUUID());
    }
    private static final String BLUE = "fq_cast_blue", RED = "fq_cast_red";
    public static boolean ours(Snowball p) { return Blight.food(p) || Blight.potato(p) || p.entityTags().contains(LOCAL) || p.entityTags().contains(BLUE) || p.entityTags().contains(RED); }
    public static boolean ignoreIce(IceBall p,Entity e){
        var tags=p.entityTags();
        if(!tags.contains(LOCAL) && !tags.contains(BLUE) && !tags.contains(RED))return false;
        Villager v=caster(p);
        if(v==null || e==v)return true;
        if(side(v)==0)return !(e instanceof LivingEntity b) || !tags.contains("fq_victim_"+b.getUUID()) || !Village.against(v,b);
        return !(e instanceof Mob m) || !active(m) || rule(v,m)==2;
    }
    static Villager caster(Projectile p) {
        if (!(p.getOwner() instanceof Villager v)) return null;
        if (p.entityTags().contains(RATION))
            return p instanceof Snowball food && food.getItem().is(Items.BREAD) && Job.of(v)==Job.FARMER && Village.resting(v) ? v:null;
        if (p.entityTags().contains(LOCAL)) return v.isAlive() && side(v)==0 && Village.armed(v) ? v:null;
        if (!active(v)) return null;
        return p.entityTags().contains(side(v)>0 ? BLUE : RED) ? v : null;
    }
    static void launch(ServerLevel l, Villager v, LivingEntity b, Item item) {
        boolean ice=item==Items.ICE_BALL;
        Projectile p = ice ? new IceBall(l,v,new ItemStack(item)) : new Snowball(l,v,new ItemStack(item));
        p.addTag(side(v)==0 ? LOCAL : side(v)>0 ? BLUE : RED);
        if (side(v)==0) p.addTag("fq_victim_"+b.getUUID());
        if (item==Items.BREAD && side(v)==0 && !Village.armed(v)) p.addTag(RATION);
        if (item==Items.COMPASS) { CompassFlight.launch(l,v,(Snowball)p,b);return; }
        shoot(p,v,b,item == Items.TRIPWIRE_HOOK ? 1.48f : ice ? 1.38f : 1.15f);
        if (l.addFreshEntity(p)) {
            v.playSound(ice ? SoundEvents.ICE_BALL_THROW : item==Items.TRIPWIRE_HOOK ? SoundEvents.FISHING_BOBBER_THROW : SoundEvents.SNOWBALL_THROW,
                    .54f,item==Items.BRICK ? .68f : 1.18f);
        }
    }
    static void shoot(Projectile p,LivingEntity v,LivingEntity b,float speed) {
        Vec3 src=Signals.center(v).add(0,.24,0);
        p.setPos(src);
        Vec3 delta=Signals.center(b).subtract(src);
        double time=delta.length()/speed;
        Vec3 d=delta.add(b.getDeltaMovement().multiply(.65,0,.65).scale(time)).add(0,.015*time*(time+1),0);
        p.shoot(d.x,d.y,d.z,speed,0);
    }
    public static boolean ignores(Snowball p, Entity e) {
        if (Blight.potato(p)) return Blight.ignorePotato(p,e);
        if (Blight.food(p)) return Blight.ignore(p,e);
        var v = caster(p);
        if (v == null || e == v) return true;
        if (p.getItem().is(Items.COMPASS) && CompassFlight.ignores(p,e)) return true;
        if (side(v)==0) {
            if (!(e instanceof LivingEntity b) || !p.entityTags().contains("fq_victim_"+b.getUUID())) return true;
            if (p.entityTags().contains(RATION))
                return !(b instanceof Villager patient) || !Village.resting(patient) || b.getHealth()>=b.getMaxHealth();
            if (p.getItem().getItem()==Items.BREAD) return !(b instanceof Mob f) || !Village.allies(v,f) || f.getHealth()>=f.getMaxHealth();
            return !Village.against(v,b);
        }
        if (!(e instanceof Mob m) || !active(m)) return true;
        if (p.getItem().getItem() == Items.BREAD) return side(m)!=side(v) || m.getHealth()>=m.getMaxHealth();
        return rule(v,m) == 2;
    }
    static void tick(ServerLevel l, Snowball p) {
        if (p.getItem().is(Items.COMPASS)) return;
        if (Blight.food(p) || Blight.potato(p)) { if (p.tickCount>24) p.discard();return; }
        Villager v = caster(p);
        if (v == null || p.tickCount > 24) { p.discard(); return; }
        if (p.getItem().getItem() == Items.TRIPWIRE_HOOK) Signals.tether(l,v,p);
    }
    // Vanilla's growing projectile margin can enclose the start of a tick, so its
    // entry ray misses. Only recover an actual body crossing on an unblocked flight.
    public static void sweepFood(ServerLevel l, Snowball p) {
        Vec3 from=p.oldPosition(), to=p.position();
        EntityHitResult closest=null;
        for (Mob m:l.getEntitiesOfClass(Mob.class,new AABB(from,to))) {
            if (!m.canBeHitByProjectile() || ignores(p,m)) continue;
            AABB body=m.getBoundingBox();
            Vec3 point=body.contains(from) ? from : body.clip(from,to).orElse(null);
            if (point!=null && (closest==null || from.distanceToSqr(point)<from.distanceToSqr(closest.getLocation())))
                closest=new EntityHitResult(m,point);
        }
        if (closest!=null) hit(l,p,closest);
    }
    public static void hit(ServerLevel l, Snowball p, HitResult hit) {
        if (Blight.potato(p)) { Blight.impact(l,p,hit);return; }
        if (Blight.food(p)) { Blight.feed(l,p,hit);return; }
        Villager v = caster(p);
        Item item = p.getItem().getItem();
        if (item==Items.COMPASS) { CompassFlight.hit(l,p,hit);return; }
        boolean valid=hit instanceof EntityHitResult r && !ignores(p,r.getEntity());
        p.discard();
        if (v == null) return;
        Vec3 point = hit.getLocation();
        Signals.crumbs(l,item,point);
        if (!valid || !(hit instanceof EntityHitResult r) || !(r.getEntity() instanceof LivingEntity b)) return;
        if (item == Items.BREAD) {
            if (side(v) == side(b) && b.getHealth() < b.getMaxHealth()) {
                var s = state(b);
                s.fed = b.tickCount+45;
                s.meal = b.tickCount;
                b.playSound(SoundEvents.GENERIC_EAT,.56f,1.25f);
            }
            return;
        }
        if (rule(v,b) != 0) return;
        var source = v.damageSources().thrown(p,v);
        if (item == Items.TRIPWIRE_HOOK) {
            Signals.tether(l,v,b);
            v.playSound(SoundEvents.FISHING_BOBBER_RETRIEVE,.72f,.95f);
            b.hurtServer(l,source,2);
            if (b.isAlive()) {
                Vec3 pull = v.position().subtract(b.position()).multiply(1,0,1);
                double power = Math.clamp(.195*(pull.length()-1.35),.18,1.24);
                b.setDeltaMovement(pull.normalize().scale(power).add(0,.27,0));
                b.needsSync=true;
            }
        } else if (item == Items.BRICK) {
            b.playSound(SoundEvents.PLAYER_ATTACK_KNOCKBACK,.7f,.78f);
            if (side(v)==0) {
                if (b.hurtServer(l,source,4)) Combat.shove(v,b,.5,.18);
                return;
            }
            for (Mob other : l.getEntitiesOfClass(Mob.class,b.getBoundingBox().inflate(2.4))) {
                if (other == v || !active(other) || rule(v,other) != 0 || other.distanceToSqr(b)>2.4*2.4
                        || other != b && !b.hasLineOfSight(other)) continue;
                other.hurtServer(l,source,other == b ? 4 : 2);
                Combat.shove(other == b ? v : b,other,.5,.18);
            }
        } else if (item == Items.WOOL.white()) {
            b.hurtServer(l,source,1);
            if (b.isAlive()) Skills.tie(b);
            b.playSound(SoundEvents.SHEEP_SHEAR,.52f,1.25f);
        } else if (item == Items.POTATO || item == Items.INK_SAC) {
            b.hurtServer(l,source,2);
        }
    }
}
