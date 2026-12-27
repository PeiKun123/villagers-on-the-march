package tv.duel;

import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;

public final class Teams {
    public static int side(Entity e) {
        if (!(e instanceof Mob)) return 0;
        var t = e.entityTags();
        return (t.contains("fq_blue") ? 1 : 0) - (t.contains("fq_red") ? 1 : 0);
    }
    public static int rule(Entity shooter, Entity victim) {
        int s = side(shooter);
        if (s == 0 || side(Cavalry.riderOrSelf(victim)) != s) return 0;
        var tags = shooter.entityTags();
        return tags.contains("fq_pass") ? 2 : tags.contains("fq_block") ? 1 : 0;
    }
    static boolean active(Mob m) {
        return m.isAlive() && !m.isNoAi() && !m.entityTags().contains("fq_wait") && side(m) != 0;
    }
    public static Job role(Villager v) {
        if (v.isBaby() || v.isTrading() || (side(v)==0 && !Village.armed(v) && !Workshop.assigned(v))) return Job.NONE;
        var hand = v.getMainHandItem();
        return hand.isEmpty() || issued(hand) ? Job.of(v) : Job.NONE;
    }
    // On a remote client, server scoreboard tags need not have been synchronised.
    public static Job gearRole(Villager v) {
        ItemStack held = v.getMainHandItem();
        if (held.isEmpty() || v.isBaby() || !issued(held)) return Job.NONE;
        Job job = Job.of(v);
        if(job.smith() && held.is(Items.IRON_INGOT))return job;
        if(job==Job.FARMER && held.is(Items.IRON_HOE))return job;
        return held.getItem() == Barter.gear(v,job) ? job : Job.NONE;
    }

    // Store ownership and original drop odds on our kit. No replacement of player items.
    private static final String KIT = "fq_previous_mainhand_chance";
    private static final CompoundTag MARK = new CompoundTag();
    static { MARK.putBoolean("fangkuai_duel_kit", true); }
    public static boolean issued(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.matchedBy(MARK);
    }
    static void shine(Mob m, boolean glow) {
        ItemStack stack = m.getMainHandItem();
        if (!issued(stack)) return;
        if (glow) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        else stack.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
    }
    public static boolean compassOut(Villager v) {
        var data=v.getMainHandItem().get(DataComponents.CUSTOM_DATA);
        return data!=null && data.copyTag().getBooleanOr("fq_thrown",false);
    }
    static void compassOut(Villager v,boolean out) {
        ItemStack held=v.getMainHandItem();
        if (held.getItem()!=Items.COMPASS || !issued(held) || compassOut(v)==out) return;
        var tag=held.get(DataComponents.CUSTOM_DATA).copyTag();
        tag.putBoolean("fq_thrown",out);
        held.set(DataComponents.CUSTOM_DATA,CustomData.of(tag));
    }
    public static boolean guarding(Villager v) {
        var tag = v.getMainHandItem().get(DataComponents.CUSTOM_DATA);
        return tag != null && tag.copyTag().getBooleanOr("fq_guard", false);
    }
    static void guardPose(Villager v, boolean on) {
        ItemStack stack = v.getMainHandItem();
        if (!issued(stack) || stack.getItem() != Items.SHIELD || guarding(v) == on) return;
        var tag = stack.get(DataComponents.CUSTOM_DATA).copyTag();
        tag.putBoolean("fq_guard", on);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }
    // All deadlines use the affected mob's own tickCount. No entity or level reference in values.
    static final class Action {
        int team, ready, aim = -1, disc = -1, counter, protectedUntil, guardId, remount;
        int broken, weakened, blessed, fed, meal, tied, nextCast, nextThrow, flash;
        net.minecraft.world.phys.Vec3 chargeFrom;
        int pullUntil, rust, distractor, distractedUntil;
        int steed=-1, loan=-1, seek=-1, seekEnd;
        boolean hasRidden;
        int backUntil, backFrom, hoeUntil, hoeFoe;
        int strafeTarget=-1, strideUntil, turnAt, direction, standUntil;
        double spacing;
        boolean honey;
        boolean expired(int t) {
            return standUntil<=t && backUntil<=t && rust==0 && weakened<=t && broken<=t && tied==0 && blessed==0 && fed<=t && flash==0 && protectedUntil<=t;
        }
        void cancel(LivingEntity m) {
            if (aim != -1 && m.isUsingItem()) m.stopUsingItem();
            aim = -1;
        }
    }
    private static final Map<LivingEntity, Action> ACTIONS = new WeakHashMap<>();
    static Action find(LivingEntity m) { return ACTIONS.get(m); }
    static Action state(LivingEntity m) {
        var s = find(m);
        int side = side(m);
        if (s != null && s.team != side) { reset(m); s = null; }
        if (s == null) {
            s = new Action();
            s.team = side;
            ACTIONS.put(m, s);
        }
        return s;
    }
    public static void reset(LivingEntity m) { reset(m,false); }
    private static void reset(LivingEntity m,boolean keepOwn) {
        Action old = ACTIONS.remove(m);
        if (old != null) { old.cancel(m); if (old.tied != 0) Skills.untie(m); }
        if (old!=null && old.rust!=0) Blight.cleanRust(m);
        if (m instanceof Mob mob) {
            Cavalry.finish(mob,old,keepOwn);
            if(keepOwn && old!=null && old.steed>=0)state(mob).steed=old.steed;
        }
        if (m instanceof Villager v) { compassOut(v,false); shine(v, false); guardPose(v, false); }
    }
    // Only a survival combatant gets a timed stand-down. A queued team keeps its kit until /fq clear.
    static void standDown(Mob m) {
        reset(m,m instanceof Villager && m.isAlive() && !m.isNoAi() && issued(m.getMainHandItem()) && side(m)==0);
        m.getNavigation().stop();
        m.setTarget(null);
        if (!issued(m.getMainHandItem()) || side(m)!=0) return;
        if (!m.isAlive() || m.isNoAi() || m.isBaby()) { disarm(m);return; }
        state(m).standUntil=m.tickCount+200;
    }
    public static boolean standing(Mob m) {
        if (ACTIONS.isEmpty()) return false;
        var s=find(m);
        return s!=null && s.standUntil>m.tickCount && side(m)==0 && m.isAlive()
                && !m.isBaby() && !m.isNoAi() && !m.isOnFire() && !m.isInWater() && !m.isInLava()
                && !(m instanceof Villager v && Workshop.assigned(v))
                && issued(m.getMainHandItem());
    }
    static void resume(Mob m) {
        var s=find(m);
        if (s!=null) s.standUntil=0;
    }
    public static void disarm(Mob m) {
        if (!issued(m.getMainHandItem())) return;
        var previous=find(m);
        issue(m,null);
        // Returning the temporary kit must not eat the remaining pulses of a
        // ration received during standby, or cancel the cleric's visual cue.
        if (m instanceof Villager && m.isAlive() && side(m)==0 && previous!=null && previous.team==0
                && (previous.fed>m.tickCount || previous.flash>0)) {
            var s=state(m);
            s.fed=previous.fed;
            s.meal=previous.meal;
            s.flash=previous.flash;
        }
    }
    public static void restGoal(Mob m) {
        m.getGoalSelector().addGoal(0,new net.minecraft.world.entity.ai.goal.Goal(){
            { setFlags(EnumSet.of(Flag.MOVE)); }
            public boolean canUse(){ return standing(m) && (m.getTarget()==null || !m.getTarget().isAlive()); }
            public void start(){m.getNavigation().stop();}
        });
    }
    // Switching tools within a job preserves targeting, cooldowns and original drop odds.
    static void swapKit(Mob mob,Item item){
        var held=mob.getMainHandItem();
        if(held.is(item) || !issued(held))return;
        var swap=new ItemStack(item);
        swap.set(DataComponents.CUSTOM_DATA,held.get(DataComponents.CUSTOM_DATA));
        if(held.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE))swap.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE,true);
        mob.setItemSlot(EquipmentSlot.MAINHAND,swap);
    }
    static boolean equip(Villager v,Job job) {
        // Both village defence and arena combat prepare equipment before Workshop.help.
        // Keep the repair prop in the same slot until the swing finishes.
        if(job.smith() && v.getMainHandItem().is(Items.IRON_INGOT) && issued(v.getMainHandItem())
                && Workshop.assigned(v)) return true;
        if(job==Job.FARMER && gearRole(v)==Job.FARMER){
            var s=find(v);
            boolean defending=s!=null && s.hoeUntil>v.tickCount && v.level().getEntity(s.hoeFoe) instanceof LivingEntity a
                    && a.isAlive() && Combat.opposing(v,a) && v.distanceToSqr(a)<=12*12;
            Item kit=defending?Items.IRON_HOE:Items.BREAD;
            swapKit(v,kit);
            if(!defending && s!=null)s.hoeUntil=0;
            return true;
        }
        return issue(v,Barter.gear(v,job));
    }
    static boolean issue(Mob v,Item kitItem) {
        ItemStack held = v.getMainHandItem();
        boolean ours = !held.isEmpty() && issued(held);
        if (kitItem == null && !ours) return false;
        if (ours && held.getItem() == kitItem) {
            if (find(v)==null && !v.isNoAi() && v instanceof Villager villager) { compassOut(villager,false); shine(v,false); guardPose(villager,false); }
            return true;
        }
        reset(v);
        if (ours) {
            float chance = held.get(DataComponents.CUSTOM_DATA).copyTag().getFloatOr(KIT, 0);
            v.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            v.setDropChance(EquipmentSlot.MAINHAND, chance);
            v.getNavigation().stop();
            v.setTarget(null);
            held = ItemStack.EMPTY;
        }
        if (kitItem != null && held.isEmpty()) giveKit(v,kitItem);
        return false; // Let the equipment packet arrive before starting the first draw.
    }
    static void giveKit(Mob v,Item kitItem) {
        if (!v.getMainHandItem().isEmpty() || v.isUsingItem()) return;
        var tag = MARK.copy();
        tag.putFloat(KIT, v.getDropChances().byEquipment(EquipmentSlot.MAINHAND));
        var kit = new ItemStack(kitItem);
        kit.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        v.setItemSlot(EquipmentSlot.MAINHAND, kit);
        v.setDropChance(EquipmentSlot.MAINHAND, 0);
    }

    private static Mob target(Mob a, Job job, List<Mob> enemies) {
        var focus=find(a);
        if(focus!=null && focus.distractedUntil>a.tickCount &&
                a.level().getEntity(focus.distractor) instanceof net.minecraft.world.entity.animal.golem.IronGolem g &&
                Golems.kind(g)==1 && active(g) && side(g)==-side(a) && a.distanceToSqr(g)<36 && a.hasLineOfSight(g))return g;
        if ((a instanceof Villager || a instanceof ZombieVillager) && a.getLastHurtByMob() instanceof Mob attacker
                && a.tickCount-a.getLastHurtByMobTimestamp()<=32 && active(attacker) && !Caravan.evading(attacker)
                && side(a)==-side(attacker) && a.distanceToSqr(attacker)<9 && a.hasLineOfSight(attacker))
            return attacker;
        if(job==Job.FARMER && focus!=null && focus.hoeUntil>a.tickCount
                && a.level().getEntity(focus.hoeFoe) instanceof Mob aggressor && active(aggressor)
                && side(a)==-side(aggressor) && !Caravan.evading(aggressor))return aggressor;
        // The butcher will actually break pursuit for a wounded target. Don't chase beyond the fight.
        if (job == Job.BUTCHER) {
            Mob prey = null;
            double best = 100;
            for (Mob b : enemies) {
                double d = a.distanceToSqr(b);
                if (b.isAlive() && !Caravan.evading(b) && d < best && b.getHealth() <= b.getMaxHealth() * .35 && a.hasLineOfSight(b)) {
                    prey = b;
                    best = d;
                }
            }
            if (prey != null) return prey;
        }
        if (a.getTarget() instanceof Mob current && active(current) && !Caravan.evading(current)
                && side(current) == -side(a) && a.distanceToSqr(current) < 64) return current;
        Mob best = null;
        double min = 128 * 128;
        for (Mob b : enemies) if (b.isAlive() && !Caravan.evading(b) && a.distanceToSqr(b) < min) {
            best = b;
            min = a.distanceToSqr(b);
        }
        return best;
    }
    public static void tick(ServerLevel l) {
        List<Mob> blue = new ArrayList<>(), red = new ArrayList<>();
        List<Snowball> flying = new ArrayList<>();
        Map<LivingEntity,List<Mob>> patrols = null;
        List<Villager> carers = null;
        boolean wounded=false;
        int shift=l.getServer().getTickCount()/4;
        for (Entity e : l.getAllEntities()) {
            if (e instanceof Snowball p && Throws.ours(p)) flying.add(p);
            if (!(e instanceof LivingEntity living) || !living.isAlive() || living instanceof Miner) continue;
            if (!(living instanceof Mob m)) { updateBystander(l,living); continue; }
            int team = side(m);
            if (m instanceof net.minecraft.world.entity.animal.golem.IronGolem g) Workshop.request(l,g);
            if (team == 0) {
                if(m instanceof net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader &&
                        !Caravan.occupied(m) && !standing(m))disarm(m);
                if (m instanceof ZombieVillager z && Blight.patrol(l,z)) continue;
                if (m instanceof Villager v) {
                    if (!Village.busy(v) && Workshop.help(l,v)) continue;
                    LivingEntity opponent = Village.prepare(l,v);
                    if (opponent != null) {
                        if (patrols == null) patrols = new HashMap<>();
                        patrols.computeIfAbsent(opponent,k -> new ArrayList<>()).add(v);
                        continue;
                    }
                    // Spread idle checks over one second. Scan no neighborhoods in a healthy village.
                    if (!v.isNoAi() && !Village.busy(v)) {
                        if (v.getHealth()<v.getMaxHealth()) wounded=true;
                        if ((shift+v.getId())%5==0) {
                            Job job=Job.of(v);
                            if (job==Job.CLERIC || job==Job.FARMER) {
                                if (carers==null) carers=new ArrayList<>();
                                carers.add(v);
                            }
                        }
                    }
                }
                updateBystander(l,m);
                continue;
            }
            if (m instanceof Villager v) {
                Village.leave(v);
                if (!active(v)) Workshop.cancel(v);
            }
            if (m instanceof Villager v && !equip(v, role(v))) {
                if (find(v) != null) reset(v);
                continue;
            }
            if (!active(m)) {
                if (m instanceof ZombieVillager z) Blight.idle(z);
                if (find(m) != null) reset(m);
                continue;
            }
            (team > 0 ? blue : red).add(m);
            var s = find(m);
            if (s != null && s.team != team) { reset(m); continue; }
            if (s != null) Skills.update(l, m, s);
        }
        for (Snowball p : flying) Throws.tick(l,p);
        if (patrols != null) patrols.forEach((target,group)-> Village.respond(l,target,group));
        if (wounded && carers!=null) for(Villager v:carers) Village.tend(l,v);
        for (var ours : List.of(blue, red)) for (Mob a : ours) {
            if (!a.isAlive()) continue;
            var enemies = ours == blue ? red : blue;
            Job job = a instanceof Villager v ? role(v) : Job.NONE;
            if (a instanceof Villager v && Workshop.help(l,v)) continue;
            Mob target = target(a, job, enemies);
            if (a.getTarget() != target) a.setTarget(target);
            if (target == null) {
                if (find(a) != null) find(a).cancel(a);
                if (a instanceof Villager v) { guardPose(v, false); Cavalry.finish(v,find(v),true); }
                if (a instanceof ZombieVillager z) Blight.idle(z);
                a.getNavigation().stop();
            } else if (a instanceof Caravan.Member) {
                // Movement and attacks run in the high-priority native AI goal.
                continue;
            } else if (job == Job.NONE) {
                if (a instanceof ZombieVillager z && Blight.act(l,z,target)) continue;
                if (a.distanceToSqr(target) > 25 && a.getNavigation().isDone()) a.getNavigation().moveTo(target, 1);
            } else {
                Skills.act(l, (Villager)a, job, state(a), target, ours);
            }
        }
    }
    private static void updateBystander(ServerLevel l,LivingEntity e) {
        if (ACTIONS.isEmpty()) return;
        var s = find(e);
        if (s == null) return;
        if (s.team != 0 || s.expired(e.tickCount)) { reset(e); return; }
        Skills.update(l,e,s);
    }
}
