package net.mayuzumi.ams.csvjob;

/**
 * CSV の処理の種類（出席率リストの CSV の 4 つの種類など）。同時に作る数は、すべての種類で共通の枠で数える（{@link CsvLimiter}）。
 *
 * <p>種類ごとに、直近に作った CSV の大きさを覚え、メモリーの空きの見積もりに使う（{@link CsvAdmission}）。
 * 種類は、比べられるように、enum の定数など 1 つの値ごとに 1 つのオブジェクトにする。
 *
 * <p>枠は DB の接続の数から決めるので、処理のあいだに DB の接続を 2 本持つ種類は、枠を 2 つ使う（{@link #slots()}。2026-12-04）。
 */
public interface CsvKind {

    /**
     * ログに書く名前を返す（だれの・どのテナントかは含めない）。
     *
     * @return 例：「出席率リストの CSV（students-summary）」
     */
    String logName();

    /**
     * 同時にする数の枠をいくつ使うかを返す（処理のあいだに同時に持つ DB の接続の数）。
     *
     * <p>ふつうは 1。出席の一括アップロードの登録は、同じ人のロックを持つ接続と、講義ごとに登録する接続の 2 本を持つので 2。
     *
     * @return 使う枠の数（1 以上）
     */
    default int slots() {
        return 1;
    }
}
