package tv.duel;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.component.SwingAnimation;
import java.util.ArrayList;
import java.util.WeakHashMap;
import static tv.duel.Teams.*;

/** Short-lived combat modifiers. Never alter vanilla potion effects or base attributes. */
public final class Combat {
    static boolean opposing(LivingEntity a, LivingEntity b) {
        if (side(a)!=0) return a instanceof Mob m && b instanceof Mob n && active(m) && active(n) && side(a)==-side(b);
        return Village.against(a,b) || Village.against(b,a);
    }
    static void shove(LivingEntity from, LivingEntity victim, double strength, double lift) {
        double allowed=1-Math.clamp(victim.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE),0,1);
        if (allowed<=0) return;
        strength*=allowed; lift*=allowed;
        Vec3 u = victim.position().subtract(from.position()).multiply(1,0,1).normalize();
        // Vanilla has already applied its own hit impulse. Aim for one controlled shove.
        Vec3 before = victim.getDeltaMovement();
        double forward = before.dot(u);
        double extra = Math.max(0, strength - forward);
        double up = Math.max(0, lift - before.y);
        victim.push(u.x*extra,up,u.z*extra);
        victim.needsSync = true;
    }
    static void shield(Villager v, Action s, LivingEntity target, java.util.List<Mob> ours) {
        boolean up = v.distanceToSqr(target) < 100;
        guardPose(v, up);
        if (!up) return;
        for (Mob friend : ours) {
            if (friend != v && (v.distanceToSqr(friend) > 3.5*3.5 || !v.hasLineOfSight(friend))) continue;
            Action ward = state(friend);
            if (friend != v && ward.protectedUntil > friend.tickCount && ward.guardId != v.getId()) continue;
            ward.guardId = v.getId();
            ward.protectedUntil = friend.tickCount+6;
        }
    }
    private static Villager guard(LivingEntity target, LivingEntity source) {
        var a = find(target);
        if (a == null || a.protectedUntil <= target.tickCount) return null;
        if (!(target.level().getEntity(a.guardId) instanceof Villager v) || !(active(v) || Village.armed(v))
                || !(target instanceof Mob ally) || !Village.allies(v,ally) || v.distanceToSqr(target) > 16 || !guarding(v)) return null;
        Vec3 towards = source.position().subtract(v.position()).multiply(1,0,1).normalize();
        return v.getLookAngle().dot(towards) >= 0 ? v : null;
    }
    public static float scale(LivingEntity b, DamageSource hit, float power) {
        if (!(hit.getEntity() instanceof LivingEntity a)) return power;
        power=Golems.absorb(b,a,power);
        if (!opposing(a,b)) return axeLimit(a,b,hit,power);
        var attack = find(a);
        var defense = find(b);
        if (attack != null) {
            if (attack.blessed > a.tickCount) power *= 1.35f;
            if (attack.weakened > a.tickCount) power *= .75f;
        }
        if (defense == null) return axeLimit(a,b,hit,power);
        if (defense.broken > b.tickCount) power *= 1.30f;
        else if (defense.weakened > b.tickCount) power *= 1.20f;
        Villager shield = guard(b,a);
        if(shield!=null)power*=shield==b?.45f:.65f;
        return axeLimit(a,b,hit,power);
    }
    // Player difficulty scaling has already run. Limit only a direct hit with a mod-issued axe.
    private static float axeLimit(LivingEntity a,LivingEntity b,DamageSource source,float amount){
        if(amount<=16 || !(b instanceof net.minecraft.server.level.ServerPlayer) || source.getDirectEntity()!=a)return amount;
        var item=a.getMainHandItem();
        return (a instanceof Villager || a instanceof net.minecraft.world.entity.monster.zombie.ZombieVillager)
                && (item.is(Items.DIAMOND_AXE) || item.is(Items.STONE_AXE) || item.is(Items.IRON_AXE)) && issued(item)
                ?16:amount;
    }
    // Capture the contact point before knockback moves the caster out of range.
    // Drain once per level tick outside hurtServer, including cleric vs cleric.
    private record Pulse(int id, int team, Vec3 origin) {}
    private static final WeakHashMap<ServerLevel,ArrayList<Pulse>> pending = new WeakHashMap<>();
    private record Echo(Pulse pulse, int start) {}
    private static final WeakHashMap<ServerLevel,ArrayList<Echo>> echoes = new WeakHashMap<>();
    public static void react(ServerLevel l) {
        int now = l.getServer().getTickCount();
        var waves = echoes.get(l);
        if (waves != null && !waves.isEmpty()) waves.removeIf(e -> {
            int age = now-e.start();
            if (age==3 || age==7) {
                if (!(l.getEntity(e.pulse().id()) instanceof Villager v) || !(active(v) || Village.armed(v))
                        || side(v)!=e.pulse().team()) return true;
                Signals.rim(l,e.pulse().origin(),age==3 ? 1.72 : 2.86,age==3 ? 26 : 38);
            }
            return age>=7;
        });
        var due = pending.remove(l);
        if (due == null) return;
        for (Pulse pulse : due) {
            if (!(l.getEntity(pulse.id()) instanceof Villager v) || !(active(v) || Village.armed(v))
                    || side(v) != pulse.team() || gearRole(v) != Job.CLERIC) continue;
            Vec3 o = pulse.origin();
            v.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
            Signals.ring(l,o);
            echoes.computeIfAbsent(l,k->new ArrayList<>()).add(new Echo(pulse,now));
            v.playSound(SoundEvents.AMETHYST_BLOCK_RESONATE,.95f,.6f);
            v.playSound(SoundEvents.EVOKER_CAST_SPELL,.6f,1.42f);
            for (LivingEntity enemy : l.getEntitiesOfClass(LivingEntity.class,new AABB(o,o).inflate(3.6))) {
                if (!opposing(v,enemy) || enemy.position().distanceToSqr(o)>3.6*3.6 || !v.hasLineOfSight(enemy)) continue;
                enemy.hurtServer(l,v.damageSources().mobAttack(v),3);
                shove(v,enemy,.56,.21);
            }
            var cast = state(v);
            cast.ready = Math.max(cast.ready,v.tickCount+8);
        }
    }
    public static void struck(ServerLevel l, LivingEntity victim, DamageSource hit) {
        if (!(hit.getEntity() instanceof LivingEntity a)) return;
        if (victim instanceof Caravan.Member) Caravan.attacked(l,victim,a);
        if (a instanceof IronGolem g) Workshop.engaged(g);
        if (victim instanceof IronGolem g) {
            Workshop.engaged(g);
            Golems.guard(l,g,a);
        }
        if (victim instanceof Villager local && side(victim)==0) Village.alert(l,local,a);
        boolean enemy=opposing(a,victim);
        if(victim instanceof Villager local && Job.of(local)==Job.NITWIT && (enemy || Village.warning(local,a)))
            Barter.attacked(l,local,a);
        if (!enemy) return;
        if(victim instanceof Villager farmer && Job.of(farmer)==Job.FARMER)Skills.defend(farmer,a);
        var b=victim;
        Villager shield = guard(b,a);
        if (shield != null) {
            Signals.burst(l,ParticleTypes.ELECTRIC_SPARK,Signals.center(shield),5);
            shield.playSound(SoundEvents.SHIELD_BLOCK,.44f,1f);
        }
        if (a instanceof Villager smith && gearRole(smith)==Job.WEAPONSMITH
                && hit.getDirectEntity()==a && b.isAlive()) {
            Action s=state(b);
            if (b instanceof net.minecraft.server.level.ServerPlayer p && s.weakened<=b.tickCount)
                p.sendSystemMessage(net.minecraft.network.chat.Component.literal("§c易伤 +20%   §7虚弱 −25%   §f3 秒"),true);
            s.weakened=b.tickCount+60;
            Signals.burst(l,ParticleTypes.DAMAGE_INDICATOR,Signals.center(b),4);
            Signals.burst(l,ParticleTypes.SMOKE,Signals.center(b),5);
        }
        if (b instanceof Villager v && gearRole(v) == Job.CLERIC && b.distanceToSqr(a) <= 3.6*3.6) {
            var s = state(v);
            if (s.counter <= v.tickCount) {
                s.counter = v.tickCount+64;
                pending.computeIfAbsent(l,k->new ArrayList<>()).add(new Pulse(v.getId(),side(v),v.position()));
            }
        }
    }
}
