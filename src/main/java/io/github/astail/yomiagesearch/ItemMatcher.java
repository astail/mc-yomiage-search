package io.github.astail.yomiagesearch;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * 音声認識のテキストからアイテムを探す検索器（Bukkit 非依存・不変）。
 *
 * <p>キー（Material 名など）ごとに複数の名前（日本語名・英語名）を持ち、正規化した文字列どうしを
 * 完全一致 → 前方一致 → 部分一致 → 「発話の中に名前が含まれる」 → 2-gram 類似度 の順で採点する。
 * 音声認識はかな/カナや全角/半角の揺れ、「〜ください」のような余計な語を含みやすいため、それらを吸収する。</p>
 *
 * <p>漢字の名前（例: 松明）をひらがな（たいまつ）で聞き取ることもあるため、読み関数が与えられた場合は
 * 名前と発話の両方を「読み」にも変換し、表記どうし・読みどうしの両方で採点する。</p>
 */
public final class ItemMatcher {

    /** 2-gram 類似度（Dice 係数）でヒット扱いにする下限。 */
    private static final double MIN_SIMILARITY = 0.5;

    private record Entry(String key, String normalizedName) {
    }

    private record Scored(String key, double score, int nameLength) {
    }

    private final List<Entry> entries = new ArrayList<>();
    private final UnaryOperator<String> reading;

    /** 読みを使わない検索器。 */
    public ItemMatcher(Map<String, List<String>> namesByKey) {
        this(namesByKey, text -> text);
    }

    /**
     * @param namesByKey キー → そのアイテムの名前（複数可。日本語名・英語名など）
     * @param reading    文字列 → 読み（例: 松明 → タイマツ）。読めない部分はそのまま返すこと
     */
    public ItemMatcher(Map<String, List<String>> namesByKey, UnaryOperator<String> reading) {
        this.reading = reading;
        namesByKey.forEach((key, names) -> {
            Set<String> seen = new HashSet<>();
            for (String name : names) {
                for (String n : List.of(normalize(name), normalize(reading.apply(name)))) {
                    if (!n.isEmpty() && seen.add(n)) {
                        entries.add(new Entry(key, n));
                    }
                }
            }
        });
    }

    /**
     * 認識候補（複数の聞き取り候補）でアイテムを検索し、スコアの高い順にキーを返す。
     * 1 つのキーのスコアは、全候補・全名前の中の最高点。
     */
    public List<String> search(List<String> queries, int limit) {
        Set<String> normalizedQueries = new LinkedHashSet<>();
        for (String query : queries) {
            normalizedQueries.add(normalize(query));
            normalizedQueries.add(normalize(reading.apply(query)));
        }
        normalizedQueries.remove("");

        Map<String, Scored> best = new HashMap<>();
        for (String q : normalizedQueries) {
            for (Entry entry : entries) {
                double score = score(q, entry.normalizedName());
                if (score <= 0) {
                    continue;
                }
                Scored current = best.get(entry.key());
                if (current == null || score > current.score()) {
                    best.put(entry.key(), new Scored(entry.key(), score, entry.normalizedName().length()));
                }
            }
        }
        return best.values().stream()
                .sorted(Comparator.comparingDouble(Scored::score).reversed()
                        .thenComparingInt(Scored::nameLength)
                        .thenComparing(Scored::key))
                .limit(limit)
                .map(Scored::key)
                .toList();
    }

    /** 正規化済みの発話 q と名前 n の一致度（0 は不一致）。同順位なら名前が短い（発話に近い）方を上にする。 */
    static double score(String q, String n) {
        if (n.equals(q)) {
            return 100;
        }
        double lengthPenalty = Math.abs(n.length() - q.length()) * 0.1;
        if (n.startsWith(q)) {
            return 80 - lengthPenalty;
        }
        if (n.contains(q)) {
            return 60 - lengthPenalty;
        }
        // 「ダイヤモンドの剣ください」のように、発話の中に名前がまるごと含まれる場合。
        // 短い名前（例: 石・いし）は「丸石（まるいし）」などに誤爆するので 3 文字以上に限る。
        // 2 文字の漢字名（例: 石炭）も読み（せきたん）の方で拾える。
        if (n.length() >= 3 && q.contains(n)) {
            return 50 - lengthPenalty;
        }
        double similarity = dice(q, n);
        return similarity >= MIN_SIMILARITY ? similarity * 40 : 0;
    }

    /**
     * 表記揺れを吸収する正規化: NFKC（全角英数→半角）、小文字化、カタカナ→ひらがな、空白・記号の除去。
     * 長音「ー」は意味を持つので残す。
     */
    static String normalize(String text) {
        String s = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'ァ' && c <= 'ヶ') {
                sb.append((char) (c - 0x60)); // カタカナ → ひらがな
            } else if (c == 'ー' || Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
            // 空白・句読点・中黒・括弧・_ などは捨てる
        }
        return sb.toString();
    }

    /** 文字 2-gram の Dice 係数（0〜1）。 */
    static double dice(String a, String b) {
        if (a.length() < 2 || b.length() < 2) {
            return 0;
        }
        Map<String, Integer> grams = new HashMap<>();
        for (int i = 0; i < a.length() - 1; i++) {
            grams.merge(a.substring(i, i + 2), 1, Integer::sum);
        }
        int common = 0;
        for (int i = 0; i < b.length() - 1; i++) {
            String g = b.substring(i, i + 2);
            Integer count = grams.get(g);
            if (count != null && count > 0) {
                grams.put(g, count - 1);
                common++;
            }
        }
        return 2.0 * common / ((a.length() - 1) + (b.length() - 1));
    }

    /** {@code diamond_sword} → {@code diamond sword}（英語名が無いときの検索用の名前）。 */
    static String humanize(String materialKey) {
        return materialKey.toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
