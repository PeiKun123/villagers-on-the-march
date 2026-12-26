package tv.duel;

import java.util.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.*;
import static tv.duel.Teams.*;
import static tv.duel.Signals.*;

/** Infected professions read the vanilla villager record. No custom mob, infection or loot table. */
public final class Blight {
    public static final List<String> UNITS=List.of("zombie_farmer","zombie_cleric","zombie_leatherworker","zombie_weaponsmith");
    public static final String HELP="异化职业   zombie_farmer 腐肉投喂与毒马铃薯   zombie_cleric 汲取   zombie_leatherworker 夜骑   zombie_weaponsmith 锈斧";
    private static final String FEED="fq_ration";
    private static final AttributeModifier RUST=new AttributeModifier(
            Identifier.fromNamespaceAndPath("fangkuai_duel","rust"),-6,AttributeModifier.Operation.ADD_VALUE);
    private static Item weapon(Job job) {
        return switch(job) {
            case FARMER -> Items.POISONOUS_POTATO;
            case CLERIC -> Items.FERMENTED_SPIDER_EYE;
            case LEATHERWORKER -> Items.IRON_SPEAR;
            case WEAPONSMITH -> Items.IRON_AXE;
            default -> null;
        };
    }
    private static boolean eligible(ZombieVillager z) {
        return z.isAlive() && !z.isBaby() && !z.isNoAi() && !z.isConverting()
                && (z.getMainHandItem().isEmpty() || issued(z.getMainHandItem()))
                && weapon(Job.of(z))!=null;
    }
    static boolean opponent(ZombieVillager z,LivingEntity enemy) {
        if (enemy==null || !enemy.isAlive() || enemy.isSpectator() || enemy.level()!=z.level()) return false;
        if (side(z)==0) return side(enemy)==0 && !z.isAlliedTo(enemy)
                && !(enemy instanceof net.minecraft.world.entity.player.Player p && p.isCreative());
        return enemy instanceof Mob m && active(m) && side(m)==-side(z);
    }
    // Take the move/look slots during combat, leaving vanilla target selection, curing and idle AI alone.
    public static void goals(ZombieVillager z) {
        restGoal(z);
        z.getGoalSelector().addGoal(0,new Goal(){
            { setFlags(EnumSet.of(Flag.MOVE,Flag.LOOK)); }
            public boolean canUse(){ return eligible(z) && opponent(z,z.getTarget()); }
            public void start(){ z.getNavigation().stop(); z.setAggressive(true); }
            public boolean requiresUpdateEveryTick(){return true;}
            public void tick(){if(z.level() instanceof ServerLevel l)Footwork.move(l,z);}
            public void stop(){ z.setAggressive(false); }
        });
    }
    static boolean rider(ZombieVillager z) {
        return eligible(z) && Job.of(z)==Job.LEATHERWORKER && issued(z.getMainHandItem())
                && opponent(z,z.getTarget());
    }
    public static void rest(ZombieVillager z) {
        Cavalry.dismount(z);
        if (issued(z.getMainHandItem())) issue(z,null);
    }
    static void idle(ZombieVillager z){
        Cavalry.dismount(z);
        if(!issued(z.getMainHandItem()))return;
        if(side(z)!=0 && !z.isBaby() && !z.isConverting() && weapon(Job.of(z))!=null &&
                (!z.isNoAi() || z.entityTags().contains("fq_wait")))return;
        var s=find(z);
        if(side(z)!=0 || !eligible(z) || s==null || s.team!=0){rest(z);return;}
        if(s.standUntil==0)standDown(z);
        else if(!standing(z))rest(z);
    }
    static boolean patrol(ServerLevel l,ZombieVillager z) {
        if (!opponent(z,z.getTarget()) || !eligible(z)) { idle(z);return false; }
        resume(z);
        var s=find(z);
        if (s!=null) Skills.update(l,z,s);
        return act(l,z,z.getTarget());
    }
    static void cleanRust(LivingEntity b) {
        var armor=b.getAttribute(Attributes.ARMOR);
        if (armor!=null) armor.removeModifier(RUST.id());
    }
    private static void rust(ServerLevel l,ZombieVillager z,LivingEntity b) {
        var armor=b.getAttribute(Attributes.ARMOR);
        if (armor==null) return;
        if (!armor.hasModifier(RUST.id())) {
            if (armor.getValue()<=0) return;
            armor.addTransientModifier(RUST);
        }
        state(b).rust=b.tickCount+60;
        burst(l,ParticleTypes.SCRAPE,center(b),12);
        crumbs(l,Items.RAW_IRON,center(b));
        z.playSound(SoundEvents.GRINDSTONE_USE,.63f,.66f);
    }
    private static boolean hungry(ZombieVillager z,Mob ally) {
        if (ally==z || !ally.isAlive() || ally.isNoAi() || ally.getHealth()>=ally.getMaxHealth()
                || !ally.typeHolder().is(EntityTypeTags.UNDEAD) || Cavalry.steed(ally)
                || ally instanceof ZombieVillager infected && infected.isConverting()) return false;
        if (side(z)==0) return side(ally)==0 && ally instanceof Enemy && (z.getTarget()==null || ally!=z.getTarget() && !ally.isAlliedTo(z.getTarget()));
        return active(ally) && side(ally)==side(z);
    }
    private static boolean offer(ServerLevel l,ZombieVillager z) {
        Mob patient=null;
        float worst=1;
        for (Mob friend:l.getEntitiesOfClass(Mob.class,z.getBoundingBox().inflate(8),a->hungry(z,a))) {
            float fraction=friend.getHealth()/friend.getMaxHealth();
            if (fraction<worst && z.distanceToSqr(friend)<=64 && z.hasLineOfSight(friend)) {
                worst=fraction;patient=friend;
            }
        }
        if (patient==null) return false;
        var food=new Snowball(l,z,new ItemStack(Items.ROTTEN_FLESH));
        food.addTag(FEED);
        food.addTag("fq_patient_"+patient.getUUID());
        Vec3 src=center(z).add(0,.24,0);
        food.setPos(src);
        Vec3 d=center(patient).subtract(src);
        double t=d.length()/.86;
        d=d.add(patient.getDeltaMovement().multiply(t*.6,0,t*.6)).add(0,.015*t*(t+1),0);
        food.shoot(d.x,d.y,d.z,.86f,0);
        if (!l.addFreshEntity(food)) return false;
        swapKit(z,Items.ROTTEN_FLESH);
        z.getLookControl().setLookAt(patient,50,42);
        z.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
        z.playSound(SoundEvents.WITCH_THROW,.52f,.85f);
        return true;
    }
    static boolean food(Snowball p) { return p.entityTags().contains(FEED); }
    static boolean ignore(Snowball p,Entity other) {
        return !(p.getOwner() instanceof ZombieVillager z) || !eligible(z) || Job.of(z)!=Job.FARMER
               || !(other instanceof Mob b) || !p.entityTags().contains("fq_patient_"+b.getUUID()) || !hungry(z,b);
    }
    static void feed(ServerLevel l,Snowball p,HitResult result) {
        if (result instanceof EntityHitResult entity && !ignore(p,entity.getEntity())) {
            var ally=(Mob)entity.getEntity();
            ally.heal(4);
            burst(l,ParticleTypes.HAPPY_VILLAGER,center(ally),6);
            ally.playSound(SoundEvents.GENERIC_EAT.value(),.62f,.78f);
        }
        crumbs(l,Items.ROTTEN_FLESH,p.position());
        p.discard();
    }
    private static final String SPORE="fq_toxic_spud";
    static boolean potato(Snowball p){return p.entityTags().contains(SPORE);}
    private static ZombieVillager thrower(Snowball p){
        if(!(p.getOwner() instanceof ZombieVillager z) || Job.of(z)!=Job.FARMER || !eligible(z)
                || !p.entityTags().contains("fq_origin_"+side(z)))return null;
        return z;
    }
    static boolean ignorePotato(Snowball p,Entity e){
        var z=thrower(p);
        if(z==null || e==z || !(e instanceof LivingEntity target))return true;
        if(side(z)==0)return !opponent(z,target) || !p.entityTags().contains("fq_victim_"+target.getUUID());
        return !active(z) || !(e instanceof Mob m) || !active(m) || rule(z,m)==2;
    }
    static void impact(ServerLevel l,Snowball p,HitResult result){
        var z=thrower(p);
        if(z!=null && result instanceof EntityHitResult r && r.getEntity() instanceof LivingEntity b &&
                !ignorePotato(p,b) && rule(z,b)==0 && b.hurtServer(l,z.damageSources().thrown(p,z),3)
                && b.isAlive()){
            // Vanilla poison handles immunities and won't overwrite a stronger, longer effect.
            b.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.POISON,40,0),z);
        }
        crumbs(l,Items.POISONOUS_POTATO,result.getLocation());
        p.discard();
    }
    private static void toss(ServerLevel l,ZombieVillager z,LivingEntity target){
        swapKit(z,Items.POISONOUS_POTATO);
        var p=new Snowball(l,z,new ItemStack(Items.POISONOUS_POTATO));
        p.addTag(SPORE);
        p.addTag("fq_origin_"+side(z));
        if(side(z)==0)p.addTag("fq_victim_"+target.getUUID());
        Throws.shoot(p,z,target,1.05f);
        if(l.addFreshEntity(p)){
            z.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
            z.playSound(SoundEvents.WITCH_THROW,.55f,.77f);
        }
    }
    private static void farm(ServerLevel l,ZombieVillager z,LivingEntity target,Action s){
        int now=z.tickCount;
        // Separate supply and attack clocks. A wounded ally cannot starve the offensive cycle.
        if(now>=s.nextCast && now>=s.ready){
            s.nextCast=now+12;
            if(offer(l,z)){
                s.nextCast=now+60;
                s.ready=now+16;
            }
        }
        boolean inRange=z.distanceToSqr(target)<=81 && z.hasLineOfSight(target);
        if(!inRange){
            if(now>=s.ready)z.getNavigation().moveTo(target,1.05);
            else z.getNavigation().stop();
            return;
        }
        z.getNavigation().stop();
        Footwork.plan(z,target,s,6.1);
        if(now<s.ready)return;
        z.getLookControl().setLookAt(target,50,45);
        if(now<s.nextThrow)return;
        if(z.distanceToSqr(target)<1.8*1.8){
            z.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
            target.hurtServer(l,z.damageSources().mobAttack(z),4.5f);
            s.nextThrow=now+24;s.ready=now+10;
            return;
        }
        toss(l,z,target);
        s.nextThrow=now+32;
        s.ready=now+10;
    }
    static boolean act(ServerLevel l,ZombieVillager z,LivingEntity target) {
        if (!eligible(z) || !opponent(z,target)) { rest(z);return false; }
        Job job=Job.of(z);
        boolean feeding=job==Job.FARMER && issued(z.getMainHandItem()) && z.getMainHandItem().is(Items.ROTTEN_FLESH);
        if (!feeding && !issue(z,weapon(job))) return true;
        Action s=state(z);
        int now=z.tickCount;
        s.strideUntil=0;
        if (job==Job.LEATHERWORKER && Cavalry.ride(l,z,s,target)) return true;
        if (job==Job.FARMER){farm(l,z,target,s);return true;}
        boolean mounted=Cavalry.mounted(z);
        double reach=mounted?Cavalry.REACH:job==Job.CLERIC?7:job==Job.LEATHERWORKER?3:2;
        z.getLookControl().setLookAt(target,50,45);
        if(!mounted && job!=Job.CLERIC && Footwork.closeQuarters(z,target,s,reach))return true;
        if ((mounted?z.getVehicle():z).distanceToSqr(target)>reach*reach || !z.hasLineOfSight(target)) {
            z.getNavigation().moveTo(target,1.1);
            return true;
        }
        z.getNavigation().stop();
        if(job==Job.CLERIC)Footwork.plan(z,target,s,4.9);
        if (now<s.ready) return true;
        if (job==Job.LEATHERWORKER) { Cavalry.thrust(l,z,s,target);return true; }
        z.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
        if (job==Job.CLERIC) {
            s.ready=now+44;
            float before=target.getHealth();
            if (target.hurtServer(l,z.damageSources().indirectMagic(z,z),4)) {
                float drained=Math.clamp(before-target.getHealth(),0f,4f);
                if (drained>0) z.heal(drained);
                ray(l,z,target,0xB22239,0x803FA3);
                burst(l,ParticleTypes.WITCH,center(z),8);
                z.playSound(SoundEvents.EVOKER_CAST_SPELL,.52f,.62f);
            }
        } else {
            s.ready=now+32;
            if (target.hurtServer(l,z.damageSources().mobAttack(z),10.5f) && target.isAlive())rust(l,z,target);
        }
        return true;
    }
}
