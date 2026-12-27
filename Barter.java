package tv.duel;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.*;
import net.minecraft.world.item.trading.*;
import net.minecraft.world.timeline.Timelines;
import static tv.duel.Signals.*;

/** Each level unlocks exactly the item used in combat. The merchant keeps previous offers. */
public final class Barter {
    private record Lot(int emeralds, Item good, int amount, int stock, int xp) {
        MerchantOffer offer() {
            return new MerchantOffer(new ItemCost(Items.EMERALD,emeralds),java.util.Optional.empty(),
                    new ItemStack(good,amount),stock,xp,0f);
        }
    }
    private static final Lot[] GOODS={
        new Lot(1,Items.SLIME_BALL,1,6,2),
        new Lot(8,Items.ICE_BALL,4,5,12),
        new Lot(8,Items.HONEY_BLOCK,2,4,20),
        new Lot(48,Items.SHULKER_SHELL,1,1,0)
    };
    public static final int MAX_RANK=GOODS.length;
    // Matches only this shop on the client, where the merchant entity is not available.
    public static boolean complete(MerchantOffers offers){
        return shop(offers,GOODS[MAX_RANK-1].emeralds);
    }
    private static boolean shop(MerchantOffers offers,int shellPrice){
        if(offers.size()!=MAX_RANK)return false;
        for(int i=0;i<MAX_RANK;i++){
            var sale=offers.get(i);
            var lot=GOODS[i];
            if(!sale.getResult().is(lot.good) || sale.getResult().getCount()!=lot.amount ||
                    !sale.getBaseCostA().is(Items.EMERALD) ||
                    sale.getBaseCostA().getCount()!=(i==MAX_RANK-1?shellPrice:lot.emeralds) ||
                    !sale.getCostB().isEmpty())return false;
        }
        return true;
    }
    public static int rank(Villager v) { return Math.clamp(v.getVillagerData().level(),1,MAX_RANK); }
    static Item gear(Villager v,Job job) { return job==Job.NITWIT ? GOODS[rank(v)-1].good : job.kit; }
    public static int day(ServerLevel l) {
        return l.registryAccess().get(Timelines.OVERWORLD_DAY)
                .map(t->t.value().getPeriodCount(l.clockManager())).orElse((int)(l.getGameTime()/24000));
    }
    public static void cap(Villager v){
        // Cap profession progress, not the buyer's XP, and never affect other professions.
        if(Job.of(v)==Job.NITWIT && v.getVillagerData().level()==MAX_RANK && v.getVillagerXp()>150)
            v.setVillagerXp(150);
    }
    public static void stock(Villager v) {
        if (Job.of(v)!=Job.NITWIT || v.isBaby()) return;
        cap(v);
        MerchantOffers offers=v.getOffers();
        // Recognize the previous four-tier shop only. Keep its daily stock, including a sold-out shell.
        if(shop(offers,32)){
            var old=offers.getLast();
            if(old.getMaxUses()==1 && old.getXp()==0 && old.getPriceMultiplier()==0){
                var shell=GOODS[MAX_RANK-1].offer();
                if(old.isOutOfStock())shell.setToOutOfStock();
                offers.set(MAX_RANK-1,shell);
            }
        }
        for(int i=0;i<rank(v);i++){
            Lot lot=GOODS[i];
            if(offers.stream().noneMatch(o->o.getResult().is(lot.good))) offers.add(lot.offer());
        }
    }
    static double reach(Villager v) {
        return switch(rank(v)){ case 2 -> 9; case 4 -> 6; default -> 2; };
    }
    static boolean withdrawing(Villager v) {
        var s=Teams.find(v);
        return s!=null && s.backUntil>v.tickCount;
    }
    static void attacked(ServerLevel l,Villager v,LivingEntity attacker){
        if(!v.isAlive() || v.isBaby() || v.isTrading() || v.isNoAi() || v.isPassenger())return;
        boolean warning=Village.warning(v,attacker);
        if(!warning && Teams.gearRole(v)!=Job.NITWIT){
            Teams.equip(v,Job.NITWIT); // first issue waits one packet before attacks, not before evasion
            if(Teams.gearRole(v)!=Job.NITWIT)return;
        }
        retreat(l,v,attacker,Teams.state(v),warning?6:13);
    }
    private static void retreat(ServerLevel l,Villager v,LivingEntity b,Teams.Action s,int ticks){
        v.getNavigation().stop();
        s.backFrom=b.getId();
        s.backUntil=v.tickCount+ticks;
        move(l,v);
    }
    // Follow the aggressor for a few ticks, independently of the four-tick attack decision.
    public static void move(ServerLevel l,Villager v){
        var s=Teams.find(v);
        if(s==null || s.team!=Teams.side(v))return;
        if(s.backUntil<=v.tickCount){
            // Catch the first tick in reach between team decisions, before walking into the enemy.
            if(s.strideUntil<=v.tickCount || v.tickCount<s.ready || s.spacing>=3)return;
            var foe=v.getTarget();
            if(foe!=null && foe.getId()==s.strafeTarget && foe.isAlive() && v.distanceToSqr(foe)<=4
                    && !v.entityTags().contains("fq_wait") && Combat.opposing(v,foe))fight(l,v,foe,s);
            return;
        }
        if(!(l.getEntity(s.backFrom) instanceof LivingEntity b)
            || !b.isAlive() || !(Combat.opposing(v,b) || Village.warning(v,b))){
            s.backUntil=0;
            return;
        }
        v.getLookControl().setLookAt(b,55,45);
        double speed=v.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        Footwork.withdraw(l,v,b,Math.min(.36,speed*.74),false);
    }
    static void fight(ServerLevel l,Villager v,LivingEntity b,Teams.Action s){
        int now=v.tickCount, tier=rank(v);
        double d=v.distanceToSqr(b), range=reach(v);
        boolean ranged=tier==2 || tier==4;
        v.getLookControl().setLookAt(b,55,45);
        boolean visible=d<=Math.max(25,range*range) && v.hasLineOfSight(b);
        boolean canHit=d<=range*range && visible;
        // A retreat must never cancel a ready shot, nor keep melee fighters out indefinitely.
        if(canHit && now>=s.ready){
            v.getNavigation().stop();
            Skills.swing(v);
            hit(l,v,b,s);
            if(!ranged && b.isAlive())retreat(l,v,b,s,Math.max(8,s.backUntil-now));
        }
        s.strideUntil=0;
        if(s.backUntil>now || !b.isAlive())return;
        if(ranged && canHit){
            v.getNavigation().stop();
            double gap=tier==2?4.8:3.6;
            if(d<gap*gap)retreat(l,v,b,s,4);
            else Footwork.plan(v,b,s,tier==2?6.3:4.4);
            return;
        }
        if(!ranged && now<s.ready){
            // Finish the recovery circling just outside reach, never path into a target while on cooldown.
            boolean almostReady=s.ready-now<=8;
            double gap=almostReady?2.55:3.12;
            v.getNavigation().stop();
            if(d<gap*gap)retreat(l,v,b,s,4);
            else if(d<25)Footwork.plan(v,b,s,almostReady?2.65:3.34);
            return;
        }
        // Approach on a tangent at the edge of melee range. Navigation to the target center overshoots.
        if(!ranged && visible && v.onGround() && !v.isInWater() && !v.isInLava() && Math.abs(v.getY()-b.getY())<.7){
            v.getNavigation().stop();
            Footwork.plan(v,b,s,range-.25);
        }else if(!canHit)v.getNavigation().moveTo(b,.82);
        else v.getNavigation().stop();
    }
    private static void hit(ServerLevel l,Villager v,LivingEntity b,Teams.Action s) {
        int rank=rank(v);
        s.ready=v.tickCount+switch(rank){case 1->40;case 2->24;case 3->34;default->44;};
        if(rank==2){
            Throws.launch(l,v,b,Items.ICE_BALL);
            return;
        }
        if(rank==4)ray(l,v,b,0x8158BB,0xF3A6E4);
        var hit=rank==4?v.damageSources().indirectMagic(v,v):v.damageSources().mobAttack(v);
        if(!b.hurtServer(l,hit,rank==4?4f:3f))return;
        switch(rank){
            case 1 -> {
                Combat.shove(v,b,.65,.43);
                v.playSound(SoundEvents.SLIME_JUMP,.87f,1.28f);
            }
            case 3 -> {
                Skills.tie(b,true);
                v.playSound(SoundEvents.HONEY_BLOCK_SLIDE,.64f,.85f);
            }
            case 4 -> {
                if(!b.hasEffect(MobEffects.LEVITATION)) b.addEffect(new MobEffectInstance(MobEffects.LEVITATION,18,0),v);
                burst(l,ParticleTypes.END_ROD,center(b),5);
                v.playSound(SoundEvents.SHULKER_SHOOT,.54f,1.18f);
            }
        }
        crumbs(l,GOODS[rank-1].good,center(b));
    }
}
