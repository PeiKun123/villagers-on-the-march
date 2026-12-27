package tv.duel;

import java.util.*;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.npc.villager.VillagerDataHolder;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** A shared registry for commands, combat and the optional client renderer. */
public enum Job {
    NONE(null, null, 0, ""),
    WEAPONSMITH(VillagerProfession.WEAPONSMITH, Items.DIAMOND_AXE, 2, "武器匠 · 重斧施加易伤和虚弱"),
    FLETCHER(VillagerProfession.FLETCHER, Items.BOW, 14, "制箭师 · 满弓射击"),
    CLERIC(VillagerProfession.CLERIC, Items.EXPERIENCE_BOTTLE, 7, "牧师 · 持附魔之瓶治疗伤员，受击震退"),
    ARMORER(VillagerProfession.ARMORER, Items.SHIELD, 2, "盔甲匠 · 举盾掩护，盾击推敌"),
    TOOLSMITH(VillagerProfession.TOOLSMITH, Items.DIAMOND_PICKAXE, 2, "工具匠 · 镐击破甲"),
    BUTCHER(VillagerProfession.BUTCHER, Items.STONE_AXE, 2, "屠夫 · 追击残血"),
    LEATHERWORKER(VillagerProfession.LEATHERWORKER, Items.DIAMOND_SPEAR, 3, "皮匠 · 骑枪冲锋，狭路下马持矛"),
    FISHERMAN(VillagerProfession.FISHERMAN, Items.FISHING_ROD, 10, "渔夫 · 甩钩拉人"),
    MASON(VillagerProfession.MASON, Items.BRICK, 10, "石匠 · 掷砖震散"),
    SHEPHERD(VillagerProfession.SHEPHERD, Items.SHEARS, 8, "牧羊人 · 羊毛缠足，近身剪击"),
    FARMER(VillagerProfession.FARMER, Items.BREAD, 8, "农民 · 抛面包持续补给"),
    LIBRARIAN(VillagerProfession.LIBRARIAN, Items.ENCHANTED_BOOK, 8, "图书管理员 · 强化队友武器"),
    CARTOGRAPHER(VillagerProfession.CARTOGRAPHER, Items.COMPASS, 12, "制图师 · 回旋指南针，来回两次命中"),
    NITWIT(VillagerProfession.NITWIT, Items.SLIME_BALL, 2, "绿袍 · 交易升级换装备，试战可用 nitwit2 至 nitwit4"),
    UNEMPLOYED(VillagerProfession.NONE, Items.STICK, 2, "失业村民 · 木棍自卫");

    public final ResourceKey<VillagerProfession> profession;
    public final Item kit;
    public final int range;
    public final String description;
    private static final Job[] JOBS = values();
    private static final Map<String,Job> BY_NAME = new LinkedHashMap<>();
    static {
        for (Job j : JOBS) if (j != NONE) BY_NAME.put(j.name().toLowerCase(Locale.ROOT), j);
        BY_NAME.put("smith", WEAPONSMITH); // 0.2 command and saved lineups
        for(int i=2;i<=Barter.MAX_RANK;i++) BY_NAME.put("nitwit"+i,NITWIT);
    }
    Job(ResourceKey<VillagerProfession> profession, Item kit, int range, String description) {
        this.profession = profession;
        this.kit = kit;
        this.range = range;
        this.description = description;
    }
    public static Job of(VillagerDataHolder v) {
        var p = v.getVillagerData().profession();
        for (Job j : JOBS) if (j != NONE && p.is(j.profession)) return j;
        return NONE;
    }
    public static Job named(String id) { return BY_NAME.getOrDefault(id, NONE); }
    public boolean smith() { return this==WEAPONSMITH || this==ARMORER || this==TOOLSMITH; }
    public static Set<String> names() { return Collections.unmodifiableSet(BY_NAME.keySet()); }
    public static String help() {
        var lines = new StringJoiner("\n", "13 职业与 2 种村民  ·  /fq spawn blue <职业> 1 ~3 ~ ~ [地区]\n", "");
        BY_NAME.forEach((id,j) -> { if (id.equals(j.name().toLowerCase(Locale.ROOT))) lines.add(id + "    " + j.description); });
        return lines.toString();
    }
}
