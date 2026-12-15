/**
 * 出席区分の設定（{@code /settings/attendance-statuses}、システム管理者だけ）。
 *
 * <p>出席区分はテナントごとに {@code t_attendance_statuses} で決め、名前と、集計での扱い（出席として数える・出席すべき時限に数える）を持つ。
 * アプリが意味を知っている区分は、未入力の区分だけ。どのコードが未入力かは、テナントごとに {@code t_tenants.unrecorded_status_code} で決める
 * （{@link net.mayuzumi.ams.tenant.UnrecordedStatusDirectory}。プログラムにコードを書かない）。
 */
package net.mayuzumi.ams.status;
