package net.mayuzumi.ams.web;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * アプリが付ける cookie の設定（{@code application.yaml} の {@code ams.cookie}）。
 *
 * <p>cookie ごとのまとまりで期限を持つ。CSV のダウンロードが始まった印の cookie（{@code ams_download}、1 分）は、
 * 画面のスクリプトとのやりとりのための値なので、ここには入れない。
 *
 * @param tenant     最後に開いたテナントのログイン画面の cookie（{@code ams_tenant}。{@code tenant.LoginController}）
 * @param conditions 条件の記憶の cookie（{@code ams_cond_…}。{@link RememberedConditions}）
 */
@ConfigurationProperties("ams.cookie")
public record CookieSettings(Cookie tenant, Cookie conditions) {

    /**
     * オブジェクトの生成（Spring が {@code application.yaml} から呼び出す、テストでは値を決めて呼ぶ）。
     *
     * @param tenant     テナントの cookie の設定
     * @param conditions 条件の記憶の cookie の設定
     * @throws SettingsException 値がないか、0 以下のとき（設定の間違いで起動を止める）
     */
    public CookieSettings {
        SettingsException.positive("ams.cookie.tenant.max-age", SettingsException.required("ams.cookie.tenant", tenant).maxAge());
        SettingsException.positive("ams.cookie.conditions.max-age",
                SettingsException.required("ams.cookie.conditions", conditions).maxAge());
    }

    /**
     * 1 つの cookie の設定。
     *
     * @param maxAge cookie の期限（過ぎるとブラウザーが消す）
     */
    public record Cookie(Duration maxAge) {
    }
}
