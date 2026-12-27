package tv.duel.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.HumanoidModel.ArmPose;
import net.minecraft.client.model.geom.*;
import net.minecraft.client.model.npc.VillagerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.entity.layers.*;
import net.minecraft.client.renderer.entity.state.*;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.npc.villager.Villager;
import tv.duel.Teams;
import tv.duel.Job;

/** Keep the vanilla head, profession and outfit layers. Only marked equipment opens the arms. */
public final class CombatView extends VillagerRenderState {
    public boolean armed,emptyHand,merchant,miner;
    public int grade;
    public PartPose right, left;
    private static final class Hands extends HumanoidRenderState {
        boolean spear,repair;
        float pitch;
    }
    private Hands hands;

    public static final class Gear extends RenderLayer<VillagerRenderState,VillagerModel> {
        private final HumanoidModel<HumanoidRenderState> rig;
        private final ItemInHandLayer<HumanoidRenderState,HumanoidModel<HumanoidRenderState>> gear;
        public Gear(RenderLayerParent<VillagerRenderState,VillagerModel> parent, EntityRendererProvider.Context ctx) {
            super(parent);
            rig = new HumanoidModel<>(ctx.bakeLayer(ModelLayers.ZOMBIE)) {
                @Override public void translateToHand(HumanoidRenderState h, HumanoidArm arm, PoseStack pose) {
                    super.translateToHand(h,arm,pose);
                    if (!(h instanceof Hands hands) || arm!=hands.mainArm) return;
                    if (hands.repair) {
                        // Cup the ingot in the palm. The default flat-item transform leaves
                        // its edge facing a side observer and its base clear of the glove.
                        int side=arm==HumanoidArm.RIGHT?-1:1;
                        pose.translate(side*.085f,.69f,-.145f);
                        pose.rotateDegrees(com.mojang.math.Axis.ZP,-side*55f);
                        pose.translate(-side*.0625f,-.5625f,.3125f);
                        return;
                    }
                    if (!hands.spear) return;
                    // Pivot the lance at the hand. The rider lowers the tip without dropping the arm.
                    pose.translate(0,.625f,-.125f);
                    pose.rotateDegrees(com.mojang.math.Axis.XP,hands.pitch-(float)Math.toDegrees(getArm(arm).xRot));
                    pose.translate(0,-.625f,.125f);
                }
            };
            gear = new ItemInHandLayer<>(() -> rig);
        }
        public void merchant(net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader t, CombatView out,float tick,ItemModelResolver items){
            out.merchant=true;
            out.armed=tv.duel.Caravan.hammerVisible(t);
            if(!out.armed)return;
            out.heldItem.clear();
            if(out.hands==null)out.hands=new Hands();
            Hands h=out.hands;
            HumanoidMobRenderer.extractHumanoidRenderState(t,h,tick,items);
            h.rightArmPose=ArmPose.ITEM;
            h.leftArmPose=ArmPose.EMPTY;
            rig.setupAnim(h);
            float windup=t.onGround()?0f:(float)Math.clamp(1.12+t.getDeltaMovement().y*2,0,1);
            float swing=(float)Math.sin(Math.PI*t.getSwingAnimation(tick));
            rig.rightArm.xRot=-.68f-windup*1.86f-swing*.80f;
            rig.rightArm.yRot=-.22f+.45f*swing;
            rig.leftArm.xRot=-.32f-windup*.84f;
            out.right=rig.rightArm.storePose();out.left=rig.leftArm.storePose();
        }
        public void prepare(Villager v, CombatView out, float tick, ItemModelResolver items) {
            out.grade = !v.isBaby() && Job.of(v)==Job.NITWIT ? tv.duel.Barter.rank(v) : 0;
            // The server visitor uses the normal villager protocol. Identify only its issued iron pick.
            boolean miner=v.getMainHandItem().is(net.minecraft.world.item.Items.IRON_PICKAXE) && Teams.issued(v.getMainHandItem());
            out.miner=miner;
            Job role = miner?Job.TOOLSMITH:Teams.gearRole(v);
            out.armed = role != Job.NONE && !out.isBaby;
            if (!out.armed) return;
            out.heldItem.clear();
            out.emptyHand = role==Job.CARTOGRAPHER && Teams.compassOut(v);
            if (out.hands == null) out.hands = new Hands();
            Hands h = out.hands;
            h.spear = role==Job.LEATHERWORKER;
            h.repair = role.smith() && v.getMainHandItem().is(net.minecraft.world.item.Items.IRON_INGOT);
            HumanoidMobRenderer.extractHumanoidRenderState(v, h, tick, items);
            h.xRot = out.xRot;
            h.yRot = out.yRot;
            h.bodyRot = out.bodyRot;
            h.ageInTicks = out.ageInTicks;
            h.walkAnimationPos = out.walkAnimationPos;
            h.walkAnimationSpeed = out.walkAnimationSpeed;
            h.outlineColor = out.outlineColor;
            boolean bow = role == Job.FLETCHER && v.isUsingItem();
            boolean shield = role == Job.ARMORER && Teams.guarding(v);
            ArmPose pose = bow ? ArmPose.BOW_AND_ARROW : shield ? ArmPose.BLOCK :
                    h.spear ? ArmPose.SPEAR : ArmPose.ITEM;
            h.rightArmPose = h.mainArm == HumanoidArm.RIGHT ? pose : ArmPose.EMPTY;
            h.leftArmPose = h.mainArm == HumanoidArm.LEFT ? pose : ArmPose.EMPTY;
            rig.setupAnim(h);
            if (bow) {
                // Wind up over the first few ticks, then pull the string hand back.
                float t = Math.min(1f, v.getTicksUsingItem(tick)/5f);
                float raised = t*t*(3-2*t);
                for (ModelPart arm : new ModelPart[]{rig.rightArm, rig.leftArm}) {
                    arm.xRot = -.42f + raised*(arm.xRot+.42f);
                    arm.yRot *= raised;
                }
                ModelPart pull = h.mainArm == HumanoidArm.RIGHT ? rig.leftArm : rig.rightArm;
                float draw = Math.min(1f, v.getTicksUsingItem(tick)/20f);
                // Rotate at the shoulder so the sleeve stays joined to the tunic.
                pull.yRot += (h.mainArm == HumanoidArm.RIGHT ? 1 : -1)*.38f*draw;
                pull.xRot -= .08f*draw;
            }
            if (!bow && !shield) {
                ModelPart hand = h.mainArm == HumanoidArm.RIGHT ? rig.rightArm : rig.leftArm;
                float use = (float)Math.sin(Math.PI*v.getSwingAnimation(tick));
                if(h.repair){
                    // Present the ingot in front of the tunic and press it toward the damaged iron.
                    hand.xRot=-.84f-.52f*use;
                    hand.yRot=(h.mainArm==HumanoidArm.RIGHT?-1:1)*(.08f+.15f*use);
                    hand.zRot=0;
                }else if(miner){
                    hand.xRot=-.38f-1.73f*use;
                    hand.yRot=.18f-.28f*use;
                    (h.mainArm==HumanoidArm.RIGHT?rig.leftArm:rig.rightArm).xRot=-.94f;
                }else switch (role) {
                    case LEATHERWORKER -> {
                        boolean mounted=v.getVehicle() instanceof net.minecraft.world.entity.animal.equine.Horse;
                        h.pitch=mounted?-7+23*use:-26+27*use;
                        hand.xRot = (mounted?-.90f:-.80f) - .54f*use;
                        hand.yRot = hand.zRot = 0;
                    }
                    case NITWIT -> {
                        if(out.grade==2 || out.grade==4) {
                            hand.xRot=-.86f-use*1.54f;
                            hand.yRot*=.24f;
                        } else hand.xRot-=.30f;
                    }
                    case CLERIC, LIBRARIAN -> {
                        // Hold the focus away from the robe even between casts.
                        hand.xRot = -.86f - use*.95f;
                        hand.yRot *= .25f;
                    }
                    case FISHERMAN, FARMER, MASON, SHEPHERD -> hand.xRot -= .28f;
                    default -> {}
                }
            }
            out.right = rig.rightArm.storePose();
            out.left = rig.leftArm.storePose();
        }
        @Override public void submit(PoseStack stack, SubmitNodeCollector nodes, int light,
                                     VillagerRenderState state,float yaw,float pitch) {
            if (!(state instanceof CombatView v) || state.isInvisible && !v.merchant) return;
            if (v.grade>1 || v.miner) {
                var model=getParentModel();
                model.setupAnim(state);
                if(v.miner){
                    Dress.CAP.draw(model.root(),stack,nodes,light,state);
                    Dress.LAMP.draw(model.root(),stack,nodes,0xf000f0,state);
                }else Dress.COATS[v.grade].draw(model.root(),stack,nodes,light,state);
            }
            if (!v.armed || v.emptyHand) return;
            rig.rightArm.loadPose(v.right);
            rig.leftArm.loadPose(v.left);
            gear.submit(stack,nodes,light,v.hands,yaw,pitch);
        }
    }
}
