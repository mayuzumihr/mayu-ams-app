package net.mayuzumi.ams.report;

/**
 * リストで数える出席区分（{@code t_attendance_statuses} の 1 行、表示順に並べて使う）。
 *
 * <p>区分はコードに書かず、表のフラグで扱いを決める（名前では決めない）。
 *
 * @param statusCode       出席区分コード
 * @param statusName       名前（リストの列の名前）
 * @param countsAsAttended 出席として数える（時限出席率の分子に入れる）
 * @param countsAsRequired 出席すべき時限に数える（授業時限数に入れる。この区分だけ、授業時限数に対する % の列も出す）
 * @param unrecorded       テナントの未入力の区分（{@code t_tenants.unrecorded_status_code}）か。
 *                         出席の行がない時限をこの区分に足し、リストの画面で 0 以外の数と % を赤字・太字にする（名前では決めない）
 */
record RateStatus(String statusCode, String statusName, boolean countsAsAttended, boolean countsAsRequired,
        boolean unrecorded) {
}
