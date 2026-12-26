package tv.duel;

import java.util.EnumSet;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.equine.TraderLlama;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.entity.projectile.LlamaSpit;
import net.minecraft.world.item.*;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.Vec3;

import static tv.duel.Teams.*;
import static tv.duel.Signals.*;

/** Attaches only to the traveling pair. No global target scans or block explosions. */
public final class Caravan extends Goal {
    public interface Member { Caravan duelCaravan(); }
    private static final String SHOT="fq_volley";
    private final Mob mob;
    private int foeId=-1, expiry, cycleTeam, nextHit, nextEscape, drinkUntil, stepUntil, jumpUntil, peelUntil;
    private int burstCount;
    private boolean burstDue, airborne, swinging, running;
    private Vec3 origin;
    private MobEffectInstance veil;
    private Vec3 sidestep=Vec3.ZERO;
    public Caravan(Mob mob) {
        this.mob=mob;
        setFlags(EnumSet.of(Flag.MOVE,Flag.LOOK,Flag.JUMP));
    }
    private static boolean opponent(Mob self,LivingEntity e) {
        if(e==null || !e.isAlive() || self==e || e.isRemoved() || self.level()!=e.level() || self.isAlliedTo(e))return false;
        if(side(self)!=0)return e instanceof Mob enemy && side(self)==-side(e) && active(enemy);
        if(e instanceof ServerPlayer p)return !p.isCreative() && !p.isSpectator() && !p.getAbilities().invulnerable;
        return e instanceof Mob m && e instanceof Enemy && side(m)==0 && !m.isNoAi();
    }
    private LivingEntity enemy() {
        LivingEntity e;
        if(side(mob)!=0) e=mob.getTarget();
        else {
            if(foeId<0 || mob.tickCount>expiry || !(mob.level().getEntity(foeId) instanceof LivingEntity found)
                    || origin==null || found.distanceToSqr(origin)>32*32 || mob.distanceToSqr(origin)>32*32)return null;
            e=found;
        }
        return opponent(mob,e)?e:null;
    }
    public static void attacked(ServerLevel l, LivingEntity victim,LivingEntity attacker) {
        if(!(victim instanceof Member member) || !(victim instanceof Mob m) || !m.isAlive() || m.isNoAi()
                || !opponent(m,attacker) || m instanceof TraderLlama llama && side(m)==0 && llama.isTamed())return;
        var move=member.duelCaravan();
        if(move==null)return;
        if(side(m)==0)move.guard(attacker);
        if(m instanceof WanderingTrader trader){
            if(trader.getTradingPlayer() instanceof ServerPlayer player)player.closeContainer();
            if(m.tickCount>=move.nextEscape) {
                move.burstDue=true;
                move.nextEscape=m.tickCount+160;
            }
            if(side(m)==0)for(var llama:l.getEntitiesOfClass(TraderLlama.class,m.getBoundingBox().inflate(16))) {
                if(llama.getLeashHolder()==trader && !llama.isTamed() && side(llama)==0 && !llama.isNoAi() &&
                   llama instanceof Member companion && companion.duelCaravan()!=null)companion.duelCaravan().guard(attacker);
            }
        }
    }
    private void guard(LivingEntity attacker){
        foeId=attacker.getId();
        origin=mob.position();
        expiry=mob.tickCount+400;
    }
    public static boolean occupied(Entity e){
        if(!(e instanceof Member a) || a.duelCaravan()==null)return false;
        Caravan c=a.duelCaravan();
        return side(c.mob)!=0 || c.running || c.foeId>=0 && c.enemy()!=null;
    }
    public static boolean hammerVisible(WanderingTrader t){
        var item=t.getMainHandItem();
        return item.is(Items.MACE) && issued(item);
    }
    public static boolean evading(LivingEntity other) {
        return other instanceof WanderingTrader && other instanceof Member a && a.duelCaravan()!=null
                && a.duelCaravan().running && a.duelCaravan().stepUntil>other.tickCount;
    }
    public static void dismiss(Mob m) {
        if(m instanceof Member a && a.duelCaravan()!=null) {
            Caravan c=a.duelCaravan();
            c.stop();
            c.foeId=-1;c.burstDue=false;c.origin=null;
        }
    }
    @Override public boolean canUse(){
        if(mob.isNoAi() || mob.isBaby() || mob.isVehicle() || !mob.isAlive() || enemy()==null)return false;
        if(mob instanceof WanderingTrader t) {
            var item=t.getMainHandItem();
            return !t.isTrading() && (item.isEmpty() || issued(item));
        }
        return side(mob)!=0 || !((TraderLlama)mob).isTamed();
    }
    @Override public boolean canContinueToUse(){return running && cycleTeam==side(mob) && canUse();}
    @Override public boolean requiresUpdateEveryTick(){return true;}
    @Override public void start(){
        resume(mob);
        cycleTeam=side(mob);
        mob.getNavigation().stop();
        if(mob instanceof WanderingTrader) issue(mob,Items.MACE);
        running=true;
    }
    @Override public void stop(){
        boolean engaged=running;
        running=false;
        if(mob instanceof WanderingTrader) {
            reveal();
            if(issued(mob.getMainHandItem())) {
                if(mob.isUsingItem())mob.stopUsingItem();
                swapKit(mob,Items.MACE);
                if(engaged && side(mob)==0)standDown(mob);
            }
        }
        if(foeId>=0 && enemy()==null){foeId=-1;origin=null;}
        mob.getNavigation().stop();
        if(side(mob)==0)mob.setTarget(null);
        burstCount=drinkUntil=stepUntil=jumpUntil=peelUntil=0;
        airborne=swinging=false;
        if(enemy()==null)burstDue=false;
    }
    @Override public void tick(){
        if(!running || !(mob.level() instanceof ServerLevel l))return;
        var target=enemy();
        if(target==null)return;
        mob.getLookControl().setLookAt(target,40,40);
        if(mob instanceof TraderLlama llama)volley(l,llama,target);
        else hammer(l,(WanderingTrader)mob,target);
    }
    private void swap(ItemStack display) {
        var current=mob.getMainHandItem();
        if(!issued(current))return;
        display.set(DataComponents.CUSTOM_DATA,current.get(DataComponents.CUSTOM_DATA));
        mob.setItemSlot(EquipmentSlot.MAINHAND,display);
    }
    private void hide(int duration){
        var current=mob.getEffect(MobEffects.INVISIBILITY);
        if(current!=null) {
            if(current==veil && current.getDuration()<12)mob.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY,duration,0,false,false,true));
            return;
        }
        var effect=new MobEffectInstance(MobEffects.INVISIBILITY,duration,0,false,false,true);
        if(mob.addEffect(effect))veil=effect;
    }
    private void reveal(){
        // Don't erase an unrelated invisibility potion.
        if(veil!=null && mob.getEffect(MobEffects.INVISIBILITY)==veil && !veil.isInfiniteDuration() && veil.getDuration()<=60)mob.removeEffect(MobEffects.INVISIBILITY);
        veil=null;
    }
    private void flash(ServerLevel l,WanderingTrader t,LivingEntity target) {
        burstDue=false;
        burst(l,ParticleTypes.EXPLOSION,t.position().add(0,.45,0),1);
        crumbs(l,Items.EMERALD,center(t));
        t.playSound(SoundEvents.WIND_CHARGE_BURST.value(),.82f,.88f);
        // Use directed hit impulses only. No blast, block updates or item drops.
        for(var b:l.getEntitiesOfClass(LivingEntity.class,t.getBoundingBox().inflate(2.85))) {
            if(b==t || !b.isAlive() || t.distanceToSqr(b)>2.85*2.85 || !t.hasLineOfSight(b))continue;
            if(side(t)==0 ? b!=target : !(b instanceof Mob m) || !active(m) || rule(t,b)!=0)continue;
            if(b.hurtServer(l,t.damageSources().indirectMagic(t,t),2f)) Combat.shove(t,b,.78,.22);
        }
        t.getNavigation().stop();
        drinkUntil=t.tickCount+8;
        swap(PotionContents.createItemStack(Items.POTION,Potions.INVISIBILITY));
        t.startUsingItem(InteractionHand.MAIN_HAND);
        t.playSound(SoundEvents.WANDERING_TRADER_DRINK_POTION.value(),.73f,1.37f);
    }
    private void dodge(WanderingTrader t, LivingEntity target) {
        t.stopUsingItem();swap(new ItemStack(Items.MACE));
        drinkUntil=0;
        stepUntil=t.tickCount+12;
        hide(18);
        t.playSound(SoundEvents.WANDERING_TRADER_DISAPPEARED,.71f,1.19f);
        var dir=target.position().subtract(t.position()).multiply(1,0,1).normalize();
        var side=new Vec3(-dir.z,0,dir.x);
        sidestep=t.getRandom().nextBoolean()?side:side.scale(-1);
    }
    private void hammer(ServerLevel l,WanderingTrader t,LivingEntity target) {
        int now=t.tickCount;
        if(!issued(t.getMainHandItem()))return;
        if(drinkUntil>0){
            if(now>=drinkUntil)dodge(t,target);
            return;
        }
        if(stepUntil>now) {
            // Step to a real walkable spot, never through a block or over a ledge.
            var space=t.getBoundingBox().move(sidestep.scale(.59));
            if(!l.noCollision(t,space) || l.noCollision(space.move(0,-.34,0)))sidestep=sidestep.scale(-1);
            else if(t.onGround())t.setDeltaMovement(sidestep.scale(.18));
            return;
        }
        boolean night=l.isDarkOutside();
        if(night)hide(60);
        else if(veil!=null){
            reveal();
            t.playSound(SoundEvents.WANDERING_TRADER_REAPPEARED,.54f,1.12f);
        }
        Vec3 flat=target.position().subtract(t.position()).multiply(1,0,1);
        double distance=flat.length();
        if(airborne) {
            if(t.isInWater() || now>=jumpUntil){airborne=false;return;}
            if(t.onGround()){
                airborne=false;
                slam(l,t,target,true);
                return;
            }
            // Commit to the downswing. Only brake away from a rushing target, never chase a dodge.
            if(t.getDeltaMovement().y<-.20 && !swinging) {
                swinging=true;
                t.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
            }
            if(distance>.05 && distance<6.5) {
                Vec3 dir=flat.normalize();
                double closing=Math.clamp(-target.getDeltaMovement().dot(dir),0.,.26);
                double speed=Math.clamp((distance-2.08)*.46-closing*1.82,-.415,.34);
                if(!swinging || speed<0 && closing>.025){
                    Vec3 f=dir.scale(speed);
                    t.setDeltaMovement(f.x,t.getDeltaMovement().y,f.z);
                }
            }
            if(now%3==0)trail(l,t.position(),0xb4efdd);
            return;
        }
        if(burstDue){flash(l,t,target);return;}
        if(distance>4.95 || !t.hasLineOfSight(target) || Math.abs(target.getY()-t.getY())>2.8){
            if(now%8==0 || t.getNavigation().isDone())t.getNavigation().moveTo(target,1.06);
            return;
        }
        t.getNavigation().stop();
        if(now<nextHit){
            if(now<peelUntil && distance<4.6)Footwork.withdraw(l,t,target,.30,true);
            else if(distance<3.4 && now+3<nextHit)Footwork.withdraw(l,t,target,.21,false);
            return;
        }
        if(!t.onGround())return;
        boolean blocked=l.getBlockCollisions(t,t.getBoundingBox().expandTowards(0,2.81,0)).iterator().hasNext();
        if(blocked || t.isInWater()) {
            if(distance>1.95){t.getNavigation().moveTo(target,1.03);return;}
            t.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
            slam(l,t,target,false);
            nextHit=now+33;
            return;
        }
        var d=flat.normalize().scale(Math.clamp((distance-2.08)/12,-.16,.33));
        t.setDeltaMovement(d.x,.66,d.z);t.needsSync=true;
        airborne=true;swinging=false;jumpUntil=now+24;nextHit=now+43;
        t.playSound(SoundEvents.WIND_CHARGE_THROW.value(),.51f,.88f);
        burst(l,ParticleTypes.CLOUD,t.position(),5);
    }
    private void slam(ServerLevel l,WanderingTrader t,LivingEntity target,boolean heavy) {
        if(heavy) {
            burst(l,ParticleTypes.CLOUD,t.position().add(0,.12,0),10);
            for(int i=0;i<10;i++){
                double a=i*Math.PI/5;
                trail(l,t.position().add(1.18*Math.cos(a),.12,1.18*Math.sin(a)),0xfad574);
            }
            t.playSound(SoundEvents.MACE_SMASH_GROUND_HEAVY,.75f,1.01f);
        } else t.playSound(SoundEvents.MACE_SMASH_GROUND,.54f,1.16f);
        if(!opponent(t,target) || t.distanceToSqr(target)>(heavy?5.52:4) || !t.hasLineOfSight(target))return;
        if(target.hurtServer(l,t.damageSources().mobAttack(t),heavy?7:3)){
            Combat.shove(t,target,heavy?.80:.31,heavy?.29:.06);
            if(heavy){
                burst(l,ParticleTypes.CRIT,center(target),6);
                peelUntil=t.tickCount+8;
                Footwork.withdraw(l,t,target,.30,true);
            }
        }
    }
    private void volley(ServerLevel l,TraderLlama llama,LivingEntity target) {
        int now=llama.tickCount;
        if(llama.distanceToSqr(target)>14*14 || !llama.hasLineOfSight(target)){
            if(now%10==0 || llama.getNavigation().isDone())llama.getNavigation().moveTo(target,1.12);
            return;
        }
        llama.getNavigation().stop();
        if(now<nextHit)return;
        var p=new LlamaSpit(l,llama);
        Vec3 muzzle=llama.position().add(0,llama.getEyeHeight()-.10,0)
                 .add(target.position().subtract(llama.position()).multiply(1,0,1).normalize().scale(.62));
        p.setPos(muzzle);
        Vec3 delta=center(target).subtract(muzzle);
        double time=delta.length()/1.68;
        var dir=delta.add(target.getDeltaMovement().multiply(.72,0,.72).scale(time)).add(0,.03*time*(time-1),0);
        p.shoot(dir.x,dir.y,dir.z,1.68f,.68f);
        p.addTag(SHOT);
        p.addTag(side(llama)==0?"fq_aim_"+target.getUUID():side(llama)>0?"fq_volley_b":"fq_volley_r");
        if(l.addFreshEntity(p))llama.playSound(SoundEvents.LLAMA_SPIT,.41f,1.11f+.056f*burstCount);
        if(++burstCount==6){burstCount=0;nextHit=now+23;}
        else nextHit=now+3;
    }
    public static boolean ours(LlamaSpit p){return p.entityTags().contains(SHOT);}
    public static boolean ignore(LlamaSpit p,Entity b) {
        if(!ours(p))return false;
        if(!(p.getOwner() instanceof TraderLlama a) || !a.isAlive() || a.isNoAi() || b==a)return true;
        if(side(a)==0)return !(b instanceof LivingEntity e) || !opponent(a,e) || !p.entityTags().contains("fq_aim_"+b.getUUID());
        return !p.entityTags().contains(side(a)>0?"fq_volley_b":"fq_volley_r")
                || !(Cavalry.riderOrSelf(b) instanceof Mob m) || !active(m) || rule(a,m)==2;
    }
}
