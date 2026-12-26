package tv.duel;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.server.level.*;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.*;
import static net.minecraft.world.level.block.Blocks.*;

/** Bounded, preplanned tunnels. The route never receives ore locations. */
final class Excavation {
    enum Risk {CLEAR, STOP, LAVA}
    private record Step(BlockPos feet,boolean dig,boolean light){}
    private final ArrayDeque<Step> plan=new ArrayDeque<>();
    private final ArrayDeque<BlockPos> wayBack=new ArrayDeque<>();
    private final Set<BlockPos> lights=new HashSet<>();
    private BlockPos anchor, crack;
    private BlockState material;
    private int work, travel, retry;
    private boolean fleeing, retired;

    Excavation(BlockPos home,Direction forward,boolean stairs){
        anchor=home.immutable();
        wayBack.push(anchor);
        for(int i=1;i<=(stairs?16:12);i++){
            BlockPos spine=anchor.relative(forward,i).below(stairs?i:0);
            plan.add(new Step(spine,true,stairs?i%5==0:i%4==0));
            if(!stairs && i%3==0){
                for(Direction side:List.of(forward.getClockWise(),forward.getCounterClockWise())){
                    for(int j=1;j<=3;j++)plan.add(new Step(spine.relative(side,j),true,j==3));
                    for(int j=2;j>=0;j--)plan.add(new Step(spine.relative(side,j),false,false));
                }
            }
        }
    }
    static boolean allowed(ServerLevel l,Miner v,BlockPos p){
        return l.getGameRules().get(GameRules.MOB_GRIEFING) && Underground.loaded(l,p)
                && v.mayInteract(l,p) && l.mayInteract(v,p);
    }
    private static boolean support(ServerLevel l,BlockPos p){
        if(!Underground.loaded(l,p))return false;
        var b=l.getBlockState(p);
        return b.getFluidState().isEmpty() && b.isFaceSturdy(l,p,Direction.UP)
                && !b.is(MAGMA_BLOCK) && !b.is(CACTUS) && !(b.getBlock() instanceof FallingBlock);
    }
    private static boolean open(ServerLevel l,BlockPos p){
        if(!Underground.loaded(l,p))return false;
        BlockState b=l.getBlockState(p);
        return b.isAir() || b.is(TORCH);
    }
    private static boolean safePath(ServerLevel l,BlockPos p){
        return support(l,p.below()) && open(l,p) && open(l,p.above());
    }
    // Scan only the immediate tunnel envelope, before every new block and at actual impact.
    static Risk clearance(ServerLevel l,BlockPos from,BlockPos feet,Set<BlockPos> ownLights){
        int h=from.getY()>feet.getY()?3:2;
        if(feet.getY()<=l.getMinY()+3 || feet.getY()>l.getSeaLevel()-8)return Risk.STOP;
        boolean unsafe=false;
        for(var p:BlockPos.betweenClosed(feet.offset(-2,-1,-2),feet.offset(2,h,2))){
            if(!Underground.loaded(l,p))return Risk.STOP;
            BlockState b=l.getBlockState(p);
            boolean center=p.getX()==feet.getX() && p.getZ()==feet.getZ();
            int y=p.getY()-feet.getY();
            if(b.getFluidState().getType()==Fluids.LAVA)return Risk.LAVA;
            if(!b.getFluidState().isEmpty() || b.hasBlockEntity() || Underground.built(l,p))unsafe=true;
            if(b.isAir() || b.is(TORCH) && ownLights.contains(p))continue;
            if(!Underground.rock(b) && !b.is(BEDROCK))unsafe=true;
            if(center && (b.getBlock() instanceof FallingBlock || y>=0 && y<h && b.is(BEDROCK)))unsafe=true;
        }
        if(unsafe || !support(l,feet.below()))return Risk.STOP;
        // Don't take the ground out from under a bystander.
        for(var p:l.players())if(!p.isSpectator() && p.getBoundingBox().intersects(
                new AABB(feet).expandTowards(0,h,0)))return Risk.STOP;
        return Risk.CLEAR;
    }
    void cancel(ServerLevel l,Miner v){
        if(crack!=null)l.destroyBlockProgress(v.getId(),crack,-1);
        crack=null;material=null;work=0;
    }
    private void rest(ServerLevel l,Miner v){
        cancel(l,v);
        v.getNavigation().stop();
        v.getMoveControl().setWantedPosition(v.getX(),v.getY(),v.getZ(),0);
    }
    void pause(ServerLevel l,Miner v){
        rest(l,v);travel=0;
    }
    private void panic(ServerLevel l,Miner v){
        rest(l,v);
        fleeing=true;travel=0;retry=0;
        plan.clear();
        v.playSound(SoundEvents.VILLAGER_NO,1.2f,1.38f);
        v.playSound(SoundEvents.LAVA_POP,.82f,1.15f);
        l.broadcastEntityEvent(v,net.minecraft.world.entity.EntityEvent.VILLAGER_ANGRY);
    }
    private boolean arrived(Miner v,BlockPos p){
        return Math.abs(v.getY()-p.getY())<.20 && Math.hypot(v.getX()-p.getX()-.5,v.getZ()-p.getZ()-.5)<.34;
    }
    private void walk(ServerLevel l,Miner v,BlockPos p,boolean hurry){
        if(!safePath(l,p) || ++travel>90){
            rest(l,v);travel=0;retry=v.tickCount+40;
            return;
        }
        Vec3 center=Vec3.atBottomCenterOf(p);
        v.getLookControl().setLookAt(center.add(0,1,0));
        if(v.distanceToSqr(center)>3.6){
            if(v.getNavigation().isDone() || travel%16==1)v.getNavigation().moveTo(center.x,center.y,center.z,hurry?1:.63);
        }else{
            v.getNavigation().stop();
            v.getMoveControl().setWantedPosition(center.x,center.y,center.z,hurry?.90:.53);
        }
    }
    private void withdraw(ServerLevel l,Miner v){
        while(!wayBack.isEmpty() && arrived(v,wayBack.peek()))wayBack.pop();
        if(wayBack.isEmpty()){
            rest(l,v);retired=true;fleeing=false;
            return;
        }
        BlockPos p=wayBack.peek();
        if(!safePath(l,p)){
            rest(l,v);retired=true;fleeing=false;
            return;
        }
        if(v.blockPosition().equals(p))travel=0;
        walk(l,v,p,true);
    }
    private void remember(BlockPos p){
        if(wayBack.size()>1){
            BlockPos last=wayBack.pop();
            if(wayBack.peek().equals(p))return;
            wayBack.push(last);
        }
        wayBack.push(p);
    }
    private void light(ServerLevel l,Miner v,BlockPos pos){
        BlockState torch=TORCH.defaultBlockState();
        if(allowed(l,v,pos) && !Underground.built(l,pos) && l.getBlockState(pos).isAir() &&
                torch.canSurvive(l,pos) && l.setBlockAndUpdate(pos,torch)){
            lights.add(pos);
            v.swing(InteractionHand.OFF_HAND,SwingAnimation.DEFAULT);
            torch.getSounds(l).placeSound().ifPresent(sound->v.playSound(sound,.67f,1));
        }
    }
    void tick(ServerLevel l,Miner v){
        if(retired || v.tickCount<retry)return;
        if(fleeing){withdraw(l,v);return;}
        Step step=plan.peek();
        if(step==null){
            rest(l,v);retired=true;return;
        }
        if(!l.getGameRules().get(GameRules.MOB_GRIEFING)){
            rest(l,v);retry=v.tickCount+10;return;
        }
        BlockPos next=step.feet;
        if(arrived(v,next)){
            travel=0;plan.pop();anchor=next;remember(next);rest(l,v);
            if(step.light)light(l,v,next);
            return;
        }
        if(!step.dig){walk(l,v,next,false);return;}
        if(!arrived(v,anchor) && !v.blockPosition().equals(next) && v.distanceToSqr(Vec3.atBottomCenterOf(anchor))>1.8){
            cancel(l,v);walk(l,v,anchor,false);return;
        }
        if(crack==null || work%5==0){
            var risk=clearance(l,anchor,next,lights);
            if(risk==Risk.LAVA){panic(l,v);return;}
            if(risk==Risk.STOP){rest(l,v);retry=v.tickCount+40;return;}
        }
        int height=next.getY()<anchor.getY()?3:2;
        for(int i=height-1;i>=0;i--){
            var p=next.above(i);
            if(open(l,p))continue;
            if(!Underground.rock(l.getBlockState(p)) || !allowed(l,v,p)){
                rest(l,v);retry=v.tickCount+40;return;
            }
            chip(l,v,p,()->clearance(l,anchor,next,lights)==Risk.CLEAR);
            return;
        }
        cancel(l,v);
        walk(l,v,next,false);
    }
    private boolean chip(ServerLevel l,Miner v,BlockPos p,java.util.function.BooleanSupplier permit){
        BlockState b=l.getBlockState(p);
        if(!allowed(l,v,p) || b.hasBlockEntity() || !b.getFluidState().isEmpty() ||
                b.getDestroySpeed(l,p)<0 || (b.requiresCorrectToolForDrops() && !v.getMainHandItem().isCorrectToolForDrops(b))
                || v.getEyePosition().distanceToSqr(Vec3.atCenterOf(p))>9){
            cancel(l,v);return false;
        }
        if(!p.equals(crack) || material!=b){
            cancel(l,v);
            crack=p;material=b;
        }
        v.getNavigation().stop();
        v.getLookControl().setLookAt(Vec3.atCenterOf(p));
        int duration=Math.clamp((int)Math.ceil(b.getDestroySpeed(l,p)*5),6,22);
        if(work%6==0){
            v.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT);
            b.getSounds(l).hitSound().ifPresent(sound->v.playSound(sound,.76f,.94f));
        }
        l.destroyBlockProgress(v.getId(),p,work*10/duration);
        if(++work<duration)return false;
        cancel(l,v);
        if(!permit.getAsBoolean())return false;
        return harvest(l,v,p,b);
    }
    private boolean harvest(ServerLevel l,Miner v,BlockPos p,BlockState b){
        if(!allowed(l,v,p) || l.getBlockState(p)!=b || !l.destroyBlock(p,false,v))return false;
        Block.dropResources(b,l,p,null,v,v.getMainHandItem());
        return true;
    }
    // Restrict counter-digging to this aggressor's newly placed, ordinary blocks.
    private static boolean removable(ServerLevel l,Miner v,BlockPos p,ServerPlayer player,long since){
        if(!allowed(l,v,p) || !Underground.newBarricade(l,p,player,since))return false;
        var b=l.getBlockState(p);
        if(b.hasBlockEntity() || b.is(BlockTags.ORES) || !b.getFluidState().isEmpty() || !b.isCollisionShapeFullBlock(l,p)
                || !(Underground.rock(b) || b.is(COBBLESTONE) || b.is(COBBLED_DEEPSLATE) || b.is(STONE_BRICKS)
                    || b.is(NETHERRACK) || b.is(BlockTags.PLANKS) || b.is(BlockTags.LOGS)))return false;
        for(var side:Direction.values()){
            var adjacent=p.relative(side);
            if(!Underground.loaded(l,adjacent) || !l.getFluidState(adjacent).isEmpty()
                    || l.getBlockState(adjacent).hasBlockEntity())return false;
        }
        var ceiling=l.getBlockState(p.above());
        if(ceiling.getBlock() instanceof FallingBlock || ceiling.is(POINTED_DRIPSTONE))return false;
        for(ServerPlayer other:l.players())if(other!=player && !other.isSpectator()
                && other.getBoundingBox().intersects(new AABB(p.above())))return false;
        return true;
    }
    boolean breach(ServerLevel l,Miner v,ServerPlayer player,long since){
        if(!l.getGameRules().get(GameRules.MOB_GRIEFING) || player.distanceToSqr(v)>12*12)return false;
        var top=player.blockPosition().below();
        if(player.getY()-v.getY()>=1.8 && top.getY()-v.getBlockY()<8 &&
            Math.hypot(v.getX()-top.getX()-.5,v.getZ()-top.getZ()-.5)<=2.35){
            var base=new BlockPos(top.getX(),v.getBlockY(),top.getZ());
            if(!base.equals(v.blockPosition()) && column(l,v,base,top,player,since) && visible(l,v,base)){
                // Break the support, then collapse ONLY the same player's continuous new pillar.
                if(chip(l,v,base,()->column(l,v,base,top,player,since))){
                    for(int y=base.getY()+1;y<=top.getY();y++){
                        var p=base.atY(y);
                        if(!removable(l,v,p,player,since) || !harvest(l,v,p,l.getBlockState(p)))break;
                    }
                }
                return true;
            }
        }
        for(double height:new double[]{1.5,.45}){
            var start=v.position().add(0,height,0);
            var end=player.position().add(0,height,0);
            var hit=l.clip(new ClipContext(start,end,
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,v));
            if(hit.getType()!=HitResult.Type.BLOCK)continue;
            BlockPos p=hit.getBlockPos();
            if(p.getY()<v.getBlockY() || v.getEyePosition().distanceToSqr(Vec3.atCenterOf(p))>8 ||
                    !removable(l,v,p,player,since))continue;
            chip(l,v,p,()->removable(l,v,p,player,since));
            return true;
        }
        return false;
    }
    private static boolean visible(ServerLevel l,Miner v,BlockPos base){
        var ray=l.clip(new ClipContext(v.position().add(0,.5,0),Vec3.atCenterOf(base),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,v));
        return ray.getType()==HitResult.Type.BLOCK && base.equals(ray.getBlockPos());
    }
    private static boolean column(ServerLevel l,Miner v,BlockPos base,BlockPos top,ServerPlayer p,long since){
        for(int y=base.getY();y<=top.getY();y++)if(!removable(l,v,base.atY(y),p,since))return false;
        return true;
    }
}
