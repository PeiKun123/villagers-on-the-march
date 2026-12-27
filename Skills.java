package tv.duel;

import java.util.List;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.SwingAnimation;
import static tv.duel.Teams.*;
import static tv.duel.Signals.*;

final class Skills {
    private static final AttributeModifier WOOL = new AttributeModifier(
            Identifier.fromNamespaceAndPath("fangkuai_duel","wool"),
            -.68,AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
    static void tie(LivingEntity b) { tie(b,false); }
    static void tie(LivingEntity b,boolean honey) {
        var speed = b.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null && !speed.hasModifier(WOOL.id())) speed.addTransientModifier(WOOL);
        var s=state(b);
        s.tied = b.tickCount+44;
        s.honey=honey;
    }
    static void untie(LivingEntity m) {
        var speed = m.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(WOOL.id());
    }
    static void swing(Villager v) { v.swing(InteractionHand.MAIN_HAND,SwingAnimation.DEFAULT); }
    static void update(ServerLevel l, LivingEntity m, Action s) {
        int now = m.tickCount;
        if (s.rust!=0 && s.rust<=now) { Blight.cleanRust(m); s.rust=0; }
        if (s.disc>=0 && m instanceof Villager v && l.getEntity(s.disc)==null) {
            s.disc=-1;
            compassOut(v,false);
        }
        if (s.blessed > 0 && s.blessed <= now) {
            if (m instanceof Mob mob) shine(mob,false);
            s.blessed = 0;
        }
        if (s.tied > 0) {
            if (s.tied <= now) { untie(m); s.tied = 0; }
            else if (now % 8 < 4) crumbs(l,s.honey?Items.HONEY_BLOCK:Items.WOOL.white(),m.position().add(0,.2,0));
        }
        if (s.fed > now && s.meal <= now) {
            s.meal = now + 20;
            if (m.getHealth() < m.getMaxHealth()) {
                m.heal(1);
                burst(l,ParticleTypes.COMPOSTER,center(m),5);
            }
        }
        if (s.flash > 0 && s.flash <= now) { plus(l,m); s.flash = 0; }
        if (s.blessed > now && now % 16 < 4) burst(l,ParticleTypes.ENCHANTED_HIT,center(m),4);
    }
    // Select by need. A combatant already receiving bread does not absorb another ration.
    private static Mob patient(Villager v, List<Mob> allies, boolean bread) {
        Mob best = null;
        float need = 1;
        for (Mob ally : allies) {
            if (v == ally || !ally.isAlive() || v.distanceToSqr(ally) > 8*8
                    || !bread && ally instanceof IronGolem) continue;
            var a = find(ally);
            if (bread && a != null && a.fed > ally.tickCount) continue;
            float fraction = ally.getHealth()/ally.getMaxHealth();
            if (fraction < need && v.hasLineOfSight(ally)) { best = ally; need = fraction; }
        }
        return best;
    }
    private static Mob champion(Villager v, List<Mob> allies) {
        Mob best = null;
        double score = Double.MAX_VALUE;
        for (Mob ally : allies) {
            if (ally == v || !ally.isAlive() || v.distanceToSqr(ally)>64) continue;
            var a = find(ally);
            if (a != null && a.blessed > ally.tickCount) continue;
            Job job = ally instanceof Villager f ? role(f) : Job.NONE;
            double rank = switch (job) {
                case WEAPONSMITH,FLETCHER,TOOLSMITH,BUTCHER -> 0;
                case CLERIC,LIBRARIAN,CARTOGRAPHER,FARMER -> 200;
                default -> 100;
            };
            rank += v.distanceToSqr(ally);
            if (rank < score && v.hasLineOfSight(ally)) { score = rank; best = ally; }
        }
        return best;
    }
    static void aid(ServerLevel l, Villager v, Job job, Action s, Mob b) {
        v.getNavigation().stop();
        v.getLookControl().setLookAt(b,50,40);
        swing(v);
        s.ready = v.tickCount+12;
        if (job == Job.CLERIC) {
            // A healing cast takes priority over the weaker offensive bolt. Retaliation remains immediate.
            s.ready = v.tickCount+32;
            b.heal(b instanceof IronGolem g && Workshop.fighting(g)?2:4);
            ray(l,v,b,LEAF,GOLD);
            state(b).flash = b.tickCount+6;
            v.playSound(SoundEvents.AMETHYST_BLOCK_CHIME,.85f,1.15f);
            b.playSound(SoundEvents.NOTE_BLOCK_BELL,.46f,1.5f);
            s.nextCast = v.tickCount+40;
        } else if (job == Job.FARMER) {
            Throws.launch(l,v,b,Items.BREAD);
            s.nextCast = v.tickCount+36;
        } else if (job == Job.LIBRARIAN) {
            state(b).blessed = b.tickCount+100;
            shine(b,true);
            ray(l,v,b,BLUE,0xC676FF);
            burst(l,ParticleTypes.ENCHANT,center(b),16);
            v.playSound(SoundEvents.ENCHANTMENT_TABLE_USE,.72f,1f);
            s.nextCast = v.tickCount+60;
        }
    }
    private static void shoot(ServerLevel l, Villager v, LivingEntity b, Action s) {
        if (s.aim == -1 || !v.isUsingItem()) {
            v.startUsingItem(InteractionHand.MAIN_HAND);
            s.aim = b.getId();
            return;
        }
        if (v.getTicksUsingItem()<20) return;
        s.cancel(v);
        s.ready = v.tickCount+12;
        Arrow arrow = new Arrow(l,v,new ItemStack(Items.ARROW),null);
        if (side(v)==0) Throws.markArrow(arrow,b);
        double dx = b.getX()-v.getX(), dz = b.getZ()-v.getZ();
        arrow.shoot(dx,b.getY(.48)-arrow.getY()+.010*(dx*dx+dz*dz),dz,1.65f,.75f);
        if (l.addFreshEntity(arrow)) v.playSound(SoundEvents.ARROW_SHOOT,.65f,1f);
    }
    static void defend(Villager v,LivingEntity attacker){
        if(role(v)!=Job.FARMER)return;
        if(gearRole(v)!=Job.FARMER)equip(v,Job.FARMER);
        if(gearRole(v)!=Job.FARMER)return;
        var s=state(v);
        if(s.hoeUntil<=v.tickCount)s.ready=v.tickCount;
        s.hoeFoe=attacker.getId();
        s.hoeUntil=v.tickCount+100;
        v.getNavigation().stop();
        equip(v,Job.FARMER);
    }
    static void act(ServerLevel l, Villager v, Job job, Action s, LivingEntity b, List<Mob> ours) {
        int now = v.tickCount;
        s.strideUntil=0;
        if (job == Job.NITWIT) { Barter.fight(l,v,b,s); return; }
        if (job == Job.FARMER && v.getMainHandItem().is(Items.IRON_HOE)) {
            v.getLookControl().setLookAt(b,55,45);
            if(Footwork.closeQuarters(v,b,s,2))return;
            if(v.distanceToSqr(b)>4 || !v.hasLineOfSight(b)){
                v.getNavigation().moveTo(b,.89);
                return;
            }
            v.getNavigation().stop();
            if(now>=s.ready){
                s.ready=now+24;
                swing(v);
                if(b.hurtServer(l,v.damageSources().mobAttack(v),4f))
                    v.playSound(SoundEvents.PLAYER_ATTACK_STRONG,.56f,.94f);
            }
            return;
        }
        if (job == Job.ARMORER) Combat.shield(v,s,b,ours);
        if (job == Job.LEATHERWORKER && Cavalry.ride(l,v,s,b)) return;
        if (s.nextCast<=now) {
            Mob chosen = switch (job) {
                case CLERIC,FARMER -> patient(v,ours,job==Job.FARMER);
                case LIBRARIAN -> champion(v,ours);
                default -> null;
            };
            if (chosen != null) { aid(l,v,job,s,chosen); return; }
        }
        double d = Cavalry.mounted(v) ? v.getVehicle().distanceToSqr(b) : v.distanceToSqr(b);
        v.getLookControl().setLookAt(b,40,36);
        if (job == Job.FISHERMAN && now < s.ready && now < s.nextThrow) {
            // Let the hook bring the opponent in before closing for melee.
            v.getNavigation().stop();
            return;
        }
        if (job == Job.CLERIC && now < s.nextCast && now < s.ready) {
            // Stay near the patient, but keep moving if an enemy is in casting range.
            v.getNavigation().stop();
            if(d<=49 && v.hasLineOfSight(b))Footwork.plan(v,b,s,4.6);
            return;
        }
        double range = Cavalry.mounted(v) ? Cavalry.REACH : job.range;
        // Close the gap after a successful cast. Avoid a caster waiting at the edge forever.
        if ((job == Job.SHEPHERD || job == Job.FISHERMAN) && s.nextThrow>now) range=2;
        if (d>range*range || !v.hasLineOfSight(b)) {
            s.cancel(v);
            v.getNavigation().moveTo(b,job==Job.BUTCHER && b.getHealth()<=b.getMaxHealth()*.35 ? 1.08 : .82);
            return;
        }
        v.getNavigation().stop();
        double spacing=switch(job){
            case FLETCHER -> 9;
            case CARTOGRAPHER -> 7.6;
            case MASON -> 6.8;
            case FARMER,LIBRARIAN -> 5.6;
            case CLERIC -> 4.8;
            default -> 0;
        };
        if(spacing>0)Footwork.plan(v,b,s,spacing);
        if (job==Job.FLETCHER && s.aim!=b.getId()) s.cancel(v);
        if (now<s.ready || job==Job.CARTOGRAPHER && s.disc>=0) return;
        if (job==Job.FLETCHER) { shoot(l,v,b,s); return; }
        if (job==Job.LEATHERWORKER) { Cavalry.thrust(l,v,s,b); return; }
        swing(v);
        s.ready = now+20;
        switch (job) {
            case CLERIC -> {
                ray(l,v,b,VIOLET,0xF3CEFF);
                b.hurtServer(l,v.damageSources().indirectMagic(v,v),2.5f);
                v.playSound(SoundEvents.AMETHYST_BLOCK_CHIME,.42f,.68f);
                s.ready = now+28;
                return;
            }
            case MASON -> { Throws.launch(l,v,b,Items.BRICK); s.ready = now+32; return; }
            case FARMER -> { Throws.launch(l,v,b,Items.POTATO); s.ready = now+28; return; }
            case LIBRARIAN -> { Throws.launch(l,v,b,Items.INK_SAC); s.ready = now+32; return; }
            case CARTOGRAPHER -> {
                Throws.launch(l,v,b,Items.COMPASS);
                s.ready=now+44;
                return;
            }
            case FISHERMAN, SHEPHERD -> {
                if (d>4) {
                    Throws.launch(l,v,b,job==Job.FISHERMAN?Items.TRIPWIRE_HOOK:Items.WOOL.white());
                    s.nextThrow = now+48;
                    s.ready = now + (job == Job.FISHERMAN ? 16 : 12);
                    return;
                }
            }
            default -> {}
        }
        boolean finish = job==Job.BUTCHER && b.getHealth() <= b.getMaxHealth()*.35;
        float power = switch (job) {
            case WEAPONSMITH -> 6;
            case UNEMPLOYED -> 2;
            case BUTCHER -> finish ? 7 : 5;
            case TOOLSMITH -> 4;
            case ARMORER,FISHERMAN -> 3.5f;
            default -> 3.5f;
        };
        if (job == Job.WEAPONSMITH || job == Job.TOOLSMITH || job==Job.UNEMPLOYED) s.ready = now+28;
        if (!b.hurtServer(l,v.damageSources().mobAttack(v),power)) return;
        if (job == Job.ARMORER) {
            Combat.shove(v,b,.55,.13);
            v.playSound(SoundEvents.SHIELD_BLOCK,.54f,.88f);
        } else if (job == Job.TOOLSMITH) {
            state(b).broken = b.tickCount+60;
            burst(l,ParticleTypes.SCRAPE,center(b),10);
            v.playSound(SoundEvents.GRINDSTONE_USE,.39f,1.42f);
        } else if (finish) {
            burst(l,ParticleTypes.CRIT,center(b),14);
            v.playSound(SoundEvents.PLAYER_ATTACK_CRIT,.68f,.86f);
        } else if (job == Job.SHEPHERD) v.playSound(SoundEvents.SHEEP_SHEAR,.6f,1f);
        else v.playSound(SoundEvents.PLAYER_ATTACK_STRONG,.5f,1f);
    }
}
