package net.mayuzumi.ams.csvjob;

/**
 * CSV の行を一時ファイルに書いた結果（出席率リストの CSV・出席の一括ダウンロードで共通。{@link CsvDownload}）。
 */
public enum CsvRun {
    /** 最後まで書いた。 */
    DONE,
    /** 同じ人の処理がほかで動いているので、書かなかった。 */
    USER_BUSY,
    /** 進み具合を受け取るものがやめさせたので、途中でやめた（時間内に終わらない・キャンセル・画面が閉じられた）。 */
    STOPPED,
    /** 行を数えたら、ほかの処理が動いているためにメモリーの空きが足りないので、書かなかった（{@link CsvAdmission.Room#BUSY}）。 */
    NO_ROOM,
    /** 行を数えたら、ほかに何も動いていなくてもメモリーの空きが足りないので、書かなかった（{@link CsvAdmission.Room#TOO_LARGE}）。 */
    TOO_LARGE,
    /** 行を数えたら、見込みの大きさが CSV 1 つの大きさの上限を超えるので、書かなかった（{@link CsvAdmission.Room#OVER_FILE_LIMIT}。2026-12-07）。 */
    OVER_FILE_LIMIT;

    /**
     * メモリー・大きさの上限の確かめ（{@link CsvAdmission.Permit#reserve}）で断ったときの結果を返す。
     *
     * @param room {@link CsvAdmission.Room#OK} 以外の答え
     * @return 対応する結果
     */
    public static CsvRun refused(CsvAdmission.Room room) {
        return switch (room) {
            case TOO_LARGE -> TOO_LARGE;
            case OVER_FILE_LIMIT -> OVER_FILE_LIMIT;
            case BUSY, OK -> NO_ROOM;
        };
    }
}
