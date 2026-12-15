package net.mayuzumi.ams.web;

import java.text.Normalizer;

/**
 * 画面の入力の文字の処理。
 *
 * <p>フォームから送られた文字を、保存やチェックの前に整える。名前などの自由な文字は {@link #clean(String)}、
 * コードの欄は {@link #code(String)} で整え、長さは {@link #required(String, int)}・{@link #optional(String, int)} で確かめる。
 */
public final class FormText {

    /** 備考の最大の文字数（{@code t_lectures.note}・{@code t_students.note}）。 */
    public static final int NOTE_MAX = 1000;

    private FormText() {
    }

    /**
     * 自由な文字の欄の値を整える。
     *
     * @param text 送られた値
     * @return 前後の空白を除いた値。{@code null} のときや、何も残らなかったときは {@code null}（DB には NULL で入れる）
     */
    public static String clean(String text) {
        if (text == null) {
            return null;
        }
        String stripped = text.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    /**
     * コードの欄（講義コード・学籍番号・ユーザー ID・選択肢コードなど）の値を整える。
     *
     * <p>全角の英数字・記号・空白を半角にして（NFKC）、前後の空白を除く（例：「Ｌ０１」→「L01」）。
     * 画面の入力も CSV の取り込みも、これで直してからチェックする。そのため、コードの入力欄には {@code pattern} を付けない。
     *
     * @param text 送られた値
     * @return 整えた値。{@code null} のときは空文字
     */
    public static String code(String text) {
        return text == null ? "" : Normalizer.normalize(text, Normalizer.Form.NFKC).strip();
    }

    /**
     * 必ず入れる欄の値が正しいかを判定する。
     *
     * @param text {@link #clean(String)} で整えた値
     * @param max  最大の文字数（DB の列の長さ）
     * @return 入力があり、{@code max} 文字以下なら {@code true}
     */
    public static boolean required(String text, int max) {
        return text != null && text.length() <= max;
    }

    /**
     * 入れなくてもよい欄の値が正しいかを判定する。
     *
     * @param text {@link #clean(String)} で整えた値
     * @param max  最大の文字数（DB の列の長さ）
     * @return 入力がないか、{@code max} 文字以下なら {@code true}
     */
    public static boolean optional(String text, int max) {
        return text == null || text.length() <= max;
    }

    /**
     * 値に、改行・タブなどの制御文字があるかを判定する。
     *
     * <p>制御文字（Unicode の Cc。改行・タブ・NUL など）と、行・段落の区切りの文字（U+2028・U+2029）を探す。
     * 名前などに入ると、画面や CSV ファイルに書いたときに崩れるので、入力のチェックで止める。
     *
     * @param text 調べる値（{@code null} なら制御文字はないとみなす）
     * @return 制御文字があれば {@code true}
     */
    public static boolean hasControl(String text) {
        return text != null && text.codePoints().anyMatch(c -> Character.getType(c) == Character.CONTROL
                || Character.getType(c) == Character.LINE_SEPARATOR
                || Character.getType(c) == Character.PARAGRAPH_SEPARATOR);
    }

    /**
     * 備考の欄（改行を使える自由な文字）の値を整える。
     *
     * <p>改行の形（CR LF・CR）を LF にそろえ（ブラウザーは複数行の欄の改行を CR LF で送るため。文字数は LF を 1 文字で数える）、
     * 前後の空白・改行を除く。
     *
     * @param text 送られた値
     * @return 整えた値。{@code null} のときや、何も残らなかったときは {@code null}（DB には NULL で入れる）
     */
    public static String note(String text) {
        if (text == null) {
            return null;
        }
        return clean(text.replace("\r\n", "\n").replace('\r', '\n'));
    }

    /**
     * 備考の値に、改行（LF）のほかの制御文字があるかを判定する。
     *
     * <p>{@link #hasControl(String)} と同じ文字を探すが、改行（LF）だけは使えるとみなす（タブ・NUL などは使えない）。
     *
     * @param text {@link #note(String)} で整えた値（{@code null} なら制御文字はないとみなす）
     * @return 改行のほかの制御文字があれば {@code true}
     */
    public static boolean hasControlExceptNewline(String text) {
        return text != null && hasControl(text.replace("\n", ""));
    }

    /**
     * 制御文字を使えないことを知らせるメッセージを作る。
     *
     * @param label 欄の名前（例：講義名）
     * @return 「講義名に、改行・タブなどの制御文字は使えません。」の形のメッセージ
     */
    public static String controlMessage(String label) {
        return label + "に、改行・タブなどの制御文字は使えません。";
    }

    /**
     * 備考を確かめる（講義・学生の画面の登録・変更と CSV ファイルで同じ）。
     *
     * @param note {@link #note(String)} で整えた値
     * @return 問題がなければ {@code null}、あれば画面に出す理由
     */
    public static String noteError(String note) {
        if (!optional(note, NOTE_MAX)) {
            return "備考は " + NOTE_MAX + " 文字までです。";
        }
        return hasControlExceptNewline(note) ? "備考に、タブなどの制御文字は使えません（改行は使えます）。" : null;
    }
}
