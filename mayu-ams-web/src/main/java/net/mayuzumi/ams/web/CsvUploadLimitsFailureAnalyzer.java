package net.mayuzumi.ams.web;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * CSV ファイルのアップロードの上限の設定に不備があって起動が止まったとき、ログに理由と直し方を見やすく出す。
 *
 * <p>Spring Boot の「起動の失敗の分析」（{@code META-INF/spring.factories} で登録）。ログの「APPLICATION FAILED TO START」の
 * Description に不備の内容、Action に直し方を出す（長いスタックトレースの奥の {@code Caused by} まで読まなくてよいように）。
 */
class CsvUploadLimitsFailureAnalyzer extends AbstractFailureAnalyzer<CsvUploadLimitsException> {

    /**
     * オブジェクトの生成（Spring Boot が {@code META-INF/spring.factories} から呼び出す）。
     */
    CsvUploadLimitsFailureAnalyzer() {
    }

    /**
     * 起動を止めた例外から、ログに出す説明を作る。
     *
     * @param rootFailure 起動を止めた例外の全体
     * @param cause       その中の {@link CsvUploadLimitsException}
     * @return ログに出す説明（不備の内容と直し方）
     */
    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, CsvUploadLimitsException cause) {
        return new FailureAnalysis("CSV ファイルのアップロードの上限の設定に不備があります。" + cause.getMessage(),
                "application.yaml（ams.csv.upload・spring.servlet.multipart・server.tomcat.max-http-form-post-size）か、それを上書きする環境変数"
                        + "（AMS_CSV_UPLOAD_LECTURES_MAXBYTES・AMS_CSV_UPLOAD_ATTENDANCES_BULK_MAXROWS など。Cloud Run ではサービスの環境変数）の値を直してください。",
                cause);
    }
}
