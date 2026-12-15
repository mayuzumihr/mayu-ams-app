package net.mayuzumi.ams.tenant;

import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import net.mayuzumi.ams.tenant.UserDirectory.UserRow;

/**
 * ログインしている人を決める。
 *
 * <p>テナントと ID サービスは、ログインに使った接続（ログイン画面の URL と押したボタン）で決まる。
 * ユーザーは、ID サービスのアカウント ID（初回だけ照合の値）で、そのテナントの中だけを探す。
 *
 * <p>断った理由は画面に出さず、ログにだけ残す。ログには、断ったアカウントのメールアドレスやアカウント ID を書かない
 * （テナント・ID サービス・理由だけ。本人の「利用できません」画面には、ログインしたアカウントが出る）。
 */
@Component
class LoginService {

    private static final Logger log = LoggerFactory.getLogger(LoginService.class);

    private final TenantDirectory tenants;
    private final UserDirectory users;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param tenants テナントを探す部品
     * @param users   ログインのためのユーザーの読み書き
     */
    LoginService(TenantDirectory tenants, UserDirectory users) {
        this.tenants = tenants;
        this.users = users;
    }

    /**
     * ID サービスから届いた項目（クレーム）で、ユーザーを決める。
     *
     * <p>アカウント ID があるか、組織のドメイン（hd）が設定と同じか、確認済みのメールアドレスか（設定したときだけ）を確かめ、
     * アカウント ID で結び付いたユーザーを探す。いなければ、初回ログインとして照合の値で探して結び付ける。
     * 決まったときは、ログインした日時と最終アクセス日時を記録する。
     *
     * @param tenant ログインに使った接続のテナント
     * @param idp    ログインに使った ID サービス
     * @param claims ID サービスから届いた項目
     * @return ログインしている人。決まらなければ空（理由はログにだけ書く）
     */
    Optional<CurrentUser> login(TenantContext tenant, IdpConfig idp, Map<String, Object> claims) {
        String subject = subject(idp, claims);
        if (subject == null) {
            log.warn("アカウント ID がありません: tenant={} idp={} claim={}",
                    tenant.tenantCode(), idp.idpCode(), idp.subjectClaim());
            return Optional.empty();
        }
        if (idp.hostedDomain() != null && !idp.hostedDomain().equalsIgnoreCase(claim(claims, "hd"))) {
            log.warn("組織のドメインが一致しません: tenant={} idp={} hd={}",
                    tenant.tenantCode(), idp.idpCode(), claim(claims, "hd"));
            return Optional.empty();
        }
        if (idp.requireEmailVerified() && !"true".equalsIgnoreCase(claim(claims, "email_verified"))) {
            log.warn("メールアドレスが確認されていません: tenant={} idp={}", tenant.tenantCode(), idp.idpCode());
            return Optional.empty();
        }

        Optional<String> userId = users.findUserIdBySubject(tenant, idp.idpCode(), subject)
                .or(() -> firstLogin(tenant, idp, claims, subject));
        Optional<UserRow> user = userId.flatMap(id -> users.findUser(tenant, id));
        user.ifPresent(u -> {
            users.recordLogin(tenant, u.userId(), idp.idpCode());
            users.touch(tenant, u.userId());
        });
        return user.map(u -> toCurrentUser(tenant, u, idp.idpCode()));
    }

    /**
     * 開発用（local）：テナントコードとユーザー ID でユーザーを決める（ID サービスは {@link CurrentUser#LOCAL_IDP}）。
     *
     * @param tenantCode テナントコード
     * @param userId     ユーザー ID
     * @return ログインしている人。テナントかユーザーがいなければ空
     */
    Optional<CurrentUser> loginAs(String tenantCode, String userId) {
        return tenants.findByCode(tenantCode)
                .flatMap(tenant -> users.findUser(tenant, userId)
                        .map(u -> toCurrentUser(tenant, u, CurrentUser.LOCAL_IDP)));
    }

    /**
     * ID サービスから届いた項目のうち、アカウント ID を取り出す。
     *
     * @param idp    ID サービス（どの項目がアカウント ID かは {@code t_tenant_idps.subject_claim}）
     * @param claims ID サービスから届いた項目
     * @return アカウント ID。なければ（空の値も）{@code null}
     */
    static String subject(IdpConfig idp, Map<String, Object> claims) {
        return claim(claims, idp.subjectClaim());
    }

    /**
     * セッションのログインを、今の DB の内容で確認し直す（リクエストのたびに呼ぶ）。
     *
     * <p>ログインの登録やユーザーが削除されていれば空にし、呼ぶ側がログインを終わらせる。
     * 名前や立場の変更は、次のリクエストから反映される。開発用（local）のログインは、登録を確かめない。
     *
     * @param user       セッションに保存されている、ログインしている人
     * @param idpSubject ログインに使ったアカウント ID。今の登録のアカウント ID と違っていても空にする
     *                   （登録を削除して別のアカウントで結び付け直したとき、前のアカウントのログインを終わらせる）。
     *                   {@code null}（この確認を入れる前のセッション）なら、結び付いた登録があるかだけを見る
     * @return 今の DB の内容で作り直した、ログインしている人。続けられなければ空
     */
    Optional<CurrentUser> reload(CurrentUser user, String idpSubject) {
        TenantContext tenant = user.tenant();
        if (!CurrentUser.LOCAL_IDP.equals(user.idpCode())
                && !users.hasLinkedIdentity(tenant, user.userId(), user.idpCode(), idpSubject)) {
            return Optional.empty();
        }
        return users.findUser(tenant, user.userId()).map(u -> toCurrentUser(tenant, u, user.idpCode()));
    }

    /**
     * 最終アクセス日時を更新する（10 分以内に更新していれば書き込まない）。
     *
     * @param user ログインしている人
     */
    void touch(CurrentUser user) {
        users.touch(user.tenant(), user.userId());
    }

    private static CurrentUser toCurrentUser(TenantContext tenant, UserRow u, String idpCode) {
        return new CurrentUser(tenant, u.userId(), u.displayName(), u.email(), idpCode, u.role());
    }

    // 初回ログイン：照合の値で、まだ結び付いていない登録を探し、アカウント ID を保存する
    private Optional<String> firstLogin(TenantContext tenant, IdpConfig idp, Map<String, Object> claims,
            String subject) {
        if (!idp.matchesByClaim()) {
            log.warn("事前に登録されていないアカウントです: tenant={} idp={}", tenant.tenantCode(), idp.idpCode());
            return Optional.empty();
        }
        String matchValue = claim(claims, idp.matchClaim());
        if (matchValue == null) {
            log.warn("照合の項目がありません: tenant={} idp={} claim={}",
                    tenant.tenantCode(), idp.idpCode(), idp.matchClaim());
            return Optional.empty();
        }
        Optional<String> linked = users.linkByMatchValue(tenant, idp.idpCode(), matchValue, subject);
        if (linked.isPresent()) {
            log.info("初回ログインで結び付けました: tenant={} idp={} user={}",
                    tenant.tenantCode(), idp.idpCode(), linked.get());
            return linked;
        }
        // 同時に別のリクエストが結び付けた場合に備えて、もう一度アカウント ID で探す
        Optional<String> again = users.findUserIdBySubject(tenant, idp.idpCode(), subject);
        if (again.isEmpty()) {
            log.warn("登録されていないアカウントです: tenant={} idp={} claim={}",
                    tenant.tenantCode(), idp.idpCode(), idp.matchClaim());
        }
        return again;
    }

    private static String claim(Map<String, Object> claims, String name) {
        Object value = name == null ? null : claims.get(name);
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.isBlank() ? null : text;
    }
}
