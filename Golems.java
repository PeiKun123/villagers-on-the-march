package tv.duel;

import java.util.*;
import net.minecraft.core.Holder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.*;
import static tv.duel.Teams.*;

/** All five shapes keep the vanilla entity, village rules and healing interaction. */
public final class Golems {
    public interface Form {
        byte fq$kind();
        void fq$kind(byte value);
    }
    public static final List<String> IDS=List.of("iron","iron_guard","iron_swift","iron_bloom","iron_prime");
    public static final List<String> NAMES=List.of("铁傀儡","守卫铁傀儡","敏捷铁傀儡","鲜花铁傀儡","铁傀儡（崭新出厂）");
    private static final Identifier FORGE=Identifier.fromNamespaceAndPath("fangkuai_duel","forged");
    private static final class State {
        int ward,nextSwing,nextJump,airUntil,restUntil,blocked;
        boolean landedHit;
        int impactAt,nextBreak,blockedTarget;
        Doorway doorway;
    }
    private static final Map<IronGolem,State> skill=new WeakHashMap<>();
    private static State stance(IronGolem g){return skill.computeIfAbsent(g,k->new State());}
    public static int kind(IronGolem g){return ((Form)g).fq$kind();}
    public static String id(IronGolem g){return IDS.get(kind(g));}
    public static int max(int i){return i==4?150:100;}
    /** Component variants keep vanilla item and entity IDs in the world. */
    public static net.minecraft.world.item.ItemStack egg(int type){
        if(type<1 || type>=IDS.size())throw new IllegalArgumentException("Unknown golem");
        var egg=new net.minecraft.world.item.ItemStack(Items.IRON_GOLEM_SPAWN_EGG);
        var tag=new net.minecraft.nbt.CompoundTag();
        tag.putString("fangkuai_duel:form",IDS.get(type));
        tag.putFloat("Health",max(type));
        var name=net.minecraft.network.chat.Component.literal(NAMES.get(type)+"刷怪蛋").withColor(
                switch(type){case 1->0x4AE8DA;case 2->0x83B8FF;case 3->0xFF8080;default->0xFFD264;});
        egg.set(net.minecraft.core.component.DataComponents.ITEM_NAME,name);
        egg.set(net.minecraft.core.component.DataComponents.ENTITY_DATA,
                net.minecraft.world.item.component.TypedEntityData.of(EntityTypes.IRON_GOLEM,tag));
        if(type==4)egg.set(net.minecraft.core.component.DataComponents.ENCHANTMENT_GLINT_OVERRIDE,true);
        return egg;
    }
    private static final int BLOOM_RADIUS=9;
    // Java 26.4 Mob.setSpeed also sets forward input. Land navigation scales with speed squared.
    private static final double SWIFT_BONUS=Math.sqrt(1.33)-1;
    private static void add(IronGolem g,Holder<Attribute> attr,double value){
        add(g,attr,value,AttributeModifier.Operation.ADD_VALUE);
    }
    private static void add(IronGolem g,Holder<Attribute> attr,double value,AttributeModifier.Operation op){
        var a=g.getAttribute(attr);
        if(a==null)return;
        if(value==0)a.removeModifier(FORGE);
        else a.addOrUpdateTransientModifier(new AttributeModifier(FORGE,value,op));
    }
    public static void set(IronGolem g,String id){
        int n=id.equals("iron_quake")?2:Math.max(0,IDS.indexOf(id));
        boolean full=g.getHealth()>=g.getMaxHealth();
        ((Form)g).fq$kind((byte)n);
        skill.remove(g);
        add(g,Attributes.MAX_HEALTH,max(n)-100);
        add(g,Attributes.ARMOR,n==1?20:n==4?12:0);
        if(n==2)add(g,Attributes.MOVEMENT_SPEED,SWIFT_BONUS,AttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        else add(g,Attributes.MOVEMENT_SPEED,n==4?.085:0);
        add(g,Attributes.ATTACK_DAMAGE,n==4?6:0);
        g.setHealth(full?g.getMaxHealth():Math.min(g.getHealth(),g.getMaxHealth()));
    }
    /** One roll per village or pumpkin-built golem. Saved forms never roll again. */
    public static String fromPercentile(int roll){
        if(roll<0 || roll>=100)throw new IllegalArgumentException("Expected 0..99");
        // 60% vanilla, then four equal 10% bands in IDS order.
        return IDS.get(roll<60?0:roll<70?1:roll<80?2:roll<90?3:4);
    }
    public static void roll(IronGolem g,EntitySpawnReason reason){
        if(!(g.level() instanceof ServerLevel))return;
        switch(reason){
            // CarvedPumpkinBlock sets playerCreated after create(TRIGGERED) returns.
            case NATURAL,CHUNK_GENERATION,STRUCTURE,MOB_SUMMONED,TRIGGERED ->
                    set(g,fromPercentile(g.getRandom().nextInt(100)));
            default -> {}
        }
    }
    private static boolean opponent(IronGolem g,LivingEntity other){
        if(other==null || !other.isAlive() || Cavalry.steed(other) || other.isSpectator() || g.isAlliedTo(other))return false;
        if(side(g)!=0)return Combat.opposing(g,other);
        return side(other)==0 && (other instanceof Enemy || g.getTarget()==other);
    }
    // Never start a second fight with a neutral bystander or light a creeper's fuse.
    // The match roster still controls targets in the arena.
    private static boolean splashTarget(IronGolem g,Mob other){
        if(!opponent(g,other))return false;
        if(side(g)!=0)return true;
        if(other instanceof Creeper)return false;
        if(other instanceof NeutralMob || other instanceof Spider || other.getType()==EntityTypes.PIGLIN){
            var target=other.getTarget();
            return target!=null && target.isAlive() && !target.isSpectator();
        }
        return true;
    }
    static float absorb(LivingEntity target,LivingEntity source,float amount){
        if(target instanceof IronGolem g && kind(g)==1 && !g.isNoAi() && opponent(g,source)
                && g.tickCount>=stance(g).ward)return amount*.55f;
        return amount;
    }
    static void guard(ServerLevel l,IronGolem g,LivingEntity source){
        if(kind(g)!=1 || g.isNoAi() || !opponent(g,source))return;
        State s=stance(g);
        if(g.tickCount<s.ward)return;
        s.ward=g.tickCount+80;
        Signals.burst(l,ParticleTypes.ELECTRIC_SPARK,Signals.center(g),14);
        Signals.halo(l,g,.97,1.5,0x58D8F4,18);
        g.playSound(SoundEvents.SHIELD_BLOCK,.67f,.72f);
    }
    // Only mobs actually hurt by the guard react. Never broadcast a target to the other team.
    private static void distract(IronGolem guard,Mob hit){
        if(!opponent(guard,hit) || hit.isNoAi())return;
        if(side(guard)==0){
            if(hit instanceof Enemy && hit.canAttack(guard))hit.setTarget(guard);
            return;
        }
        var a=Teams.state(hit);
        a.distractor=guard.getId();
        a.distractedUntil=hit.tickCount+36;
        hit.setTarget(guard);
    }
    public static void punch(ServerLevel l,IronGolem g,Entity target,float roll){
        int type=kind(g);
        if(type==0 || !g.isAlive() || g.isNoAi())return;
        State s=stance(g);
        if(type==2){
            if(s.airUntil>g.tickCount && !s.landedHit){
                s.landedHit=true;
                Signals.burst(l,ParticleTypes.CRIT,Signals.center(target),10);
                g.playSound(SoundEvents.PLAYER_ATTACK_CRIT,.6f,1.24f);
            }
            return;
        }
        if(type==1 && target instanceof Mob m)distract(g,m);
        if(type==4)s.restUntil=g.tickCount+120;
        if(type!=1 && g.tickCount<s.nextSwing)return;
        if(type==3){
            LivingEntity patient=null;
            float ratio=1;
            for(Mob m:l.getEntitiesOfClass(Mob.class,g.getBoundingBox().inflate(BLOOM_RADIUS))){
                if(m==g || !m.isAlive() || m.isNoAi() || Cavalry.steed(m) || side(g)!=side(m) || m.distanceToSqr(g)>BLOOM_RADIUS*BLOOM_RADIUS)continue;
                if(side(g)==0 && !(m instanceof Villager || m instanceof IronGolem))continue;
                float fraction=m.getHealth()/m.getMaxHealth();
                if(fraction<ratio && g.hasLineOfSight(m)){patient=m;ratio=fraction;}
            }
            if(patient==null && g.getHealth()<g.getMaxHealth())patient=g;
            if(patient==null)return;
            s.nextSwing=g.tickCount+100;
            patient.heal(4);
            if(patient!=g)Signals.ray(l,g,patient,0xFF6058,Signals.LEAF);
            Signals.crumbs(l,Items.POPPY,Signals.center(patient));
            Signals.burst(l,ParticleTypes.HEART,Signals.center(patient),4);
            g.playSound(SoundEvents.AMETHYST_BLOCK_CHIME,.62f,1.5f);
            return;
        }
        boolean prime=type==4;
        if(prime)s.nextSwing=g.tickCount+52;
        double radius=prime?3.1:2.75;
        float splash=prime?6:Math.min(3,roll*.2f);
        Signals.halo(l,g,radius,.2,prime?0xF7B950:0x54CFE7,20);
        Signals.burst(l,ParticleTypes.CLOUD,g.position().add(0,.13,0),8);
        g.playSound(SoundEvents.ANVIL_LAND,.39f,prime?.69f:.9f);
        for(Mob other:l.getEntitiesOfClass(Mob.class,g.getBoundingBox().inflate(radius))){
            if(other==target || other==g || !splashTarget(g,other) || other.isNoAi() ||
                    other.distanceToSqr(g)>radius*radius || !g.hasLineOfSight(other))continue;
            if(other.hurtServer(l,g.damageSources().mobAttack(g),splash)){
                if(!prime)distract(g,other);
                Combat.shove(g,other,prime?.52:.18,prime?.23:.12);
            }
        }
    }

    public static void step(ServerLevel l,IronGolem g){
        int type=kind(g);
        if((type!=2 && type!=4) || !g.isAlive() || g.isNoAi() || g.isPassenger())return;
        State s=stance(g);
        LivingEntity target=g.getTarget();
        boolean fighting=opponent(g,target);
        if(type==2){
            if(fighting)jump(l,g,target,s);
            return;
        }
        if(!fighting){
            s.blocked=0;s.doorway=null;
            if(g.tickCount%100==0 && g.tickCount>=s.restUntil && g.tickCount-g.getLastHurtByMobTimestamp()>100
                    && g.getHealth()<g.getMaxHealth()){
                g.heal(4);
                Signals.burst(l,ParticleTypes.ELECTRIC_SPARK,Signals.center(g),6);
                g.playSound(SoundEvents.IRON_GOLEM_REPAIR,.35f,1.2f);
            }
            return;
        }
        s.restUntil=g.tickCount+120;
        clearPath(l,g,target,s);
    }
    private static void jump(ServerLevel l,IronGolem g,LivingEntity target,State s){
        int now=g.tickCount;
        var d=target.position().subtract(g.position());
        double radius=d.horizontalDistance();
        if(s.airUntil>now && !g.onGround()){
            g.getLookControl().setLookAt(target,45,60);
            if(!s.landedHit && g.getAttackAnimationTick()==0 &&
                    g.getBoundingBox().inflate(.95,.42,.95).intersects(target.getBoundingBox()) && g.hasLineOfSight(target)){
                g.doHurtTarget(l,target);
                s.landedHit=true;
            }
            // A high jump first clears the lip. Steer toward the landing under normal gravity.
            if(!s.landedHit && radius>1.17 && radius<9){
                var dir=d.multiply(1,0,1).normalize().scale(Math.min(.48,(radius-1)*.21));
                g.setDeltaMovement(dir.x,g.getDeltaMovement().y,dir.z);
            }
            if(now%3==0)Signals.burst(l,ParticleTypes.CLOUD,g.position(),2);
            return;
        }
        if(!g.onGround() || g.isInWater() || now<s.nextJump || radius>7.6 || d.y>7.6 || d.y<-.65)return;
        boolean high=d.y>1.22;
        if(!high && (radius<4.3 || !g.hasLineOfSight(target)))return;
        double rise=high?4.85:1.4;
        if(l.getBlockCollisions(g,g.getBoundingBox().expandTowards(0,rise,0)).iterator().hasNext()){
            s.nextJump=now+12;return;
        }
        g.getNavigation().stop();
        var dir=d.multiply(1,0,1).normalize().scale(Math.min(.4,Math.max(0,(radius-1)*.14)));
        g.setDeltaMovement(dir.x,high?.89:.42,dir.z);
        g.needsSync=true;
        s.nextJump=now+(high?48:56);s.airUntil=now+(high?26:15);s.landedHit=false;
        Signals.burst(l,ParticleTypes.CLOUD,g.position(),7);
        g.playSound(SoundEvents.RABBIT_JUMP,.67f,.78f);
    }

    // One layer per impact. Two cells across and three high fit the vanilla 1.4 x 2.7 body.
    private record Doorway(BlockPos base,Direction across){
        BlockPos at(int i){return base.relative(across,i/3).above(i%3);}
        Vec3 center(){return Vec3.atCenterOf(base).add(across.getStepX()*.5,1,across.getStepZ()*.5);}
        boolean clearable(ServerLevel l){
            boolean blocked=false;
            for(int i=0;i<6;i++){
                BlockPos p=at(i);
                if(!l.getWorldBorder().isWithinBounds(p) || !l.getChunkSource().hasChunk(p.getX()>>4,p.getZ()>>4))return false;
                var b=l.getBlockState(p);
                if(b.isAir())continue;
                if(!(b.is(Blocks.DIRT) || b.is(Blocks.GRAVEL) || b.is(BlockTags.LEAVES))
                        || b.hasBlockEntity() || !b.getFluidState().isEmpty() || b.getDestroySpeed(l,p)<0)return false;
                // Removing this cell must not expose a spring, flowing liquid or waterlogged block.
                for(Direction face:Direction.values()){
                    BlockPos next=p.relative(face);
                    if(!l.getWorldBorder().isWithinBounds(next) ||
                            !l.getChunkSource().hasChunk(next.getX()>>4,next.getZ()>>4) ||
                            !l.getFluidState(next).isEmpty())return false;
                }
                blocked=true;
            }
            return blocked;
        }
    }
    private static Doorway wall(ServerLevel l,IronGolem g,LivingEntity target,Doorway locked){
        Vec3 delta=target.position().subtract(g.position()).multiply(1,0,1);
        double distance=delta.horizontalDistance();
        if(distance<1.12)return null;
        Vec3 dir=delta.scale(1/distance);
        Vec3 forward=dir.scale(Math.min(2.16,distance));
        Vec3 side=new Vec3(-dir.z,0,dir.x).scale(g.getBbWidth()*.48);
        // Stop at the first blocking face, including a hard face in front of a soft wall.
        for(int offset:new int[]{0,-1,1})for(double y:new double[]{1.35,2.33,.44}){
            Vec3 start=g.position().add(0,y,0).add(side.scale(offset));
            var ray=l.clip(new ClipContext(start,start.add(forward),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,g));
            if(ray.getType()!=HitResult.Type.BLOCK)continue;
            var face=ray.getDirection().getAxis();
            if(face==Direction.Axis.Y)return null;
            boolean alongX=face==Direction.Axis.X;
            double lateral=alongX?g.getZ():g.getX();
            int low=(int)Math.floor(lateral+.5)-1;
            int row=alongX?ray.getBlockPos().getX():ray.getBlockPos().getZ();
            int hit=alongX?ray.getBlockPos().getZ():ray.getBlockPos().getX();
            // Either side of a centred golem can fit. Never cut a hole beside the actual hit.
            for(int edge:new int[]{low,low+(lateral<low+1?-1:1)}){
                if(hit<edge || hit>edge+1 || Math.abs(lateral-edge-1)>.81)continue;
                var base=new BlockPos(alongX?row:edge,g.getBlockY(),alongX?edge:row);
                var opening=new Doorway(base,alongX?Direction.SOUTH:Direction.EAST);
                // One small step across a half-block can change which of two valid
                // openings is closer. Finish the original swing only if it still fits.
                if((locked==null || locked.equals(opening)) && opening.clearable(l))return opening;
            }
            return null;
        }
        return null;
    }
    private static void clearPath(ServerLevel l,IronGolem g,LivingEntity target,State s){
        var nav=g.getNavigation();
        if(s.blockedTarget!=target.getId()){
            s.blocked=0;s.doorway=null;s.blockedTarget=target.getId();
        }
        if(!l.getGameRules().get(GameRules.MOB_GRIEFING) || !g.onGround() || g.isInWater()
                || g.tickCount<s.nextBreak || Math.abs(g.getY()-g.getBlockY())>.08 ||
                (!g.horizontalCollision && !nav.isDone() && nav.getPath()!=null && nav.getPath().canReach())){
            s.blocked=0;s.doorway=null;return;
        }
        if(s.doorway==null){
            if(++s.blocked<4)return;
            s.blocked=0;
            s.doorway=wall(l,g,target,null);
            if(s.doorway==null)return;
            nav.stop();
            g.getLookControl().setLookAt(s.doorway.center());
            l.broadcastEntityEvent(g,EntityEvent.START_ATTACKING);
            s.impactAt=g.tickCount+3;
            return;
        }
        if(g.tickCount<s.impactAt)return;
        Doorway opening=s.doorway;
        s.doorway=null;
        // Recheck the face, reach, allowed blocks and liquid at contact.
        if(wall(l,g,target,opening)==null)return;
        s.nextBreak=g.tickCount+10;
        for(int i=5;i>=0;i--){
            var p=opening.at(i);
            if(!l.getBlockState(p).isAir() && !l.destroyBlock(p,true,g))return;
        }
        var towards=opening.center().subtract(g.position()).multiply(1,0,1).normalize();
        Signals.burst(l,ParticleTypes.CLOUD,opening.center().subtract(towards.scale(.45)),6);
        g.playSound(SoundEvents.IRON_GOLEM_STEP,.82f,.76f);
        nav.stop();
        var route=nav.createPath(target,0);
        if(route!=null && route.canReach())nav.moveTo(route,1.0);
        // A short, collision-resolved follow-through. Never force the golem over a drop.
        if(!l.noCollision(g,g.getBoundingBox().move(towards.scale(.96)).move(0,-.2,0))){
            g.push(towards.x*.42,0,towards.z*.42);
            g.needsSync=true;
        }
    }
}
