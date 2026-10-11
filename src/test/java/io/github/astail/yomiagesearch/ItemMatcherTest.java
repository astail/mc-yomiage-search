package io.github.astail.yomiagesearch;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemMatcherTest {

    private final ItemMatcher matcher = new ItemMatcher(Map.of(
            "DIAMOND_SWORD", List.of("ダイヤモンドの剣", "diamond sword"),
            "DIAMOND_PICKAXE", List.of("ダイヤモンドのツルハシ", "diamond pickaxe"),
            "DIAMOND", List.of("ダイヤモンド", "diamond"),
            "STONE", List.of("石", "stone"),
            "COBBLESTONE", List.of("丸石", "cobblestone"),
            "CRAFTING_TABLE", List.of("作業台", "crafting table"),
            "GOLDEN_APPLE", List.of("金のリンゴ", "golden apple")));

    @Test
    void normalizeAbsorbsKanaWidthAndSpaces() {
        assertEquals("だいやもんど", ItemMatcher.normalize("ダイヤモンド"));
        assertEquals("だいやもんど", ItemMatcher.normalize("ﾀﾞｲﾔﾓﾝﾄﾞ"));
        assertEquals("diamondsword", ItemMatcher.normalize("Diamond Sword"));
        assertEquals("金のりんご", ItemMatcher.normalize("金の リンゴ。"));
    }

    @Test
    void exactMatchComesFirst() {
        assertEquals("DIAMOND", matcher.search(List.of("ダイヤモンド"), 10).getFirst());
        assertEquals(List.of("DIAMOND", "DIAMOND_SWORD", "DIAMOND_PICKAXE"), matcher.search(List.of("ダイヤモンド"), 10));
    }

    @Test
    void hiraganaQueryMatchesKatakanaName() {
        assertEquals("DIAMOND_PICKAXE", matcher.search(List.of("だいやもんどのつるはし"), 10).getFirst());
    }

    @Test
    void extraWordsAroundTheNameStillMatch() {
        assertEquals("DIAMOND_SWORD", matcher.search(List.of("ダイヤモンドの剣をください"), 10).getFirst());
        assertEquals("CRAFTING_TABLE", matcher.search(List.of("作業台ちょうだい"), 10).getFirst());
    }

    @Test
    void englishNameAlsoWorks() {
        assertEquals("GOLDEN_APPLE", matcher.search(List.of("Golden Apple"), 10).getFirst());
    }

    @Test
    void singleCharNameIsNotHitByContainment() {
        // 「丸石」の中の「石」で STONE が誤爆しないこと（完全一致の COBBLESTONE が先頭）
        assertEquals("COBBLESTONE", matcher.search(List.of("丸石"), 10).getFirst());
        assertTrue(!matcher.search(List.of("丸石ください"), 10).contains("STONE"));
    }

    @Test
    void bestAlternativeWins() {
        // 1 番目の聞き取り候補が外れても、別候補で当たれば出る
        assertEquals("CRAFTING_TABLE", matcher.search(List.of("さぎょう大", "作業台"), 10).getFirst());
    }

    @Test
    void unrelatedQueryReturnsNothing() {
        assertTrue(matcher.search(List.of("こんにちは"), 10).isEmpty());
    }

    @Test
    void kanjiNameMatchesHiraganaQueryViaReading() {
        ItemMatcher withReading = new ItemMatcher(Map.of(
                "TORCH", List.of("松明", "torch"),
                "CRAFTING_TABLE", List.of("作業台", "crafting table"),
                "GOLDEN_APPLE", List.of("金のリンゴ", "golden apple"),
                "APPLE", List.of("リンゴ", "apple"),
                "STONE", List.of("石", "stone"),
                "COBBLESTONE", List.of("丸石", "cobblestone")), new KanaReader());
        assertEquals("TORCH", withReading.search(List.of("たいまつ"), 10).getFirst());
        assertEquals("CRAFTING_TABLE", withReading.search(List.of("さぎょうだい"), 10).getFirst());
        assertEquals("GOLDEN_APPLE", withReading.search(List.of("きんのりんご"), 10).getFirst());
        // 読み「いし」が「まるいし」に含まれても STONE を誤爆させない
        assertTrue(!withReading.search(List.of("丸石ください"), 10).contains("STONE"));
    }

    @Test
    void limitIsRespected() {
        assertEquals(1, matcher.search(List.of("ダイヤモンド"), 1).size());
    }
}
