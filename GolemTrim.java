package tv.duel.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.animal.golem.IronGolemModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.IronGolemRenderState;
import net.minecraft.resources.Identifier;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureProvider2d;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.server.packs.resources.ResourceManager;
import java.io.IOException;

/** Extra parts follow the original skeleton and use an independent material atlas. */
public final class GolemTrim extends RenderLayer<IronGolemRenderState,IronGolemModel> {
    public static final class View extends IronGolemRenderState { public int kind; }
    static final Identifier ATLAS=Identifier.fromNamespaceAndPath("fangkuai_duel","textures/entity/workshop.png");
    static final Identifier DIAMOND=Identifier.fromNamespaceAndPath("fangkuai_duel","textures/entity/diamond_guard.png");
    static final Identifier ROBES=Identifier.fromNamespaceAndPath("fangkuai_duel","textures/entity/market.png");
    // Loader alone doesn't mount mod assets. Prefer overrides from packs, otherwise use our JAR.
    private static final TextureProvider2d overlay=new TextureProvider2d() {
        @Override public TextureContents prepareState(ResourceManager packs, Identifier id) throws IOException {
            if (packs.getResource(id).isPresent()) return super.prepareState(packs,id);
            try (var file=GolemTrim.class.getResourceAsStream("/assets/"+id.getNamespace()+"/"+id.getPath())) {
                if (file==null) throw new IOException("Missing badge "+id);
                return new TextureContents(NativeImage.read(file),null);
            }
        }
    };
    public GolemTrim(RenderLayerParent<IronGolemRenderState,IronGolemModel> renderer){
        super(renderer);
        var textures=Minecraft.getInstance().getTextureManager();
        textures.registerProvider(ATLAS,overlay);
        textures.registerProvider(ROBES,overlay);
        textures.registerProvider(DIAMOND,overlay);
    }
    @Override public void submit(PoseStack pose,SubmitNodeCollector nodes,int light,IronGolemRenderState state,float yaw,float pitch) {
        if (state.isInvisible || !(state instanceof View v) || v.kind<=0 || v.kind>4) return;
        var model=getParentModel();
        model.setupAnim(state);
        Dress.GOLEMS[v.kind].draw(model.root(),pose,nodes,light,state);
    }
}
