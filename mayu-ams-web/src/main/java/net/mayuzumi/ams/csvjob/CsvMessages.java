package net.mayuzumi.ams.csvjob;

/**
 * CSV の処理を始められないときに画面に出す文（出席率リストの CSV と、ファイル操作の一括の処理で共通）。
 *
 * <p>同じ人のロック（{@link CsvUserLock}）と同時にする数の枠（{@link CsvLimiter}）は、すべての種類で共通なので、
 * 前半の理由は共通にし、後半のできないことを画面ごとに変える（2026-12-02 に利用者が決めた）。
 */
public final class CsvMessages {

    /** 同じ人のほかの処理が動いているとき（CSV を作成する画面）。 */
    public static final String USER_BUSY_CSV =
            "前の CSV の処理（作成・ダウンロード・アップロード）が終わるまで、次の CSV は作成できません。";

    /** 同じ人のほかの処理が動いているとき（アップロードの画面）。 */
    public static final String USER_BUSY_UPLOAD =
            "前の CSV の処理（作成・ダウンロード・アップロード）が終わるまで、アップロードはできません。";

    /** 同時にする数の枠がいっぱいのとき（CSV を作成する画面）。 */
    public static final String BUSY_CSV =
            "混み合っているため、今は CSV を作成できません。1〜2 分ほど待ってから、もう一度押してください。";

    /** 同時にする数の枠がいっぱいのとき（アップロードの画面）。 */
    public static final String BUSY_UPLOAD =
            "混み合っているため、今はアップロードできません。1〜2 分ほど待ってから、もう一度押してください。";

    private CsvMessages() {
    }
}
