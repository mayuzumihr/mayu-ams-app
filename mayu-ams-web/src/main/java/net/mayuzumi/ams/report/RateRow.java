package net.mayuzumi.ams.report;

import java.util.List;

/**
 * 出席率のリストの 1 行。
 *
 * <p>出席率は、出席として数える時限の合計 ÷ 出席すべき時限の合計（講義・学生ごとの率の平均にしない）。小数点以下は切り捨て。
 * 出席すべき時限が 0 の行も出し、出席率は「－」（CSV では空）。
 *
 * @param studentCode 学籍番号（使わないリストでは {@code null}。③ など）
 * @param studentName 学生の氏名（同じ）
 * @param lectureCode 講義コード（使わないリストでは {@code null}。① など）
 * @param lectureName 講義名（同じ）
 * @param attrs       {@code attr_01}〜{@code attr_10} の選択肢コード。学生系（①②）は学生の属性（条件に合う年度のうちいちばん新しい年度）、
 *                    講義系（③④）は講義の属性
 * @param students    履修者の数（③ だけ。ほかは 0）
 * @param counts      出席区分ごとの時限の数（{@link RateStatus} の並びと同じ順）。未入力には、出席の行がない時限も入る
 * @param attended    出席として数える時限の数
 * @param required    出席すべき時限の数
 */
public record RateRow(String studentCode, String studentName, String lectureCode, String lectureName,
        List<String> attrs, int students, List<Integer> counts, int attended, int required) {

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
     * 時限出席率を返す。
     *
     * @return 出席として数える区分の時限の数の合計 ÷ 出席すべき時限の数（%。小数点以下は切り捨て）。出席すべき時限がなければ {@code null}
     */
    public Integer rate() {
        return percent(attended);
    }

    /**
     * 時限出席率を、画面に出す文字にする。
     *
     * @return 例：「90%」。出席すべき時限がなければ「－」
     */
    public String ratePercent() {
        return percentText(rate());
    }

    /**
     * 出席区分の、出席すべき時限に対する割合を返す。
     *
     * @param index 出席区分の位置（{@link #counts()} の位置）
     * @return 割合（%。小数点以下は切り捨て）。出席すべき時限がなければ {@code null}
     */
    public Integer statusRate(int index) {
        return percent(counts.get(index));
    }

    /**
     * 出席区分の割合を、画面に出す文字にする。
     *
     * @param index 出席区分の位置（{@link #counts()} の位置）
     * @return 例：「10%」。出席すべき時限がなければ「－」
     */
    public String statusPercent(int index) {
        return percentText(statusRate(index));
    }

    private Integer percent(int count) {
        return required == 0 ? null : count * 100 / required;
    }

    private static String percentText(Integer percent) {
        return percent == null ? "－" : percent + "%";
    }
}
