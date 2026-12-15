package net.mayuzumi.ams.lecture;

/**
 * 画面に表示する学生（履修者）と、その講義での出席の集計。
 *
 * <p>出席の行がない時限は未入力として数える（出席率リストと同じ数え方）。
 *
 * @param studentCode 学籍番号
 * @param studentName 氏名
 * @param attended    出席として数える時限の数
 * @param required    出席すべき時限の数（出席区分の設定による）
 */
public record StudentItem(String studentCode, String studentName, int attended, int required) {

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

    /**
     * 出席率を、短い形の文字にする（小数点以下は切り捨て）。
     *
     * @return 例：「90%」。出席すべき時限がなければ「－」
     */
    public String ratePercent() {
        if (required == 0) {
            return "－";
        }
        return (attended * 100 / required) + "%";
    }
}
