package net.mayuzumi.ams.web;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * {@code ams} の設定に不備があって起動が止まったとき（{@link SettingsException}）、ログに理由と直し方を見やすく出す。
 *
 * <p>Spring Boot の「起動の失敗の分析」（{@code META-INF/spring.factories} で登録）。ログの「APPLICATION FAILED TO START」の
 * Description に不備の内容、Action に直し方を出す。CSV ファイルのアップロードの上限は {@link CsvUploadLimitsFailureAnalyzer}。
 */
class SettingsFailureAnalyzer extends AbstractFailureAnalyzer<SettingsException> {

    /**
     * オブジェクトの生成（Spring Boot が {@code META-INF/spring.factories} から呼び出す）。
     */
    SettingsFailureAnalyzer() {
    }

    /**
     * 起動を止めた例外から、ログに出す説明を作る。
     *
     * @param rootFailure 起動を止めた例外の全体
     * @param cause       その中の {@link SettingsException}
     * @return ログに出す説明（不備の内容と直し方）
     */
    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, SettingsException cause) {
        return new FailureAnalysis("アプリの設定（ams）に不備があります。" + cause.getMessage(),
                "application.yaml か、それを上書きする環境変数（ams.csv.job.time-limit なら AMS_CSV_JOB_TIMELIMIT のように、"
                        + "\".\" を \"_\" に、\"-\" を消して大文字にした名前。Cloud Run ではサービスの環境変数）の値を直してください。",
                cause);
    }
}
