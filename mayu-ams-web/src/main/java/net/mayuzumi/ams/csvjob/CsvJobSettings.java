package net.mayuzumi.ams.csvjob;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

import net.mayuzumi.ams.web.SettingsException;

/**
 * CSV の処理（出席率リストの CSV、出席の一括ダウンロード・一括アップロード）の設定（{@code application.yaml} の {@code ams.csv.job}）。
 *
 * <p>同時にする数と区切りの大きさは {@link CsvAdmission} が自動で決める。ここで決めるのは、その目安の時間と、区切りのいちばん小さい行の数。
 * Cloud Run では環境変数（{@code AMS_CSV_JOB_TIMELIMIT} など）で上書きできる。
 *
 * @param timeLimit  処理にかけてよい時間（Cloud Run の制限時間と同じにする）。同時にする数を下げる目安（目標）は、この半分
 * @param sendMargin 結果を返すための余裕。押してからの時間＋直近の 1 区切り＋この値が {@code timeLimit} を超えたら、途中でやめる
 * @param maxFileSize ダウンロードの CSV 1 つの大きさの上限。行の数から見積もった大きさか、作った一時ファイルがこれを超えたら送らない（2026-12-07）
 * @param chunk      区切りの大きさ（ダウンロードだけ。アップロードは講義 1 つずつ処理する）
 */
@ConfigurationProperties("ams.csv.job")
public record CsvJobSettings(Duration timeLimit, Duration sendMargin, DataSize maxFileSize, Chunk chunk) {

    /**
     * オブジェクトの生成（Spring が {@code application.yaml} から呼び出す、テストでは値を決めて呼ぶ）。
     *
     * @param timeLimit  処理にかけてよい時間
     * @param sendMargin 結果を返すための余裕
     * @param maxFileSize ダウンロードの CSV 1 つの大きさの上限
     * @param chunk      区切りの大きさ
     * @throws SettingsException 値がないか、0 以下のとき（設定の間違いで起動を止める）
     */
    public CsvJobSettings {
        SettingsException.positive("ams.csv.job.time-limit", timeLimit);
        SettingsException.positive("ams.csv.job.send-margin", sendMargin);
        SettingsException.positive("ams.csv.job.max-file-size", maxFileSize);
        SettingsException.required("ams.csv.job.chunk", chunk);
    }

    /**
     * 区切りの大きさ（{@code ams.csv.job.chunk}）。
     *
     * @param minRows 区切りの行の数のいちばん小さい値（最初の区切りもこの行の数）
     * @param target  1 区切りの SQL の時間の目標（区切りの行の数は、この時間に近づくよう自動で決める）
     */
    public record Chunk(int minRows, Duration target) {

        /**
         * オブジェクトの生成（Spring が {@code application.yaml} から呼び出す、テストでは値を決めて呼ぶ）。
         *
         * @param minRows 区切りの行の数のいちばん小さい値
         * @param target  1 区切りの SQL の時間の目標
         * @throws SettingsException 値がないか、0 以下のとき
         */
        public Chunk {
            SettingsException.positive("ams.csv.job.chunk.min-rows", minRows);
            SettingsException.positive("ams.csv.job.chunk.target", target);
        }
    }
}
