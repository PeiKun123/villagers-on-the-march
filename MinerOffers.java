package tv.duel;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.*;
import net.minecraft.world.item.enchantment.*;
import net.minecraft.world.item.trading.*;
import static net.minecraft.world.item.Items.*;

/** A pack is rolled on meeting, never on opening the trading screen. No restocks. */
final class MinerOffers {
    private MinerOffers(){}
    private record Deal(Item pay,int price,Item goods,int amount,int stock){
        void add(MerchantOffers out){
            out.add(new MerchantOffer(new ItemCost(pay,price),new ItemStack(goods,amount),stock,0,0f));
        }
    }
    private static final Deal[] CAMP={
        new Deal(COAL,1,TORCH,8,12), new Deal(RAW_IRON,1,OAK_LOG,3,12),
        new Deal(COBBLESTONE,12,GLOW_BERRIES,4,12), new Deal(RAW_COPPER,4,COOKED_COD,2,12),
        new Deal(IRON_INGOT,2,BED.white(),1,2),new Deal(IRON_INGOT,4,WATER_BUCKET,1,3),
        new Deal(BREAD,4,EMERALD,1,12),new Deal(OAK_LOG,7,EMERALD,1,12)
    };
    // One slot from each pool. All weights in each column add up to 100.
    private record Option(int weight,Deal deal){}
    private static final Option[] MATERIAL={
        new Option(40,new Deal(EMERALD,1,COAL,6,12)),
        new Option(28,new Deal(EMERALD,1,RAW_COPPER,6,12)),
        new Option(22,new Deal(EMERALD,1,RAW_IRON,2,8)),
        new Option(10,new Deal(EMERALD,2,RAW_GOLD,2,5))
    };
    private static final Option[] ORE={
        new Option(29,new Deal(EMERALD,1,COAL_ORE,3,8)),
        new Option(26,new Deal(EMERALD,2,IRON_ORE,3,6)),
        new Option(20,new Deal(EMERALD,1,COPPER_ORE,2,8)),
        new Option(12,new Deal(EMERALD,3,DEEPSLATE_GOLD_ORE,2,4)),
        new Option(8,new Deal(EMERALD,2,LAPIS_ORE,2,4)),
        new Option(5,new Deal(EMERALD,24,DEEPSLATE_DIAMOND_ORE,1,1))
    };
    private static final Option[] BUY={
        new Option(34,new Deal(COAL,12,EMERALD,1,12)),
        new Option(27,new Deal(RAW_COPPER,16,EMERALD,1,12)),
        new Option(20,new Deal(RAW_IRON,5,EMERALD,1,8)),
        new Option(12,new Deal(RAW_GOLD,4,EMERALD,2,6)),
        new Option(5,new Deal(REDSTONE,12,EMERALD,1,8)),
        new Option(2,new Deal(DIAMOND,1,EMERALD,5,2))
    };
    private static final Option[] BUY_ORE={
        new Option(40,new Deal(COAL_ORE,6,EMERALD,1,4)),
        new Option(27,new Deal(COPPER_ORE,4,EMERALD,1,4)),
        new Option(20,new Deal(IRON_ORE,5,EMERALD,2,3)),
        new Option(10,new Deal(DEEPSLATE_GOLD_ORE,2,EMERALD,2,2)),
        new Option(3,new Deal(DEEPSLATE_DIAMOND_ORE,1,EMERALD,8,1))
    };
    private static void draw(RandomSource r,MerchantOffers offers,Option[] table){
        int n=r.nextInt(100);
        for(var option:table)if((n-=option.weight)<0){option.deal.add(offers);return;}
        throw new IllegalStateException("Incomplete miner offer pool");
    }
    private static void used(ServerLevel l,RandomSource r,MerchantOffers offers,boolean pick){
        var tool=new ItemStack(pick?IRON_PICKAXE:IRON_SWORD);
        int left=12+r.nextInt(9);
        tool.setDamageValue(tool.getMaxDamage()-left);
        int roll=r.nextInt(100);
        ResourceKey<Enchantment> enchantment=null;
        int tier=1, cost=1;
        if(pick){
            if(roll<50)enchantment=null;
            else if(roll<70){enchantment=Enchantments.SILK_TOUCH;cost=9;}
            else{
                enchantment=Enchantments.FORTUNE;
                tier=roll<94?1:roll<99?2:3;
                cost=tier==1?4:tier==2?9:18;
            }
        }else if(roll>=45){
            if(roll<72){enchantment=Enchantments.SHARPNESS;tier=roll<65?1:2;}
            else if(roll<85){enchantment=Enchantments.SMITE;tier=roll<82?1:2;}
            else if(roll<94)enchantment=Enchantments.KNOCKBACK;
            else{enchantment=Enchantments.LOOTING;tier=roll<98?1:roll==98?2:3;}
            cost=tier==1?3:tier==2?7:16;
        }
        if(enchantment!=null)tool.enchant(l.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(enchantment),tier);
        offers.add(new MerchantOffer(new ItemCost(enchantment==null?COAL:EMERALD,cost),tool,1,0,0f));
    }
    static MerchantOffers roll(ServerLevel l,RandomSource r){
        MerchantOffers offers=new MerchantOffers();
        for(Deal d:CAMP)d.add(offers);
        draw(r,offers,MATERIAL);
        draw(r,offers,BUY);
        draw(r,offers,ORE);
        if(r.nextInt(4)==0)draw(r,offers,BUY_ORE);
        if(r.nextInt(100)<60)new Deal(GOLD_INGOT,4,TNT,1,3).add(offers);
        if(r.nextInt(100)<22)new Deal(EMERALD,16,DIAMOND,1,1).add(offers);
        if(r.nextInt(100)<12)new Deal(DIAMOND,1,AXOLOTL_BUCKET,1,1).add(offers);
        if(r.nextInt(200)==0)new Deal(DIAMOND,3,DEEPSLATE_EMERALD_ORE,1,1).add(offers);
        used(l,r,offers,true);
        if(r.nextBoolean())used(l,r,offers,false);
        return offers;
    }
}
