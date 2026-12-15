package net.mayuzumi.ams.attendance;

import net.mayuzumi.ams.csvjob.CsvKind;

/**
 * 講義をまたぐ出席の CSV のアップロード（ファイル操作の一括・学生の詳細から）の処理の種類（同時にする数は、出席率リストの CSV と共通の枠で数える。{@code csvjob} パッケージ。一括ダウンロードは {@link net.mayuzumi.ams.bulk.BulkDownload}）。
 */
enum AttendanceUploadKind implements CsvKind {

    /** 出席の一括アップロードの確かめ（「次へ」）。 */
    ATTENDANCE_UPLOAD_CHECK("出席の一括アップロード（確かめ）", 1),

    /** 出席の一括アップロードの登録（「登録」）。同じ人のロックを持つ接続と、講義ごとに登録する接続の 2 本を持つので、枠を 2 つ使う。 */
    ATTENDANCE_UPLOAD_REGISTER("出席の一括アップロード（登録）", 2);

    private final String logName;
    private final int slots;

    AttendanceUploadKind(String logName, int slots) {
        this.logName = logName;
        this.slots = slots;
    }

    /**
     * ログに書く名前を返す。
     *
     * @return 例：「出席の一括アップロード（登録）」
     */
    @Override
    public String logName() {
        return logName;
    }

    /**
     * 同時にする数の枠をいくつ使うかを返す。
     *
     * @return 処理のあいだに同時に持つ DB の接続の数
     */
    @Override
    public int slots() {
        return slots;
    }
}
