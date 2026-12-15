package net.mayuzumi.ams.tenant;

import java.sql.Types;
import java.util.Optional;

import org.springframework.stereotype.Component;

/**
 * ログインのための {@code t_users} と {@code t_user_identities} の読み書き。
 *
 * <p>ユーザーの管理の画面の読み書きは {@code UserRepository}（user パッケージ）で行い、ここはログインの確認に要るものだけを扱う。
 */
@Component
class UserDirectory {

    /**
     * {@code t_users} の 1 行（ログインに使う列だけ）と、その立場（{@code t_user_roles}）。
     *
     * @param userId     ユーザー ID
     * @param familyName 姓
     * @param shortName  略称（なければ {@code null}）
     * @param email      連絡用のメールアドレス
     * @param role       立場
     */
    record UserRow(String userId, String familyName, String shortName, String email, Role role) {

        /**
         * 画面に出す名前を返す。
         *
         * @return 略称。なければ姓
         */
        String displayName() {
            return shortName != null ? shortName : familyName;
        }
    }

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    UserDirectory(TenantJdbc db) {
        this.db = db;
    }

    /**
     * ユーザー ID でユーザーと立場を読む。
     *
     * @param tenant テナント
     * @param userId ユーザー ID
     * @return ユーザー。テナントにいなければ空
     */
    Optional<UserRow> findUser(TenantContext tenant, String userId) {
        return db.sql(tenant, """
                SELECT u.user_id, u.family_name, u.short_name, u.email,""" + Role.COLUMNS + """
                  FROM t_users u
                  JOIN t_user_roles r ON r.tenant_code = u.tenant_code AND r.role_code = u.role_code
                 WHERE u.tenant_code = :tenant AND u.user_id = :userId
                """)
                .param("userId", userId)
                .query((rs, n) -> new UserRow(rs.getString("user_id"), rs.getString("family_name"),
                        rs.getString("short_name"), rs.getString("email"), Role.from(rs)))
                .optional();
    }

    /**
     * ID サービスのアカウント ID で、結び付いたユーザーを探す（2 回目以降のログイン）。
     *
     * @param tenant  テナント
     * @param idpCode ID サービスのコード
     * @param subject ID サービスのアカウント ID（{@code t_user_identities.idp_subject} と比べる）
     * @return 結び付いたユーザーのユーザー ID。結び付いていなければ空
     */
    Optional<String> findUserIdBySubject(TenantContext tenant, String idpCode, String subject) {
        return db.sql(tenant, """
                SELECT user_id
                  FROM t_user_identities
                 WHERE tenant_code = :tenant AND idp_code = :idpCode AND idp_subject = :subject
                """)
                .param("idpCode", idpCode)
                .param("subject", subject)
                .query(String.class)
                .optional();
    }

    /**
     * 初回照合：まだ結び付いていない登録を照合の値で探し、アカウント ID を保存する。
     *
     * <p>保存のときも「まだ結び付いていない」ことを条件にするので、同時に 2 つのログインが同じ登録を結び付けることはない。
     *
     * @param tenant     テナント
     * @param idpCode    ID サービスのコード
     * @param matchValue 照合の値（ID サービスから届いた、照合の項目の値。メールアドレスなど）
     * @param subject    保存するアカウント ID
     * @return 結び付けたユーザーのユーザー ID。見つからないとき、または同時に別のログインが結び付けたときは空
     */
    Optional<String> linkByMatchValue(TenantContext tenant, String idpCode, String matchValue, String subject) {
        Optional<String> userId = db.sql(tenant, """
                SELECT user_id
                  FROM t_user_identities
                 WHERE tenant_code = :tenant AND idp_code = :idpCode
                   AND match_value = :matchValue AND idp_subject IS NULL
                """)
                .param("idpCode", idpCode)
                .param("matchValue", matchValue)
                .query(String.class)
                .optional();
        if (userId.isEmpty()) {
            return Optional.empty();
        }
        int updated = db.sql(tenant, """
                UPDATE t_user_identities SET idp_subject = :subject, linked_at = NOW()
                 WHERE tenant_code = :tenant AND idp_code = :idpCode AND user_id = :userId AND idp_subject IS NULL
                """)
                .param("subject", subject)
                .param("idpCode", idpCode)
                .param("userId", userId.get())
                .update();
        return updated == 1 ? userId : Optional.empty();
    }

    /**
     * ログインの登録（結び付いたもの）がまだあるかを判定する。削除されていれば、呼ぶ側がログインを終わらせる。
     *
     * @param tenant     テナント
     * @param userId     ユーザー ID
     * @param idpCode    ログインに使った ID サービスのコード
     * @param idpSubject ログインに使ったアカウント ID。分かっていれば、登録のアカウント ID が同じときだけ「ある」とする。
     *                   {@code null}（この確認を入れる前のセッション）なら、結び付いた登録があるかだけを見る
     * @return 登録があれば {@code true}
     */
    boolean hasLinkedIdentity(TenantContext tenant, String userId, String idpCode, String idpSubject) {
        return db.sql(tenant, """
                SELECT COUNT(*)
                  FROM t_user_identities
                 WHERE tenant_code = :tenant AND user_id = :userId AND idp_code = :idpCode
                   AND idp_subject IS NOT NULL AND (:idpSubject IS NULL OR idp_subject = :idpSubject)
                """)
                .param("userId", userId)
                .param("idpCode", idpCode)
                .param("idpSubject", idpSubject, Types.VARCHAR)
                .query(Integer.class)
                .single() > 0;
    }

    /**
     * ログインした日時（{@code t_user_identities.last_login_at}）を、DB の {@code NOW()} にする。
     *
     * @param tenant  テナント
     * @param userId  ユーザー ID
     * @param idpCode ログインに使った ID サービスのコード
     */
    void recordLogin(TenantContext tenant, String userId, String idpCode) {
        db.sql(tenant, """
                UPDATE t_user_identities SET last_login_at = NOW()
                 WHERE tenant_code = :tenant AND user_id = :userId AND idp_code = :idpCode
                """)
                .param("userId", userId)
                .param("idpCode", idpCode)
                .update();
    }

    /**
     * 最終アクセス日時（{@code t_users.last_accessed_at}）を、DB の {@code NOW()} にする。
     *
     * <p>リクエストのたびに書き込まないように、10 分以内に更新していれば書き込まない。
     *
     * @param tenant テナント
     * @param userId ユーザー ID
     */
    void touch(TenantContext tenant, String userId) {
        db.sql(tenant, """
                UPDATE t_users SET last_accessed_at = NOW()
                 WHERE tenant_code = :tenant AND user_id = :userId
                   AND (last_accessed_at IS NULL OR last_accessed_at < NOW() - INTERVAL 10 MINUTE)
                """)
                .param("userId", userId)
                .update();
    }
}
