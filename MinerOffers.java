package tv.duel;

import java.util.Optional;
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
        new Deal(RAW_IRON,1,OAK_LOG,1,12),
        new Deal(COBBLESTONE,12,GLOW_BERRIES,4,12), new Deal(RAW_COPPER,6,COOKED_COD,2,12),
        new Deal(IRON_INGOT,2,BED.white(),1,2),new Deal(IRON_INGOT,4,WATER_BUCKET,1,3),
        new Deal(RAW_IRON,2,CRAFTING_TABLE,1,2),new Deal(REDSTONE,16,ARROW,8,4),
        new Deal(RAW_IRON,3,SHIELD,1,1),new Deal(RAW_COPPER,8,BREAD,4,4),
        new Deal(RAW_GOLD,2,MILK_BUCKET,1,2),new Deal(COBBLESTONE,16,STICK,4,6),
        // A farmer sells six bread and a wandering trader sells eight logs for one emerald.
        new Deal(BREAD,8,EMERALD,1,12),new Deal(OAK_LOG,10,EMERALD,1,12)
    };
    private static final Item[] RECORDS={
        MUSIC_DISC_13,MUSIC_DISC_CAT,MUSIC_DISC_BLOCKS,MUSIC_DISC_CHIRP,MUSIC_DISC_FAR,MUSIC_DISC_MALL,
        MUSIC_DISC_MELLOHI,MUSIC_DISC_STAL,MUSIC_DISC_STRAD,MUSIC_DISC_WARD,MUSIC_DISC_11,MUSIC_DISC_WAIT
    };
    // One slot from each pool. All weights in each column add up to 100.
    private record Option(int weight,Deal deal){}
    private static final Option[] MATERIAL={
        new Option(40,new Deal(REDSTONE,12,COAL,6,12)),
        new Option(28,new Deal(COAL,6,RAW_COPPER,6,12)),
        new Option(22,new Deal(RAW_COPPER,12,RAW_IRON,2,8)),
        new Option(10,new Deal(RAW_IRON,6,RAW_GOLD,2,5))
    };
    private static final Option[] ORE={
        new Option(29,new Deal(COAL,6,COAL_ORE,2,8)),
        new Option(26,new Deal(RAW_IRON,6,IRON_ORE,2,6)),
        new Option(20,new Deal(RAW_COPPER,16,COPPER_ORE,1,8)),
        new Option(12,new Deal(RAW_GOLD,4,DEEPSLATE_GOLD_ORE,1,4)),
        new Option(8,new Deal(LAPIS_LAZULI,24,LAPIS_ORE,1,4)),
        new Option(5,new Deal(DIAMOND,3,DEEPSLATE_DIAMOND_ORE,1,1))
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
    private static ItemStack worn(RandomSource r,Item item){
        var tool=new ItemStack(item);
        tool.setDamageValue(tool.getMaxDamage()-(12+r.nextInt(9)));
        return tool;
    }
    private static void enchant(ServerLevel l,ItemStack tool,ResourceKey<Enchantment> key,int tier){
        tool.enchant(l.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key),tier);
    }
    private static void pair(MerchantOffers offers,Item a,int first,Item b,int second,ItemStack result){
        offers.add(new MerchantOffer(new ItemCost(a,first),Optional.of(new ItemCost(b,second)),result,1,0,0f));
    }
    private static void bonusPick(ServerLevel l,RandomSource r,MerchantOffers offers){
        // One roll per visitor: 20% silk, 25/15/10% fortune I/II/III, 30% no second pick.
        int roll=r.nextInt(100);
        if(roll>=70)return;
        var pick=worn(r,IRON_PICKAXE);
        if(roll<20){
            enchant(l,pick,Enchantments.SILK_TOUCH,1);
            pair(offers,RAW_GOLD,8,LAPIS_LAZULI,16,pick);
        }else{
            int tier=roll<45?1:roll<60?2:3;
            enchant(l,pick,Enchantments.FORTUNE,tier);
            if(tier==1)offers.add(new MerchantOffer(new ItemCost(RAW_IRON,6),pick,1,0,0f));
            else if(tier==2)pair(offers,RAW_GOLD,6,LAPIS_LAZULI,12,pick);
            else pair(offers,DIAMOND,1,LAPIS_LAZULI,16,pick);
        }
    }
    private static void sword(ServerLevel l,RandomSource r,MerchantOffers offers){
        var sword=worn(r,IRON_SWORD);
        int roll=r.nextInt(100);
        if(roll<30){
            offers.add(new MerchantOffer(new ItemCost(COAL,1),sword,1,0,0f));
            return;
        }
        int tier;
        ResourceKey<Enchantment> key;
        if(roll<64){key=Enchantments.SHARPNESS;tier=roll<54?1:2;}
        else if(roll<81){key=Enchantments.SMITE;tier=roll<76?1:2;}
        else if(roll<91){key=Enchantments.KNOCKBACK;tier=1;}
        else{key=Enchantments.LOOTING;tier=roll<97?1:roll<99?2:3;}
        enchant(l,sword,key,tier);
        if(tier==3)pair(offers,DIAMOND,1,LAPIS_LAZULI,12,sword);
        else offers.add(new MerchantOffer(tier==1?new ItemCost(RAW_IRON,4):new ItemCost(RAW_GOLD,6),sword,1,0,0f));
    }
    static MerchantOffers roll(ServerLevel l,RandomSource r,int spawnY){
        MerchantOffers offers=new MerchantOffers();
        // Keep both emergency trades on the first screen, independent of the bonus rolls.
        new Deal(COAL,1,TORCH,4,12).add(offers);
        offers.add(new MerchantOffer(new ItemCost(COAL,1),worn(r,IRON_PICKAXE),1,0,0f));
        for(Deal d:CAMP){
            if(spawnY<0 && d.pay==COBBLESTONE)d=new Deal(COBBLED_DEEPSLATE,d.price,d.goods,d.amount,d.stock);
            d.add(offers);
        }
        draw(r,offers,MATERIAL);
        draw(r,offers,BUY);
        draw(r,offers,ORE);
        if(r.nextInt(4)==0)draw(r,offers,BUY_ORE);
        if(r.nextInt(100)<60)new Deal(GOLD_INGOT,4,TNT,1,3).add(offers);
        if(r.nextInt(100)<22)pair(offers,RAW_GOLD,16,LAPIS_LAZULI,16,new ItemStack(DIAMOND));
        if(r.nextInt(100)<12)new Deal(DIAMOND,1,AXOLOTL_BUCKET,1,1).add(offers);
        if(r.nextInt(200)==0)new Deal(DIAMOND,3,DEEPSLATE_EMERALD_ORE,1,1).add(offers);
        if(r.nextInt(100)<5)new Deal(RAW_GOLD,4,NAME_TAG,1,1).add(offers);
        if(r.nextInt(100)<3)new Deal(RAW_GOLD,8,GOLDEN_APPLE,1,1).add(offers);
        if(r.nextInt(100)<2)new Deal(RAW_IRON,6,SADDLE,1,1).add(offers);
        if(r.nextInt(100)==0)new Deal(LAPIS_LAZULI,16,RECORDS[r.nextInt(RECORDS.length)],1,1).add(offers);
        if(r.nextInt(1000)==0)pair(offers,DIAMOND,8,RAW_GOLD,32,new ItemStack(ENCHANTED_GOLDEN_APPLE));
        bonusPick(l,r,offers);
        if(r.nextBoolean())sword(l,r,offers);
        return offers;
    }
}
