package tv.duel;

import java.util.*;
import com.mojang.serialization.Codec;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.*;
import net.minecraft.stats.Stats;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.phys.*;
import static net.minecraft.world.level.block.Blocks.*;

/** Local encounters only. No terrain generation or permanent chunk tickets. */
public final class Underground {
    private Underground(){}
    static final int WORK=24, GONE=36;
    private static final int CAP=6, TRAIL_TICKS=20*20;
    private static final class Slot {
        int last=-1, activeUntil, next;
        Vec3 trailStart;
        long stepsAtStart;
        int trailTick, exploringUntil;
        void leaveTrail(){trailStart=null;exploringUntil=0;}
    }
    private record Placed(UUID by,Block block,long serial){}
    // Read the original world-wide file in place. Do not rewrite it or discard older marks.
    private static final class Sites extends SavedData {
        static final SavedDataType<Sites> TYPE=new SavedDataType<>(
            Identifier.fromNamespaceAndPath("fangkuai_duel","mine_protection"),Sites::new,
            Codec.LONG_STREAM.fieldOf("placed").xmap(Sites::new,(Sites s)->s.blocks.longStream()).codec(),
            DataFixTypes.SAVED_DATA_COMMAND_STORAGE);
        final LongOpenHashSet blocks=new LongOpenHashSet();
        Sites(){}
        Sites(java.util.stream.LongStream in){in.forEach(blocks::add);}
    }
    // Per-chunk sets, grouped like vanilla region files (32 x 32 chunks). Save only dirty
    // regions. Chunk-local X/Z are four bits each. The signed Y keeps negative depths distinct.
    private static final class Protection extends SavedData {
        private static final Codec<Protection> CODEC=Codec.unboundedMap(
            Codec.STRING.xmap(Integer::parseInt,Object::toString),
            Codec.INT_STREAM.xmap(IntOpenHashSet::toSet,IntOpenHashSet::intStream)
        ).fieldOf("chunks").xmap(Protection::new,(Protection r)->r.chunks).codec();
        static SavedDataType<Protection> type(int rx,int rz){
            return new SavedDataType<>(Identifier.fromNamespaceAndPath("fangkuai_duel",
                "mine_protection/r."+rx+"."+rz),Protection::new,CODEC,DataFixTypes.SAVED_DATA_COMMAND_STORAGE);
        }
        final Map<Integer,IntOpenHashSet> chunks;
        Protection(){chunks=new HashMap<>();}
        Protection(Map<Integer,IntOpenHashSet> saved){chunks=new HashMap<>(saved);}
        private static int chunk(BlockPos p){return ((p.getX()>>4)&31)<<5 | (p.getZ()>>4)&31;}
        private static int cell(BlockPos p){return p.getY()<<8 | (p.getX()&15)<<4 | p.getZ()&15;}
        boolean contains(BlockPos p){
            var cells=chunks.get(chunk(p));
            return cells!=null && cells.contains(cell(p));
        }
        void mark(BlockPos p){
            if(chunks.computeIfAbsent(chunk(p),k->new IntOpenHashSet()).add(cell(p)))setDirty();
        }
    }
    private static final class Region {
        final Set<Integer> miners=new HashSet<>();
        final LinkedHashMap<Long,Placed> marks=new LinkedHashMap<>();
        long placed;
        final Sites legacy;
        final Long2ObjectOpenHashMap<Protection> files=new Long2ObjectOpenHashMap<>();
        Region(ServerLevel l){legacy=l.getDataStorage().get(Sites.TYPE);}
        Protection file(ServerLevel l,BlockPos p,boolean create){
            int rx=p.getX()>>9, rz=p.getZ()>>9;
            long key=ChunkPos.pack(rx,rz);
            var file=files.get(key);
            if(file==null && (create || !files.containsKey(key))){
                var type=Protection.type(rx,rz);
                file=create?l.getDataStorage().computeIfAbsent(type):l.getDataStorage().get(type);
                files.put(key,file);
            }
            return file;
        }
    }
    // Values contain no world, player or entity references.
    private static final Map<ServerPlayer,Slot> visitors=new WeakHashMap<>();
    private static final Map<ServerLevel,Region> regions=new WeakHashMap<>();
    private static Region region(ServerLevel l){return regions.computeIfAbsent(l,Region::new);}
    public static void placed(ServerLevel l,ServerPlayer player,BlockPos pos,BlockState state){
        if(l.dimension()!=Level.OVERWORLD || pos.getY()>l.getSeaLevel())return;
        var zone=region(l);
        var marks=zone.marks;
        long key=pos.asLong();
        if(rock(state))zone.file(l,pos,true).mark(pos);
        marks.remove(key);
        if(marks.size()>=8192)marks.pollFirstEntry();
        marks.put(key,new Placed(player.getUUID(),state.getBlock(),++zone.placed));
    }
    static boolean built(ServerLevel l,BlockPos p){
        var zone=region(l);
        if(rock(l.getBlockState(p))){
            if(zone.legacy!=null && zone.legacy.blocks.contains(p.asLong()))return true;
            var file=zone.file(l,p,false);
            if(file!=null && file.contains(p))return true;
        }
        var entry=zone.marks.get(p.asLong());
        return entry!=null && l.getBlockState(p).is(entry.block);
    }
    static long checkpoint(ServerLevel l){return region(l).placed;}
    static boolean newBarricade(ServerLevel l,BlockPos pos,ServerPlayer p,long since){
        Placed mark=region(l).marks.get(pos.asLong());
        return mark!=null && mark.serial>since && mark.by.equals(p.getUUID()) && l.getBlockState(pos).is(mark.block);
    }
    static boolean loaded(ServerLevel l,BlockPos p){
        return l.isInWorldBounds(p) && l.getWorldBorder().isWithinBounds(p)
            && l.getChunkSource().hasChunk(p.getX()>>4,p.getZ()>>4);
    }
    static boolean rock(BlockState b){
        return b.is(BlockTags.BASE_STONE_OVERWORLD) || b.is(BlockTags.ORES)
            || b.is(CALCITE) || b.is(DRIPSTONE_BLOCK) || b.is(DIRT) || b.is(ROOTED_DIRT)
            || b.is(GRAVEL) || b.is(MOSS_BLOCK);
    }
    private static boolean covered(ServerLevel l,BlockPos p){
        if(p.getY()>l.getSeaLevel()-8 || p.getY()<l.getMinY()+5 || !loaded(l,p) || l.canSeeSky(p))return false;
        int stone=0;
        for(int i=2;i<=28;i++){
            var b=l.getBlockState(p.above(i));
            if(rock(b) && ++stone>=3)return true;
        }
        return false;
    }
    private static boolean excavating(ServerPlayer p,Slot s,int now){
        int count=0;
        for(Block b:MINED)count+=p.getStats().getValue(Stats.BLOCK_MINED,b);
        if(s.last!=-1 && count>s.last)s.activeUntil=now+800;
        s.last=count;
        return s.activeUntil>now;
    }
    private static final Block[] MINED={STONE,DEEPSLATE,TUFF,GRANITE,ANDESITE,DIORITE,
        IRON_ORE,DEEPSLATE_IRON_ORE,COAL_ORE,DEEPSLATE_COAL_ORE,COPPER_ORE,DEEPSLATE_COPPER_ORE,
        GOLD_ORE,DEEPSLATE_GOLD_ORE,REDSTONE_ORE,DEEPSLATE_REDSTONE_ORE,DIAMOND_ORE,DEEPSLATE_DIAMOND_ORE};
    // Net movement rules out pacing in a small room. Vanilla walking statistics
    // distinguish travelling on foot from a teleport, a fall or a minecart ride.
    private static boolean exploring(ServerLevel l,ServerPlayer p,Slot s,int now){
        var feet=p.blockPosition();
        var floor=feet.below();
        // A running jump can put the player's feet two blocks above the ground.
        for(int i=0;i<2 && l.getBlockState(floor).isAir();i++)floor=floor.below();
        if(p.isPassenger() || p.isFallFlying() || !rock(l.getBlockState(floor))
                || built(l,floor) || l.canSeeSky(feet)){
            s.leaveTrail();
            return false;
        }
        var stats=p.getStats();
        long cm=(long)stats.getValue(Stats.CUSTOM,Stats.WALK_ONE_CM)
                +stats.getValue(Stats.CUSTOM,Stats.SPRINT_ONE_CM)
                +stats.getValue(Stats.CUSTOM,Stats.CROUCH_ONE_CM);
        var here=p.position();
        if(s.trailStart!=null && now-s.trailTick<=TRAIL_TICKS){
            double dx=here.x-s.trailStart.x,dz=here.z-s.trailStart.z;
            double distance2=dx*dx+dz*dz;
            // Keep the starting point while moving. Standing still starts a fresh
            // measurement interval but never extends the encounter window.
            if(distance2>.01 && distance2<64)return now<s.exploringUntil;
            // Allow part of the route to be spent jumping between ledges.
            if(distance2>=64)s.exploringUntil=cm-s.stepsAtStart>=400 ? now+TRAIL_TICKS : 0;
        }
        s.trailStart=here;
        s.stepsAtStart=cm;
        s.trailTick=now;
        return now<s.exploringUntil;
    }
    // Only already-loaded chunk references. No search for structures, especially not /locate.
    private static boolean ruin(ServerLevel l,BlockPos p){
        var chunk=l.getChunkSource().getChunkNow(p.getX()>>4,p.getZ()>>4);
        if(chunk==null)return false;
        var registry=l.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        for(var ref:chunk.getAllReferences().entrySet()){
            if(ref.getValue().isEmpty())continue;
            var key=registry.getResourceKey(ref.getKey()).orElse(null);
            if(key==BuiltinStructures.MINESHAFT || key==BuiltinStructures.MINESHAFT_MESA ||
                key==BuiltinStructures.STRONGHOLD || key==BuiltinStructures.TRIAL_CHAMBERS ||
                key==BuiltinStructures.ANCIENT_CITY)return true;
        }
        return false;
    }
    static boolean quiet(ServerLevel l,BlockPos pos){
        var center=Vec3.atBottomCenterOf(pos);
        for(var p:l.players()){
            if(!p.isAlive() || p.isSpectator())continue;
            double d=p.distanceToSqr(center);
            if(d<81)return false;
            if(d>48*48)continue;
            // A spot behind all observers can be open. In front require opaque cover, head to toes.
            if(center.add(0,1,0).subtract(p.getEyePosition()).normalize().dot(p.getLookAngle())<-.23)continue;
            for(double y:new double[]{1.78,.95,.16}){
                var ray=l.clip(new ClipContext(p.getEyePosition(),center.add(0,y,0),ClipContext.Block.VISUAL,ClipContext.Fluid.NONE,p));
                if(ray.getType()==HitResult.Type.MISS || !l.getBlockState(ray.getBlockPos()).isSolidRender())return false;
            }
        }
        return true;
    }
    static boolean room(ServerLevel l,BlockPos p){
        if(!loaded(l,p) || !loaded(l,p.below()) || !l.getBlockState(p).isAir()
                || !l.getBlockState(p.above()).isAir())return false;
        var floor=l.getBlockState(p.below());
        if(!rock(floor) || !floor.isFaceSturdy(l,p.below(),Direction.UP) || !floor.getFluidState().isEmpty())return false;
        var space=new AABB(p).expandTowards(0,1,0);
        return l.noCollision(space) && l.getEntities((net.minecraft.world.entity.Entity)null,space,e->e.isAlive() && !e.isSpectator()).isEmpty();
    }
    public static boolean spawn(ServerLevel l,BlockPos p,Direction dir,boolean stairs){
        if(l.dimension()!=Level.OVERWORLD || !covered(l,p) || !room(l,p))return false;
        var list=region(l).miners;
        list.removeIf(id->!(l.getEntity(id) instanceof Miner v) || !v.isAlive());
        if(list.size()>=CAP)return false;
        var miner=new Miner(l,p,dir,stairs);
        if(!l.addFreshEntity(miner))return false;
        list.add(miner.getId());
        miner.greet();
        return true;
    }
    static boolean encounter(ServerLevel l,ServerPlayer player){
        var origin=player.blockPosition();
        if(!covered(l,origin) || !l.getEntitiesOfClass(Miner.class,player.getBoundingBox().inflate(54)).isEmpty())return false;
        double start=player.getRandom().nextDouble()*Math.PI*2;
        for(int n=0;n<56;n++){
            double a=start+n*2.39996323;
            int radius=10+n%4;
            int dx=(int)Math.round(Math.cos(a)*radius),dz=(int)Math.round(Math.sin(a)*radius);
            if(n>=48){ // narrow hand-dug galleries rarely coincide with random rays
                Direction axis=Direction.from2DDataValue((n-48)%4);
                dx=axis.getStepX()*(n<52?11:13);
                dz=axis.getStepZ()*(n<52?11:13);
            }
            for(int y:HEIGHTS){
                var p=origin.offset(dx,y,dz);
                if(player.distanceToSqr(Vec3.atBottomCenterOf(p))>196 || !room(l,p) || !covered(l,p) || !quiet(l,p))continue;
                boolean stairs=player.getRandom().nextBoolean() && p.getY()>=l.getMinY()+14;
                Direction dir=Direction.from2DDataValue(player.getRandom().nextInt(4));
                for(int m=0;m<4;m++,dir=dir.getClockWise()){
                    var forward=p.relative(dir);
                    if(!loaded(l,forward) || !rock(l.getBlockState(forward)))continue;
                    if(Excavation.clearance(l,p,forward.below(stairs?1:0),Set.of())==Excavation.Risk.CLEAR
                            && spawn(l,p,dir,stairs))return true;
                }
            }
        }
        return false;
    }
    private static final int[] HEIGHTS={0,-1,1,-2,2,-3,3};
    public static void poll(ServerLevel l){
        if(l.dimension()!=Level.OVERWORLD || l.players().isEmpty())return;
        int now=l.getServer().getTickCount();
        if(now%100!=0)return;
        for(ServerPlayer p:l.players())if(visit(l,p,now))break;
    }
    private static boolean visit(ServerLevel l,ServerPlayer p,int now){
        if(!p.isAlive() || p.isCreative() || p.isSpectator() || p.getY()>l.getSeaLevel()-8){
            var old=visitors.get(p);
            if(old!=null)old.leaveTrail();
            return false;
        }
        var s=visitors.computeIfAbsent(p,k->new Slot());
        boolean mining=excavating(p,s,now);
        boolean roaming=exploring(l,p,s,now);
        // All three activities share one roll and one cooldown, even when they overlap.
        if(now<s.next || !mining && !roaming && !ruin(l,p.blockPosition()))return false;
        s.next=now+600+p.getRandom().nextInt(501);
        if(p.getRandom().nextInt(4)!=0 || !encounter(l,p))return false;
        s.next=now+20*60*8;
        return true;
    }
}
