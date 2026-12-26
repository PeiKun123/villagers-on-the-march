package tv.duel.client;

import java.util.*;
import net.minecraft.resources.Identifier;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.geom.*;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;

/** Pieces are baked once and anchored to animated bones. All coordinates here belong to the clothing. */
final class Dress {
    private record Piece(String bone,ModelPart shape) {}
    private final Piece[] pieces;
    private final Identifier atlas;
    private Dress(Piece[] pieces,Identifier atlas){this.pieces=pieces;this.atlas=atlas;}
    private static final class Tailor {
        final Map<String,CubeListBuilder> parts=new LinkedHashMap<>();
        CubeListBuilder part;
        void on(String bone){part=parts.computeIfAbsent(bone,k->CubeListBuilder.create());}
        void box(int pigment,float x,float y,float z,float dx,float dy,float dz){
            part.texOffs(1+64*(pigment%4),1+32*(pigment/4)).addBox(x,y,z,dx,dy,dz);
        }
        void plate(int color,float w,float y,float h,float z,float depth){
            box(color,-w*.5f,y,z,w,h,depth);
        }
        Dress bake(){return bake(GolemTrim.ATLAS);}
        Dress bake(Identifier atlas){
            var mesh=new MeshDefinition();
            parts.forEach((name,builder)->mesh.getRoot().addOrReplaceChild(name,builder,PartPose.ZERO));
            ModelPart baked=LayerDefinition.create(mesh,256,256).bakeRoot();
            return new Dress(parts.keySet().stream().map(k->new Piece(k,baked.getChild(k))).toArray(Piece[]::new),atlas);
        }
    }
    void draw(ModelPart root,PoseStack pose,SubmitNodeCollector nodes,int light,LivingEntityRenderState state){
        int overlay=LivingEntityRenderer.getOverlayCoords(state,0);
        var material=RenderTypes.entityCutoutCull(atlas);
        pose.pushPose();
        root.translateAndRotate(pose);
        for(Piece p:pieces){
            if (!root.hasChild(p.bone))continue;
            ModelPart bone=root.getChild(p.bone);
            if (!bone.visible || bone.skipDraw)continue;
            pose.pushPose();
            bone.translateAndRotate(pose);
            nodes.submitModelPart(p.shape,pose,material,light,overlay,null,-1,state.outlineColor);
            pose.popPose();
        }
        pose.popPose();
    }

    // The lamp is visual only. Actual block light comes from the torches the miner installs.
    static final Dress CAP=helmet(false),LAMP=helmet(true);
    private static Dress helmet(boolean lens){
        var t=new Tailor();
        t.on("head");
        if(lens){
            t.plate(15,2,-10.35f,2,-5.39f,.32f);
            t.plate(3,1,-9.9f,1,-5.43f,.16f);
        }else{
            t.plate(13,8.85f,-10.55f,3.40f,-4.425f,8.85f);
            t.plate(14,7.85f,-11.1f,1.05f,-3.925f,7.85f);
            t.plate(14,1.80f,-11.39f,.32f,-3.50f,7.00f);
            t.plate(24,9.02f,-9.74f,1.24f,-4.51f,9.02f);
            t.plate(14,9.58f,-7.97f,.84f,-5.60f,10.16f);
            t.plate(0,2.92f,-10.81f,2.92f,-5.10f,1.2f);
            for(float x:new float[]{-4.59f,3.51f})t.box(25,x,-9.63f,-.47f,1.08f,1.08f,1.11f);
        }
        return t.bake();
    }

    // One woven outfit, including the folded forearms and both arms during attacks.
    static final Dress[] COATS={null,null,coat(2),coat(3),coat(4)};
    private static Dress coat(int rank){
        var t=new Tailor();
        int base=(rank-1)*32;
        var jacket = new CubeDeformation(.57f);
        var sleeve = new CubeDeformation(.095f);
        t.on("body");
        t.part.texOffs(0,base).addBox(-4,0,-3,8,20,6,jacket);
        // A small leather change purse with a clasp on the outside hip.
        t.part.texOffs(31,base+22).addBox(1.45f,10.6f,-4.19f,3,3,1);
        t.on("arms");
        t.part.texOffs(30,base).addBox(-8,-2,-2,4,8,4,sleeve);
        t.part.texOffs(30,base).mirror(true).addBox(4,-2,-2,4,8,4,sleeve).mirror(false);
        t.part.texOffs(30,base+13).addBox(-4,2,-2,8,4,4,sleeve);
        for(int side:new int[]{-1,1}){
            t.on(side<0?"fq_right":"fq_left");
            t.part.texOffs(30,base).mirror(side>0).addBox(side-2,-2,-2,4,8,4,sleeve)
                    .texOffs(46,base).addBox(side-2,6,-2,4,4,4,new CubeDeformation(.035f));
        }
        var mesh=new MeshDefinition();
        t.parts.forEach((name,builder)->mesh.getRoot().addOrReplaceChild(name,builder,PartPose.ZERO));
        var baked=LayerDefinition.create(mesh,64,128).bakeRoot();
        return new Dress(t.parts.keySet().stream().map(k->new Piece(k,baked.getChild(k))).toArray(Piece[]::new),GolemTrim.ROBES);
    }

    static final Dress[] GOLEMS={null,guard(),runner(),garden(),knight()};
    // Articulated plate on the same skeleton. Keep the visor opaque behind the slit so that
    // looking up, yawing and recoiling cannot reveal a pair of eyes from a different angle.
    private static Dress knight(){
        final int slit=26, mail=0, dark=28, steel=29, plate=30, edge=31;
        var t=new Tailor();
        t.on("head");
        t.plate(dark,8.50f,-12.21f,10.4f,-5.78f,8.59f);
        t.plate(steel,9.14f,-12.58f,8.47f,-5.97f,8.97f);
        t.plate(plate,9.30f,-12.75f,4.9f,-6.46f,9.69f);
        t.plate(plate,7.79f,-13.68f,1.27f,-5.82f,8.72f);
        t.plate(steel,9.36f,-7.97f,5.66f,1.92f,1.73f);
        t.plate(dark,9.53f,-3.99f,1.79f,2.17f,1.72f);
        t.plate(edge,1.30f,-14.23f,.73f,-5.93f,8.91f);
        // Stepped brow, blind ocular and a single raised nasal rib.
        t.plate(steel,9.60f,-9.32f,1.52f,-7.18f,9.46f);
        t.plate(edge,9.66f,-8.33f,.50f,-7.31f,1.29f);
        t.plate(slit,8.47f,-7.88f,1.27f,-6.77f,1.0f);
        t.plate(steel,9.1f,-6.69f,4.45f,-7.21f,10.55f);
        t.plate(plate,7.28f,-6.71f,4.70f,-7.84f,2.05f);
        t.plate(steel,4.53f,-6.74f,5.58f,-8.06f,2.78f);
        t.plate(plate,2.47f,-6.76f,6.11f,-8.29f,3.03f);
        t.plate(edge,.82f,-8.95f,7.97f,-8.38f,1.82f);
        for(int s:new int[]{-1,1}){
            t.box(dark,s*4.68f-.46f,-9.20f,-3.86f,.92f,2.22f,2.22f);
            t.box(edge,s*5.07f-.25f,-8.75f,-3.46f,.5f,1.22f,1.38f);
            t.box(mail,s*1.67f-.27f,-5.83f,-8.14f,.54f,2.78f,.52f);
            t.box(mail,s*2.73f-.26f,-5.84f,-7.94f,.52f,2.14f,.41f);
        }
        t.on("body");
        // An unbroken steel cuirass, folded at the centre. No badge or coloured trim.
        t.plate(dark,18.16f,-2.09f,12.21f,-6.12f,11.22f);
        t.plate(steel,18.66f,-2.48f,10.92f,-6.49f,12.08f);
        t.plate(plate,16.96f,-2.28f,8.12f,-7.03f,12.94f);
        t.plate(plate,14.63f,-1.36f,8.22f,-7.52f,13.86f);
        t.plate(plate,11.49f,.44f,7.66f,-7.82f,14.44f);
        t.plate(plate,7.05f,1.42f,7.49f,-7.99f,14.75f);
        t.plate(edge,1.23f,1.6f,7.52f,-8.19f,.73f);
        // Raised gorget and the folded edges of the breastplate.
        t.plate(dark,11.47f,-2.95f,1.84f,-7.66f,13.98f);
        t.plate(steel,9.65f,-1.58f,1.27f,-7.87f,2.3f);
        t.plate(steel,7.14f,-.34f,1.33f,-8.07f,2.54f);
        t.plate(steel,4.16f,.95f,1.05f,-8.23f,2.65f);
        t.plate(mail,10.18f,9.41f,6.27f,-3.59f,7.20f);
        t.plate(steel,12.40f,9.20f,3.49f,-4.79f,9.61f);
        t.plate(dark,12.63f,11.83f,1.28f,-4.90f,9.78f);
        for(int s:new int[]{-1,1}){
            // The shoulder cap, overlapping lames and long vambrace swing with the punch.
            t.on(s<0?"right_arm":"left_arm");
            float x=s*11;
            t.box(dark,x-2.09f,-2.62f,-3.09f,4.18f,24.55f,6.18f);
            float shoulder=s*11.95f;
            t.box(steel,shoulder-3.07f,-3.47f,-4.83f,6.14f,7.41f,9.66f);
            t.box(plate,shoulder-3.53f,-4.42f,-5.22f,7.06f,5.48f,10.44f);
            t.box(edge,shoulder-2.81f,-5.24f,-4.33f,5.62f,1.12f,8.66f);
            t.box(steel,shoulder-.49f,-3.2f,-5.39f,.98f,.98f,.4f);
            t.box(steel,shoulder-3.64f,.53f,-5.37f,7.28f,1.35f,10.74f);
            t.box(plate,x-2.82f,2.68f,-4.32f,5.64f,2.50f,8.64f);
            t.box(steel,x-2.35f,4.96f,-3.48f,4.70f,5.23f,6.96f);
            t.box(mail,x-2.34f,10.0f,-3.36f,4.68f,2.32f,6.72f);
            t.box(steel,x-2.84f,11.94f,-3.78f,5.68f,9.75f,7.56f);
            t.box(plate,x-2.47f,13.16f,-3.98f,4.94f,8.09f,7.96f);
            t.box(dark,x-2.53f,21.50f,-3.56f,5.06f,6.14f,7.12f);
            t.box(steel,x-2.81f,22.22f,-3.77f,5.62f,4.14f,7.54f);
            // Tassets and greaves follow the legs independently.
            t.on(s<0?"right_leg":"left_leg");
            t.box(dark,-3.59f,-3.08f,-3.08f,6.18f,16.18f,5.16f);
            t.box(steel,-3.89f,-3.32f,-3.72f,6.78f,5.9f,6.44f);
            t.box(plate,-3.62f,-3.48f,-4.28f,6.24f,5.36f,1.03f);
            t.box(steel,-3.8f,4.66f,-3.48f,6.6f,7.26f,5.96f);
            t.box(plate,-3.45f,4.21f,-3.84f,5.9f,6.52f,.82f);
            t.box(dark,-3.84f,11.41f,-3.77f,6.68f,1.78f,6.54f);
        }
        return t.bake();
    }
    private static Dress guard(){
        var t=new Tailor();
        final int edge=0,deep=4,teal=5,diamond=6;
        t.on("head");
        // Two layers of scutes over the crown. The temple guards stop above the cheeks.
        t.part.texOffs(2,122).addBox(-5,-13.05f,-6.45f,10,4,10);
        t.part.texOffs(46,122).addBox(-4,-13.94f,-5.50f,8,1,8);
        t.part.texOffs(84,122).addBox(-4.5f,-9.12f,2.06f,9,3,1);
        for(int side:new int[]{-1,1})
            t.part.texOffs(110,122).addBox(side*4.4f-.5f,-9.18f,-3.26f,1,3,6);
        t.on("body");
        // The lower edge steps in toward the sternum. Leave the waist and vines exposed.
        t.part.texOffs(2,92).addBox(-9.5f,-2.46f,-6.94f,19,8,13);
        t.plate(deep,11.30f,-2.99f,1.12f,-6.99f,13.06f);
        float hem=5.45f;
        t.plate(deep,18.97f,hem,.91f,-6.90f,12.89f);
        t.plate(teal,13.54f,hem+.07f,1.84f,-7.01f,1.35f);
        t.plate(deep,13.46f,hem+1.81f,.63f,-6.97f,1.36f);
        t.plate(teal,7.50f,hem+1.72f,1.36f,-7.03f,1.38f);
        t.plate(deep,7.44f,hem+3.01f,.72f,-7.00f,1.34f);
        // A stepped diamond V around the waist. It moves with the body, never across a knee.
        t.part.texOffs(2,146).addBox(-6,10.05f,-4.04f,12,2,8);
        t.part.texOffs(48,146).addBox(-5.5f,11.83f,-4.13f,11,2,8);
        t.part.texOffs(92,146).addBox(-4,13.76f,-4.18f,8,1,8);
        t.part.texOffs(130,146).addBox(-2.5f,14.65f,-4.21f,5,1,8);
        t.part.texOffs(162,146).addBox(-1.5f,10.08f,-4.87f,3,2,1);
        for(int side:new int[]{-1,1}){
            t.on(side<0?"right_arm":"left_arm");
            float p=side*12.06f;
            t.part.texOffs(70,70).addBox(p-3.5f,-4.28f,-5,7,6,10);
            t.box(diamond,p-2.85f,-5.04f,-4.22f,5.7f,.95f,8.44f);
            t.box(deep,p-3.44f,1.50f,-4.85f,6.88f,1,9.7f);
            t.box(teal,p-3.22f,2.44f,-4.39f,6.44f,1.43f,8.78f);
            t.box(deep,p-3.17f,3.78f,-4.18f,6.34f,.73f,8.36f);
            float x=side*11.06f;
            t.box(edge,x-2.41f,16.81f,-3.42f,4.82f,6.25f,6.84f);
            t.part.texOffs(170,70).addBox(x-2.50f,17.41f,-3.5f,5,5,7);

            // Short boots sit on the leg bones; the shin and its vine stay visible.
            t.on(side<0?"right_leg":"left_leg");
            t.box(edge,-3.84f,7.28f,-3.38f,6.68f,.94f,5.76f);
            t.part.texOffs(110,70).addBox(-4,7.84f,-3.5f,7,4,6);
            t.part.texOffs(140,70).addBox(-4.02f,9.05f,-4.73f,7,3,2);
            t.box(edge,-4.06f,11.80f,-4.79f,7.12f,1.24f,7.36f);
        }
        return t.bake(GolemTrim.DIAMOND);
    }
    // Indigo cap, folded feathers and winged boots. The feet and cap move independently.
    private static Dress runner(){
        var t=new Tailor();
        t.on("head");
        t.plate(8,8.65f,-12.35f,2.6f,-5.9f,8.8f);
        t.plate(9,9,-12.76f,2.23f,-5.99f,8.95f);
        t.plate(10,7.12f,-13.25f,.82f,-5,7.13f);
        t.plate(14,8.83f,-10.72f,.76f,-6,.49f);
        t.plate(14,2.34f,-12,2.29f,-6.24f,.47f);
        t.plate(11,1.33f,-11.57f,1.37f,-6.54f,.55f);
        for(int side:new int[]{-1,1}){
            t.on("head");
            t.box(8,side*4.3f-.55f,-10.85f,-3.1f,1.1f,3.4f,5.34f);
            t.box(14,side*4.8f-.64f,-10.92f,-3.27f,1.28f,2.9f,3.26f);
            for(int i=0;i<4;i++){
                t.box(i==0?11:3,side*(5.06f+i*.65f)-.61f,-11.95f-i*1.2f,-1.45f+i*1.25f,1.22f,2.86f,3.1f);
                t.box(11,side*(5.2f+i*.65f)-.6f,-10.06f-i*1.2f,-1.32f+i*1.25f,1.2f,1.12f,2.5f);
            }
            t.on(side<0?"right_leg":"left_leg");
            t.box(8,-3.88f,6.1f,-3.44f,6.76f,6.88f,5.93f);
            t.box(9,-4,7.2f,-3.61f,7,4.46f,6.32f);
            t.box(10,-3.96f,9.65f,-4.39f,6.95f,2.45f,1.35f);
            t.box(8,-4.14f,11.98f,-4.55f,7.28f,1.09f,7.42f);
            t.box(14,-4,6,-3.52f,7,1.19f,6.2f);
            t.box(15,-1.44f,7.2f,-3.9f,1.88f,1.89f,.56f);
            for(int i=0;i<3;i++)t.box(i==0?11:3,-1.12f+side*(3.65f+.41f*i),7.35f-i*1.1f,-.58f+1.5f*i,1.24f,2.4f,3.04f);
            t.on(side<0?"right_arm":"left_arm");
            t.box(8,side*11-2.25f,18.4f,-3.21f,4.5f,3.2f,6.42f);
            t.box(10,side*11-2.34f,19,-3.32f,4.68f,1.18f,6.64f);
        }
        t.on("body");
        for(int i=0;i<8;i++)t.box(9,-8.75f+2*i,-1.97f+i*1.06f,-6.39f,3.1f,3.2f,.63f);
        t.plate(14,3.15f,1.4f,3.05f,-6.72f,.55f);
        t.plate(11,1.6f,2.1f,1.56f,-6.95f,.43f);
        return t.bake();
    }
    private static void poppy(Tailor t,float x,float y,float z,float scale){
        float a=scale;
        t.box(16,x-.32f*a,y,z,.64f*a,3.62f*a,.75f*a);
        t.box(17,x+.15f*a,y+1.6f*a,z,1.53f*a,.81f*a,.75f*a);
        t.box(19,x-1.65f*a,y-.82f*a,z-.51f*a,3.3f*a,1.91f*a,1.15f*a);
        t.box(18,x-.94f*a,y-1.42f*a,z-.61f*a,1.88f*a,2.99f*a,1.08f*a);
        t.box(19,x-.74f*a,y-1.54f*a,z-.64f*a,1.43f*a,.69f*a,1.12f*a);
        t.box(27,x-.56f*a,y-.45f*a,z-.93f*a,1.12f*a,1.12f*a,.51f*a);
    }
    private static Dress garden(){
        var t=new Tailor();
        t.on("head");
        poppy(t,3.21f,-11.5f,-5.92f,.96f);
        t.on("body");
        poppy(t,-6,1,-6.65f,1.33f);
        poppy(t,-3.45f,4.46f,-6.52f,.93f);
        poppy(t,6.26f,-.34f,-6.6f,.84f);
        t.on("left_arm");poppy(t,11.15f,1,-3.47f,1.03f);
        t.on("right_arm");poppy(t,-11.32f,12.3f,-3.57f,.83f);
        t.on("right_leg");poppy(t,-.88f,5,-3.36f,.95f);
        return t.bake();
    }
}
