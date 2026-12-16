package net.mayuzumi.ams.tenant;

import java.time.Clock;

import jakarta.servlet.http.HttpServletRequest;

import net.mayuzumi.ams.web.SecurityHeaders;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

/**
 * 本番用（local 以外）のセキュリティの設定。アプリ自身が ID サービス（OIDC）でログインさせる。
 *
 * <p>ログイン画面はテナントごと（{@code /login/{テナントコード}}）。セッションは {@code SPRING_SESSION}（DB）で共有する。
 * 操作がなければ {@code server.servlet.session.timeout}（30 分）で、操作を続けていても {@code ams.login.max-duration}
 * （ログインから 8 時間）で、ログインが切れる。
 *
 * <p>ログインしなくても開けるのは、ログインの画面、エラー画面、{@code /actuator/health}（状態だけを返す）、CSS と画像だけ。
 *
 * <p>既定から変えているもの：
 * <ul>
 *   <li>ログインの途中の情報は、合言葉ごとにセッションに置く（{@link PendingLoginRepository}。同じブラウザーの 2 つの画面から同時にログインしても失敗しない）</li>
 *   <li>ログインの失敗の行き先は、理由で分ける（{@link LoginFailureHandler}。登録されていないアカウントだけ「利用できません」）</li>
 *   <li>古くなった画面から送ったフォーム（CSRF のトークンが合わない）は、403 ではなくログイン画面かトップ画面に戻す（{@link StaleFormAccessDeniedHandler}）</li>
 * </ul>
 */
@Configuration
@Profile("!local")
class LoginSecurityConfig {

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     */
    LoginSecurityConfig() {
    }

    /**
     * セキュリティのフィルターの並びを作る。
     *
     * @param http             Spring Security の設定
     * @param oidcUserService  ID サービスでのログインのあとに本人を確認する部品
     * @param login            ログインしている人を決める部品
     * @param registrations    ID サービスへの接続の設定
     * @param settings         ログインの設定（{@code ams.login}。ログインからの上限の時間と、ログインの途中の情報）
     * @return フィルターの並び
     * @throws Exception 設定を作れなかったとき（Spring Security の決まり）
     */
    @Bean
    SecurityFilterChain loginSecurityFilterChain(HttpSecurity http, LoginOidcUserService oidcUserService,
            LoginService login, ClientRegistrationRepository registrations,
            LoginSettings settings) throws Exception {
        SecurityHeaders.apply(http);
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/login", "/login/**", "/error", "/actuator/health", "/css/**", "/img/**",
                                "/favicon.ico", "/favicon.svg")
                        .permitAll()
                        .anyRequest().authenticated())
                .oauth2Login(oauth -> oauth
                        .loginPage("/login")
                        .authorizationEndpoint(endpoint -> endpoint
                                .authorizationRequestResolver(selectAccountResolver(registrations))
                                // ログインの途中の情報は、合言葉ごとにセッションに置く（2 つの画面から同時にログインしても失敗しない）
                                .authorizationRequestRepository(new PendingLoginRepository(Clock.systemUTC(), settings.pending())))
                        .userInfoEndpoint(userInfo -> userInfo.oidcUserService(oidcUserService))
                        // 登録されていないアカウントは「利用できません」、ほかの失敗はログイン画面（すでにログインしていればトップ画面）へ
                        .failureHandler(new LoginFailureHandler())
                        .defaultSuccessUrl("/", true))
                .logout(logout -> logout.logoutSuccessUrl("/login"))
                // 古くなった画面から送ったフォーム（CSRF のトークンが合わない）は、403 ではなく、ログインしていなければログイン画面、していればトップ画面に戻す
                .exceptionHandling(exceptions -> exceptions.accessDeniedHandler(new StaleFormAccessDeniedHandler()))
                // ログインからの上限を先に確かめ（切れたら DB を読まない）、そのあとでユーザーを読み直す
                .addFilterBefore(new LoginTimeLimitFilter(settings.maxDuration(), Clock.systemUTC()), AuthorizationFilter.class)
                .addFilterBefore(new CurrentUserFilter(login), AuthorizationFilter.class);
        return http.build();
    }

    /**
     * ID サービスに {@code prompt=select_account} を渡し、ログインのたびにアカウントを選ばせる部品を作る。
     *
     * <p>ID サービスにログインしたままでも、前のアカウントで自動的に入らないようにする（共用のパソコンなど）。
     * ないテナント・ID サービスの名前（{@code /oauth2/authorization/NOPE.GOOGLE} など）は、ログインを始めず、
     * ほかの URL と同じに扱う（2026-12-10。Spring Security の既定は例外を投げ、500 になっていた）。
     *
     * @param registrations ID サービスへの接続の設定
     * @return ログインの開始の要求を作る部品
     */
    static OAuth2AuthorizationRequestResolver selectAccountResolver(ClientRegistrationRepository registrations) {
        DefaultOAuth2AuthorizationRequestResolver resolver = new DefaultOAuth2AuthorizationRequestResolver(
                registrations, OAuth2AuthorizationRequestRedirectFilter.DEFAULT_AUTHORIZATION_REQUEST_BASE_URI);
        resolver.setAuthorizationRequestCustomizer(builder -> builder
                .additionalParameters(params -> params.put("prompt", "select_account")));
        return new OAuth2AuthorizationRequestResolver() {
            @Override
            public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
                try {
                    return resolver.resolve(request);
                } catch (IllegalArgumentException unknownRegistration) {
                    return null;
                }
            }

            @Override
            public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String clientRegistrationId) {
                return registrations.findByRegistrationId(clientRegistrationId) == null ? null
                        : resolver.resolve(request, clientRegistrationId);
            }
        };
    }
}
