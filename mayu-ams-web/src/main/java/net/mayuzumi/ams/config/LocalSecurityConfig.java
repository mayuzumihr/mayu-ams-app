package net.mayuzumi.ams.config;

import java.util.Map;

import net.mayuzumi.ams.web.SecurityHeaders;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Cloud Shell での開発用（local プロファイル）のセキュリティの設定。
 *
 * <p>ID サービスでのログインはせず、すべてのアクセスを通す。ログインしている人は {@code LocalLoginFilter} が、
 * 設定のユーザーとしてログインしたことにする。開発用の起動は {@code 127.0.0.1} だけで待ち受ける（{@code application-local.yaml}）。
 * 本番（Cloud Run）でこの設定を使わないように、起動を止める（{@link #requireNotCloudRun(Map)}）。
 */
@Configuration
@Profile("local")
public class LocalSecurityConfig {

    /**
     * オブジェクトの生成（Spring が呼び出す）。Cloud Run の中なら、起動を止める。
     *
     * @throws IllegalStateException Cloud Run の中で起動したとき
     */
    public LocalSecurityConfig() {
        requireNotCloudRun(System.getenv());
    }

    /**
     * Cloud Run の中でないことを確かめる。
     *
     * <p>Cloud Run には環境変数 {@code K_SERVICE} が設定されるので、それがあれば本番とみなす。
     *
     * @param env 環境変数
     * @throws IllegalStateException {@code K_SERVICE} があるとき（本番で local を使わせない）
     */
    static void requireNotCloudRun(Map<String, String> env) {
        if (env.get("K_SERVICE") != null) {
            throw new IllegalStateException("local プロファイルは Cloud Run では使えません");
        }
    }

    /**
     * すべてのアクセスを通す、セキュリティのフィルターの並びを作る。
     *
     * @param http Spring Security の設定
     * @return フィルターの並び
     * @throws Exception 設定を作れなかったとき（Spring Security の決まり）
     */
    @Bean
    SecurityFilterChain localSecurityFilterChain(HttpSecurity http) throws Exception {
        // ブラウザー向けのヘッダー（CSP など）は、本番と同じにする
        SecurityHeaders.apply(http);
        http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }
}
