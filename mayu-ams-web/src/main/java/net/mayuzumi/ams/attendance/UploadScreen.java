package net.mayuzumi.ams.attendance;

/**
 * 出席の一括アップロードの画面（ファイルの選択・内容の確認・結果）の見出しと行き先。
 *
 * <p>ファイル操作（{@code bulk.BulkAttendanceController}）と学生の詳細（{@link StudentAttendanceCsvController}。2026-12-08）で、同じ画面を使うためのもの（画面の流れは {@link AttendanceFileUploadFlow}）。
 *
 * @param title     画面の名前（見出しとタブ）
 * @param basePath  ファイルの選択の画面の URL（送り先・テンプレート・登録・エラーの行は、この下）
 * @param backUrl   戻り先の URL
 * @param backLabel 戻り先のリンクの文字（「← …」）
 * @param resultBackUrl   結果の画面の戻り先の URL（ファイル操作からは、ファイルの選択の画面。2026-12-10。利用者の指示）
 * @param resultBackLabel 結果の画面の戻り先のリンクの文字（「← …」）
 * @param scopeNote 「ファイルの書き方」の最初に出す、扱う範囲の説明（なければ {@code null}）
 * @param addsPeriods 講義にない実施日・時限を登録のときに追加するか（学生の詳細からは追加しない。説明の文を変える）
 */
public record UploadScreen(String title, String basePath, String backUrl, String backLabel, String resultBackUrl,
        String resultBackLabel, String scopeNote, boolean addsPeriods) {
}
