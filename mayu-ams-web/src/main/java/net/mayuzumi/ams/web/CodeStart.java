package net.mayuzumi.ams.web;

/**
 * 講義コード・学籍番号・ユーザー ID の先頭の文字のルール。
 *
 * <p>先頭は半角英数字だけにする（"-"・"_"・"." では始められない）。"-" で始まるコードは、CSV ファイルに書くときに、
 * 表計算ソフトで式として読まれないように先頭に ' が付き（{@link Csv#field(String)}）、
 * ダウンロードしたファイルをそのままアップロードできなくなるため。
 *
 * <p>画面の登録と CSV ファイルのアップロードで止める。すでに登録されているコードは確かめない
 * （変更の画面ではコードを変えられないため）。
 */
public final class CodeStart {

    private CodeStart() {
    }

    /**
     * コードの先頭が半角英数字でないかを判定する。
     *
     * <p>文字の種類と長さは、それぞれのルール（{@code CodeRule} など）で別に確かめる。
     *
     * @param code 調べるコード（{@link FormText#code(String)} で直したもの）
     * @return 先頭が半角英数字でなければ {@code true}。{@code null} や空のコードは {@code false}（必須のチェックは別に行う）
     */
    public static boolean isSymbol(String code) {
        if (code == null || code.isEmpty()) {
            return false;
        }
        char c = code.charAt(0);
        return !(c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z');
    }

    /**
     * 先頭が記号のコードを使えない理由を、画面に出す文にする。
     *
     * <p>例：「講義コード「-L01」は、先頭を半角英数字にしてください（記号では始められません）。」
     *
     * @param label コードの名前（「講義コード」「学籍番号」「ユーザー ID」）
     * @param code  入力されたコード
     * @return 画面・CSV のエラーに出す文
     */
    public static String message(String label, String code) {
        return label + "「" + code + "」は、先頭を半角英数字にしてください（記号では始められません）。";
    }
}
