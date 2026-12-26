package tv.duel;

import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import static tv.duel.Teams.*;

/** One mechanic and one cleric per damaged golem. No block editing, material consumption or free loot. */
final class Workshop {
    private static final class Clock {
        int nextSearch, repair, heal;
        int smithId=-1, healerId=-1;
    }
    private record Order(int golem,int expires,Job job) {}
    private static final WeakHashMap<IronGolem,Clock> clocks=new WeakHashMap<>();
    private static final WeakHashMap<Villager,Order> orders=new WeakHashMap<>();
    static boolean assigned(Villager v) { return !orders.isEmpty() && orders.containsKey(v); }
    private static boolean capable(Villager v,IronGolem g) {
        if (!v.isAlive() || v.isNoAi() || v.isTrading() || v.isBaby() || v.isSleeping() || v.entityTags().contains("fq_audience")
                || side(v)!=side(g) || !v.getMainHandItem().isEmpty() && gearRole(v)==Job.NONE) return false;
        return switch(Job.of(v)) { case WEAPONSMITH, ARMORER, TOOLSMITH, CLERIC -> true; default -> false; };
    }
    private static boolean reserved(ServerLevel l,int id,IronGolem g) {
        if (id<0 || !(l.getEntity(id) instanceof Villager v)) return false;
        Order o=orders.get(v);
        return o!=null && o.golem==g.getId() && o.expires>v.tickCount;
    }
    static void request(ServerLevel l,IronGolem g) {
        if (g.isNoAi() || g.getHealth()>=g.getMaxHealth()) return;
        Clock c=clocks.computeIfAbsent(g,k->new Clock());
        int t=g.tickCount;
        if (t<c.nextSearch) return;
        c.nextSearch=t+16;
        boolean smith=t>=c.repair && !reserved(l,c.smithId,g);
        boolean healer=t>=c.heal && !reserved(l,c.healerId,g);
        if (!smith && !healer) return;
        Villager near=null, priest=null;
        double dist=100, range=64;
        for (Villager v:l.getEntitiesOfClass(Villager.class,g.getBoundingBox().inflate(10))) {
            if (assigned(v) || !capable(v,g)) continue;
            double d=v.distanceToSqr(g);
            if (Job.of(v)==Job.CLERIC) {
                var a=find(v);
                if (healer && (a==null || a.nextCast<=v.tickCount) && d<=range && v.hasLineOfSight(g)) {
                    priest=v;range=d;
                }
            } else if (smith && d<=dist && v.hasLineOfSight(g)) { near=v;dist=d; }
        }
        if (near!=null) {
            c.smithId=near.getId();
            orders.put(near,new Order(g.getId(),near.tickCount+80,Job.of(near)));
        }
        if (priest!=null) {
            c.healerId=priest.getId();
            orders.put(priest,new Order(g.getId(),priest.tickCount+20,Job.CLERIC));
        }
    }
    static void cancel(Villager v) {
        if (assigned(v)) { orders.remove(v); v.getNavigation().stop(); }
    }
    static boolean help(ServerLevel l,Villager v) {
        if (!assigned(v)) return false;
        var o=orders.get(v);
        if (!(l.getEntity(o.golem) instanceof IronGolem g) || !g.isAlive() || g.isNoAi() || !capable(v,g)
                || v.tickCount>=o.expires || g.getHealth()>=g.getMaxHealth() || v.distanceToSqr(g)>144
                || Job.of(v)!=o.job || !clocks.containsKey(g)) { cancel(v);return false; }
        resume(v);
        if (!equip(v,o.job)) return true;
        Action s=state(v);
        Clock c=clocks.get(g);
        v.getLookControl().setLookAt(g,50,45);
        if (o.job==Job.CLERIC) {
            if (v.distanceToSqr(g)>64 || !v.hasLineOfSight(g) || c.heal>g.tickCount || s.nextCast>v.tickCount) {
                cancel(v); return false;
            }
            c.heal=g.tickCount+40;
            Skills.aid(l,v,o.job,s,g);
        } else {
            if (v.distanceToSqr(g)>2.6*2.6 || !v.hasLineOfSight(g)) {
                v.getNavigation().moveTo(g,.81);
                return true;
            }
            if (c.repair>g.tickCount) { cancel(v); return false; }
            if (o.job==Job.ARMORER) guardPose(v,false);
            v.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
            g.heal(6);
            Signals.crumbs(l,Items.IRON_INGOT,Signals.center(g));
            g.playSound(SoundEvents.IRON_GOLEM_REPAIR,.72f,1.04f);
            c.repair=g.tickCount+60;
            s.ready=Math.max(s.ready,v.tickCount+14);
        }
        cancel(v);
        return true;
    }
}
