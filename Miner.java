package tv.duel;

import net.minecraft.core.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.*;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.villager.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.SwingAnimation;

/** Server-only visitor. Uses vanilla villager packets, never runs a resident's POI brain. */
public final class Miner extends Villager {
    private static final int DEPARTURE_GRACE=30*20;
    private final Excavation dig;
    private boolean paused,working;
    private int awaySince=-1;
    private long started;
    private int enemy=-1, defendUntil, swingAt, greetAt, listener=-1;
    Miner(ServerLevel l,BlockPos home,Direction heading,boolean stairs){
        super(EntityTypes.VILLAGER,l);
        dig=new Excavation(home,heading,stairs);
        snapTo(home.getX()+.5,home.getY(),home.getZ()+.5,heading.toYRot(),0);
        setYHeadRot(heading.toYRot());setYBodyRot(heading.toYRot());
        setVillagerData(getVillagerData().withProfession(l.registryAccess(),VillagerProfession.TOOLSMITH).withLevel(5));
        setVillagerDataFinalized(true);
        setVillagerXp(250);
        setOffers(MinerOffers.roll(l,getRandom(),home.getY()));
        setCustomName(Component.literal("矿工 · "+(stairs?"斜梯掘进":"鱼骨采矿")));
        addTag("fq_miner");
        addTag(stairs?"fq_stairs":"fq_fishbone");
        getAttribute(Attributes.MAX_HEALTH).setBaseValue(40);
        setHealth(40);
        setCanPickUpLoot(false);
        Teams.issue(this,Items.IRON_PICKAXE);
        setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.TORCH));
        setDropChance(EquipmentSlot.OFFHAND,0);
    }
    @Override public boolean shouldBeSaved(){return false;}
    @Override public boolean canBreed(){return false;}
    @Override public boolean canRestock(){return false;}
    @Override public boolean shouldRestock(ServerLevel l){return false;}
    @Override public boolean wantsToPickUp(ServerLevel l,ItemStack stack){return false;}
    @Override public boolean wantsToSpawnGolem(long time){return false;}
    @Override protected boolean canRide(Entity e){return false;}
    @Override public boolean canBeLeashed(){return false;}
    @Override protected void dropAllDeathLoot(ServerLevel l,DamageSource cause){}
    @Override public void die(DamageSource cause){
        if(level() instanceof ServerLevel l)dig.cancel(l,this);
        super.die(cause);
    }
    void greet(){
        playSound(SoundEvents.VILLAGER_AMBIENT,1.18f,.81f);
        greetAt=tickCount+220+getRandom().nextInt(141);
    }
    @Override public InteractionResult mobInteract(Player player,InteractionHand hand){
        if(!isAlive() || enemy>=0 || isTrading())return InteractionResult.FAIL;
        if(hand==InteractionHand.MAIN_HAND && player.isShiftKeyDown() && player.getMainHandItem().isEmpty()){
            paused=!paused;
            listener=paused?player.getId():-1;
            if(paused)addTag("fq_idle");else removeTag("fq_idle");
            if(level() instanceof ServerLevel l)dig.pause(l,this);
            playSound(SoundEvents.VILLAGER_YES,.85f,paused?.83f:1.14f);
            if(player instanceof ServerPlayer p)
                p.sendSystemMessage(Component.literal(paused?"矿工停下了，等你招呼。":"矿工准备继续了。"),true);
            return InteractionResult.SUCCESS;
        }
        if(level() instanceof ServerLevel l)dig.pause(l,this);
        return super.mobInteract(player,hand);
    }
    private boolean eligible(LivingEntity e){
        if(!e.isAlive() || e.isRemoved() || e.level()!=level() || e.isSpectator() || e==this)return false;
        if(e instanceof ServerPlayer p)return !p.isCreative() && !p.getAbilities().invulnerable;
        return e instanceof Mob m && m instanceof Enemy && Teams.side(m)==0 && !m.isNoAi();
    }
    @Override public boolean hurtServer(ServerLevel l,DamageSource hit,float amount){
        boolean taken=super.hurtServer(l,hit,amount);
        if(taken && isAlive() && hit.getEntity() instanceof LivingEntity e && eligible(e)){
            if(getTradingPlayer() instanceof ServerPlayer p)p.closeContainer();
            if(enemy!=e.getId() || tickCount>=defendUntil)started=Underground.checkpoint(l);
            enemy=e.getId();defendUntil=tickCount+300;
            dig.pause(l,this);setTarget(e);
        }
        return taken;
    }
    private void fight(ServerLevel l,LivingEntity e){
        getLookControl().setLookAt(e,55,45);
        if(e instanceof ServerPlayer p && dig.breach(l,this,p,started))return;
        dig.cancel(l,this);
        if(distanceToSqr(e)>2.1*2.1 || !hasLineOfSight(e)){
            if(tickCount%6==0 || getNavigation().isDone())getNavigation().moveTo(e,.94);
            return;
        }
        getNavigation().stop();
        if(tickCount<swingAt)return;
        swingAt=tickCount+25;
        swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
        if(e.hurtServer(l,damageSources().mobAttack(this),4)){
            e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS,80,0),this);
            playSound(SoundEvents.PLAYER_ATTACK_STRONG,.64f,.85f);
        }
    }
    @Override protected void customServerAiStep(ServerLevel l){
        if(tickCount%5==1){
            double d=Double.POSITIVE_INFINITY;
            for(ServerPlayer p:l.players())if(!p.isSpectator() && p.isAlive())d=Math.min(d,distanceToSqr(p));
            working=d<=Underground.WORK*Underground.WORK;
            if(d>Underground.GONE*Underground.GONE){
                if(getTradingPlayer() instanceof ServerPlayer p)p.closeContainer();
                if(awaySince<0)awaySince=tickCount;
                if(tickCount-awaySince>=DEPARTURE_GRACE){
                    dig.cancel(l,this);discard();return;
                }
            }else awaySince=-1;
        }
        if(!working || isTrading()){
            dig.pause(l,this);
            if(isTrading())getLookControl().setLookAt(getTradingPlayer(),50,45);
            return;
        }
        if(enemy>=0){
            if(tickCount<defendUntil && l.getEntity(enemy) instanceof LivingEntity e && eligible(e) && distanceToSqr(e)<=16*16){
                fight(l,e);return;
            }
            dig.pause(l,this);setTarget(null);enemy=-1;
        }
        if(paused){
            if(listener>=0 && l.getEntity(listener) instanceof ServerPlayer p && p.isAlive() && distanceToSqr(p)<36){
                getLookControl().setLookAt(p,45,35);
            }else listener=-1;
            return;
        }
        if(tickCount>=greetAt)greet();
        dig.tick(l,this);
    }
}
