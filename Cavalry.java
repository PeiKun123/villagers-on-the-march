package tv.duel;

import java.util.*;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.equine.Horse;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.component.SwingAnimation;
import static tv.duel.Signals.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.*;
import static tv.duel.Teams.*;

/** Issued mounts and temporary loans have distinct lifetimes. Never discard a natural horse. */
public final class Cavalry {
    static final double REACH=3.55;
    private static final double BASE=.325, GALLOP=1.42, PEEL=1.58, CLEARANCE=11.8;
    private static final int SEARCH=14;
    private static final String TAG="fq_combat_steed", LOAN="fq_loan_steed";
    private static final Identifier PACE=Identifier.fromNamespaceAndPath("fangkuai_duel","riding_pace");
    // Transient link. Never store a reference to a mob or level in these values.
    private static final class Stay extends Goal {
        final int rider;
        Stay(int rider) { this.rider=rider; setFlags(EnumSet.of(Flag.MOVE,Flag.LOOK,Flag.JUMP)); }
        public boolean canUse(){return true;}
    }
    private static final Map<AbstractHorse,Stay> stable=new WeakHashMap<>();
    public static boolean steed(Entity e) {
        return e instanceof AbstractHorse && (e.entityTags().contains(TAG)||e.entityTags().contains(LOAN));
    }
    private static boolean wild(Horse h) {
        return h.isAlive() && !h.isBaby() && !h.isTamed() && h.getOwnerReference()==null && !h.isLeashed()
                && !h.isPassenger() && !h.hasCustomName() && !h.isNoAi() && !h.isBred() && !h.isInLove()
                && !h.isSaddled() && h.getItemBySlot(EquipmentSlot.BODY).isEmpty() && side(h)==0;
    }
    private static boolean free(Horse h) {
        return !steed(h) && !h.isVehicle() && wild(h);
    }
    private static void bind(Mob v,Action s,AbstractHorse h) {
        var stay=new Stay(v.getId());
        stable.put(h,stay);
        if(h.entityTags().contains(LOAN)) {
            s.loan=h.getId();
            // Keep the wild horse's native AI, inventory and owner intact. While the rider
            // is on foot this removable goal keeps the horse from wandering off.
            h.getGoalSelector().addGoal(0,stay);
            var speed=h.getAttribute(Attributes.MOVEMENT_SPEED);
            speed.addOrUpdateTransientModifier(new AttributeModifier(PACE,BASE-speed.getBaseValue(),
                    AttributeModifier.Operation.ADD_VALUE));
        } else {
            s.steed=h.getId();
            h.removeFreeWill();
            h.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(BASE);
        }
    }
    private static AbstractHorse horse(ServerLevel l,Mob v,int id) {
        if(id<0 || !(l.getEntity(id) instanceof AbstractHorse h) || !h.isAlive())return null;
        var stay=stable.get(h);
        return stay!=null && stay.rider==v.getId()?h:null;
    }
    private static void halt(AbstractHorse h){
        h.getNavigation().stop();
        h.setSpeed(0);
        h.setDeltaMovement(0,h.getDeltaMovement().y,0);
    }
    private static void release(AbstractHorse h) {
        if(h==null)return;
        var stay=stable.remove(h);
        if(h.entityTags().contains(LOAN)){
            h.removeTag(LOAN);
            if(stay!=null)h.getGoalSelector().removeGoal(stay);
            h.getAttribute(Attributes.MOVEMENT_SPEED).removeModifier(PACE);
        } else if(h.entityTags().contains(TAG) && !h.isVehicle())h.discard();
    }
    public static Entity riderOrSelf(Entity e) {
        return steed(e) && e.getFirstPassenger() instanceof Mob rider ? rider : e;
    }
    static boolean mounted(Mob v) { return steed(v.getVehicle()); }
    private static boolean clear(ServerLevel l,Entity e,Vec3 pos,double half,double height) {
        var box=new AABB(pos.x-half,pos.y+.025,pos.z-half,pos.x+half,pos.y+height,pos.z+half);
        return l.getWorldBorder().isWithinBounds(box) && !l.getBlockCollisions(e,box).iterator().hasNext()
                && !l.containsAnyLiquid(box);
    }
    private static boolean room(ServerLevel l,Entity e,LivingEntity target) {
        Vec3 p=e.position(), f=target.position().subtract(p).multiply(1,0,1).normalize();
        return clear(l,e,p,.75,3.78) && clear(l,e,p.add(f.scale(1.35)),.74,3.78)
                && clear(l,e,p.add(f.scale(2.42)),.74,3.78);
    }
    private static void park(Mob v,Action s) {
        if(!mounted(v))return;
        AbstractHorse h=(AbstractHorse)v.getVehicle();
        halt(h);
        v.stopRiding(); // Native dismount chooses a free spot alongside the horse.
        v.getNavigation().stop();
        v.setDeltaMovement(Vec3.ZERO);
        if(s!=null){
            s.chargeFrom=null;
            s.pullUntil=0;
            s.seek=-1;
            s.remount=v.tickCount+16;
        }
    }
    /** An obstacle only parks the mount. Finishing a battle releases all loans. */
    static void finish(Mob v,Action s,boolean keepOwn) {
        var ridden=mounted(v)?(AbstractHorse)v.getVehicle():null;
        park(v,s);
        if(s==null || !(v.level() instanceof ServerLevel l)){
            release(ridden);
            return;
        }
        s.seek=-1;s.hasRidden=false;
        release(horse(l,v,s.loan));
        s.loan=-1;
        if(!keepOwn){
            release(horse(l,v,s.steed));
            s.steed=-1;
        }
    }
    static void dismount(Mob v) { finish(v,find(v),false); }
    /** Check only managed mounts, before they can carry a rider into a low ceiling. */
    public static void check(AbstractHorse h) {
        if (!steed(h) || !(h.level() instanceof ServerLevel l)) return;
        var stay=stable.get(h);
        Entity passenger=h.getFirstPassenger();
        Entity owner=stay==null?passenger:l.getEntity(stay.rider);
        if(!(owner instanceof Mob v) || !v.isAlive() || h.isVehicle() && passenger!=v){
            release(h);
            return;
        }
        boolean valid=v instanceof Villager rider ? (active(rider)||Village.armed(rider)||standing(rider))
                        && gearRole(rider)==Job.LEATHERWORKER
                : v instanceof ZombieVillager z && Blight.rider(z);
        if(h.entityTags().contains(LOAN) && (!(h instanceof Horse w) || !wild(w)))valid=false;
        if(!valid){
            if(passenger==v)park(v,find(v));
            release(h);return;
        }
        // Saved passengers can return before their first combat decision.
        if(stay==null)bind(v,state(v),h);
        Action s=find(v);
        if(passenger==null){
            if(s==null || h.getId()!=s.steed && h.getId()!=s.loan)release(h);
            return;
        }
        if(!clear(l,h,h.position().add(h.getDeltaMovement().multiply(2,0,2)),.62,3.55)) {
            park(v,s);
            return;
        }
        // Fast riders can cross the entire thrust window between two team decisions.
        // Sample only the current target. Never acquire a new one or start a second attack here.
        if (s==null || s.chargeFrom==null || s.pullUntil!=0 || v.tickCount<s.ready || s.team!=side(v)) return;
        LivingEntity target=v.getTarget();
        if (target==null || !target.isAlive() || target.level()!=l || h.distanceToSqr(target)>REACH*REACH) return;
        boolean hostile=side(v)!=0 ? target instanceof Mob m && active(m) && side(m)==-side(v)
                && !Caravan.evading(m) : v instanceof ZombieVillager z ? Blight.opponent(z,target)
                : Village.against(v,target);
        if (hostile && charged(h,s,target) && v.hasLineOfSight(target)) thrust(l,v,s,target);
    }
    // A mounted pass has three beats: approach, strike, then peel away on a safe flank.
    // Use real path nodes, including rider headroom. Never teleport or reverse a moving horse.
    private static boolean lane(ServerLevel l,AbstractHorse h,Vec3 dest) {
        if (!clear(l,h,dest,.75,3.78)) return false;
        var path=h.getNavigation().createPath(dest.x,dest.y,dest.z,0);
        if (path==null || !path.canReach() || path.getNodeCount()>17) return false;
        for (int i=0;i<path.getNodeCount();i++) {
            Vec3 step=path.getEntityPosAtNode(h,i);
            if (Math.abs(step.y-h.getY())>1.15 || !clear(l,h,step.add(0,.08,0),.71,3.68)) return false;
        }
        return h.getNavigation().moveTo(path,PEEL);
    }
    private static boolean peel(ServerLevel l,AbstractHorse h,LivingEntity target,Vec3 origin) {
        Vec3 away=h.position().subtract(target.position()).multiply(1,0,1).normalize();
        // Use the incoming lane to choose the flank. A small sidestep at contact
        // can otherwise turn a diagonal escape into a straight retreat.
        if (origin!=null) {
            Vec3 lane=origin.subtract(target.position()).multiply(1,0,1);
            if (lane.horizontalDistanceSqr()>=16 && lane.normalize().dot(away)>.65) away=lane.normalize();
        }
        if (away.horizontalDistanceSqr()<.5) away=new Vec3(1,0,0);
        Vec3 across=new Vec3(-away.z,0,away.x).scale((h.getId()&1)==0?1:-1);
        Vec3 fork=h.position().add(away.scale(11));
        // Allow running room for a pursuer. Cut the route short once clear of a stationary enemy.
        return lane(l,h,fork.add(across.scale(8.5))) || lane(l,h,fork.subtract(across.scale(8.5)))
                || lane(l,h,h.position().add(away.scale(9)))
                || lane(l,h,h.position().add(across.scale(5))) || lane(l,h,h.position().subtract(across.scale(5)));
    }
    // Measure progress along the line from the start to the target. The final aiming
    // angle can swing rapidly as the horse passes a moving opponent on its flank.
    private static double runUp(AbstractHorse h,Action s,LivingEntity target) {
        if (s.chargeFrom==null) return 0;
        Vec3 course=target.position().subtract(s.chargeFrom).multiply(1,0,1).normalize();
        return h.position().subtract(s.chargeFrom).dot(course);
    }
    private static boolean charged(AbstractHorse h,Action s,LivingEntity target) {
        Vec3 forward=target.position().subtract(h.position()).multiply(1,0,1).normalize();
        return runUp(h,s,target)>=4 && h.getDeltaMovement().dot(forward)>.065;
    }
    static void thrust(ServerLevel l,Mob v,Action s,LivingEntity target) {
        boolean undead=v instanceof ZombieVillager;
        boolean riding=mounted(v);
        boolean charge=riding && charged((AbstractHorse)v.getVehicle(),s,target);
        if (riding) {
            ((AbstractHorse)v.getVehicle()).getNavigation().stop();
            s.pullUntil=-1;
        }
        s.ready=v.tickCount+32;
        v.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
        v.playSound(SoundEvents.SPEAR_ATTACK.value(),undead?.63f:.66f,undead?.77f:riding?.86f:1.08f);
        if (target.hurtServer(l,v.damageSources().mobAttack(v),undead?(charge?7:4.5f):charge?5:riding?3.5f:3)) {
            v.playSound(SoundEvents.SPEAR_HIT.value(),.55f,undead?.85f:.97f);
            Combat.shove(v,target,charge?.67:undead?.32:riding?.4:.26,charge?.16:.06);
            if (charge) burst(l,undead?ParticleTypes.SOUL_FIRE_FLAME:ParticleTypes.CRIT,center(target),undead?10:8);
        }
    }
    // A horse behind the beam must not pull an on-foot rider back through it in a loop.
    private static boolean reachable(ServerLevel l,Mob v,AbstractHorse h,LivingEntity target) {
        if(h==null || !h.isAlive() || h.isVehicle() || !h.onGround() || h.isLeashed()
                || h.distanceToSqr(v)>SEARCH*SEARCH || !v.hasLineOfSight(h) || !room(l,h,target))return false;
        Vec3 d=h.position().subtract(v.position());
        int steps=(int)Math.ceil(d.length());
        for(int i=1;i<steps;i++)
            if(!clear(l,h,v.position().add(d.scale((double)i/steps)),.72,3.68))return false;
        return true;
    }
    private static AbstractHorse choose(ServerLevel l,Mob v,Action s,LivingEntity target) {
        var own=horse(l,v,s.steed);
        if(reachable(l,v,own,target))return own;
        if(!(v instanceof Villager))return null;
        var loan=horse(l,v,s.loan);
        if(reachable(l,v,loan,target))return loan;
        Horse nearest=null;
        double best=SEARCH*SEARCH;
        for(Horse wild:l.getEntitiesOfClass(Horse.class,v.getBoundingBox().inflate(SEARCH,4,SEARCH),Cavalry::free)){
            double d=v.distanceToSqr(wild);
            if(d<best && reachable(l,v,wild,target)){best=d;nearest=wild;}
        }
        return nearest;
    }
    private static AbstractHorse summon(ServerLevel l,Mob v){
        AbstractHorse h=(v instanceof ZombieVillager ? EntityTypes.ZOMBIE_HORSE : EntityTypes.HORSE)
                .create(l,EntitySpawnReason.EVENT);
        if(h==null)return null;
        h.snapTo(v.getX(),v.getY(),v.getZ(),v.getYRot(),0);
        h.setYBodyRot(v.getYRot()); h.setYHeadRot(v.getYRot());
        h.addTag(TAG);
        h.setBaby(false);h.setTamed(true);h.setOnGround(true);
        h.setItemSlot(EquipmentSlot.SADDLE,new ItemStack(Items.SADDLE));
        h.setDropChance(EquipmentSlot.SADDLE,0);
        return l.addFreshEntity(h)?h:null;
    }
    // A pending choice is not a reservation. A player can still tame, leash or ride it.
    private static boolean seek(ServerLevel l,Mob v,Action s,LivingEntity target) {
        if(v.isPassenger())return false;
        if(v.tickCount<s.remount || !v.onGround())return s.seek>=0 && v.tickCount<s.seekEnd;
        s.remount=v.tickCount+12;
        if(!room(l,v,target)){s.seek=-1;return false;}
        AbstractHorse h=null;
        boolean fresh=false;
        if(s.seek>=0){
            int id=s.seek;s.seek=-1;
            if(v.tickCount>=s.seekEnd){s.remount=v.tickCount+40;return false;}
            if(l.getEntity(id) instanceof AbstractHorse next
                    && (horse(l,v,id)!=null || next instanceof Horse w && free(w))
                    && reachable(l,v,next,target))h=next;
            if(h==null)return false;
        } else {
            h=choose(l,v,s,target);
            s.seekEnd=v.tickCount+72;
            if(h==null){
                // One issued mount per encounter. A blocked or distant steed stays where it was left.
                if(s.steed>=0 || s.loan>=0 || s.hasRidden)return false;
                h=summon(l,v);
                if(h==null)return false;
                fresh=true;
            }
        }
        if(v.distanceToSqr(h)>1.95*1.95){
            if(v.distanceToSqr(target)<9 || !v.getNavigation().moveTo(h,.9))return false;
            s.seek=h.getId(); s.remount=v.tickCount+3;
            v.getLookControl().setLookAt(h,50,45);
            return true;
        }
        boolean loan=!steed(h);
        if(loan && (!(h instanceof Horse w) || !free(w) || !h.addTag(LOAN)))return false;
        v.getNavigation().stop();
        halt(h);
        if(!v.startRiding(h,true,false)){
            if(fresh || loan)release(h);
            return false;
        }
        // A second low passage may have left the first loan behind. Hand it back
        // only after mounting its replacement so we never hold two wild horses.
        if(loan && s.loan>=0)release(horse(l,v,s.loan));
        if(fresh || loan)bind(v,s,h);
        if(s.steed==h.getId() && s.loan>=0){
            release(horse(l,v,s.loan));
            s.loan=-1;
        }
        h.positionRider(v);
        s.hasRidden=true;
        s.chargeFrom=h.position();
        s.pullUntil=0;
        return false;
    }
    static boolean ride(ServerLevel l,Mob v,Action s,LivingEntity target) {
        if(seek(l,v,s,target))return true;
        if (!mounted(v)) return false;
        AbstractHorse h=(AbstractHorse)v.getVehicle();
        if (s.pullUntil==-1) {
            s.pullUntil=peel(l,h,target,s.chargeFrom) ? v.tickCount+38 : 0;
            s.chargeFrom=null;
        }
        if (s.pullUntil>0) {
            if (v.tickCount<s.pullUntil && !h.getNavigation().isDone() && h.distanceToSqr(target)<CLEARANCE*CLEARANCE) {
                Vec3 next=h.getNavigation().getPath().getNextEntityPos(h);
                h.getLookControl().setLookAt(next.x,h.getEyeY(),next.z,45,30);
                v.getLookControl().setLookAt(next.x,v.getEyeY(),next.z,45,30);
                return true;
            }
            h.getNavigation().stop();
            s.pullUntil=0;
            s.chargeFrom=h.position();
        }
        if (!room(l,h,target)) {
            park(v,s);
            return false;
        }
        v.getLookControl().setLookAt(target,50,45);
        h.getLookControl().setLookAt(target,50,45);
        double gap=h.distanceToSqr(target);
        // The horse still coasts after navigation turns. Start counting at the actual turn,
        // so neither the withdrawal nor the braking distance counts as a charge.
        if (s.chargeFrom!=null && h.position().subtract(s.chargeFrom)
                .dot(target.position().subtract(h.position()).multiply(1,0,1))<0) s.chargeFrom=h.position();
        if (gap<=REACH*REACH && v.hasLineOfSight(target)) {
            // A pursuer can enter spear range before the horse covers the last block of its run-up.
            // Finish that stride only while closing. Keep close stabs when cornered.
            if (gap>1.15*1.15 && s.chargeFrom!=null && !h.horizontalCollision) {
                var forward=target.position().subtract(h.position()).multiply(1,0,1).normalize();
                double run=runUp(h,s,target);
                if (run>=2 && run<4 && h.getDeltaMovement().dot(forward)>.065 &&
                        h.getNavigation().moveTo(target,GALLOP))return true;
            }
            h.getNavigation().stop();
            return false;
        }
        if (s.chargeFrom==null) s.chargeFrom=h.position();
        if (!h.getNavigation().moveTo(target,GALLOP)) {
            park(v,s);
            return false;
        }
        return true;
    }
}
