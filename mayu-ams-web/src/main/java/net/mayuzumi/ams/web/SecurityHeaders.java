package net.mayuzumi.ams.web;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.header.writers.CrossOriginOpenerPolicyHeaderWriter.CrossOriginOpenerPolicy;
import org.springframework.security.web.header.writers.CrossOriginResourcePolicyHeaderWriter.CrossOriginResourcePolicy;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

/**
 * すべての応答に付ける、ブラウザー向けのセキュリティのヘッダー。
 *
 * <p>本番のセキュリティの設定と、開発用の起動の設定の両方で使う（開発用の起動でも同じヘッダーにして、
 * 画面を変えたときに、本番と同じ条件で確かめられるようにする）。
 * Spring Security の既定のヘッダー（{@code X-Frame-Options: DENY}・{@code X-Content-Type-Options: nosniff}・
 * {@code Strict-Transport-Security}・{@code Cache-Control: no-store}）は、そのまま付く。
 */
public final class SecurityHeaders {

    /**
     * {@code Content-Security-Policy} の値。
     *
     * <p>スクリプト・CSS・画像・送信先を、このアプリ自身（{@code 'self'}）だけにする。
     * HTML の中に書いたスクリプト（{@code <script>} の中身、{@code onclick} など）と {@code style} 属性は動かない。
     * そのため、テンプレートには書かず、{@code static/js}・{@code static/css} のファイルに置く
     * （確認のダイアログは {@code confirm.js} の {@code data-confirm-submit}・{@code data-confirm-click}）。
     * 画像の {@code data:} は、Pico CSS が部品のアイコンに使う。
     */
    public static final String CONTENT_SECURITY_POLICY = "default-src 'self'; script-src 'self'; style-src 'self'; "
            + "img-src 'self' data:; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'";

    /**
     * {@code Permissions-Policy} の値。
     *
     * <p>このアプリが使わないブラウザーの機能（カメラ・マイク・位置情報・支払い・USB）を、使えなくする。
     */
    public static final String PERMISSIONS_POLICY = "camera=(), microphone=(), geolocation=(), payment=(), usb=()";

    private SecurityHeaders() {
    }

    /**
     * セキュリティのヘッダーを足す。
     *
     * <p>足すのは {@code Content-Security-Policy}（{@link #CONTENT_SECURITY_POLICY}）、
     * {@code Referrer-Policy: same-origin}（ほかのサイトへ移るとき、学籍番号・講義コードを含む今の URL を伝えない）、
     * {@code Permissions-Policy}（{@link #PERMISSIONS_POLICY}）、
     * {@code Cross-Origin-Opener-Policy: same-origin}（ほかのサイトの画面と、ウィンドウの参照〈{@code window.opener} など〉でつながらないようにする）、
     * {@code Cross-Origin-Resource-Policy: same-origin}（ほかのサイトの画面から、このアプリの応答〈画像・スクリプト・CSV など〉を読み込ませない）。
     * COOP・CORP は 2026-12-10 に足した（利用者の指示）。ID サービスのログインはポップアップではなく画面ごと移るので、COOP の影響を受けない。
     *
     * @param http セキュリティの設定
     * @throws Exception 設定できなかったとき
     */
    public static void apply(HttpSecurity http) throws Exception {
        http.headers(headers -> headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.SAME_ORIGIN))
                .permissionsPolicyHeader(permissions -> permissions.policy(PERMISSIONS_POLICY))
                .crossOriginOpenerPolicy(coop -> coop.policy(CrossOriginOpenerPolicy.SAME_ORIGIN))
                .crossOriginResourcePolicy(corp -> corp.policy(CrossOriginResourcePolicy.SAME_ORIGIN)));
    }
}
