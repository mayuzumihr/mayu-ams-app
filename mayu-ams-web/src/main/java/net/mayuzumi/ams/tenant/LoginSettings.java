package net.mayuzumi.ams.tenant;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import net.mayuzumi.ams.web.SettingsException;

/**
 * ログインの設定（{@code application.yaml} の {@code ams.login}）。
 *
 * <p>本番のセキュリティの設定（{@link LoginSecurityConfig}）だけで使う（開発用の起動〈local〉では使わないが、値は読む）。
 *
 * @param maxDuration ログインしてからこの時間がたつと、操作を続けていてもログインが切れる（{@link LoginTimeLimitFilter}）
 * @param pending     ID サービスでのログインの途中の情報（{@link PendingLoginRepository}）
 */
@ConfigurationProperties("ams.login")
public record LoginSettings(Duration maxDuration, Pending pending) {

    /**
     * オブジェクトの生成（Spring が {@code application.yaml} から呼び出す、テストでは値を決めて呼ぶ）。
     *
     * @param maxDuration ログインからの上限の時間
     * @param pending     ログインの途中の情報の設定
     * @throws SettingsException 値がないか、0 以下のとき（設定の間違いで起動を止める）
     */
    public LoginSettings {
        SettingsException.positive("ams.login.max-duration", maxDuration);
        SettingsException.required("ams.login.pending", pending);
    }

    /**
     * ID サービスでのログインの途中の情報（{@code state}・nonce・PKCE）の設定（{@code ams.login.pending}）。
     *
     * @param maxCount 1 つのセッションに置ける数（超えたら古いものから捨てる）
     * @param maxAge   作ってから使えるまでの時間（過ぎたら使えない）
     */
    public record Pending(int maxCount, Duration maxAge) {

        /**
         * オブジェクトの生成（Spring が {@code application.yaml} から呼び出す、テストでは値を決めて呼ぶ）。
         *
         * @param maxCount 1 つのセッションに置ける数
         * @param maxAge   作ってから使えるまでの時間
         * @throws SettingsException 値がないか、0 以下のとき
         */
        public Pending {
            SettingsException.positive("ams.login.pending.max-count", maxCount);
            SettingsException.positive("ams.login.pending.max-age", maxAge);
        }
    }
}
