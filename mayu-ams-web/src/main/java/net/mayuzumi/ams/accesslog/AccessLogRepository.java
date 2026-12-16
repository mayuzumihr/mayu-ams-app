package net.mayuzumi.ams.accesslog;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.sql.Types;
import java.util.List;

import org.springframework.stereotype.Repository;

import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;

/**
 * アクセスログ（{@code t_access_logs}）の読み書き。
 *
 * <p>日時は DB の {@code NOW()}（日本時間）で記録する。期間の条件は「開始日の 0 時から、終了日の翌日の 0 時より前」。
 */
@Repository
class AccessLogRepository {

    /**
     * 記録する 1 件。
     *
     * @param sessionHash セッションの印（なければ {@code null}）
     * @param userId      ユーザー ID
     * @param roleCode    そのときの立場コード
     * @param idpCode     ログインに使った ID サービスのコード
     * @param eventType   種類
     * @param httpMethod  HTTP のメソッド
     * @param pathPattern 画面（URL の形。値は入れない）
     * @param httpStatus  HTTP の状態コード
     */
    record Entry(String sessionHash, String userId, String roleCode, String idpCode, AccessEventType eventType,
            String httpMethod, String pathPattern, int httpStatus) {
    }

    /**
     * 日ごとの集計の 1 行。
     *
     * @param day     日付
     * @param logins  ログインの数
     * @param visits  訪問の数（セッションの数）
     * @param users   ユーザーの数
     * @param views   画面を見た数
     * @param changes 変えた数（フォームの送信）
     */
    record DailyRow(LocalDate day, int logins, int visits, int users, int views, int changes) {
    }

    /**
     * 名前ごとの数（ログインのボタン・画面）。
     *
     * @param name  名前
     * @param count 数
     */
    record CountRow(String name, int count) {
    }

    /**
     * 一覧の 1 行。
     *
     * @param accessedAt  日時
     * @param userId      ユーザー ID
     * @param userName    ユーザーの名前（ユーザーが削除されていれば {@code null}）
     * @param roleCode    そのときの立場コード
     * @param idpName     ログインに使った ID サービスの名前（なければコード）
     * @param eventType   種類（LOGIN / VIEW / CHANGE）
     * @param httpMethod  HTTP のメソッド
     * @param pathPattern 画面
     * @param httpStatus  HTTP の状態コード
     */
    record LogRow(LocalDateTime accessedAt, String userId, String userName, String roleCode, String idpName,
            String eventType, String httpMethod, String pathPattern, int httpStatus) {
    }

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    AccessLogRepository(TenantJdbc db) {
        this.db = db;
    }

    /**
     * 1 件記録する。
     *
     * @param tenant ログインしている人のテナント
     * @param entry  記録する内容
     */
    void insert(TenantContext tenant, Entry entry) {
        db.sql(tenant, """
                INSERT INTO t_access_logs (tenant_code, session_hash, user_id, role_code, idp_code, event_type,
                                           http_method, path_pattern, http_status)
                VALUES (:tenant, :sessionHash, :userId, :roleCode, :idpCode, :eventType,
                        :httpMethod, :pathPattern, :httpStatus)
                """)
                .param("sessionHash", entry.sessionHash(), Types.CHAR)
                .param("userId", entry.userId(), Types.VARCHAR)
                .param("roleCode", entry.roleCode(), Types.VARCHAR)
                .param("idpCode", entry.idpCode(), Types.VARCHAR)
                .param("eventType", entry.eventType().name())
                .param("httpMethod", entry.httpMethod())
                .param("pathPattern", entry.pathPattern())
                .param("httpStatus", entry.httpStatus())
                .update();
    }

    /**
     * 保存の期間を過ぎた記録を消す（ログインのたびに、そのテナントの分だけ。一度に消すのは決まった数まで）。
     *
     * @param tenant        ログインしている人のテナント
     * @param retentionDays 保存の日数
     * @return 消した数
     */
    int deleteOlderThan(TenantContext tenant, int retentionDays) {
        return db.sql(tenant, """
                DELETE FROM t_access_logs
                 WHERE tenant_code = :tenant AND accessed_at < NOW() - INTERVAL :days DAY
                 ORDER BY accessed_at
                 LIMIT 10000
                """)
                .param("days", retentionDays)
                .update();
    }

    /**
     * 日ごとの集計（新しい日から）。記録のない日は入らない。
     *
     * @param tenant ログインしている人のテナント
     * @param from   開始日
     * @param to     終了日（この日を含む）
     * @return 日ごとの数
     */
    List<DailyRow> daily(TenantContext tenant, LocalDate from, LocalDate to) {
        return db.sql(tenant, """
                SELECT DATE(accessed_at) AS day,
                       SUM(event_type = 'LOGIN') AS logins,
                       COUNT(DISTINCT session_hash) AS visits,
                       COUNT(DISTINCT user_id) AS users,
                       SUM(event_type = 'VIEW') AS views,
                       SUM(event_type = 'CHANGE') AS changes
                  FROM t_access_logs
                 WHERE tenant_code = :tenant AND accessed_at >= :from AND accessed_at < :toNext
                 GROUP BY DATE(accessed_at)
                 ORDER BY day DESC
                """)
                .param("from", from)
                .param("toNext", to.plusDays(1))
                .query(DailyRow.class)
                .list();
    }

    /**
     * ログインの数を、ボタン（ID サービス）ごとに数える（多い順）。
     *
     * @param tenant ログインしている人のテナント
     * @param from   開始日
     * @param to     終了日（この日を含む）
     * @return ID サービスの名前（消された ID サービスはコード）ごとの数
     */
    List<CountRow> loginsByIdp(TenantContext tenant, LocalDate from, LocalDate to) {
        return db.sql(tenant, """
                SELECT COALESCE(i.idp_name, a.idp_code, '（不明）') AS name, COUNT(*) AS count
                  FROM t_access_logs a
                  LEFT JOIN t_tenant_idps i ON i.tenant_code = a.tenant_code AND i.idp_code = a.idp_code
                 WHERE a.tenant_code = :tenant AND a.event_type = 'LOGIN'
                   AND a.accessed_at >= :from AND a.accessed_at < :toNext
                 GROUP BY COALESCE(i.idp_name, a.idp_code, '（不明）')
                 ORDER BY count DESC, name
                """)
                .param("from", from)
                .param("toNext", to.plusDays(1))
                .query(CountRow.class)
                .list();
    }

    /**
     * よく見られた画面（見た数の多い順）。
     *
     * @param tenant ログインしている人のテナント
     * @param from   開始日
     * @param to     終了日（この日を含む）
     * @param limit  最大の数
     * @return 画面（URL の形）ごとの数
     */
    List<CountRow> topScreens(TenantContext tenant, LocalDate from, LocalDate to, int limit) {
        return db.sql(tenant, """
                SELECT path_pattern AS name, COUNT(*) AS count
                  FROM t_access_logs
                 WHERE tenant_code = :tenant AND event_type = 'VIEW'
                   AND accessed_at >= :from AND accessed_at < :toNext
                 GROUP BY path_pattern
                 ORDER BY count DESC, name
                 LIMIT :limit
                """)
                .param("from", from)
                .param("toNext", to.plusDays(1))
                .param("limit", limit)
                .query(CountRow.class)
                .list();
    }

    /**
     * 記録の一覧（新しい順）。
     *
     * @param tenant    ログインしている人のテナント
     * @param from      開始日
     * @param to        終了日（この日を含む）
     * @param userId    ユーザー ID で絞る（なければ {@code null}）
     * @param eventType 種類で絞る（なければ {@code null}）
     * @param limit     最大の数
     * @return 記録
     */
    List<LogRow> find(TenantContext tenant, LocalDate from, LocalDate to, String userId, AccessEventType eventType,
            int limit) {
        return db.sql(tenant, """
                SELECT a.accessed_at, a.user_id,
                       CASE WHEN u.user_id IS NULL THEN NULL ELSE CONCAT(u.family_name, ' ', u.given_name) END AS user_name,
                       a.role_code, COALESCE(i.idp_name, a.idp_code) AS idp_name,
                       a.event_type, a.http_method, a.path_pattern, a.http_status
                  FROM t_access_logs a
                  LEFT JOIN t_users u ON u.tenant_code = a.tenant_code AND u.user_id = a.user_id
                  LEFT JOIN t_tenant_idps i ON i.tenant_code = a.tenant_code AND i.idp_code = a.idp_code
                 WHERE a.tenant_code = :tenant AND a.accessed_at >= :from AND a.accessed_at < :toNext
                   AND (:userId IS NULL OR a.user_id = :userId)
                   AND (:eventType IS NULL OR a.event_type = :eventType)
                 ORDER BY a.accessed_at DESC, a.log_id DESC
                 LIMIT :limit
                """)
                .param("from", from)
                .param("toNext", to.plusDays(1))
                .param("userId", userId, Types.VARCHAR)
                .param("eventType", eventType == null ? null : eventType.name(), Types.VARCHAR)
                .param("limit", limit)
                .query(LogRow.class)
                .list();
    }
}
