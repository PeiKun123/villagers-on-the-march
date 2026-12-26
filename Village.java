package tv.duel;

import java.util.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.Vec3;
import static tv.duel.Teams.*;

/** Server-only response to an actual attack. No arena tags, reputation edits or changes to golem AI. */
public final class Village {
    private static final int CALL = 24, LEASH = 40, WINDOW = 600;
    private record Offense(int time, Vec3 point, boolean alarm) {}
    private record Duty(int target, Vec3 point, int started, boolean warning) {}
    private static final WeakHashMap<ServerLevel,Map<UUID,Offense>> offenses = new WeakHashMap<>();
    private static final WeakHashMap<Villager,Duty> duties = new WeakHashMap<>();

    private static boolean attacker(LivingEntity e) {
        if (e == null || !e.isAlive() || e.isRemoved()) return false;
        if (e instanceof ServerPlayer p) return !p.isSpectator() && !p.isCreative() && !p.getAbilities().invulnerable;
        return e instanceof Mob m && e instanceof Enemy && side(m)==0 && !m.isNoAi();
    }
    private static boolean available(Villager v) {
        return !(v instanceof Miner) && v.isAlive() && !v.isRemoved() && side(v)==0 && !v.isNoAi() && !v.isBaby()
                && !v.isTrading() && !v.entityTags().contains("fq_audience")
                && (v.getMainHandItem().isEmpty() || gearRole(v)!=Job.NONE);
    }
    public static boolean busy(Villager v) { return !duties.isEmpty() && duties.containsKey(v); }
    static boolean warning(Villager v,LivingEntity e) {
        Duty d=duties.get(v);
        return d!=null && d.warning && d.target==e.getId();
    }
    static boolean armed(Villager v) {
        Duty d = duties.get(v);
        return d!=null && !d.warning;
    }
    static boolean against(LivingEntity a,LivingEntity target) {
        if (!(a instanceof Villager v) || duties.isEmpty() || target==null) return false;
        Duty d = duties.get(v);
        return d!=null && !d.warning && d.target==target.getId() && side(v)==0 && v.isAlive()
                && v.level()==target.level() && attacker(target);
    }
    static boolean allies(Mob a,Mob b) {
        if (side(a)!=0) return side(a)==side(b);
        if (!(a instanceof Villager x) || !(b instanceof Villager y)) return false;
        var d=duties.get(x);
        var f=duties.get(y);
        return d!=null && f!=null && !d.warning && !f.warning && d.target==f.target;
    }
    static void leave(Villager v) {
        if (duties.isEmpty()) return;
        Duty duty=duties.remove(v);
        if(duty==null)return;
        if (!duty.warning && side(v)==0 && gearRole(v)!=Job.NONE && !v.isTrading()) standDown(v);
        else {
            reset(v);
            v.getNavigation().stop();
            v.setTarget(null);
            if(side(v)==0)disarm(v);
        }
    }
    private static void assign(Villager v,Duty next) {
        Duty old = duties.get(v);
        if (old!=null && !old.warning && next.warning) return;
        // Change only the opponent, not the actor's kit, horse or ability cooldowns.
        if (old!=null && old.target!=next.target) {
            var s=find(v);
            if (s!=null) s.cancel(v);
            v.getNavigation().stop();
            v.setTarget(null);
        }
        if (next.warning) { Workshop.cancel(v);disarm(v); }
        resume(v);
        if (v.isSleeping()) v.stopSleeping();
        duties.put(v,next);
    }
    static void alert(ServerLevel l,Villager victim,LivingEntity source) {
        if (victim instanceof Miner || !attacker(source) || side(victim)!=0 || victim.isNoAi() || victim.entityTags().contains("fq_audience")) return;
        int now=l.getServer().getTickCount();
        boolean warning=false;
        if (source instanceof ServerPlayer p) {
            var local=offenses.computeIfAbsent(l,k->new HashMap<>());
            if (local.size()>32) local.values().removeIf(o -> now-o.time>WINDOW);
            Offense old=local.get(p.getUUID());
            // A sweeping attack can call hurtServer on several villagers during one server tick.
            if (old!=null && old.time==now) return;
            warning=old==null || now-old.time>WINDOW || victim.distanceToSqr(old.point)>CALL*CALL;
            local.put(p.getUUID(),new Offense(now,victim.position(),!warning));
            if (warning || !old.alarm) p.sendSystemMessage(Component.literal(warning ?
                    "§e村民警告你！30 秒内再伤人，附近村民会一起反击。" : "§c村民们开始反击！"),true);
        }
        boolean player=source instanceof ServerPlayer;
        Duty prior=duties.get(victim);
        // Repeated hits in the same duel should not send out a village-wide call each time.
        if (!warning && prior!=null && !prior.warning && prior.target==source.getId()
                && now-prior.started<40 && victim.distanceToSqr(prior.point)<64) return;
        var order=new Duty(source.getId(),victim.position(),now,warning);
        if (warning && available(victim) && !busy(victim)) {
            assign(victim,order);
        } else {
            Villager closest=null;
            double best=Double.MAX_VALUE;
            for (Villager v:l.getEntitiesOfClass(Villager.class,victim.getBoundingBox().inflate(CALL),Village::available)) {
                double dist=v.distanceToSqr(victim);
                if (dist>CALL*CALL) continue;
                // A new mob can call in idle helpers, but cannot turn an entire fighting line.
                // A direct hit still lets the individual victim defend itself.
                if (!warning) {
                    if (player || v==victim || !busy(v)) assign(v,order);
                }
                else if (!busy(v) && dist<best) { closest=v; best=dist; }
            }
            if (closest!=null) assign(closest,order);
        }
        Signals.burst(l,ParticleTypes.ANGRY_VILLAGER,victim.position().add(0,victim.getBbHeight()+.35,0),warning?2:5);
        if (!warning && source instanceof ServerPlayer) victim.playSound(SoundEvents.BELL_BLOCK,.63f,1.18f);
    }
    static LivingEntity prepare(ServerLevel l,Villager v) {
        Duty d=duties.isEmpty()?null:duties.get(v);
        if (d==null) {
            // Recover our temporary kit after a save/reload, without touching ordinary equipment.
            if (!v.getMainHandItem().isEmpty() && (!standing(v) || v.isTrading() || gearRole(v)==Job.NONE))disarm(v);
            return null;
        }
        if (!(l.getEntity(d.target) instanceof LivingEntity e) || !attacker(e) || !available(v)
                || e.distanceToSqr(d.point)>LEASH*LEASH || v.distanceToSqr(d.point)>LEASH*LEASH
                || d.warning && l.getServer().getTickCount()-d.started>100) {
            leave(v);
            return null;
        }
        if (d.warning) {
            if(Barter.withdrawing(v))return null;
            v.getLookControl().setLookAt(e,45,40);
            if (v.distanceToSqr(e)<=4 && v.hasLineOfSight(e)) {
                leave(v); // exactly one attempt, even if a shield or invulnerability blocks it
                v.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
                v.playSound(SoundEvents.VILLAGER_NO,.8f,.9f);
                e.hurtServer(l,v.damageSources().mobAttack(v),1);
            } else v.getNavigation().moveTo(e,.86);
            return null;
        }
        Job job=role(v);
        if (job==Job.NONE) { leave(v); return null; }
        if (!equip(v,job)) return null;
        Skills.update(l,v,state(v));
        return e;
    }
    static void respond(ServerLevel l,LivingEntity target,List<Mob> allies) {
        for (Mob m:allies) {
            Villager v=(Villager)m;
            if (!against(v,target)) { leave(v); continue; }
            if (Workshop.help(l,v)) continue;
            if (v.getTarget()!=target) v.setTarget(target);
            Skills.act(l,v,role(v),state(v),target,allies);
        }
    }
}
