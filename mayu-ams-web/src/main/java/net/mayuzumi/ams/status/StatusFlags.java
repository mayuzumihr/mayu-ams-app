package net.mayuzumi.ams.status;

/**
 * 出席区分の集計での扱い（{@code t_attendance_statuses} の 6 つのフラグ）。
 *
 * <p>並びは、画面の列と DB の列の並びと同じ。時限出席率に使うのは最初の 2 つだけで
 * （「出席として数える」区分の数 ÷「出席すべき時限に数える」区分の数）、ほかの 4 つは時限の数を分けて数えるためのもの。
 * 組み合わせは、「出席として数える」と「欠席として数える」、「遅刻として数える」と「早退として数える」を両方には付けられないことだけ確かめる
 * （2026-12-10。遅刻と早退を兼ねる区分は作れない）。ほかの組み合わせは確かめない（操作者の責任とすると決めた）。
 * 出席の初期値と削除できない区分は、テナントの未入力の区分（{@code t_tenants.unrecorded_status_code}。
 * {@link net.mayuzumi.ams.tenant.UnrecordedStatusDirectory}）で決め、「未入力として数える」では決めない。未入力の区分の「未入力として数える」は外せない（外して送られたら変更しない）。
 *
 * @param countsAsRequired   出席すべき時限に数える（時限出席率の分母に入れる）
 * @param countsAsAttended   出席として数える（時限出席率の分子に入れる）
 * @param countsAsAbsent     欠席として数える
 * @param countsAsLate       遅刻として数える
 * @param countsAsEarly      早退として数える
 * @param countsAsUnrecorded 未入力として数える
 */
record StatusFlags(boolean countsAsRequired, boolean countsAsAttended, boolean countsAsAbsent, boolean countsAsLate,
        boolean countsAsEarly, boolean countsAsUnrecorded) {
}
