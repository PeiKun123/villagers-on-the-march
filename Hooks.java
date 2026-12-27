package tv.duel.hooks;
import tv.duel.*;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.phys.HitResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
import java.util.function.BooleanSupplier;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.network.syncher.*;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.spongepowered.asm.mixin.Unique;

@Mixin(net.minecraft.world.item.CreativeModeTab.class)
abstract class EggShelf {
 @Inject(method="buildContents",at=@At("TAIL"))
 private void fq$display(net.minecraft.world.item.CreativeModeTab.ItemDisplayParameters args,CallbackInfo ci){
  var tab=(net.minecraft.world.item.CreativeModeTab)(Object)this;
  var key=net.minecraft.core.registries.BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab);
  if(key==null || !key.getNamespace().equals("minecraft") || !key.getPath().equals("spawn_eggs"))return;
  for(int i=1;i<Golems.IDS.size();i++){
   var egg=Golems.egg(i);
   tab.getDisplayItems().add(egg);
   tab.getSearchTabDisplayItems().add(egg);
  }
 }
}
@Mixin(EntityType.class)
abstract class GolemSpawn {
 @Inject(method="create(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/EntitySpawnRequest;)Lnet/minecraft/world/entity/Entity;",at=@At("RETURN"))
 private void fq$natural(net.minecraft.world.level.Level level,EntitySpawnRequest request,CallbackInfoReturnable<Entity> ci){
  if(ci.getReturnValue() instanceof IronGolem g)Golems.roll(g,request.reason());
 }
}
@Mixin(IronGolem.class)
abstract class GolemKind implements Golems.Form {
 @Unique private static final EntityDataAccessor<Byte> fq$variant=SynchedEntityData.defineId(IronGolem.class,EntityDataSerializers.BYTE);
 @Inject(method="defineSynchedData",at=@At("TAIL"))
 private void fq$define(SynchedEntityData.Builder builder,CallbackInfo ci){builder.define(fq$variant,(byte)0);}
 public byte fq$kind(){return ((IronGolem)(Object)this).getEntityData().get(fq$variant);}
 public void fq$kind(byte value){((IronGolem)(Object)this).getEntityData().set(fq$variant,value);}
 @Inject(method="addAdditionalSaveData",at=@At("TAIL"))
 private void fq$save(ValueOutput out,CallbackInfo ci){
  if(fq$kind()!=0)out.putString("fangkuai_duel:form",Golems.id((IronGolem)(Object)this));
 }
 @Inject(method="readAdditionalSaveData",at=@At("TAIL"))
 private void fq$load(ValueInput in,CallbackInfo ci){
  IronGolem g=(IronGolem)(Object)this;
  String key=in.getStringOr("fangkuai_duel:form",Golems.id(g));
  Golems.set(g,key);
  if(Golems.kind(g)!=0)g.setHealth(in.getFloatOr("Health",g.getHealth()));
 }
 @Inject(method="aiStep",at=@At("TAIL"))
 private void fq$abilities(CallbackInfo ci){
  IronGolem g=(IronGolem)(Object)this;
  if(g.level() instanceof ServerLevel l)Golems.step(l,g);
 }
 // Observe the actual roll without replacing vanilla damage, knockback or invulnerability.
 @Unique private float fq$punchRoll;
 @ModifyArg(method="doHurtTarget",at=@At(value="INVOKE",
  target="Lnet/minecraft/world/entity/Entity;hurtServer(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)Z"),index=2)
 private float fq$rememberRoll(float amount){
  fq$punchRoll=amount;
  return amount;
 }
 @Inject(method="doHurtTarget",at=@At("RETURN"))
 private void fq$punch(ServerLevel l,Entity target,CallbackInfoReturnable<Boolean> ci){
  if(ci.getReturnValueZ())Golems.punch(l,(IronGolem)(Object)this,target,fq$punchRoll);
 }
}

@Mixin(net.minecraft.world.item.BlockItem.class)
abstract class PlacedBlock {
 @Inject(method="placeBlock",at=@At("RETURN"))
 private void fq$placed(net.minecraft.world.item.context.BlockPlaceContext ctx,
         net.minecraft.world.level.block.state.BlockState state,CallbackInfoReturnable<Boolean> ci){
  if(ci.getReturnValueZ() && ctx.getLevel() instanceof ServerLevel l
          && ctx.getPlayer() instanceof net.minecraft.server.level.ServerPlayer p)
      Underground.placed(l,p,ctx.getClickedPos(),state);
 }
}
@Mixin(ServerLevel.class)
abstract class World {
 @Inject(method="tick",at=@At("TAIL"))
 private void fq$teams(BooleanSupplier budget,CallbackInfo ci){
  ServerLevel l=(ServerLevel)(Object)this;
  Combat.react(l);
  Underground.poll(l);
  if(l.getServer().getTickCount()%4==0)Teams.tick(l);
 }
}
@Mixin(net.minecraft.world.entity.monster.spider.Spider.class)
abstract class Floor {
 @Inject(method="onClimbable",at=@At("HEAD"),cancellable=true)
 private void fq$floor(CallbackInfoReturnable<Boolean> ci){
  Mob self=(Mob)(Object)this;
  if(self.entityTags().contains("fq_floor")&&Teams.side(self)!=0)ci.setReturnValue(false);
 }
}
@Mixin(net.minecraft.world.entity.monster.zombie.Zombie.class)
abstract class Conversion {
 @Inject(method="registerGoals",at=@At("RETURN"))
 private void fq$roles(CallbackInfo ci){
  if((Object)this instanceof ZombieVillager z) Blight.goals(z);
 }
 @Inject(method="convertVillagerToZombieVillager",at=@At("HEAD"),cancellable=true)
 private void fq$noConvert(ServerLevel l,Villager victim,CallbackInfoReturnable<Boolean> ci){
  // A cured visitor would become a permanent toolsmith carrying the entire limited pack.
  if(victim instanceof Miner || (Teams.side((Mob)(Object)this)!=0 && Teams.side(victim)!=0))
      ci.setReturnValue(false);
 }
}
@Mixin({net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader.class,net.minecraft.world.entity.animal.equine.TraderLlama.class})
abstract class Nomads extends Mob implements Caravan.Member {
 protected Nomads(EntityType<? extends Mob> t,net.minecraft.world.level.Level l){super(t,l);}
 @Unique private Caravan fq$job;
 @Override public Caravan duelCaravan(){return fq$job;}
 @Inject(method="registerGoals",at=@At("TAIL"))
 private void fq$caravan(CallbackInfo ci){
  fq$job=new Caravan(this);
  goalSelector.addGoal(-1,fq$job);
   if((Object)this instanceof net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader t)Teams.restGoal(t);
 }
}

// The two vanilla potion goals have no movement flags. Keep them out of the combat hand.
@Mixin(net.minecraft.world.entity.ai.goal.UseItemGoal.class)
abstract class PotionGoal {
 @org.spongepowered.asm.mixin.Shadow @org.spongepowered.asm.mixin.Final private Mob mob;
 @Inject(method="canUse",at=@At("HEAD"),cancellable=true)
 private void fq$use(CallbackInfoReturnable<Boolean> ci) {
  if(mob instanceof net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader && (Caravan.occupied(mob)||Teams.standing(mob)))ci.setReturnValue(false);
 }
}

@Mixin(net.minecraft.world.entity.projectile.LlamaSpit.class)
abstract class Spittle {
 @Inject(method="onHitEntity",at=@At("RETURN"))
 private void fq$consume(EntityHitResult hit,CallbackInfo ci) {
  var p=(net.minecraft.world.entity.projectile.LlamaSpit)(Object)this;
  if(Caravan.ours(p) && p.level() instanceof ServerLevel)p.discard();
 }
}

@Mixin(Mob.class)
abstract class Target {
 @Inject(method="interact",at=@At("HEAD"),cancellable=true)
 private void fq$steed(net.minecraft.world.entity.player.Player p,net.minecraft.world.InteractionHand hand,
                        net.minecraft.world.phys.Vec3 at,CallbackInfoReturnable<net.minecraft.world.InteractionResult> ci) {
  if((Object)this instanceof net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader vendor
      && vendor.level() instanceof ServerLevel && Teams.standing(vendor))Teams.disarm(vendor);
  if(Cavalry.steed((Entity)(Object)this) ||
    ((Object)this instanceof net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader t && Caravan.occupied(t)))ci.setReturnValue(net.minecraft.world.InteractionResult.FAIL);
 }
 @Inject(method="setTarget",at=@At("HEAD"),cancellable=true)
 private void fq$target(LivingEntity other,CallbackInfo ci){
  Mob self=(Mob)(Object)this;
  int a=Teams.side(self);
  if(a!=0&&other!=null&&(Teams.side(other)!=-a || Caravan.evading(other)))ci.cancel();
 }
}
@Mixin(net.minecraft.world.entity.animal.equine.AbstractHorse.class)
abstract class Steed {
 @Inject(method="tick",at=@At("HEAD"))
 private void fq$watch(CallbackInfo ci) {
  if((Object)this instanceof net.minecraft.world.entity.animal.equine.AbstractHorse h) Cavalry.check(h);
 }
 @Inject(method="hurtServer",at=@At("HEAD"),cancellable=true)
 private void fq$share(ServerLevel l,DamageSource hit,float amount,CallbackInfoReturnable<Boolean> ci) {
  Entity h=(Entity)(Object)this;
  if(Cavalry.steed(h))ci.setReturnValue(h.getFirstPassenger() instanceof Mob v && v.hurtServer(l,hit,amount));
 }
}
@Mixin(ZombieVillager.class)
abstract class Cure {
 @Inject(method="finishConversion",at=@At("HEAD"))
 private void fq$cure(ServerLevel l,CallbackInfo ci){ Blight.rest((ZombieVillager)(Object)this); }
}
@Mixin(Villager.class)
abstract class Brain {
 @Unique private int fq$shopDay=Integer.MIN_VALUE;
 // Cured miners in existing worlds are ordinary Villager instances, but still carry
 // the visitor tag. Let their owners buy the remaining items without refilling them.
 @Inject(method={"canRestock","shouldRestock"},at=@At("HEAD"),cancellable=true)
 private void fq$finiteStock(CallbackInfoReturnable<Boolean> ci){
  if(((Villager)(Object)this).entityTags().contains("fq_miner"))ci.setReturnValue(false);
 }
 @Inject(method="restock",at=@At("HEAD"),cancellable=true)
 private void fq$keepStock(CallbackInfo ci){
  if(((Villager)(Object)this).entityTags().contains("fq_miner"))ci.cancel();
 }
 @Inject(method="addAdditionalSaveData",at=@At("TAIL"))
 private void fq$saveShop(ValueOutput out,CallbackInfo ci){
  if(fq$shopDay!=Integer.MIN_VALUE)out.putInt("fangkuai_duel:shop_day",fq$shopDay);
 }
 @Inject(method="readAdditionalSaveData",at=@At("TAIL"))
 private void fq$readShop(ValueInput in,CallbackInfo ci){
  fq$shopDay=in.getIntOr("fangkuai_duel:shop_day",Integer.MIN_VALUE);
 }
 @Inject(method="rewardTradeXp",at=@At("RETURN"))
 private void fq$cap(net.minecraft.world.item.trading.MerchantOffer sale,CallbackInfo ci){
  Barter.cap((Villager)(Object)this);
 }
 @Inject(method="updateTrades",at=@At("TAIL"))
 private void fq$trade(ServerLevel l,CallbackInfo ci){Barter.stock((Villager)(Object)this);}
 @Inject(method="customServerAiStep",at=@At("HEAD"),cancellable=true)
 private void fq$combat(ServerLevel level,CallbackInfo ci){
  Villager v=(Villager)(Object)this;
  if(Teams.standing(v)){ci.cancel();return;}
  if(Village.busy(v) || Teams.role(v)!=Job.NONE){
   if(Job.of(v)==Job.NITWIT)Barter.move(level,v);
   Footwork.move(level,v);
   ci.cancel();
  }
 }
 @Inject(method="mobInteract",at=@At("HEAD"),cancellable=true)
 private void fq$noTrades(net.minecraft.world.entity.player.Player player,net.minecraft.world.InteractionHand hand,
                          CallbackInfoReturnable<net.minecraft.world.InteractionResult> ci) {
  Villager v=(Villager)(Object)this;
  if(Village.busy(v) || Teams.side(v)!=0){ci.setReturnValue(net.minecraft.world.InteractionResult.FAIL);return;}
  if(v.level() instanceof ServerLevel && Teams.standing(v))Teams.disarm(v);
  if(v.level() instanceof ServerLevel l && Job.of(v)==Job.NITWIT && !v.isBaby() &&
        v.isAlive() && !v.isTrading() && !v.isSleeping() && !v.isNoAi()){
   Barter.stock(v);
   int day=Barter.day(l);
   if(fq$shopDay!=Integer.MIN_VALUE && day>fq$shopDay && v.getOffers().stream().anyMatch(o->o.needsRestock()))v.restock();
   if(day>fq$shopDay)fq$shopDay=day;
  }
 }
}
@Mixin(LivingEntity.class)
abstract class Damage {
 @Inject(method="hurtServer",at=@At("HEAD"),cancellable=true)
 private void fq$damage(ServerLevel l,DamageSource d,float amount,CallbackInfoReturnable<Boolean> ci){
  LivingEntity self=(LivingEntity)(Object)this;
  if(Teams.rule(d.getEntity(),self)>0)ci.setReturnValue(false);
 }
 @ModifyVariable(method="hurtServer",at=@At("HEAD"),argsOnly=true,index=3)
 private float fq$modifiers(float value,ServerLevel l,DamageSource source,float incoming){
  return Combat.scale((LivingEntity)(Object)this,source,value);
 }
 @Inject(method="hurtServer",at=@At("RETURN"))
 private void fq$struck(ServerLevel l,DamageSource d,float amount,CallbackInfoReturnable<Boolean> ci){
  if(ci.getReturnValueZ())Combat.struck(l,(LivingEntity)(Object)this,d);
 }
}
@Mixin(net.minecraft.world.entity.projectile.ThrowableProjectile.class)
abstract class ReturnFlight {
 @Inject(method="tick",at=@At("HEAD"),cancellable=true)
 private void fq$return(CallbackInfo ci) {
  if ((Object)this instanceof Snowball p && p.level() instanceof ServerLevel l
      && Throws.ours(p) && p.getItem().is(net.minecraft.world.item.Items.COMPASS)) {
   CompassFlight.fly(l,p);
   if(p.isRemoved())ci.cancel();
  }
 }
 @Inject(method="tick",at=@At("RETURN"))
 private void fq$sweep(CallbackInfo ci){
  if (!((Object)this instanceof Snowball p) || !p.isAlive() || !(p.level() instanceof ServerLevel l) || !Throws.ours(p)) return;
  if (p.getItem().is(net.minecraft.world.item.Items.COMPASS)) CompassFlight.sweep(l,p);
  else if (p.getItem().is(net.minecraft.world.item.Items.BREAD) || p.getItem().is(net.minecraft.world.item.Items.ROTTEN_FLESH))
   Throws.sweepFood(l,p);
 }
}
@Mixin(Projectile.class)
abstract class Trajectory {
 @Inject(method="canHitEntity",at=@At("HEAD"),cancellable=true)
 private void fq$ignore(Entity e,CallbackInfoReturnable<Boolean> ci){
  if((Object)this instanceof net.minecraft.world.entity.projectile.throwableitemprojectile.IceBall ice
     && Throws.ignoreIce(ice,e))ci.setReturnValue(false);
  if((Object)this instanceof net.minecraft.world.entity.projectile.LlamaSpit spit && Caravan.ignore(spit,e))ci.setReturnValue(false);
  if((Object)this instanceof Snowball p&&Throws.ours(p)
     && (p.getItem().is(net.minecraft.world.item.Items.COMPASS)||Throws.ignores(p,e)))ci.setReturnValue(false);
 }
}
@Mixin(net.minecraft.world.entity.projectile.throwableitemprojectile.ThrowableBallProjectile.class)
abstract class Impact {
 @Inject(method="onHit",at=@At("HEAD"),cancellable=true)
 private void fq$hit(HitResult hit,CallbackInfo ci){
  if(!((Object)this instanceof Snowball p)||!Throws.ours(p)||!(p.level() instanceof ServerLevel l))return;
  ci.cancel();
  Throws.hit(l,p,hit);
 }
}
@Mixin(AbstractArrow.class)
abstract class Arrows {
 @org.spongepowered.asm.mixin.Unique private int fq$side, fq$rule;
 @Inject(method="setOwner(Lnet/minecraft/world/entity/Entity;)V",at=@At("TAIL"))
 private void fq$owner(Entity owner,CallbackInfo ci){
  fq$side=Teams.side(owner);
  fq$rule=Teams.rule(owner,owner);
 }
 @org.spongepowered.asm.mixin.Unique private int fq$mode(Entity victim){
  if(fq$side!=0)return Teams.side(Cavalry.riderOrSelf(victim))==fq$side?fq$rule:0;
  return Teams.rule(((AbstractArrow)(Object)this).getOwner(),victim);
 }
 @Inject(method="canHitEntity",at=@At("HEAD"),cancellable=true)
 private void fq$pass(Entity e,CallbackInfoReturnable<Boolean> ci){
  if(fq$mode(e)==2 || Throws.ignoreArrow((AbstractArrow)(Object)this,e))ci.setReturnValue(false);
 }
 @Inject(method="onHitEntity",at=@At("HEAD"),cancellable=true)
 private void fq$stop(EntityHitResult hit,CallbackInfo ci){
  AbstractArrow arrow=(AbstractArrow)(Object)this;
  if(fq$mode(hit.getEntity())==1 || Throws.ignoreArrow(arrow,hit.getEntity())){
   arrow.discard();ci.cancel();
  }
 }
}
