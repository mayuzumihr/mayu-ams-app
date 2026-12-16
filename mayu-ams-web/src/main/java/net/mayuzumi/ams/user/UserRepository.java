package net.mayuzumi.ams.user;

import java.sql.Types;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import net.mayuzumi.ams.tenant.Role;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;
import net.mayuzumi.ams.web.SearchKeyword;

/**
 * ユーザー（{@code t_users}）と、ログインに使う ID サービスのアカウント（{@code t_user_identities}）の読み書き。
 *
 * <p>ユーザーの管理の画面（{@link UserController}）と CSV ファイルのアップロードで使う。
 * ログインのときの読み書きは、tenant パッケージの {@code UserDirectory} が行う。
 */
@Repository
class UserRepository {

    /** 削除の結果。 */
    enum RemoveResult {
        /** 削除した。 */
        REMOVED,
        /** そのユーザーがいない。 */
        NOT_FOUND,
        /** 講義担当になっている講義があるので削除しない。 */
        INSTRUCTOR
    }

    /**
     * ID サービスのアカウント（{@code t_user_identities} の 1 行と、ID サービスの表示名）。
     *
     * @param idpCode     ID サービスのコード
     * @param idpName     ID サービスの表示名
     * @param matchValue  初回照合の値（メールアドレスなど。なければ {@code null}）
     * @param idpSubject  結び付いたアカウント ID（まだ結び付いていなければ {@code null}）
     * @param linkedAt    結び付いた日時（なければ {@code null}）
     * @param lastLoginAt 最後にログインした日時（なければ {@code null}）
     * @param demo        デモ用のログイン（方式が DEMO の ID サービス）の登録なら {@code true}。画面からは削除できない
     */
    record IdentityRow(String idpCode, String idpName, String matchValue, String idpSubject,
            LocalDateTime linkedAt, LocalDateTime lastLoginAt, boolean demo) {
    }

    /**
     * テナントの ID サービス（登録の画面の欄を作るのに使う）。
     *
     * @param idpCode    ID サービスのコード
     * @param idpName    ID サービスの表示名
     * @param matchType  初回照合の方法（CLAIM なら照合の値、SUBJECT ならアカウント ID を登録する）
     * @param matchClaim 照合の項目（email など。SUBJECT のときは {@code null}）
     */
    record IdpItem(String idpCode, String idpName, String matchType, String matchClaim) {

        /**
         * 照合の値で結び付ける ID サービスかを判定する。
         *
         * @return 初回照合の方法が CLAIM なら {@code true}
         */
        public boolean matchesByClaim() {
            return "CLAIM".equals(matchType);
        }
    }

    // 立場（t_user_roles）もいっしょに読む
    private static final String SELECT = """
            SELECT u.user_id, u.family_name, u.given_name, u.family_name_kana, u.given_name_kana,
                   u.short_name, u.email, u.last_accessed_at,""" + Role.COLUMNS + """
              FROM t_users u
              JOIN t_user_roles r ON r.tenant_code = u.tenant_code AND r.role_code = u.role_code
            """;

    // ユーザー ID・氏名・フリガナ・略称・メールアドレスで探し、立場で絞る
    private static final String WHERE = """
             WHERE u.tenant_code = :tenant
               AND (:keyword IS NULL OR u.user_id LIKE :keyword OR u.email LIKE :keyword
                    OR u.short_name LIKE :keyword
                    OR CONCAT_WS('', u.family_name, u.given_name) LIKE :keyword
                    OR CONCAT_WS(' ', u.family_name, u.given_name) LIKE :keyword
                    OR CONCAT_WS('', u.family_name_kana, u.given_name_kana) LIKE :keyword
                    OR CONCAT_WS(' ', u.family_name_kana, u.given_name_kana) LIKE :keyword)
               AND (:roleCode IS NULL OR u.role_code = :roleCode)
            """;

    private static final RowMapper<UserRow> USER_ROW = (rs, n) -> new UserRow(rs.getString("user_id"),
            Role.from(rs), rs.getString("family_name"), rs.getString("given_name"), rs.getString("family_name_kana"),
            rs.getString("given_name_kana"), rs.getString("short_name"), rs.getString("email"),
            rs.getObject("last_accessed_at", LocalDateTime.class));

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    UserRepository(TenantJdbc db) {
        this.db = db;
    }

    /**
     * 条件に合うユーザーの数を数える。
     *
     * @param tenant ログインしている人のテナント
     * @param keyword キーワード（ユーザー ID・氏名・略称・メールアドレスで探す。なければ {@code null}）
     * @param role    立場で絞る（なければ {@code null}）
     * @return ユーザーの数
     */
    int count(TenantContext tenant, String keyword, Role role) {
        return db.sql(tenant, "SELECT COUNT(*) FROM t_users u" + WHERE)
                .param("keyword", like(keyword), Types.VARCHAR)
                .param("roleCode", role == null ? null : role.code(), Types.VARCHAR)
                .query(Integer.class)
                .single();
    }

    /**
     * 条件に合うユーザーを、ページの分だけ読む。
     *
     * @param tenant ログインしている人のテナント
     * @param keyword キーワード（{@link #count} と同じ）
     * @param role    立場で絞る（なければ {@code null}）
     * @param offset  読み飛ばす行の数
     * @param limit   読む行の数
     * @return ユーザー（ユーザー ID の順）
     */
    List<UserRow> find(TenantContext tenant, String keyword, Role role, int offset, int limit) {
        return db.sql(tenant, SELECT + WHERE + " ORDER BY u.user_id LIMIT :limit OFFSET :offset")
                .param("keyword", like(keyword), Types.VARCHAR)
                .param("roleCode", role == null ? null : role.code(), Types.VARCHAR)
                .param("limit", limit)
                .param("offset", offset)
                .query(USER_ROW)
                .list();
    }

    /**
     * ユーザー ID でユーザーを読む。
     *
     * @param tenant ログインしている人のテナント
     * @param userId ユーザー ID（大文字・小文字は区別しない）
     * @return ユーザー。いなければ空
     */
    Optional<UserRow> findById(TenantContext tenant, String userId) {
        return db.sql(tenant, SELECT + " WHERE u.tenant_code = :tenant AND u.user_id = :userId")
                .param("userId", userId)
                .query(USER_ROW)
                .optional();
    }

    /**
     * ユーザーを追加する。
     *
     * @param tenant ログインしている人のテナント
     * @param user   追加するユーザー（{@code lastAccessedAt} は使わない）
     * @return 追加したら {@code true}。同じユーザー ID がすでにあれば追加せずに {@code false}
     */
    boolean insert(TenantContext tenant, UserRow user) {
        try {
            return db.sql(tenant, """
                    INSERT INTO t_users
                      (tenant_code, user_id, role_code, family_name, given_name, family_name_kana, given_name_kana,
                       short_name, email)
                    VALUES (:tenant, :userId, :roleCode, :familyName, :givenName, :familyNameKana, :givenNameKana,
                            :shortName, :email)
                    """)
                    .param("userId", user.userId())
                    .param("roleCode", user.role().code())
                    .param("familyName", user.familyName())
                    .param("givenName", user.givenName())
                    .param("familyNameKana", user.familyNameKana(), Types.VARCHAR)
                    .param("givenNameKana", user.givenNameKana(), Types.VARCHAR)
                    .param("shortName", user.shortName(), Types.VARCHAR)
                    .param("email", user.email(), Types.VARCHAR)
                    .update() == 1;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /**
     * 登録のときに、ユーザーといっしょに入れる ID サービスのアカウント（{@code matchValue} か {@code idpSubject} のどちらかを入れる）。
     *
     * @param idpCode    ID サービスのコード
     * @param matchValue 初回照合の値（照合の値で結び付ける ID サービス。そうでなければ {@code null}）
     * @param idpSubject アカウント ID（事前に登録したアカウント ID で照合する ID サービス。そうでなければ {@code null}）
     */
    record NewIdentity(String idpCode, String matchValue, String idpSubject) {
    }

    /**
     * ユーザーの登録の結果。
     *
     * @param status  結果
     * @param idpCode {@link Status#IDENTITY_IN_USE} のとき、使えなかった ID サービスのコード（ほかは {@code null}）
     */
    record CreateResult(Status status, String idpCode) {

        /** 結果の種類。 */
        enum Status {
            /** ユーザーとアカウントを追加した。 */
            CREATED,
            /** 同じユーザー ID がすでにあるので、どれも追加しなかった。 */
            USER_EXISTS,
            /** アカウントの値をほかのユーザーが使っているので、どれも追加しなかった。 */
            IDENTITY_IN_USE
        }
    }

    /**
     * ユーザーと ID サービスのアカウントを、1 つのトランザクションで追加する（登録の 2 ページ目の「登録」）。
     *
     * <p>同じユーザー ID がすでにあるか、アカウントの値をほかのユーザーが使っていれば、どれも追加しない
     * （例外にしないで、トランザクションだけをロールバックにする）。
     *
     * @param tenant ログインしている人のテナント
     * @param user       追加するユーザー
     * @param identities いっしょに追加する ID サービスのアカウント（なくてもよい）
     * @return 登録の結果
     */
    @Transactional
    CreateResult create(TenantContext tenant, UserRow user, List<NewIdentity> identities) {
        if (!insert(tenant, user)) {
            return new CreateResult(CreateResult.Status.USER_EXISTS, null);
        }
        for (NewIdentity identity : identities) {
            if (!addIdentity(tenant, user.userId(), identity.idpCode(), identity.matchValue(), identity.idpSubject())) {
                // 追加したユーザーも取り消す（例外にしないで、トランザクションだけをロールバックにする）
                TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
                return new CreateResult(CreateResult.Status.IDENTITY_IN_USE, identity.idpCode());
            }
        }
        return new CreateResult(CreateResult.Status.CREATED, null);
    }

    /**
     * 調べるユーザー ID のうち、すでに登録されているものを返す（CSV ファイルのチェック）。
     *
     * @param tenant ログインしている人のテナント
     * @param ids    調べるユーザー ID
     * @return 登録されているユーザー ID（小文字にしたもの。大文字・小文字だけが違うものも登録済みとみなす）
     */
    Set<String> existingUserIds(TenantContext tenant, List<String> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        return db.sql(tenant, """
                SELECT user_id
                  FROM t_users
                 WHERE tenant_code = :tenant AND user_id IN (:ids)
                """)
                .param("ids", ids)
                .query(String.class)
                .list()
                .stream()
                .map(id -> id.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
    }

    /**
     * 調べる値のうち、その ID サービスで、すでにだれかのアカウントに使われているものを返す（CSV ファイルのチェック）。
     *
     * @param tenant ログインしている人のテナント
     * @param idpCode ID サービスのコード
     * @param byClaim {@code true} なら照合の値、{@code false} ならアカウント ID を調べる
     * @param values  調べる値
     * @return 使われている値。照合の値は大文字・小文字を区別しないので小文字にして返し、アカウント ID は区別するのでそのまま返す
     */
    Set<String> existingIdentityValues(TenantContext tenant, String idpCode, boolean byClaim, List<String> values) {
        if (values.isEmpty()) {
            return Set.of();
        }
        if (byClaim) {
            return db.sql(tenant, """
                    SELECT match_value
                      FROM t_user_identities
                     WHERE tenant_code = :tenant AND idp_code = :idpCode AND match_value IN (:values)
                    """)
                    .param("idpCode", idpCode)
                    .param("values", values)
                    .query(String.class)
                    .list()
                    .stream()
                    .map(v -> v.toLowerCase(Locale.ROOT))
                    .collect(Collectors.toSet());
        }
        return Set.copyOf(db.sql(tenant, """
                SELECT idp_subject
                  FROM t_user_identities
                 WHERE tenant_code = :tenant AND idp_code = :idpCode AND idp_subject IN (:values)
                """)
                .param("idpCode", idpCode)
                .param("values", values)
                .query(String.class)
                .list());
    }

    /**
     * CSV ファイルのユーザーと ID サービスのアカウントを、1 つのトランザクションでまとめて追加する。
     *
     * <p>1 件でも追加できなければ（チェックのあとで同じユーザー ID・アカウントが登録されたときや、立場が消されて外部キーにかかったとき）、
     * 例外にして 1 件も追加しない（呼ぶ側は「もう一度アップロードしてください」と出す）。
     *
     * @param tenant ログインしている人のテナント
     * @param entries 追加するユーザーとアカウント（{@link UserCsv#check} でチェックしたもの）
     * @throws IdentityInUseException アカウントの値を、DB がほかの行かほかのユーザーと同じとみなしたとき
     * @throws org.springframework.dao.DataAccessException 追加できなかったとき（主キーの重複・外部キーなど）
     */
    @Transactional
    void insertAll(TenantContext tenant, List<UserCsv.Entry> entries) {
        for (UserCsv.Entry entry : entries) {
            UserRow user = entry.user();
            if (!insert(tenant, user)) {
                throw new DuplicateKeyException("ユーザー ID がすでにある：" + user.userId());
            }
            for (NewIdentity identity : entry.identities()) {
                if (!addIdentity(tenant, user.userId(), identity.idpCode(), identity.matchValue(),
                        identity.idpSubject())) {
                    throw new IdentityInUseException(entry, identity);
                }
            }
        }
    }

    /**
     * ユーザーの立場・氏名・フリガナ・略称・メールアドレスを変える（ユーザー ID は変えられない）。
     *
     * <p>ID サービスのアカウントの照合の値は変えない（初回ログインの前にメールアドレスを変えると、新しいメールアドレスではログインできない）。
     *
     * @param tenant ログインしている人のテナント
     * @param user   変えたあとのユーザー（ユーザー ID で行を決める）
     * @return 変えたら {@code true}。いなければ {@code false}
     */
    boolean update(TenantContext tenant, UserRow user) {
        return db.sql(tenant, """
                UPDATE t_users
                   SET role_code = :roleCode, family_name = :familyName, given_name = :givenName,
                       family_name_kana = :familyNameKana, given_name_kana = :givenNameKana,
                       short_name = :shortName, email = :email
                 WHERE tenant_code = :tenant AND user_id = :userId
                """)
                .param("userId", user.userId())
                .param("roleCode", user.role().code())
                .param("familyName", user.familyName())
                .param("givenName", user.givenName())
                .param("familyNameKana", user.familyNameKana(), Types.VARCHAR)
                .param("givenNameKana", user.givenNameKana(), Types.VARCHAR)
                .param("shortName", user.shortName(), Types.VARCHAR)
                .param("email", user.email(), Types.VARCHAR)
                .update() == 1;
    }

    /**
     * ユーザーが講義担当になっている講義の数を数える。
     *
     * @param tenant ログインしている人のテナント
     * @param userId ユーザー ID
     * @return 講義の数
     */
    int countLectures(TenantContext tenant, String userId) {
        return db.sql(tenant, """
                SELECT COUNT(*)
                  FROM t_lecture_instructors
                 WHERE tenant_code = :tenant AND user_id = :userId
                """)
                .param("userId", userId)
                .query(Integer.class)
                .single();
    }

    /**
     * ユーザーを削除する（ID サービスのアカウントもいっしょに）。講義担当になっていれば削除しない。
     *
     * @param tenant ログインしている人のテナント
     * @param userId ユーザー ID
     * @return 削除の結果
     */
    @Transactional
    RemoveResult remove(TenantContext tenant, String userId) {
        // 講義担当かどうかだけ分かればよいので、1 件見つかったところで止める（件数を出す画面は countLectures）
        boolean instructor = db.sql(tenant, """
                SELECT 1
                  FROM t_lecture_instructors
                 WHERE tenant_code = :tenant AND user_id = :userId
                 LIMIT 1
                """)
                .param("userId", userId)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (instructor) {
            return RemoveResult.INSTRUCTOR;
        }
        db.sql(tenant, """
                DELETE FROM t_user_identities
                 WHERE tenant_code = :tenant AND user_id = :userId
                """)
                .param("userId", userId)
                .update();
        int removed = db.sql(tenant, """
                DELETE FROM t_users
                 WHERE tenant_code = :tenant AND user_id = :userId
                """)
                .param("userId", userId)
                .update();
        return removed == 1 ? RemoveResult.REMOVED : RemoveResult.NOT_FOUND;
    }

    /**
     * ユーザーの ID サービスのアカウントを読む。
     *
     * @param tenant ログインしている人のテナント
     * @param userId ユーザー ID
     * @return アカウント（ID サービスの表示順）
     */
    List<IdentityRow> findIdentities(TenantContext tenant, String userId) {
        return db.sql(tenant, """
                SELECT ui.idp_code, ti.idp_name, ui.match_value, ui.idp_subject, ui.linked_at, ui.last_login_at,
                       (tt.protocol = 'DEMO') AS demo
                  FROM t_user_identities ui
                  JOIN t_tenant_idps ti ON ti.tenant_code = ui.tenant_code AND ti.idp_code = ui.idp_code
                  JOIN t_tenant_idp_types tt ON tt.idp_type = ti.idp_type
                 WHERE ui.tenant_code = :tenant AND ui.user_id = :userId
                 ORDER BY ti.display_order, ui.idp_code
                """)
                .param("userId", userId)
                .query(IdentityRow.class)
                .list();
    }

    /**
     * ユーザーデータのダウンロードの 1 件（ID サービスのアカウント）。
     *
     * @param userId     ユーザー ID
     * @param idpCode    ID サービスのコード
     * @param matchValue 初回照合の値（なければ {@code null}）
     * @param idpSubject ID サービスのアカウント ID（まだ結び付いていなければ {@code null}）
     */
    record IdentityValue(String userId, String idpCode, String matchValue, String idpSubject) {
    }

    /**
     * テナントのすべてのユーザーの ID サービスのアカウントを読む（ユーザーデータのダウンロード）。
     *
     * @param tenant ログインしている人のテナント
     * @return アカウント（ユーザー ID・ID サービスのコードの順）
     */
    List<IdentityValue> findAllIdentities(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT ui.user_id, ui.idp_code, ui.match_value, ui.idp_subject
                  FROM t_user_identities ui
                 WHERE ui.tenant_code = :tenant
                 ORDER BY ui.user_id, ui.idp_code
                """)
                .query(IdentityValue.class)
                .list();
    }

    /**
     * テナントの ID サービスのうち、画面と CSV ファイルでアカウントを登録できるものを読む。
     *
     * <p>デモ用のログイン（方式が DEMO）は入れない。デモ用のユーザーとの結び付きは、デモのデータ（DB）でだけ作る
     * （デモを試す人が、ほかのユーザーにデモ用のログインを付けたり、CSV ファイルの欄を見たりしないように）。
     *
     * @param tenant ログインしている人のテナント
     * @return ID サービス（表示順）
     */
    List<IdpItem> findIdps(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT ti.idp_code, ti.idp_name, ti.match_type, ti.match_claim
                  FROM t_tenant_idps ti
                  JOIN t_tenant_idp_types tt ON tt.idp_type = ti.idp_type
                 WHERE ti.tenant_code = :tenant AND tt.protocol <> 'DEMO'
                 ORDER BY ti.display_order, ti.idp_code
                """)
                .query(IdpItem.class)
                .list();
    }

    /**
     * ID サービスのアカウントを登録する。
     *
     * <p>アカウント ID を入れたときは、結び付いた日時を DB の {@code NOW()} にする（照合の値だけなら、初回ログインで結び付く）。
     *
     * @param tenant ログインしている人のテナント
     * @param userId     ユーザー ID
     * @param idpCode    ID サービスのコード
     * @param matchValue 初回照合の値（{@code idpSubject} とどちらかを入れる。なければ {@code null}）
     * @param idpSubject アカウント ID（なければ {@code null}）
     * @return 登録したら {@code true}。同じユーザー・同じ ID サービスの登録があるか、同じ値を別の人が使っていれば登録せずに {@code false}
     */
    boolean addIdentity(TenantContext tenant, String userId, String idpCode, String matchValue, String idpSubject) {
        try {
            return db.sql(tenant, """
                    INSERT INTO t_user_identities (tenant_code, user_id, idp_code, match_value, idp_subject, linked_at)
                    VALUES (:tenant, :userId, :idpCode, :matchValue, :idpSubject,
                            IF(:idpSubject IS NULL, NULL, NOW()))
                    """)
                    .param("userId", userId)
                    .param("idpCode", idpCode)
                    .param("matchValue", matchValue, Types.VARCHAR)
                    .param("idpSubject", idpSubject, Types.VARCHAR)
                    .update() == 1;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    /**
     * ID サービスのアカウントの登録を削除する（その人のその ID サービスでのログインは、次の操作で切れる）。
     *
     * @param tenant ログインしている人のテナント
     * @param userId  ユーザー ID
     * @param idpCode ID サービスのコード
     * @return 削除したら {@code true}。なければ {@code false}
     */
    boolean removeIdentity(TenantContext tenant, String userId, String idpCode) {
        return db.sql(tenant, """
                DELETE FROM t_user_identities
                 WHERE tenant_code = :tenant AND user_id = :userId AND idp_code = :idpCode
                """)
                .param("userId", userId)
                .param("idpCode", idpCode)
                .update() == 1;
    }

    /**
     * ユーザーの ID サービスのアカウントの、登録されている ID サービスのコードを読む。
     *
     * <p>DB は大文字・小文字、全角、末尾の空白などだけが違うコードを同じとみなすので、
     * 画面から来たコードをプログラムで比べる前に、登録されている形に直すために使う。
     *
     * @param tenant  ログインしている人のテナント
     * @param userId  ユーザー ID
     * @param idpCode ID サービスのコード（画面から来たもの）
     * @return 登録されているコード。登録がなければ空
     */
    Optional<String> findIdentityCode(TenantContext tenant, String userId, String idpCode) {
        return db.sql(tenant, """
                SELECT idp_code
                  FROM t_user_identities
                 WHERE tenant_code = :tenant AND user_id = :userId AND idp_code = :idpCode
                """)
                .param("userId", userId)
                .param("idpCode", idpCode)
                .query(String.class)
                .optional();
    }

    // キーワードがなければ null（条件なし）
    private static String like(String keyword) {
        return keyword == null || keyword.isBlank() ? null : SearchKeyword.contains(keyword.strip());
    }
}
