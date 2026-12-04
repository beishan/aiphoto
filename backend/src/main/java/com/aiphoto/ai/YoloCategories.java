package com.aiphoto.ai;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Shared mapping for new detections and legacy object/scene tags. */
public final class YoloCategories {
    private static final Set<String> ANIMALS = Set.of(
            "bird", "cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe");
    private static final Set<String> FOODS = Set.of(
            "banana", "apple", "sandwich", "orange", "broccoli", "carrot", "hot dog", "pizza", "donut", "cake");

    private YoloCategories() {}

    // English names identify the 80 COCO detection classes used by standard YOLO weights.
    private static final Map<String, String> CHINESE_NAMES = Map.ofEntries(
            Map.entry("person", "人物"),
            Map.entry("bicycle", "自行车"),
            Map.entry("car", "汽车"),
            Map.entry("motorcycle", "摩托车"),
            Map.entry("airplane", "飞机"),
            Map.entry("bus", "公交车"),
            Map.entry("train", "火车"),
            Map.entry("truck", "卡车"),
            Map.entry("boat", "船"),
            Map.entry("traffic light", "红绿灯"),
            Map.entry("fire hydrant", "消防栓"),
            Map.entry("stop sign", "停车标志"),
            Map.entry("parking meter", "停车计时器"),
            Map.entry("bench", "长椅"),
            Map.entry("bird", "鸟"),
            Map.entry("cat", "猫"),
            Map.entry("dog", "狗"),
            Map.entry("horse", "马"),
            Map.entry("sheep", "羊"),
            Map.entry("cow", "牛"),
            Map.entry("elephant", "大象"),
            Map.entry("bear", "熊"),
            Map.entry("zebra", "斑马"),
            Map.entry("giraffe", "长颈鹿"),
            Map.entry("backpack", "背包"),
            Map.entry("umbrella", "雨伞"),
            Map.entry("handbag", "手提包"),
            Map.entry("tie", "领带"),
            Map.entry("suitcase", "行李箱"),
            Map.entry("frisbee", "飞盘"),
            Map.entry("skis", "双板滑雪板"),
            Map.entry("snowboard", "单板滑雪板"),
            Map.entry("sports ball", "运动球"),
            Map.entry("kite", "风筝"),
            Map.entry("baseball bat", "棒球棒"),
            Map.entry("baseball glove", "棒球手套"),
            Map.entry("skateboard", "滑板"),
            Map.entry("surfboard", "冲浪板"),
            Map.entry("tennis racket", "网球拍"),
            Map.entry("bottle", "瓶子"),
            Map.entry("wine glass", "酒杯"),
            Map.entry("cup", "杯子"),
            Map.entry("fork", "餐叉"),
            Map.entry("knife", "餐刀"),
            Map.entry("spoon", "勺子"),
            Map.entry("bowl", "碗"),
            Map.entry("banana", "香蕉"),
            Map.entry("apple", "苹果"),
            Map.entry("sandwich", "三明治"),
            Map.entry("orange", "橙子"),
            Map.entry("broccoli", "西兰花"),
            Map.entry("carrot", "胡萝卜"),
            Map.entry("hot dog", "热狗"),
            Map.entry("pizza", "披萨"),
            Map.entry("donut", "甜甜圈"),
            Map.entry("cake", "蛋糕"),
            Map.entry("chair", "椅子"),
            Map.entry("couch", "沙发"),
            Map.entry("potted plant", "盆栽"),
            Map.entry("bed", "床"),
            Map.entry("dining table", "餐桌"),
            Map.entry("toilet", "马桶"),
            Map.entry("tv", "电视"),
            Map.entry("laptop", "笔记本电脑"),
            Map.entry("mouse", "鼠标"),
            Map.entry("remote", "遥控器"),
            Map.entry("keyboard", "键盘"),
            Map.entry("cell phone", "手机"),
            Map.entry("microwave", "微波炉"),
            Map.entry("oven", "烤箱"),
            Map.entry("toaster", "吐司机"),
            Map.entry("sink", "水槽"),
            Map.entry("refrigerator", "冰箱"),
            Map.entry("book", "书"),
            Map.entry("clock", "时钟"),
            Map.entry("vase", "花瓶"),
            Map.entry("scissors", "剪刀"),
            Map.entry("teddy bear", "泰迪熊"),
            Map.entry("hair drier", "吹风机"),
            Map.entry("toothbrush", "牙刷"));

    private static final Map<String, String> ENGLISH_NAMES = CHINESE_NAMES.entrySet().stream()
            .collect(Collectors.toUnmodifiableMap(Map.Entry::getValue, Map.Entry::getKey));

    public static String englishAlias(String chineseName) {
        return ENGLISH_NAMES.get(chineseName);
    }

    public static String chineseName(String name) {
        return CHINESE_NAMES.get(name.strip().toLowerCase(Locale.ROOT));
    }

    public static Set<String> chineseNamesMatchingAlias(String query) {
        String term = query.strip().toLowerCase(Locale.ROOT);
        return CHINESE_NAMES.entrySet().stream()
                .filter(entry -> entry.getKey().contains(term))
                .map(Map.Entry::getValue)
                .collect(Collectors.toSet());
    }

    public static String category(String name, String fallback) {
        name = name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
        if ("person".equals(name)) return "person";
        if (ANIMALS.contains(name)) return "animal";
        if (FOODS.contains(name)) return "food";
        if ("potted plant".equals(name)) return "plant";
        return fallback == null || fallback.isBlank() ? "object" : fallback;
    }

    public static String icon(String name, String category) {
        String mapped = category(name, category);
        return Set.of("person", "animal", "food", "plant").contains(mapped) ? mapped : null;
    }
}
