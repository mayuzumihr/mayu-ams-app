package net.mayuzumi.ams.web;

/**
 * CSV ファイルのアップロードの上限の設定（{@code ams.csv.upload} と {@code spring.servlet.multipart}）に不備があるときの例外。
 *
 * <p>{@link CsvUploadLimits} と {@link CsvUploadLimitsCheck} が起動のときに投げ、アプリの起動を止める。
 * ログには {@link CsvUploadLimitsFailureAnalyzer} が、スタックトレースの代わりに理由と直し方を見やすく出す。
 */
public class CsvUploadLimitsException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    /**
     * オブジェクトの生成（{@link CsvUploadLimits} と {@link CsvUploadLimitsCheck} が呼び出す）。
     *
     * @param message 不備の内容（どの設定をどう直すか）
     */
    public CsvUploadLimitsException(String message) {
        super(message);
    }
}
