package net.mayuzumi.ams.lecture;

import org.springframework.boot.context.properties.ConfigurationProperties;

import net.mayuzumi.ams.web.SettingsException;

/**
 * 同時に書き込まれたときのやり直しの設定（{@code application.yaml} の {@code ams.db.retry}。{@link ConflictRetry}）。
 *
 * @param maxAttempts トランザクションごと試す回数（最初の 1 回を含む）
 */
@ConfigurationProperties("ams.db.retry")
public record ConflictRetrySettings(int maxAttempts) {

    /**
     * オブジェクトの生成（Spring が {@code application.yaml} から呼び出す、テストでは値を決めて呼ぶ）。
     *
     * @param maxAttempts トランザクションごと試す回数
     * @throws SettingsException 0 以下のとき（設定の間違いで起動を止める）
     */
    public ConflictRetrySettings {
        SettingsException.positive("ams.db.retry.max-attempts", maxAttempts);
    }
}
