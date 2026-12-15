package net.mayuzumi.ams.lecture;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Repository;

import net.mayuzumi.ams.lecture.LectureStudentRepository.AddResult;
import net.mayuzumi.ams.tenant.Permission;
import net.mayuzumi.ams.tenant.Role;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;
import net.mayuzumi.ams.web.SearchKeyword;

/**
 * 講義担当（{@code t_lecture_instructors}、講義のデータを扱える教員）の読み書き。
 *
 * <p>担当以外の講義を見られない立場は、講義担当になっている講義だけを扱える（{@link LectureGuard}）。講義担当の追加・削除は、
 * 役割に「講義担当者を操作できる」（{@code Permission.INSTRUCTORS_ASSIGN}）がある人が、見られる講義で画面からできる。
 * 講義担当の名前には、立場の権限レベルで担当の講義の出席を変えられない人（{@link Permission#OWN_LECTURES_EDIT} ができない人）に
 * {@value #READ_ONLY_MARK} を付ける（{@link #DISPLAY_NAME}。講義の一覧の「担当」と、講義の詳細の講義担当で同じ）。
 */
@Repository
class LectureInstructorRepository {

    /** 担当の講義の出席を変えられない講義担当の名前の後に付ける印。 */
    static final String READ_ONLY_MARK = "（参照のみ）";

    /**
     * 講義担当の画面に出す名前の SQL の式（略称、なければ姓。見るだけの人は {@value #READ_ONLY_MARK} を付ける）。
     *
     * <p>別名 {@code u} の {@code t_users} と、別名 {@code r} の {@code t_user_roles}（{@code u} の立場）をつないで使う。
     * 権限レベルの境目は {@link Role#maxLevel(Permission)} から入れる（レベルの値をここに書かない）。
     * 値はどちらもコードの定数なので、SQL に埋め込む。
     */
    static final String DISPLAY_NAME = """
             CONCAT(COALESCE(u.short_name, u.family_name),
                    CASE WHEN r.permission_level > %d THEN '%s' ELSE '' END)
            """.formatted(Role.maxLevel(Permission.OWN_LECTURES_EDIT), READ_ONLY_MARK);

    private final TenantJdbc db;
    private final ConflictRetry retry;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db    DB の入口
     * @param retry 同時に書き込まれたときにやり直す部品
     */
    LectureInstructorRepository(TenantJdbc db, ConflictRetry retry) {
        this.db = db;
        this.retry = retry;
    }

    /**
     * 講義の講義担当を読む。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @return 講義担当（ユーザー ID の順。名前は略称、なければ姓。見るだけの人は {@value #READ_ONLY_MARK} を付ける）
     */
    List<UserItem> findInstructors(TenantContext tenant, String lectureCode) {
        return db.sql(tenant, """
                SELECT u.user_id,""" + DISPLAY_NAME + """
                 AS display_name
                  FROM t_lecture_instructors li
                  JOIN t_users u ON u.tenant_code = li.tenant_code AND u.user_id = li.user_id
                  JOIN t_user_roles r ON r.tenant_code = u.tenant_code AND r.role_code = u.role_code
                 WHERE li.tenant_code = :tenant AND li.lecture_code = :lectureCode
                 ORDER BY u.user_id
                """)
                .param("lectureCode", lectureCode)
                .query(UserItem.class)
                .list();
    }

    /**
     * ユーザーが講義の講義担当かを判定する。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @param userId      ユーザー ID
     * @return 講義担当なら {@code true}
     */
    boolean isInstructor(TenantContext tenant, String lectureCode, String userId) {
        return db.sql(tenant, """
                SELECT COUNT(*)
                  FROM t_lecture_instructors
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode AND user_id = :userId
                """)
                .param("lectureCode", lectureCode)
                .param("userId", userId)
                .query(Integer.class)
                .single() > 0;
    }

    /**
     * 講義のうち、ユーザーが講義担当のものを読む（学生の出席の一覧で、講義ごとに変えられるかを決める。{@link LectureGuard#editableLectures}）。
     *
     * @param tenant       ログインしている人のテナント
     * @param lectureCodes 講義コード（DB から読んだもの）
     * @param userId       ユーザー ID
     * @return 講義担当の講義の講義コード（大文字にしたもの）
     */
    Set<String> findTaughtAmong(TenantContext tenant, List<String> lectureCodes, String userId) {
        if (lectureCodes.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(db.sql(tenant, """
                SELECT UPPER(lecture_code)
                  FROM t_lecture_instructors
                 WHERE tenant_code = :tenant AND user_id = :userId AND lecture_code IN (:lectureCodes)
                """)
                .param("userId", userId)
                .param("lectureCodes", lectureCodes)
                .query(String.class)
                .list());
    }

    /**
     * 講義担当の追加の候補を探す（講義の詳細の画面で検索したときだけ読む）。
     *
     * <p>講義担当にできる立場（{@code t_user_roles.assignable_as_instructor}）で、まだ担当になっていないユーザーのうち、
     * ユーザー ID・氏名・フリガナ・略称・メールアドレスがキーワードを含むもの。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @param keyword     キーワード
     * @param limit       読む件数の上限（多すぎないように）
     * @return 候補（名前は「氏名（略称）」）
     */
    List<UserItem> searchCandidates(TenantContext tenant, String lectureCode, String keyword, int limit) {
        return db.sql(tenant, """
                SELECT u.user_id,
                       CONCAT(CONCAT_WS(' ', u.family_name, u.given_name),
                              IF(u.short_name IS NULL, '', CONCAT('（', u.short_name, '）'))) AS display_name
                  FROM t_users u
                  JOIN t_user_roles r ON r.tenant_code = u.tenant_code AND r.role_code = u.role_code
                 WHERE u.tenant_code = :tenant AND r.assignable_as_instructor
                   AND (u.user_id LIKE :keyword OR u.email LIKE :keyword OR u.short_name LIKE :keyword
                        OR CONCAT_WS('', u.family_name, u.given_name) LIKE :keyword
                        OR CONCAT_WS(' ', u.family_name, u.given_name) LIKE :keyword
                        OR CONCAT_WS('', u.family_name_kana, u.given_name_kana) LIKE :keyword
                        OR CONCAT_WS(' ', u.family_name_kana, u.given_name_kana) LIKE :keyword)
                   AND NOT EXISTS (SELECT 1 FROM t_lecture_instructors li
                                    WHERE li.tenant_code = u.tenant_code AND li.lecture_code = :lectureCode
                                      AND li.user_id = u.user_id)
                 ORDER BY u.user_id
                 LIMIT :limit
                """)
                .param("lectureCode", lectureCode)
                .param("keyword", SearchKeyword.contains(keyword))
                .param("limit", limit)
                .query(UserItem.class)
                .list();
    }

    /**
     * 講義担当に追加する。同じテナントに存在し、講義担当にできる立場で、まだ担当でないユーザーだけを追加する。
     *
     * <p>ユーザー ID は大文字・小文字を区別しない（DB と同じ）。
     * 同時に追加されて DB が「やり直して」と返したら、やり直す（{@link ConflictRetry}）。先に入った人は「すでに担当」になる。
     * そのために、すでに担当かどうかはロックを取って読む（{@code FOR SHARE}）。MySQL では、ふつうに読むと前のスナップショットのままで、
     * 同時に入ったものが見えず、「0 名を追加」とだけ出てしまう。ロックを取ると、同時に追加した人どうしはデッドロックになり、やり直しで「すでに担当」になる。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @param userIds     追加するユーザー ID（重複は除いてあるもの）
     * @return 追加の結果（{@code alreadyEnrolled} には、すでに担当だったユーザー ID を入れる。
     *         {@code notFound} には、いないか講義担当にできない立場のユーザー ID を入れる）
     */
    AddResult add(TenantContext tenant, String lectureCode, List<String> userIds) {
        return retry.inTransaction(() -> addOnce(tenant, lectureCode, userIds));
    }

    private AddResult addOnce(TenantContext tenant, String lectureCode, List<String> userIds) {
        if (userIds.isEmpty()) {
            return new AddResult(0, List.of(), List.of());
        }
        List<String> assignable = db.sql(tenant, """
                SELECT u.user_id
                  FROM t_users u
                  JOIN t_user_roles r ON r.tenant_code = u.tenant_code AND r.role_code = u.role_code
                 WHERE u.tenant_code = :tenant AND r.assignable_as_instructor AND u.user_id IN (:userIds)
                """)
                .param("userIds", userIds)
                .query(String.class)
                .list();
        List<String> assigned = db.sql(tenant, """
                SELECT user_id
                  FROM t_lecture_instructors
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode AND user_id IN (:userIds)
                 ORDER BY user_id
                   FOR SHARE
                """)
                .param("lectureCode", lectureCode)
                .param("userIds", userIds)
                .query(String.class)
                .list();
        // 存在しないユーザーと、講義担当にできない立場のユーザーは、区別せずに「見つからない」とする
        List<String> notFound = userIds.stream()
                .filter(id -> assignable.stream().noneMatch(a -> a.equalsIgnoreCase(id)))
                .toList();
        if (assignable.size() == assigned.size()) {
            return new AddResult(0, assigned, notFound);
        }

        int added = db.sql(tenant, """
                INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id)
                SELECT l.tenant_code, l.lecture_code, u.user_id
                  FROM t_lectures l
                  JOIN t_users u ON u.tenant_code = l.tenant_code
                  JOIN t_user_roles r ON r.tenant_code = u.tenant_code AND r.role_code = u.role_code
                 WHERE l.tenant_code = :tenant AND l.lecture_code = :lectureCode
                   AND u.user_id IN (:userIds) AND r.assignable_as_instructor
                   AND NOT EXISTS (SELECT 1 FROM t_lecture_instructors li
                                    WHERE li.tenant_code = l.tenant_code AND li.lecture_code = l.lecture_code
                                      AND li.user_id = u.user_id)
                """)
                .param("lectureCode", lectureCode)
                .param("userIds", userIds)
                .update();
        return new AddResult(added, assigned, notFound);
    }

    /**
     * 講義担当から外す。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @param userId      ユーザー ID
     * @return 外したら {@code true}。担当でなければ {@code false}
     */
    boolean remove(TenantContext tenant, String lectureCode, String userId) {
        return db.sql(tenant, """
                DELETE FROM t_lecture_instructors
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode AND user_id = :userId
                """)
                .param("lectureCode", lectureCode)
                .param("userId", userId)
                .update() == 1;
    }
}
