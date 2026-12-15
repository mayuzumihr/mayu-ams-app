package net.mayuzumi.ams.tenant;

import java.text.Normalizer;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 学籍番号・講義コードのルール。
 *
 * <p>テナントごとに {@code t_tenants} の {@code student_code_lengths}・{@code lecture_code_lengths} で決め、
 * {@link CodeRuleDirectory} で読む。プログラムに文字数を書かない。
 * 設定は、使える文字数を区切って並べたもの（例：{@code 8,9,10,11}）か、どの文字数でもよい {@code ALL}（{@code すべて} でもよい）。
 * 区切りは、カンマ・空白・セミコロン・読点・中黒・スラッシュ・縦線のどれでもよく、全角でもよい（{@link #parse(String)}）。
 * 文字は半角英数字と "-"・"_" で、文字数は 1〜{@value #MAX_LENGTH}（列の長さ）。
 * 先頭の文字と使えない値は、別のルール（{@code CodeStart}・{@code ReservedCodes}）で確かめる。
 *
 * @param lengths 使える文字数（小さい順。重なりはない）。設定が正しくなければ空で、どのコードも通さない
 */
public record CodeRule(List<Integer> lengths) {

    /** コードの列の長さ（文字数の上限）。 */
    public static final int MAX_LENGTH = 30;

    private static final Pattern CODE_CHARS = Pattern.compile("[A-Za-z0-9_-]+");

    /** 文字数の区切り（全角を半角にしたあとのもの。読点・中黒は半角にならないので、そのまま入れる）。 */
    private static final Pattern SEPARATORS = Pattern.compile("[\\s,;、・/|]+");

    private static final Pattern EDGE_SEPARATORS = Pattern.compile("^[\\s,;、・/|]+|[\\s,;、・/|]+$");

    private static final Pattern NUMBER = Pattern.compile("[0-9]{1,3}");

    /**
     * オブジェクトの生成（{@link #all}・{@link #parse}・{@link #invalid} が呼び出す）。
     *
     * @param lengths 使える文字数（並びと重なりは直す）
     */
    public CodeRule {
        lengths = List.copyOf(new TreeSet<>(lengths));
    }

    /**
     * どの文字数（1〜{@value #MAX_LENGTH}）でもよいルールを作る。
     *
     * @return どの文字数でもよいルール
     */
    public static CodeRule all() {
        return new CodeRule(IntStream.rangeClosed(1, MAX_LENGTH).boxed().toList());
    }

    /**
     * テナントの設定（{@code *_code_lengths}）を読む。
     *
     * <p>全角を半角にし（NFKC）、前後の空白を取ってから読む。{@code ALL}・{@code すべて}（大文字・小文字は問わない）は
     * どの文字数でもよい。ほかは、1〜{@value #MAX_LENGTH} の数を区切りで並べたもの（同じ数が重なってもよい）。
     * 数と区切り以外の文字（"-" など）、範囲の外の数、空は正しくない設定とみなす。
     *
     * @param setting テナントの設定
     * @return 読んだルール。設定が正しくなければ空
     */
    public static Optional<CodeRule> parse(String setting) {
        String text = setting == null ? "" : Normalizer.normalize(setting, Normalizer.Form.NFKC).strip();
        if (text.equalsIgnoreCase("ALL") || text.equals("すべて")) {
            return Optional.of(all());
        }
        // 先頭・末尾の区切り（"8,9," など）は許す
        text = EDGE_SEPARATORS.matcher(text).replaceAll("");
        if (text.isEmpty()) {
            return Optional.empty();
        }
        TreeSet<Integer> lengths = new TreeSet<>();
        for (String part : SEPARATORS.split(text)) {
            if (!NUMBER.matcher(part).matches()) {
                return Optional.empty();
            }
            int length = Integer.parseInt(part);
            if (length < 1 || length > MAX_LENGTH) {
                return Optional.empty();
            }
            lengths.add(length);
        }
        return lengths.isEmpty() ? Optional.empty() : Optional.of(new CodeRule(List.copyOf(lengths)));
    }

    /**
     * 設定が正しくないルール（どのコードも通さない）を作る。
     *
     * @return どのコードも通さないルール
     */
    public static CodeRule invalid() {
        return new CodeRule(List.of());
    }

    /**
     * 設定が正しいかを判定する。
     *
     * @return 使える文字数が 1 つ以上あれば {@code true}
     */
    public boolean valid() {
        return !lengths.isEmpty();
    }

    /**
     * コードがルールに合っているかを判定する。
     *
     * @param code 調べるコード（全角を半角にしたもの）
     * @return 文字の種類と文字数がルールに合っていれば {@code true}。{@code null} や空、設定が正しくないときは {@code false}
     */
    public boolean matches(String code) {
        if (code == null || !CODE_CHARS.matcher(code).matches()) {
            return false;
        }
        return lengths.contains(code.length());
    }

    /**
     * 入力欄に付ける文字数の上限を返す。
     *
     * @return 使える文字数のうちいちばん大きいもの。設定が正しくなければ {@value #MAX_LENGTH}
     */
    public int maxLength() {
        return valid() ? lengths.get(lengths.size() - 1) : MAX_LENGTH;
    }

    /**
     * ルールに合う見本のコードを作る（CSV のテンプレートファイルの見本の行に使う）。
     *
     * <p>"SAMPLE" と、番号を 0 で埋めたものをつなげる。長さは、使える文字数のうち 9 以下でいちばん大きいもの
     * （9 より小さい文字数がなければ、いちばん小さいもの）。
     * 短いルールでは "SAMPLE" を前から削り、番号の桁は 3 桁以上を残す。例：SAMPLE001
     *
     * @param no 見本の番号（1 から）
     * @return 見本のコード
     */
    public String example(int no) {
        int length = lengths.stream().filter(l -> l <= 9).reduce((a, b) -> b)
                .orElse(valid() ? lengths.get(0) : 9);
        String prefix = "SAMPLE".substring(0, Math.max(0, Math.min(6, length - 3)));
        String digits = String.valueOf(no);
        int width = Math.max(digits.length(), length - prefix.length());
        String code = prefix + "0".repeat(width - digits.length()) + digits;
        return code.substring(code.length() - length);
    }

    /**
     * ルールの説明を、画面に出す文にする。
     *
     * @return 例：「半角英数字と - _ の 9 文字」（1 つだけ）、「半角英数字と - _ の 30 文字以内」（1 から続く）、
     *         「半角英数字と - _ の 8〜11 文字」（続く）、「半角英数字と - _ の 8・10 文字」（とびとび）
     */
    public String description() {
        if (!valid()) {
            return "（テナントの学籍番号・講義コードの文字数の設定が正しくありません。システム管理者に連絡してください）";
        }
        int min = lengths.get(0);
        int max = maxLength();
        String count;
        if (min == max) {
            count = max + " 文字";
        } else if (lengths.size() == max - min + 1) {
            count = min == 1 ? max + " 文字以内" : min + "〜" + max + " 文字";
        } else {
            count = lengths.stream().map(String::valueOf).collect(Collectors.joining("・")) + " 文字";
        }
        return "半角英数字と - _ の " + count;
    }
}
