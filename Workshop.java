package tv.duel;

import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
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
        int nextSearch, repair, heal, combatUntil;
        int smithId=-1, healerId=-1;
    }
    private record Order(int golem,int expires,Job job,boolean finishing) {}
    private static final WeakHashMap<IronGolem,Clock> clocks=new WeakHashMap<>();
    private static final WeakHashMap<Villager,Order> orders=new WeakHashMap<>();
    // Vanilla also updates its hurt timestamp when it clears a stale attacker.
    // Record only successful hits, including ones made while the smith is walking over.
    static void engaged(IronGolem g){
        clocks.computeIfAbsent(g,k->new Clock()).combatUntil=g.tickCount+100;
    }
    static boolean fighting(IronGolem g){
        if(g.getTarget()!=null && g.getTarget().isAlive())return true;
        Clock c=clocks.get(g);
        return c!=null && g.tickCount<c.combatUntil;
    }
    static boolean assigned(Villager v) { return !orders.isEmpty() && orders.containsKey(v); }
    private static boolean capable(Villager v,IronGolem g) {
        if (!v.isAlive() || v.isNoAi() || v.isTrading() || v.isBaby() || v.isSleeping() || v.entityTags().contains("fq_audience")
                || side(v)!=side(g) || !v.getMainHandItem().isEmpty() && gearRole(v)==Job.NONE) return false;
        Job job=Job.of(v);
        return (job.smith() || job==Job.CLERIC) && (!Village.busy(v) || Village.armed(v));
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
            orders.put(near,new Order(g.getId(),near.tickCount+80,Job.of(near),false));
        }
        if (priest!=null) {
            c.healerId=priest.getId();
            orders.put(priest,new Order(g.getId(),priest.tickCount+20,Job.CLERIC,false));
        }
    }
    static void cancel(Villager v) {
        if (orders.remove(v)==null) return;
        v.getNavigation().stop();
        var held=v.getMainHandItem();
        if (!held.is(Items.IRON_INGOT) || !issued(held)) return;
        Job job=Job.of(v);
        if (job.smith() && (side(v)!=0 || Village.armed(v) || standing(v))) {
            swapKit(v,job.kit);
            var s=find(v);
            shine(v,s!=null && s.blessed>v.tickCount);
        } else disarm(v);
    }
    static boolean help(ServerLevel l,Villager v) {
        if (!assigned(v)) return false;
        var o=orders.get(v);
        if (!(l.getEntity(o.golem) instanceof IronGolem g) || !g.isAlive() || g.isNoAi() || !capable(v,g)
                || v.tickCount>=o.expires || (!o.finishing && g.getHealth()>=g.getMaxHealth()) || v.distanceToSqr(g)>144
                || Job.of(v)!=o.job || !clocks.containsKey(g)) { cancel(v);return false; }
        Clock c=clocks.get(g);
        if (o.job==Job.CLERIC) v.getLookControl().setLookAt(g,50,45);
        else v.getLookControl().setLookAt(g.getX(),g.getY(.49),g.getZ(),50,45);
        if (o.finishing) return true;
        if (o.job==Job.CLERIC) {
            resume(v);
            if (!equip(v,o.job)) return true;
            Action s=state(v);
            if (v.distanceToSqr(g)>64 || !v.hasLineOfSight(g) || c.heal>g.tickCount || s.nextCast>v.tickCount) {
                cancel(v); return false;
            }
            c.heal=g.tickCount+40;
            Skills.aid(l,v,o.job,s,g);
        } else {
            boolean near=v.distanceToSqr(g)<=2.6*2.6 && v.hasLineOfSight(g);
            boolean facing=false;
            if (near) {
                v.getNavigation().stop();
                // A golem behind a stationary smith needs a body turn, not just a head turn.
                float aim=(float)Math.toDegrees(Math.atan2(v.getX()-g.getX(),g.getZ()-v.getZ()));
                float yaw=Mth.approachDegrees(v.getYRot(),aim,60);
                v.setYRot(yaw);
                v.setYBodyRot(yaw);
                facing=Math.abs(Mth.wrapDegrees(aim-yaw))<=15;
            }
            var held=v.getMainHandItem();
            if (!held.is(Items.IRON_INGOT)) {
                if (held.isEmpty()) giveKit(v,Items.IRON_INGOT);
                else {
                    guardPose(v,false);
                    swapKit(v,Items.IRON_INGOT);
                    shine(v,false);
                }
                // The held item must reach remote clients before the repair swing.
                return true;
            }
            if (!near) v.getNavigation().moveTo(g,.81);
            if (!facing) return true;
            if (c.repair>g.tickCount) { cancel(v); return false; }
            v.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
            g.heal(fighting(g)?3:6);
            Signals.crumbs(l,Items.IRON_INGOT,Signals.center(g));
            g.playSound(SoundEvents.IRON_GOLEM_REPAIR,.72f,1.04f);
            c.repair=g.tickCount+60;
            Action s=state(v);
            s.ready=Math.max(s.ready,v.tickCount+14);
            orders.put(v,new Order(g.getId(),v.tickCount+8,o.job,true));
            return true;
        }
        cancel(v);
        return true;
    }
}
