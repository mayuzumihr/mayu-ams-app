package net.mayuzumi.ams.accesslog;

import org.springframework.boot.context.properties.ConfigurationProperties;

import net.mayuzumi.ams.web.SettingsException;

/**
 * アクセスログの設定（{@code application.yaml} の {@code ams.access-log}）。
 *
 * @param retentionDays 記録を残す日数。過ぎた記録は、そのテナントでだれかがログインしたときに消す
 */
@ConfigurationProperties("ams.access-log")
public record AccessLogSettings(int retentionDays) {

    /**
     * オブジェクトの生成（Spring が {@code application.yaml} から呼び出す、テストでは値を決めて呼ぶ）。
     *
     * @param retentionDays 記録を残す日数
     * @throws SettingsException 値がないか、0 以下のとき（設定の間違いで起動を止める）
     */
    public AccessLogSettings {
        SettingsException.positive("ams.access-log.retention-days", retentionDays);
    }
}
