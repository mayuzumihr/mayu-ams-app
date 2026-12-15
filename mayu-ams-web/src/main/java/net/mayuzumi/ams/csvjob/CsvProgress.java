package net.mayuzumi.ams.csvjob;

/**
 * CSV の処理の進み具合を受け取り、次の区切りの大きさを決める（出席率リストの CSV を作る処理が、区切りごとに聞く・知らせる）。
 *
 * <p>受け取る側（{@link CsvAdmission.Permit}）は、進み具合から終わる時刻を見積もって同時に作る数を上げ下げし、
 * 1 区切りの時間から区切りの大きさを決め、時間内に終わらないときは作るのをやめさせる。
 * 画面のダイアログから押した CSV では、{@link CsvWatch.Watch#wrap} がそれを包み、キャンセルされたとき・画面が閉じられたときにもやめさせる。
 */
public interface CsvProgress {

    /**
     * 区切りの大きさを決めたまま、やめさせない（テストで区切りの大きさを決めて読むとき）。
     *
     * @param rows 1 区切りの行の数
     * @return 進み具合を受け取るもの
     */
    static CsvProgress fixed(int rows) {
        return new CsvProgress() {
            @Override
            public void started(long totalRows) {
            }

            @Override
            public int nextRows() {
                return rows;
            }

            @Override
            public boolean chunkDone(int readRows, long readNanos) {
                return true;
            }
        };
    }

    /**
     * 行の数を数え終えたことを知らせる（最初の区切りの前に 1 回）。
     *
     * @param totalRows 全部の行の数
     */
    void started(long totalRows);

    /**
     * 次の区切りの行の数を返す。
     *
     * @return 1 以上
     */
    int nextRows();

    /**
     * 区切りを 1 つ書き終えたことを知らせる。
     *
     * @param readRows  その区切りで読んだ行の数
     * @param readNanos その区切りの SQL にかかった時間（ナノ秒）
     * @return 続けてよければ {@code true}。やめるとき（時間内に終わらない、キャンセルされた、画面が閉じられた）は {@code false}
     */
    boolean chunkDone(int readRows, long readNanos);
}
