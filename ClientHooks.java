package tv.duel.hooks;

import net.minecraft.client.model.geom.*;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.model.npc.VillagerModel;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.world.entity.npc.villager.Villager;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
import tv.duel.client.CombatView;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.client.model.animal.golem.IronGolemModel;
import net.minecraft.client.renderer.entity.state.IronGolemRenderState;
import tv.duel.client.GolemTrim;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;

@Mixin(net.minecraft.client.gui.screens.inventory.MerchantScreen.class)
abstract class TradePanel {
 @Inject(method="extractProgressBar",at=@At("HEAD"),cancellable=true)
 private void fq$noFifthLevel(CallbackInfo ci){
  var menu=((net.minecraft.client.gui.screens.inventory.MerchantScreen)(Object)this).getMenu();
  if(menu.getTraderLevel()==tv.duel.Barter.MAX_RANK && tv.duel.Barter.complete(menu.getOffers()))ci.cancel();
 }
}

@Mixin(IronGolemRenderer.class)
abstract class TrimRenderer extends MobRenderer<IronGolem,IronGolemRenderState,IronGolemModel> {
 private TrimRenderer(EntityRendererProvider.Context ctx,IronGolemModel model,float shadow){super(ctx,model,shadow);}
 @Inject(method="<init>",at=@At("TAIL"))
 private void fq$trim(EntityRendererProvider.Context ctx,CallbackInfo ci){addLayer(new GolemTrim(this));}
 @Inject(method="createRenderState()Lnet/minecraft/client/renderer/entity/state/IronGolemRenderState;",at=@At("HEAD"),cancellable=true)
 private void fq$state(CallbackInfoReturnable<IronGolemRenderState> ci){ci.setReturnValue(new GolemTrim.View());}
 @Inject(method="extractRenderState(Lnet/minecraft/world/entity/animal/golem/IronGolem;Lnet/minecraft/client/renderer/entity/state/IronGolemRenderState;F)V",at=@At("TAIL"))
 private void fq$extract(IronGolem g,IronGolemRenderState s,float tick,CallbackInfo ci){
  if(s instanceof GolemTrim.View view)view.kind=tv.duel.Golems.kind(g);
 }
}

// 26.4 still uses this base class for the vanilla villager renderer.
@SuppressWarnings("deprecation")
@Mixin(VillagerRenderer.class)
abstract class Outfit extends AgeableMobRenderer<Villager,VillagerRenderState,VillagerModel> {
    private Outfit(EntityRendererProvider.Context ctx, VillagerModel a, VillagerModel b, float shadow) {
        super(ctx,a,b,shadow);
    }
    @Unique private CombatView.Gear fq$gear;
    @Inject(method="<init>",at=@At("TAIL"))
    private void fq$init(EntityRendererProvider.Context ctx, CallbackInfo ci) {
        fq$gear = new CombatView.Gear(this,ctx);
        addLayer(fq$gear);
    }
    @Inject(method="createRenderState()Lnet/minecraft/client/renderer/entity/state/VillagerRenderState;",at=@At("HEAD"),cancellable=true)
    private void fq$state(CallbackInfoReturnable<VillagerRenderState> cir) {
        cir.setReturnValue(new CombatView());
    }
    @Inject(method="extractRenderState(Lnet/minecraft/world/entity/npc/villager/Villager;Lnet/minecraft/client/renderer/entity/state/VillagerRenderState;F)V",at=@At("TAIL"))
    private void fq$prepare(Villager v,VillagerRenderState state,float tick,CallbackInfo ci) {
        if (state instanceof CombatView view) fq$gear.prepare(v,view,tick,itemModelResolver);
    }
}

@Mixin(WanderingTraderRenderer.class)
abstract class TravelingOutfit extends MobRenderer<WanderingTrader,VillagerRenderState,VillagerModel> {
    private TravelingOutfit(EntityRendererProvider.Context ctx,VillagerModel model,float size){super(ctx,model,size);}
    @Unique private CombatView.Gear fq$caravanGear;
    @Inject(method="<init>",at=@At("TAIL"))
    private void fq$init(EntityRendererProvider.Context ctx,CallbackInfo ci){
        fq$caravanGear=new CombatView.Gear(this,ctx);addLayer(fq$caravanGear);
    }
    @Inject(method="createRenderState()Lnet/minecraft/client/renderer/entity/state/VillagerRenderState;",at=@At("HEAD"),cancellable=true)
    private void fq$state(CallbackInfoReturnable<VillagerRenderState> ci){ci.setReturnValue(new CombatView());}
    @Inject(method="extractRenderState(Lnet/minecraft/world/entity/npc/wanderingtrader/WanderingTrader;Lnet/minecraft/client/renderer/entity/state/VillagerRenderState;F)V",at=@At("TAIL"))
    private void fq$prepare(WanderingTrader t,VillagerRenderState s,float tick,CallbackInfo ci){
        if(s instanceof CombatView view)fq$caravanGear.merchant(t,view,tick,itemModelResolver);
    }
}

@Mixin(VillagerModel.class)
abstract class Sleeves {
    @Inject(method="createBodyModel",at=@At("RETURN"))
    private static void fq$mesh(CallbackInfoReturnable<MeshDefinition> cir) {
        PartDefinition root = cir.getReturnValue().getRoot();
        for (int side : new int[]{-1,1}) {
            float x = side < 0 ? -3 : -1;
            root.addOrReplaceChild(side < 0 ? "fq_right" : "fq_left",
                CubeListBuilder.create().mirror(side>0)
                .texOffs(44,22).addBox(x,-2,-2,4,8,4)
                .texOffs(40,38).addBox(x,6,-2,4,4,4),
                PartPose.offset(5*side,2,0));
        }
    }
    @Inject(method="setupAnim(Lnet/minecraft/client/renderer/entity/state/VillagerRenderState;)V",at=@At("TAIL"))
    private void fq$pose(VillagerRenderState state,CallbackInfo ci) {
        ModelPart root = ((VillagerModel)(Object)this).root();
        if (!root.hasChild("fq_left")) return;
        CombatView view = state instanceof CombatView v && v.armed ? v : null;
        ModelPart left = root.getChild("fq_left"), right = root.getChild("fq_right");
        root.getChild("arms").visible = view == null;
        left.visible = right.visible = view != null;
        if (view != null) {
            left.loadPose(view.left);
            right.loadPose(view.right);
        }
    }
}
