package net.mayuzumi.ams.lecture;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;
import net.mayuzumi.ams.web.SearchKeyword;

/**
 * 講義（{@code t_lectures}）と、講義の年度・属性（{@code t_lecture_attributes}、1 つの講義に 1 行）の読み書き。
 *
 * <p>講義の一覧・詳細・登録・変更・削除と CSV ファイルのアップロードで使う。一覧は、一般教員なら担当の講義だけにする。
 * 講義の年度は {@code t_lecture_attributes.fiscal_year} にあり、履修は外部キーでこの年度を指す（履修者がいる講義の年度は変えられない）。
 */
@Repository
class LectureRepository {

    /** 講義の変更の結果。 */
    enum UpdateResult {
        /** 変えた。 */
        UPDATED,
        /** その講義がない。 */
        NOT_FOUND,
        /** 履修者がいるので年度を変えない（履修は、外部キーで講義の年度を指している）。 */
        YEAR_IN_USE
    }

    /** 講義の削除の結果。 */
    enum RemoveResult {
        /** 削除した。 */
        REMOVED,
        /** その講義がない。 */
        NOT_FOUND,
        /** 履修者か実施日・時限があるので削除しない（出席の記録を消さないため）。 */
        IN_USE
    }

    // 条件に使える属性の列名。SQL に列名を埋め込むので、この形だけ許す
    private static final Pattern ATTR_COLUMN = Pattern.compile("attr_(0[1-9]|10)");

    private static final List<String> ATTR_NAMES = IntStream.rangeClosed(1, 10)
            .mapToObj(i -> "attr_%02d".formatted(i))
            .toList();

    private static final String ATTR_COLUMNS = ATTR_NAMES.stream()
            .map(name -> "la." + name)
            .collect(Collectors.joining(", "));

    private static final String SELECT = """
            SELECT l.lecture_code, l.lecture_name, la.fiscal_year, %s,
                   (SELECT GROUP_CONCAT(%s ORDER BY u.user_id SEPARATOR '、')
                      FROM t_lecture_instructors li
                      JOIN t_users u ON u.tenant_code = li.tenant_code AND u.user_id = li.user_id
                      JOIN t_user_roles r ON r.tenant_code = u.tenant_code AND r.role_code = u.role_code
                     WHERE li.tenant_code = l.tenant_code AND li.lecture_code = l.lecture_code) AS instructor_names
            """.formatted(ATTR_COLUMNS, LectureInstructorRepository.DISPLAY_NAME);

    private static final String FROM = """
              FROM t_lectures l
              LEFT JOIN t_lecture_attributes la
                ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code
            """;

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    LectureRepository(TenantJdbc db) {
        this.db = db;
    }

    /**
     * 条件に合う講義の数を数える。
     *
     * <p>キーワードは、講義コード・講義名で探す（講義名は全角で登録しているので、全角にしたキーワードでも探す）。
     *
     * @param tenant ログインしている人のテナント
     * @param filter 絞り込みの条件
     * @return 講義の数
     */
    int count(TenantContext tenant, LectureFilter filter) {
        Where where = where(filter);
        return db.sql(tenant, "SELECT COUNT(*)" + FROM + where.sql())
                .params(where.params())
                .query(Integer.class)
                .single();
    }

    /**
     * 条件に合う講義を、ページの分だけ読む。
     *
     * @param tenant ログインしている人のテナント
     * @param filter 絞り込みの条件（{@link #count} と同じ）
     * @param offset 読み飛ばす行の数
     * @param limit  読む行の数
     * @return 講義（講義コードの順。講義担当の名前を「、」でつないだものも入れる）
     */
    List<LectureRow> find(TenantContext tenant, LectureFilter filter, int offset, int limit) {
        Where where = where(filter);
        return db.sql(tenant, SELECT + FROM + where.sql() + " ORDER BY l.lecture_code LIMIT :limit OFFSET :offset")
                .params(where.params())
                .param("limit", limit)
                .param("offset", offset)
                .query(LectureRepository::map)
                .list();
    }

    /**
     * 講義コードで講義を読む（扱えるかは確かめない、画面からは {@link LectureGuard#requireView}・{@link LectureGuard#requireEdit} を通す）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（大文字・小文字は区別しない）
     * @return 講義。なければ空
     */
    Optional<LectureRow> findByCode(TenantContext tenant, String lectureCode) {
        return db.sql(tenant, SELECT + FROM + " WHERE l.tenant_code = :tenant AND l.lecture_code = :lectureCode")
                .param("lectureCode", lectureCode)
                .query(LectureRepository::map)
                .optional();
    }

    /**
     * 講義の備考を読む（詳細の画面にだけ出すので、一覧の {@link LectureRow} には入れない）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（大文字・小文字は区別しない）
     * @return 備考。講義がないか、備考がなければ {@code null}
     */
    String findNote(TenantContext tenant, String lectureCode) {
        return db.sql(tenant, """
                SELECT note
                  FROM t_lectures
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                """)
                .param("lectureCode", lectureCode)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    /**
     * テナントの講義の備考を、まとめて読む（講義データのダウンロード。一覧の行には備考がないため）。
     *
     * @param tenant ログインしている人のテナント
     * @return 講義コード（小文字にしたもの）→ 備考（備考のない講義は入れない）
     */
    Map<String, String> findNotes(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT lecture_code, note
                  FROM t_lectures
                 WHERE tenant_code = :tenant AND note IS NOT NULL
                """)
                .query((rs, n) -> Map.entry(rs.getString("lecture_code").toLowerCase(Locale.ROOT),
                        rs.getString("note")))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /**
     * 講義と、講義の年度・属性の行を、1 つのトランザクションで追加する（登録の 2 ページ目の「登録」）。
     *
     * <p>属性を 1 つも選ばなくても、属性の行は作る（年度がこの行にあるので、すべての講義に属性の行がある）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @param lectureName 講義名
     * @param note        備考（なければ {@code null}）
     * @param fiscalYear  講義の年度
     * @param attrValues  属性番号 → 選択肢コード（選ばなかった属性は入れない。その列は NULL にする）
     * @return 追加したら {@code true}。同じ講義コードがすでにあれば、どちらも追加せずに {@code false}
     */
    @Transactional
    boolean insert(TenantContext tenant, String lectureCode, String lectureName, String note, int fiscalYear,
            Map<Integer, String> attrValues) {
        try {
            db.sql(tenant, """
                    INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name, note)
                    VALUES (:tenant, :lectureCode, :lectureName, :note)
                    """)
                    .param("lectureCode", lectureCode)
                    .param("lectureName", lectureName)
                    .param("note", note, Types.VARCHAR)
                    .update();
        } catch (DuplicateKeyException e) {
            return false;
        }
        saveAttributes(tenant, lectureCode, fiscalYear, attrValues);
        return true;
    }

    /**
     * 調べる講義コードのうち、すでに登録されているものを返す（CSV ファイルのチェック）。
     *
     * @param tenant      ログインしている人のテナント
     * @param codes       調べる講義コード
     * @return 登録されている講義コード（小文字にしたもの。大文字・小文字だけが違うものも登録済みとみなす）
     */
    Set<String> existingCodes(TenantContext tenant, List<String> codes) {
        if (codes.isEmpty()) {
            return Set.of();
        }
        return db.sql(tenant, """
                SELECT lecture_code
                  FROM t_lectures
                 WHERE tenant_code = :tenant AND lecture_code IN (:codes)
                """)
                .param("codes", codes)
                .query(String.class)
                .list()
                .stream()
                .map(code -> code.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
    }

    /**
     * CSV ファイルの講義を、1 つのトランザクションでまとめて追加する（講義と講義の属性の行）。
     *
     * <p>1 件でも追加できなければ（チェックのあとで同じ講義コードが登録されたときや、選択肢が消されて外部キーにかかったとき）、
     * 例外にして 1 件も追加しない。
     *
     * @param tenant      ログインしている人のテナント
     * @param entries     追加する講義（{@link LectureCsv#check} でチェックしたもの）
     * @throws org.springframework.dao.DataAccessException 追加できなかったとき（主キーの重複・外部キーなど）
     */
    @Transactional
    void insertAll(TenantContext tenant, List<LectureCsv.Entry> entries) {
        for (LectureCsv.Entry entry : entries) {
            if (!insert(tenant, entry.code(), entry.name(), entry.note(), entry.year(), entry.values())) {
                throw new DuplicateKeyException("講義コードがすでにある：" + entry.code());
            }
        }
    }

    /**
     * 講義名・備考と、講義の年度・属性を変える（講義コードは変えられない）。
     *
     * <p>履修者がいる講義の年度は変えない（履修が外部キーで講義の年度を指しているため。そのときは何も変えない）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @param lectureName 講義名
     * @param note        備考（なければ {@code null}）
     * @param fiscalYear  講義の年度
     * @param attrValues  属性番号 → 選択肢コード（選ばなかった属性は入れない。その列は NULL にする）
     * @return 変更の結果
     */
    @Transactional
    UpdateResult update(TenantContext tenant, String lectureCode, String lectureName, String note, int fiscalYear,
            Map<Integer, String> attrValues) {
        // ほかの年度の履修者がいるかどうかだけ分かればよいので、1 件見つかったところで止める
        boolean enrolledInOtherYear = db.sql(tenant, """
                SELECT 1
                  FROM t_enrollments
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode AND fiscal_year <> :fiscalYear
                 LIMIT 1
                """)
                .param("lectureCode", lectureCode)
                .param("fiscalYear", fiscalYear)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (enrolledInOtherYear) {
            return UpdateResult.YEAR_IN_USE;
        }
        int updated = db.sql(tenant, """
                UPDATE t_lectures
                   SET lecture_name = :lectureName, note = :note
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                """)
                .param("lectureCode", lectureCode)
                .param("lectureName", lectureName)
                .param("note", note, Types.VARCHAR)
                .update();
        if (updated != 1) {
            return UpdateResult.NOT_FOUND;
        }
        saveAttributes(tenant, lectureCode, fiscalYear, attrValues);
        return UpdateResult.UPDATED;
    }

    /**
     * 講義の年度・属性の行を保存する（なければ追加、あれば置き換え、1 つの講義に 1 行だけ〈uq_lecture_attributes_lecture〉なので、
     * 年度を変えたときも同じ行を置き換える）。
     * attrValues は属性番号 → 選択肢コード（選ばなかった属性は入れない。NULL にする）
     */
    private void saveAttributes(TenantContext tenant, String lectureCode, int fiscalYear,
            Map<Integer, String> attrValues) {
        String values = ATTR_NAMES.stream().map(name -> ":" + name).collect(Collectors.joining(", "));
        String updates = ATTR_NAMES.stream()
                .map(name -> name + " = VALUES(" + name + ")")
                .collect(Collectors.joining(", "));
        JdbcClient.StatementSpec statement = db.sql(tenant,
                "INSERT INTO t_lecture_attributes (tenant_code, lecture_code, fiscal_year, "
                        + String.join(", ", ATTR_NAMES) + ")"
                        + " VALUES (:tenant, :lectureCode, :fiscalYear, " + values + ")"
                        + " ON DUPLICATE KEY UPDATE fiscal_year = VALUES(fiscal_year), " + updates)
                .param("lectureCode", lectureCode)
                .param("fiscalYear", fiscalYear);
        for (int attrNo = 1; attrNo <= 10; attrNo++) {
            statement = statement.param(ATTR_NAMES.get(attrNo - 1), attrValues.get(attrNo), Types.VARCHAR);
        }
        statement.update();
    }

    /**
     * 講義を削除する。講義担当と講義の属性もいっしょに削除する。
     *
     * <p>履修者か実施日・時限があれば削除しない（出席はどちらかがないと作れないので、出席があれば必ずここで止まる）。
     * 確かめてから消すので、そのあいだに別の人が履修者を足すと外部キーで止まる（操作者の責任とすると決めた）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @return 削除の結果
     */
    @Transactional
    RemoveResult remove(TenantContext tenant, String lectureCode) {
        // あるかどうかだけ分かればよいので、どちらも 1 件見つかったところで止める
        boolean enrolled = db.sql(tenant, """
                SELECT 1
                  FROM t_enrollments
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                 LIMIT 1
                """)
                .param("lectureCode", lectureCode)
                .query(Integer.class)
                .optional()
                .isPresent();
        boolean used = enrolled || db.sql(tenant, """
                SELECT 1
                  FROM t_lecture_periods
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                 LIMIT 1
                """)
                .param("lectureCode", lectureCode)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (used) {
            return RemoveResult.IN_USE;
        }
        db.sql(tenant, """
                DELETE FROM t_lecture_instructors
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                """)
                .param("lectureCode", lectureCode)
                .update();
        db.sql(tenant, """
                DELETE FROM t_lecture_attributes
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                """)
                .param("lectureCode", lectureCode)
                .update();
        int removed = db.sql(tenant, """
                DELETE FROM t_lectures
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                """)
                .param("lectureCode", lectureCode)
                .update();
        return removed == 1 ? RemoveResult.REMOVED : RemoveResult.NOT_FOUND;
    }

    private record Where(String sql, Map<String, Object> params) {
    }

    // 文字列をつなぐときは、つなぎ目の空白を忘れないように、各部分を空白で始める
    private static Where where(LectureFilter filter) {
        StringBuilder sql = new StringBuilder(" WHERE l.tenant_code = :tenant");
        Map<String, Object> params = new HashMap<>();
        if (filter.keyword() != null && !filter.keyword().isBlank()) {
            // 講義名は全角で登録しているので、入力のままと全角にしたものの両方で探す
            sql.append(" AND (l.lecture_code LIKE :keyword OR l.lecture_name LIKE :keyword"
                    + " OR l.lecture_name LIKE :keywordWide)");
            params.put("keyword", SearchKeyword.contains(filter.keyword()));
            params.put("keywordWide", SearchKeyword.contains(SearchKeyword.toFullWidth(filter.keyword())));
        }
        if (filter.viewerUserId() != null) {
            // 教員：担当の講義だけ
            sql.append(" AND EXISTS (SELECT 1 FROM t_lecture_instructors vi"
                    + " WHERE vi.tenant_code = l.tenant_code AND vi.lecture_code = l.lecture_code"
                    + " AND vi.user_id = :viewer)");
            params.put("viewer", filter.viewerUserId());
        }
        filter.attrValues().forEach((column, value) -> {
            if (!ATTR_COLUMN.matcher(column).matches()) {
                throw new IllegalArgumentException("属性の列名が不正です: " + column);
            }
            sql.append(" AND la.").append(column).append(" = :").append(column);
            params.put(column, value);
        });
        return new Where(sql.toString(), params);
    }

    private static LectureRow map(ResultSet rs, int rowNum) throws SQLException {
        List<String> attrs = new ArrayList<>(10);
        for (int i = 1; i <= 10; i++) {
            attrs.add(rs.getString("attr_%02d".formatted(i)));
        }
        return new LectureRow(rs.getString("lecture_code"), rs.getString("lecture_name"),
                rs.getObject("fiscal_year", Integer.class),
                Collections.unmodifiableList(attrs), rs.getString("instructor_names"));
    }
}
