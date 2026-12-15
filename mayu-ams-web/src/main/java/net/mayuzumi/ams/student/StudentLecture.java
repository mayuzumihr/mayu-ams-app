package net.mayuzumi.ams.student;

import java.util.List;

/**
 * 学生が履修している講義と、その講義での出席の集計（学生の詳細の「履修している講義」の 1 行）。
 *
 * <p>出席の行がない時限は未入力として数える（出席率リストと同じ数え方）。
 *
 * @param lectureCode 講義コード
 * @param lectureName 講義名
 * @param attrs       講義の {@code attr_01}〜{@code attr_10} の選択肢コード（使わない属性は {@code null}）
 * @param attended    出席として数える時限の数
 * @param required    出席すべき時限の数
 */
public record StudentLecture(String lectureCode, String lectureName, List<String> attrs, int attended,
        int required) {

    /**
     * 属性の選択肢コードを返す。
     *
     * @param attrNo 属性番号（1〜10）
     * @return 選択肢コード（値がなければ {@code null}）
     */
    public String attr(int attrNo) {
        return attrs.get(attrNo - 1);
    }

    /**
     * 出席率を、画面に出す文字にする（小数点以下は切り捨て）。
     *
     * @return 例：「9 / 10（90%）」。出席すべき時限がなければ「－」
     */
    public String rateText() {
        if (required == 0) {
            return "－";
        }
        return "%d / %d（%d%%）".formatted(attended, required, attended * 100 / required);
    }
}
