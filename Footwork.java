package tv.duel;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Short, grounded disengagements. Only check nearby loaded blocks while actually retreating. */
public final class Footwork {
    private Footwork() {}

    static boolean withdraw(ServerLevel l,Mob self,LivingEntity foe,double speed,boolean flank){
        if(!self.onGround() || self.isPassenger() || self.isInWater() || self.isInLava() || self.isNoAi())return false;
        Vec3 away=self.position().subtract(foe.position()).multiply(1,0,1).normalize();
        if(away.lengthSqr()<.01)away=Vec3.directionFromRotation(0,self.getYRot()).scale(-1);
        Vec3 side=new Vec3(-away.z,0,away.x).scale(self.getId()%2==0?1:-1);
        Vec3 diagonal=away.scale(.6);
        if(!flank && step(l,self,away,speed))return true;
        return step(l,self,diagonal.add(side.scale(.8)),speed)
            || step(l,self,diagonal.subtract(side.scale(.8)),speed)
            || (flank && step(l,self,away,speed))
            || step(l,self,side,speed) || step(l,self,side.scale(-1),speed);
    }

    // Decisions are issued every four server ticks, but movement and facing need smooth per-tick input.
    // Short leases stop by themselves on a lost target, a heal, trading or the end of a fight.
    static void plan(Mob self,LivingEntity enemy,Teams.Action s,double distance){
        int t=self.tickCount;
        if(s.strafeTarget!=enemy.getId() || t>=s.turnAt){
            if(s.strafeTarget!=enemy.getId())s.direction=(self.getId()&1)==0?1:-1;
            else s.direction=-s.direction;
            s.turnAt=t+21+self.getRandom().nextInt(16);
        }
        s.strafeTarget=enemy.getId();
        s.strideUntil=t+5;
        s.spacing=distance;
    }
    static boolean closeQuarters(Mob self,LivingEntity enemy,Teams.Action s,double reach){
        // Step across the opponent's front on recovery, then leave time to get back into reach.
        if(s.ready>self.tickCount+10 && self.distanceToSqr(enemy)<(reach+.9)*(reach+.9)
                && self.hasLineOfSight(enemy)){
            self.getNavigation().stop();
            plan(self,enemy,s,reach-.15);
            return true;
        }
        return false;
    }
    public static void move(ServerLevel l,Mob self){
        var s=Teams.find(self);
        if(s==null || s.strideUntil<=self.tickCount || s.backUntil>self.tickCount
                || self.isNoAi() || !self.onGround() || self.isPassenger() || self.isInWater() || self.isInLava()
                || s.team!=Teams.side(self))return;
        LivingEntity foe=self.getTarget();
        if(foe==null || foe.getId()!=s.strafeTarget || !foe.isAlive() || foe.isSpectator() || foe.isRemoved()
                || self.entityTags().contains("fq_wait"))return;
        double speed=Math.min(.155,self.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)*.51);
        if(speed<.01)return;
        var delta=self.position().subtract(foe.position()).multiply(1,0,1);
        double gap=delta.length();
        if(gap<.03)return;
        self.getLookControl().setLookAt(foe,55,42);
        Vec3 away=delta.scale(1/gap);
        Vec3 tangent=new Vec3(-away.z,0,away.x).scale(s.direction);
        boolean close=s.spacing<3, cramped=gap<s.spacing*(close?.68:.72);
        // When a melee swing is ready, take a short diagonal step in. Recovery stays lateral.
        boolean closing=close && self.tickCount>=s.ready && gap>s.spacing;
        double radial=cramped?.88:closing?-.87:gap>s.spacing*1.10?-.55:.10;
        if(closing)speed*=1.48;
        else if(close)speed*=.74;
        else if(cramped)speed*=1.28;
        else if(s.turnAt-self.tickCount<=3)speed*=.55;
        double lateral=Math.sqrt(1-radial*radial);
        Vec3 cross=tangent.scale(lateral), out=away.scale(radial);
        if(step(l,self,cross.add(out),speed))return;
        // A wall behind the mob should make it slide along the wall, not pin it in a retreat loop.
        if(cramped && step(l,self,tangent,speed))return;
        if(step(l,self,out.subtract(cross),speed) || step(l,self,tangent.scale(-1),speed)){
            s.direction=-s.direction;
            s.turnAt=self.tickCount+16+self.getRandom().nextInt(12);
        }else if(cramped)step(l,self,away,speed);
    }

    private static boolean step(ServerLevel l,Mob self,Vec3 dir,double speed){
        Vec3 look=dir.scale(Math.max(.8,speed*2.6));
        BlockPos floor=BlockPos.containing(self.position().add(look).add(0,-.12,0));
        if(!l.getChunkSource().hasChunk(floor.getX()>>4,floor.getZ()>>4) || !l.getWorldBorder().isWithinBounds(floor))return false;
        var ground=l.getBlockState(floor);
        if(!ground.isFaceSturdy(l,floor,Direction.UP) || ground.is(Blocks.MAGMA_BLOCK) || ground.is(Blocks.CAMPFIRE)
                || ground.is(Blocks.SOUL_CAMPFIRE) || ground.is(Blocks.CACTUS))return false;
        var path=self.getBoundingBox().expandTowards(look);
        if(!l.noCollision(self,path) || l.containsAnyLiquid(path) || l.getBlockState(floor.above()).is(Blocks.FIRE)
                || l.getBlockState(floor.above()).is(Blocks.SOUL_FIRE))return false;
        var v=self.getDeltaMovement();
        if(v.horizontalDistance()>speed+.06)return true; // Keep the actual hit impulse.
        self.setDeltaMovement(dir.x*speed,v.y,dir.z*speed);
        self.needsSync=true;
        return true;
    }
}
