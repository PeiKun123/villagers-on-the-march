package tv.duel.hooks;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.entity.npc.villager.Villager;
import tv.duel.Job;
import tv.duel.Blight;
import net.minecraft.world.entity.npc.villager.VillagerDataHolder;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import tv.duel.Golems;
import tv.duel.Signals;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.npc.villager.VillagerType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tv.duel.Teams;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** The 26.4 constructor snapshots both command trees after vanilla registration. */
@Mixin(Commands.class)
abstract class DuelCommands {
    @Inject(method="registerVanillaCommands",at=@At("TAIL"))
    private static void fq$commands(CommandDispatcher<CommandSourceStack> dispatcher,
            Commands.CommandSelection selection, CommandBuildContext context, CallbackInfo ci) {
        var root=literal("fq").requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS))
                .executes(DuelCommands::fq$help).then(literal("help").executes(DuelCommands::fq$help));
        root.then(literal("jobs").executes(c->{
            c.getSource().sendSuccess(()->Component.literal(Job.help()+"\n"+Blight.HELP),false);
            return Job.values().length-1;
        }));
        var mine=literal("miner");
        for(String pattern:List.of("stairs","fishbone")){
            mine.then(literal(pattern).then(argument("pos",BlockPosArgument.blockPos()).executes(c->{
                var source=c.getSource();
                var pos=BlockPosArgument.getLoadedBlockPos(c,"pos");
                var facing=Direction.fromYRot(source.getRotation().y);
                if(source.getPosition().distanceToSqr(Vec3.atCenterOf(pos))>32*32 ||
                        !tv.duel.Underground.spawn(source.getLevel(),pos,facing,pattern.equals("stairs"))){
                    source.sendFailure(Component.literal("请在主世界海平面下至少 8 格、32 格内找一处有岩顶、能容纳矿工的空地。"));
                    return 0;
                }
                source.sendSuccess(()->Component.literal("矿工沿你的朝向开工，空手潜行右键可停工或复工。"),false);
                return 1;
            })));
        }
        root.then(mine);
        var eggs=literal("egg");
        for(int n=1;n<Golems.IDS.size();n++){
            final int kind=n;
            eggs.then(literal(Golems.IDS.get(n)).executes(c->{
                var p=c.getSource().getPlayerOrException();
                if(!p.addItem(Golems.egg(kind))){
                    c.getSource().sendFailure(Component.literal("背包已满，请留出一个空格"));
                    return 0;
                }
                c.getSource().sendSuccess(()->Component.literal("收到"+Golems.NAMES.get(kind)+"刷怪蛋"),false);
                return 1;
            }));
        }
        root.then(eggs);
        var effects=literal("effects");
        for(String quality:List.of("normal","lite","off")) effects.then(literal(quality).executes(c->{
            Signals.mode(c.getSource().getLevel(),quality);
            c.getSource().sendSuccess(()->Component.literal("本维度本次运行的技能粒子 · "+quality+"，技能数值不变"),false);
            return 1;
        }));
        root.then(effects);
        root.then(literal("status").executes(DuelCommands::fq$status));
        for(String op:List.of("blue","red","clear","start","pause")) {
            var branch=literal(op).then(argument("targets",EntityArgument.entities())
                    .executes(c->fq$edit(c,op,EntityArgument.getEntities(c,"targets"))));
            if(op.equals("start")||op.equals("pause"))
                branch.executes(c->fq$edit(c,op,c.getSource().getLevel().getAllEntities()));
            root.then(branch);
        }
        var friendly=literal("friendly");
        for(String mode:List.of("normal","block","pass"))
            friendly.then(literal(mode).then(argument("targets",EntityArgument.entities())
                    .executes(c->fq$edit(c,mode,EntityArgument.getEntities(c,"targets")))));
        var spawn=literal("spawn");
        for(String side:List.of("blue","red")) {
            var team=literal(side);
            var units=new ArrayList<>(Job.names());
            units.addAll(Blight.UNITS);
            units.addAll(List.of("zombie","spider","skeleton","drowned","trader","trader_llama"));
            units.addAll(Golems.IDS);
            for(String unit:units) {
                var pos=argument("pos",BlockPosArgument.blockPos()).executes(c->fq$spawn(c,side,unit,"auto"));
                if(Job.named(unit)!=Job.NONE || Blight.UNITS.contains(unit))
                    for(String region:List.of("plains","desert","jungle","savanna","snow","swamp","taiga"))
                        pos.then(literal(region).executes(c->fq$spawn(c,side,unit,region)));
                team.then(literal(unit).then(argument("count",IntegerArgument.integer(1,32)).then(pos)));
            }
            spawn.then(team);
        }
        dispatcher.register(root.then(friendly).then(spawn));
    }

    @Unique private static int fq$help(CommandContext<CommandSourceStack> c) {
        c.getSource().sendSuccess(()->Component.literal("""
                进击的村民 | 战队指令范围为当前维度 96 格
                /fq spawn <blue|red> <兵种> <1..32> <脚下坐标> 生成待战队伍
                /fq miner <stairs|fishbone> <脚下坐标> 地下矿工，朝当前方向开挖
                /fq jobs 查看职业和绿袍，武器匠也可用 smith
                村民坐标后可选 plains desert jungle savanna snow swamp taiga
                铁傀儡 iron iron_guard iron_swift iron_bloom iron_prime
                /fq egg <变体名> 领取专用刷怪蛋，例 /fq egg iron_swift
                绿袍 nitwit、nitwit2、nitwit3、nitwit4
                商队 trader（流浪商人） trader_llama（行商羊驼）
                其他兵种 zombie spider skeleton drowned
                /fq effects normal|lite|off 本维度技能粒子
                /fq blue <目标> 或 /fq red <目标> 现有生物直接入队
                /fq friendly <normal|block|pass> <目标> 友伤、挡箭免伤、穿友免伤
                /fq start [目标] 开战    /fq pause [目标] 暂停参赛者 AI
                /fq status 查看双方人数、待战数
                /fq clear <目标> 解散并解除本模组的暂停，保留生物"""),false);
        return 1;
    }

    @Unique private static int fq$status(CommandContext<CommandSourceStack> c) {
        CommandSourceStack src=c.getSource();
        int blue=0,red=0,wait=0;
        for(Entity e:src.getLevel().getAllEntities()) {
            int side=Teams.side(e);
            if(side==0||!e.isAlive()||e.distanceToSqr(src.getPosition())>96*96)continue;
            if(side>0)blue++;else red++;
            if(e.entityTags().contains("fq_wait"))wait++;
        }
        Component status=Component.literal("96 格内　蓝队 "+blue+"　红队 "+red+"　其中待战 "+wait);
        src.sendSuccess(()->status,false);
        return blue+red;
    }

    @Unique private static int fq$edit(CommandContext<CommandSourceStack> c,String op,
                                      Iterable<? extends Entity> targets) {
        CommandSourceStack src=c.getSource();
        int count=0;
        for(Entity e:targets) {
            if(!(e instanceof Mob m)||m instanceof tv.duel.Miner||!m.isAlive()||m.level()!=src.getLevel()||tv.duel.Cavalry.steed(m)
                    ||m.distanceToSqr(src.getPosition())>96*96||m.entityTags().contains("fq_audience"))continue;
            if(op.equals("blue")||op.equals("red")) {
                if(!m.entityTags().contains("fq_"+op))tv.duel.Caravan.dismiss(m);
                if(!m.entityTags().contains("fq_"+op)&&!m.addTag("fq_"+op))continue;
                if(m.entityTags().contains(op.equals("blue")?"fq_red":"fq_blue"))Teams.reset(m);
                m.removeTag(op.equals("blue")?"fq_red":"fq_blue");
                m.setTarget(null);
            } else {
                if(Teams.side(m)==0)continue;
                switch(op) {
                    case "pause" -> {
                        // Never claim an existing NoAI flag that another tool owns.
                        if(m.isNoAi()||!m.addTag("fq_wait"))continue;
                        tv.duel.Caravan.dismiss(m);
                        Teams.reset(m);
                        m.setNoAi(true);
                        m.getNavigation().stop();
                        m.setTarget(null);
                    }
                    case "start" -> {
                        if(!m.removeTag("fq_wait"))continue;
                        m.setNoAi(false);
                    }
                    case "clear" -> {
                        tv.duel.Caravan.dismiss(m);
                        if (m instanceof ZombieVillager z) Blight.rest(z);
                        Teams.disarm(m);
                        Teams.reset(m);
                        if(m.removeTag("fq_wait"))m.setNoAi(false);
                        m.setTarget(null);
                        m.getNavigation().stop();
                        for(String key:List.of("fq_blue","fq_red","fq_pass","fq_block","fq_floor"))m.removeTag(key);
                    }
                    default -> {
                        if(!op.equals("normal")&&!m.entityTags().contains("fq_"+op)&&!m.addTag("fq_"+op))continue;
                        if(!op.equals("block"))m.removeTag("fq_block");
                        if(!op.equals("pass"))m.removeTag("fq_pass");
                    }
                }
            }
            count++;
        }
        if(count==0)src.sendFailure(Component.literal("96 格内未找到符合条件的生物"));
        else {
            int changed=count;
            src.sendSuccess(()->Component.literal("斗蛐蛐 "+op+" · 已处理 "+changed+" 个生物"),false);
        }
        return count;
    }

    @Unique private static Mob fq$make(ServerLevel level,String unit) {
        EntityType<? extends Mob> type=switch(unit) {
            case "zombie" -> EntityTypes.ZOMBIE;
            case "spider" -> EntityTypes.SPIDER;
            case "skeleton" -> EntityTypes.SKELETON;
            case "drowned" -> EntityTypes.DROWNED;
            case "trader" -> EntityTypes.WANDERING_TRADER;
            case "trader_llama" -> EntityTypes.TRADER_LLAMA;
            default -> {
                if(Golems.IDS.contains(unit)) yield EntityTypes.IRON_GOLEM;
                if(Blight.UNITS.contains(unit)) yield EntityTypes.ZOMBIE_VILLAGER;
                if(Job.named(unit)==Job.NONE)throw new IllegalArgumentException(unit);
                yield EntityTypes.VILLAGER;
            }
        };
        Mob m=type.create(level,EntitySpawnReason.COMMAND);
        if(m==null)return null;
        m.setBaby(false);
        if(m instanceof IronGolem g) Golems.set(g,unit);
        if(m instanceof VillagerDataHolder v) {
            var job=Job.named(m instanceof ZombieVillager ? unit.substring("zombie_".length()) : unit).profession;
            int rank=unit.startsWith("nitwit")?(unit.length()==6?1:unit.charAt(6)-'0'):2;
            v.setVillagerData(v.getVillagerData().withProfession(level.registryAccess(),job).withLevel(rank));
            if(unit.startsWith("nitwit") && m instanceof Villager merchant)merchant.setVillagerXp(switch(rank){case 2->10;case 3->70;case 4->150;default->0;});
            v.setVillagerDataFinalized(true);
        } else if(m instanceof AbstractSkeleton sk) {
            sk.setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.BOW));
            sk.reassessWeaponGoal();
        }
        return m;
    }

    @Unique private static int fq$spawn(CommandContext<CommandSourceStack> c,String side,String unit,String region)
            throws CommandSyntaxException {
        CommandSourceStack src=c.getSource();
        ServerLevel level=src.getLevel();
        BlockPos origin=BlockPosArgument.getLoadedBlockPos(c,"pos");
        int count=IntegerArgument.getInteger(c,"count");
        int sign=side.equals("blue")?-1:1;
        int width=(int)Math.ceil(Math.sqrt(count));
        var batch=new ArrayList<Mob>(count);
        // Two-block pitch. Build the entire formation before adding any live entities.
        for(int i=0;i<count;i++) {
            int col=i%width;
            BlockPos p=origin.offset(sign*2*(i/width),0,(col%2==0?col:-col-1));
            Mob m=fq$make(level,unit);
            if(m==null)break;
            if(m instanceof VillagerDataHolder v) {
                var type=switch(region) {
                    case "desert"->VillagerType.DESERT;case "jungle"->VillagerType.JUNGLE;
                    case "savanna"->VillagerType.SAVANNA;case "snow"->VillagerType.SNOW;
                    case "swamp"->VillagerType.SWAMP;case "taiga"->VillagerType.TAIGA;
                    case "plains"->VillagerType.PLAINS;
                    default->VillagerType.byBiome(level.getBiome(p));
                };
                v.setVillagerData(v.getVillagerData().withType(level.registryAccess(),type));
            }
            m.snapTo(p.getX()+.5,p.getY(),p.getZ()+.5,sign*90,0);
            m.setYHeadRot(sign*90);
            m.setYBodyRot(sign*90);
            var box=m.getBoundingBox();
            if(m.distanceToSqr(src.getPosition())>96*96||!level.isInWorldBounds(p.below())
                    ||!level.isInWorldBounds(BlockPos.containing(box.maxX,box.maxY-.001,box.maxZ))
                    ||!level.isLoaded(p.offset(-1,0,-1))||!level.isLoaded(p.offset(1,0,-1))
                    ||!level.isLoaded(p.offset(-1,0,1))||!level.isLoaded(p.offset(1,0,1))
                    ||!level.getWorldBorder().isWithinBounds(box)
                    ||!level.getBlockState(p.below()).isFaceSturdy(level,p.below(),Direction.UP)
                    ||!level.noCollision(m)||level.containsAnyLiquid(box)
                    ||!level.getEntitiesOfClass(LivingEntity.class,box,e->e.isAlive()&&!e.isSpectator()).isEmpty())break;
            m.addTag("fq_"+side);
            m.addTag("fq_wait");
            m.setNoAi(true);
            m.setPersistenceRequired();
            batch.add(m);
        }
        if(batch.size()!=count) {
            src.sendFailure(Component.literal("整队取消。请在 96 格内选择空旷、平整、无水的实心地面上方"));
            return 0;
        }
        int added=0;
        for(Mob m:batch) {
            if(!level.addFreshEntity(m)) {
                for(int j=0;j<added;j++)batch.get(j).discard();
                src.sendFailure(Component.literal("生成失败，已撤回本次编队"));
                return 0;
            }
            added++;
        }
        src.sendSuccess(()->Component.literal(side+" · "+unit+" ×"+count+" 已就位，使用 /fq start 开战"),false);
        return count;
    }
}
