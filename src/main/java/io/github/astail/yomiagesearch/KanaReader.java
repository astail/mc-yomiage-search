package io.github.astail.yomiagesearch;

import com.atilika.kuromoji.ipadic.Token;
import com.atilika.kuromoji.ipadic.Tokenizer;

import java.util.function.UnaryOperator;

/**
 * 文字列を読み（カタカナ）に変換する。例: 松明 → タイマツ、金のリンゴ → キンノリンゴ。
 *
 * <p>形態素解析器 Kuromoji（IPA 辞書）を使う。辞書に無い語（カタカナ語・英字など）は表記のまま残す。
 * ライブラリは plugin.yml の {@code libraries} で Paper が起動時に取得する（jar に同梱しない）。</p>
 */
final class KanaReader implements UnaryOperator<String> {

    private final Tokenizer tokenizer = new Tokenizer();

    @Override
    public String apply(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (Token token : tokenizer.tokenize(text)) {
            String reading = token.getReading();
            sb.append(reading == null || reading.equals("*") ? token.getSurface() : reading);
        }
        return sb.toString();
    }
}
