package net.mayuzumi.ams.web;

import java.util.Set;

/**
 * 講義コード・学籍番号・ユーザー ID に使えない値。
 *
 * <p>詳細の画面の URL（{@code /lectures/{講義コード}} など）が、一覧の下のほかの画面の URL
 * （{@code /lectures/new}・{@code /lectures/upload} など）とぶつかるため。
 * 画面の登録と CSV ファイルのアップロードで止める。大文字・小文字は区別しない（コードと同じ）。
 *
 * <p>コントローラーの URL と合っていることは {@code ReservedCodesTest} で確かめる。
 */
public final class ReservedCodes {

    /** 使えない値（小文字で持ち、比べるときは大文字・小文字を区別しない）。 */
    public static final Set<String> VALUES = Set.of("new", "upload");

    private ReservedCodes() {
    }

    /**
     * 使えない値かを判定する。
     *
     * @param code 調べるコード
     * @return {@link #VALUES} のどれかと大文字・小文字を区別せずに同じなら {@code true}。{@code null} は {@code false}
     */
    public static boolean contains(String code) {
        return code != null && VALUES.stream().anyMatch(v -> v.equalsIgnoreCase(code));
    }

    /**
     * 使えない値のコードを使えない理由を、画面に出す文にする。
     *
     * <p>例：「講義コード「new」は、画面の URL に使うため使えません（new・upload）。」
     *
     * @param label コードの名前（「講義コード」「学籍番号」「ユーザー ID」）
     * @param code  入力されたコード
     * @return 画面・CSV のエラーに出す文
     */
    public static String message(String label, String code) {
        return label + "「" + code + "」は、画面の URL に使うため使えません（new・upload）。";
    }
}
