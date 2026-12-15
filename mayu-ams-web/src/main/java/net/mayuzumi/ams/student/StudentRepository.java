package net.mayuzumi.ams.student;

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

import net.mayuzumi.ams.attribute.AttributeMatch;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;
import net.mayuzumi.ams.web.SearchKeyword;

/**
 * 学生（{@code t_students}）と、学生の年度ごとの属性（{@code t_student_attributes}）の読み書き。
 *
 * <p>学生の一覧・詳細・登録・変更・削除と CSV ファイルのアップロードで使う。
 * 一般教員（見る人のユーザー ID を渡したとき）は、担当の講義の履修者だけを扱う。
 * 属性の行は年度ごとに 1 行で、履修は外部キーでその年度の行を指す（その年度の講義を履修している年度の属性は削除できない）。
 */
@Repository
class StudentRepository {

    /** 学生の削除の結果。 */
    enum RemoveResult {
        /** 削除した。 */
        REMOVED,
        /** その学生がいない。 */
        NOT_FOUND,
        /** 履修している講義があるので削除しない（出席の記録を消さないため）。 */
        ENROLLED
    }

    /** 年度の属性の削除の結果。 */
    enum YearRemoveResult {
        /** 削除した。 */
        REMOVED,
        /** その年度の属性の行がない。 */
        NOT_FOUND,
        /** その年度の講義を履修しているので削除しない（履修は、外部キーでその年度の学生の属性の行を指している）。 */
        ENROLLED
    }

    private static final List<String> ATTR_NAMES = IntStream.rangeClosed(1, 10)
            .mapToObj(i -> "attr_%02d".formatted(i))
            .toList();

    // 履修している講義の、講義の属性の列（la.attr_01〜la.attr_10）
    private static final String LECTURE_ATTR_COLUMNS = ATTR_NAMES.stream()
            .map(name -> "la." + name)
            .collect(Collectors.joining(", "));

    // 条件に使える属性の列名。SQL に列名を埋め込むので、この形だけ許す
    private static final Pattern ATTR_COLUMN = Pattern.compile("attr_(0[1-9]|10)");

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    StudentRepository(TenantJdbc db) {
        this.db = db;
    }

    /**
     * 条件に合う学生の数を数える。
     *
     * @param tenant ログインしている人のテナント
     * @param filter 絞り込みの条件
     * @return 学生の数
     */
    int count(TenantContext tenant, StudentFilter filter) {
        Query query = query(filter);
        return db.sql(tenant, "SELECT COUNT(*)" + query.sql())
                .params(query.params())
                .param("keyword", like(filter.keyword()), Types.VARCHAR)
                .param("viewerUserId", filter.viewerUserId(), Types.VARCHAR)
                .query(Integer.class)
                .single();
    }

    /**
     * 条件に合う学生を、ページの分だけ読む。
     *
     * @param tenant ログインしている人のテナント
     * @param filter 絞り込みの条件
     * @param offset 読み飛ばす行の数
     * @param limit  読む行の数
     * @return 学生と、条件に合う年度のうちいちばん新しい年度の属性（学籍番号の順）
     */
    List<StudentListRow> find(TenantContext tenant, StudentFilter filter, int offset, int limit) {
        Query query = query(filter);
        String columns = ATTR_NAMES.stream().map(name -> "sa." + name).collect(Collectors.joining(", "));
        return db.sql(tenant, "SELECT s.student_code, s.family_name, s.given_name, s.family_name_kana, s.given_name_kana, sa.fiscal_year, " + columns
                + query.sql() + " ORDER BY s.student_code LIMIT :limit OFFSET :offset")
                .params(query.params())
                .param("keyword", like(filter.keyword()), Types.VARCHAR)
                .param("viewerUserId", filter.viewerUserId(), Types.VARCHAR)
                .param("limit", limit)
                .param("offset", offset)
                .query(StudentRepository::mapListRow)
                .list();
    }

    private record Query(String sql, Map<String, Object> params) {
    }

    /**
     * 一覧の FROM と WHERE。学生の属性は、条件に合う年度のうちいちばん新しい年度の 1 行をつなぐ。
     * 属性の条件があるときは、その 1 行がある学生だけを出す（年度の違う行どうしで条件を混ぜない）。
     * 文字列をつなぐときは、つなぎ目の空白を忘れないように、各部分を空白で始める
     */
    private static Query query(StudentFilter filter) {
        StringBuilder conditions = new StringBuilder();
        Map<String, Object> params = new HashMap<>();
        filter.attrValues().forEach((column, value) -> {
            if (!ATTR_COLUMN.matcher(column).matches()) {
                throw new IllegalArgumentException("属性の列名が不正です: " + column);
            }
            conditions.append(" AND x.").append(column).append(" = :").append(column);
            params.put(column, value);
        });
        StringBuilder sql = new StringBuilder("""
                 FROM t_students s
                 LEFT JOIN t_student_attributes sa
                   ON sa.tenant_code = s.tenant_code AND sa.student_code = s.student_code
                  AND sa.fiscal_year = (SELECT MAX(x.fiscal_year) FROM t_student_attributes x
                                         WHERE x.tenant_code = s.tenant_code AND x.student_code = s.student_code
                """);
        sql.append(conditions).append("""
                )
                 WHERE s.tenant_code = :tenant
                   AND (:keyword IS NULL OR s.student_code LIKE :keyword
                        OR CONCAT_WS('', s.family_name, s.given_name) LIKE :keyword
                        OR CONCAT_WS(' ', s.family_name, s.given_name) LIKE :keyword
                        OR CONCAT_WS('', s.family_name_kana, s.given_name_kana) LIKE :keyword
                        OR CONCAT_WS(' ', s.family_name_kana, s.given_name_kana) LIKE :keyword)
                   AND (:viewerUserId IS NULL OR EXISTS (
                         SELECT 1
                           FROM t_enrollments e
                           JOIN t_lecture_instructors li
                             ON li.tenant_code = e.tenant_code AND li.lecture_code = e.lecture_code
                          WHERE e.tenant_code = s.tenant_code AND e.student_code = s.student_code
                            AND li.user_id = :viewerUserId))
                """);
        if (!params.isEmpty()) {
            sql.append(" AND sa.student_code IS NOT NULL");
        }
        return new Query(sql.toString(), params);
    }

    /**
     * 学生を見られるかを判定する（見られない学生の詳細は 404 にする）。
     *
     * @param tenant      ログインしている人のテナント
     * @param studentCode  学籍番号
     * @param viewerUserId {@code null} なら、テナントのすべての学生を見られる。
     *                     そうでなければ、このユーザーが担当する講義の履修者だけ（一般教員）
     * @return 見られれば {@code true}（その学生がいないときは {@code false}）
     */
    boolean isVisible(TenantContext tenant, String studentCode, String viewerUserId) {
        if (viewerUserId == null) {
            return true;
        }
        return db.sql(tenant, """
                SELECT COUNT(*)
                  FROM t_enrollments e
                  JOIN t_lecture_instructors li
                    ON li.tenant_code = e.tenant_code AND li.lecture_code = e.lecture_code
                 WHERE e.tenant_code = :tenant AND e.student_code = :studentCode AND li.user_id = :viewerUserId
                """)
                .param("studentCode", studentCode)
                .param("viewerUserId", viewerUserId)
                .query(Integer.class)
                .single() > 0;
    }

    /**
     * 学籍番号で学生を読む（見られるかは確かめない、先に {@link #isVisible} で確かめる）。
     *
     * @param tenant      ログインしている人のテナント
     * @param studentCode 学籍番号（大文字・小文字は区別しない）
     * @return 学生。いなければ空
     */
    Optional<StudentRow> findByCode(TenantContext tenant, String studentCode) {
        return db.sql(tenant, """
                SELECT student_code, family_name, given_name, family_name_kana, given_name_kana, note
                  FROM t_students
                 WHERE tenant_code = :tenant AND student_code = :studentCode
                """)
                .param("studentCode", studentCode)
                .query(StudentRow.class)
                .optional();
    }

    /**
     * テナントの学生の備考を、まとめて読む（学生データのダウンロード。一覧の行には備考がないため）。
     *
     * @param tenant ログインしている人のテナント
     * @return 学籍番号（小文字にしたもの）→ 備考（備考のない学生は入れない）
     */
    Map<String, String> findNotes(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT student_code, note
                  FROM t_students
                 WHERE tenant_code = :tenant AND note IS NOT NULL
                """)
                .query((rs, n) -> Map.entry(rs.getString("student_code").toLowerCase(Locale.ROOT),
                        rs.getString("note")))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /**
     * 学生と、最初の年度の属性を、1 つのトランザクションで追加する（登録の 2 ページ目の「登録」）。
     *
     * <p>属性を選ばなくても、年度の属性の行は作る（年度がこの行にあり、履修がこの行を指すため）。
     *
     * @param tenant      ログインしている人のテナント
     * @param student     追加する学生
     * @param fiscalYear  最初の年度
     * @param attrValues  属性番号 → 選択肢コード（{@link #saveYear} と同じ。選ばなかった属性は入れない）
     * @return 追加したら {@code true}。同じ学籍番号がすでにあれば、どちらも追加せずに {@code false}
     */
    @Transactional
    boolean insert(TenantContext tenant, StudentRow student, int fiscalYear, Map<Integer, String> attrValues) {
        try {
            db.sql(tenant, """
                    INSERT INTO t_students
                      (tenant_code, student_code, family_name, given_name, family_name_kana, given_name_kana, note)
                    VALUES (:tenant, :studentCode, :familyName, :givenName, :familyNameKana, :givenNameKana, :note)
                    """)
                    .param("studentCode", student.studentCode())
                    .param("familyName", student.familyName())
                    .param("givenName", student.givenName())
                    .param("familyNameKana", student.familyNameKana(), Types.VARCHAR)
                    .param("givenNameKana", student.givenNameKana(), Types.VARCHAR)
                    .param("note", student.note(), Types.VARCHAR)
                    .update();
        } catch (DuplicateKeyException e) {
            return false;
        }
        saveYear(tenant, student.studentCode(), fiscalYear, attrValues);
        return true;
    }

    /**
     * 調べる学籍番号のうち、すでに登録されているものを返す（CSV ファイルのチェック）。
     *
     * @param tenant      ログインしている人のテナント
     * @param codes       調べる学籍番号
     * @return 登録されている学籍番号（小文字にしたもの。大文字・小文字だけが違うものも登録済みとみなす）
     */
    Set<String> existingCodes(TenantContext tenant, List<String> codes) {
        if (codes.isEmpty()) {
            return Set.of();
        }
        return db.sql(tenant, """
                SELECT student_code
                  FROM t_students
                 WHERE tenant_code = :tenant AND student_code IN (:codes)
                """)
                .param("codes", codes)
                .query(String.class)
                .list()
                .stream()
                .map(code -> code.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
    }

    /**
     * CSV ファイルの学生を、1 つのトランザクションでまとめて追加する（学生と最初の年度の属性の行）。
     *
     * <p>1 件でも追加できなければ（チェックのあとで同じ学籍番号が登録されたときや、選択肢が消されて外部キーにかかったとき）、
     * 例外にして 1 件も追加しない。
     *
     * @param tenant      ログインしている人のテナント
     * @param entries     追加する学生（{@link StudentCsv#check} でチェックしたもの）
     * @throws org.springframework.dao.DataAccessException 追加できなかったとき（主キーの重複・外部キーなど）
     */
    @Transactional
    void insertAll(TenantContext tenant, List<StudentCsv.Entry> entries) {
        for (StudentCsv.Entry entry : entries) {
            if (!insert(tenant, entry.student(), entry.year(), entry.values())) {
                throw new DuplicateKeyException("学籍番号がすでにある：" + entry.student().studentCode());
            }
        }
    }

    /**
     * 学生の氏名・フリガナ・備考を変える（学籍番号は変えられない）。
     *
     * @param tenant      ログインしている人のテナント
     * @param student     変えたあとの学生（学籍番号で行を決める）
     * @return 変えたら {@code true}。いなければ {@code false}
     */
    boolean update(TenantContext tenant, StudentRow student) {
        return db.sql(tenant, """
                UPDATE t_students
                   SET family_name = :familyName, given_name = :givenName,
                       family_name_kana = :familyNameKana, given_name_kana = :givenNameKana, note = :note
                 WHERE tenant_code = :tenant AND student_code = :studentCode
                """)
                .param("studentCode", student.studentCode())
                .param("familyName", student.familyName())
                .param("givenName", student.givenName())
                .param("familyNameKana", student.familyNameKana(), Types.VARCHAR)
                .param("givenNameKana", student.givenNameKana(), Types.VARCHAR)
                .param("note", student.note(), Types.VARCHAR)
                .update() == 1;
    }

    /**
     * 学生を削除する（年度の属性の行もいっしょに）。履修している講義があれば削除しない。
     *
     * @param tenant      ログインしている人のテナント
     * @param studentCode 学籍番号
     * @return 削除の結果
     */
    @Transactional
    RemoveResult remove(TenantContext tenant, String studentCode) {
        // 履修しているかどうかだけ分かればよいので、1 件見つかったところで止める
        boolean enrolled = db.sql(tenant, """
                SELECT 1
                  FROM t_enrollments
                 WHERE tenant_code = :tenant AND student_code = :studentCode
                 LIMIT 1
                """)
                .param("studentCode", studentCode)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (enrolled) {
            return RemoveResult.ENROLLED;
        }
        db.sql(tenant, """
                DELETE FROM t_student_attributes
                 WHERE tenant_code = :tenant AND student_code = :studentCode
                """)
                .param("studentCode", studentCode)
                .update();
        int removed = db.sql(tenant, """
                DELETE FROM t_students
                 WHERE tenant_code = :tenant AND student_code = :studentCode
                """)
                .param("studentCode", studentCode)
                .update();
        return removed == 1 ? RemoveResult.REMOVED : RemoveResult.NOT_FOUND;
    }

    /**
     * 学生の年度ごとの属性を読む。
     *
     * @param tenant      ログインしている人のテナント
     * @param studentCode 学籍番号
     * @return 年度ごとの属性（新しい年度から）
     */
    List<StudentYear> findYears(TenantContext tenant, String studentCode) {
        return db.sql(tenant, "SELECT fiscal_year, " + String.join(", ", ATTR_NAMES) + """
                  FROM t_student_attributes
                 WHERE tenant_code = :tenant AND student_code = :studentCode
                 ORDER BY fiscal_year DESC
                """)
                .param("studentCode", studentCode)
                .query(StudentRepository::mapYear)
                .list();
    }

    /**
     * ある年度の属性を保存する（なければ追加、あれば置き換え）。
     *
     * @param tenant      ログインしている人のテナント
     * @param studentCode 学籍番号
     * @param fiscalYear  年度
     * @param attrValues  属性番号 → 選択肢コード（選ばなかった属性は入れない。その列は NULL にする）
     */
    void saveYear(TenantContext tenant, String studentCode, int fiscalYear, Map<Integer, String> attrValues) {
        String columns = String.join(", ", ATTR_NAMES);
        String values = ATTR_NAMES.stream().map(name -> ":" + name).collect(Collectors.joining(", "));
        String updates = ATTR_NAMES.stream()
                .map(name -> name + " = VALUES(" + name + ")")
                .collect(Collectors.joining(", "));
        JdbcClient.StatementSpec statement = db.sql(tenant,
                "INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, " + columns + ")"
                        + " VALUES (:tenant, :studentCode, :fiscalYear, " + values + ")"
                        + " ON DUPLICATE KEY UPDATE " + updates)
                .param("studentCode", studentCode)
                .param("fiscalYear", fiscalYear);
        for (int attrNo = 1; attrNo <= 10; attrNo++) {
            statement = statement.param(ATTR_NAMES.get(attrNo - 1), attrValues.get(attrNo), Types.VARCHAR);
        }
        statement.update();
    }

    /**
     * ある年度の属性を削除する。その年度の講義を履修していれば削除しない。
     *
     * @param tenant      ログインしている人のテナント
     * @param studentCode 学籍番号
     * @param fiscalYear  年度
     * @return 削除の結果
     */
    @Transactional
    YearRemoveResult removeYear(TenantContext tenant, String studentCode, int fiscalYear) {
        // 履修しているかどうかだけ分かればよいので、1 件見つかったところで止める
        boolean enrolled = db.sql(tenant, """
                SELECT 1
                  FROM t_enrollments
                 WHERE tenant_code = :tenant AND student_code = :studentCode AND fiscal_year = :fiscalYear
                 LIMIT 1
                """)
                .param("studentCode", studentCode)
                .param("fiscalYear", fiscalYear)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (enrolled) {
            return YearRemoveResult.ENROLLED;
        }
        int removed = db.sql(tenant, """
                DELETE FROM t_student_attributes
                 WHERE tenant_code = :tenant AND student_code = :studentCode AND fiscal_year = :fiscalYear
                """)
                .param("studentCode", studentCode)
                .param("fiscalYear", fiscalYear)
                .update();
        return removed == 1 ? YearRemoveResult.REMOVED : YearRemoveResult.NOT_FOUND;
    }

    /**
     * 学生が履修している講義のうち、学生の今の属性が講義の属性と合わない講義を探す。
     *
     * <p>履修者に追加したあとで、講義や学生の属性を変えたときなどに起こる。合うかどうかは履修者の追加のときと同じ
     * （{@link AttributeMatch}。講義と同じ年度の学生の属性の行で比べる）。学生の詳細の画面で、注意を出すのに使う
     * （履修はそのまま残し、変更は止めない）。
     *
     * @param tenant      ログインしている人のテナント
     * @param studentCode 学籍番号
     * @param columns     比べる列の組（{@link AttributeMatch#columns}）
     * @return 合わない講義の講義コード。比べる属性が 1 つもなければ空
     */
    Set<String> findMismatchedLectures(TenantContext tenant, String studentCode, List<AttributeMatch.Column> columns) {
        if (columns.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(db.sql(tenant, """
                SELECT e.lecture_code
                  FROM t_enrollments e
                  LEFT JOIN t_lecture_attributes la
                    ON la.tenant_code = e.tenant_code AND la.lecture_code = e.lecture_code
                 WHERE e.tenant_code = :tenant AND e.student_code = :studentCode
                """ + AttributeMatch.notMatchedEnrollment(columns))
                .param("studentCode", studentCode)
                .query(String.class)
                .list());
    }

    /**
     * 学生が履修している講義と、講義の属性と、その出席の集計を読む。
     *
     * <p>出席の行がない時限（講義の開講時限の数 − 出席の行の数）は、未入力の区分として数える
     * （出席率リストの {@code RateRepository} と同じ。未入力を出席すべき時限に数えるかは、未入力の区分の行のフラグで決まる）。
     * 開講時限の数は、この学生が履修している講義の分だけ数える（テナントのすべての開講時限を集計しない）。
     * 学生の出席の一覧の「出席率（全体）」も、これを使う（{@link StudentDirectory#findLectures}）。
     *
     * @param tenant      ログインしている人のテナント
     * @param studentCode  学籍番号
     * @param viewerUserId {@code null} ならすべての講義。そうでなければ、このユーザーが担当する講義だけ（一般教員）
     * @return 講義と出席の集計（講義コードの順）
     */
    List<StudentLecture> findLectures(TenantContext tenant, String studentCode, String viewerUserId) {
        return db.sql(tenant, """
                SELECT l.lecture_code, l.lecture_name, %1$s,
                       CAST(COALESCE(SUM(st.counts_as_attended), 0)
                            + GREATEST(COALESCE(MAX(pc.periods), 0) - COUNT(a.student_code), 0)
                              * COALESCE(MAX(un.counts_as_attended), 0) AS SIGNED) AS attended,
                       CAST(COALESCE(SUM(st.counts_as_required), 0)
                            + GREATEST(COALESCE(MAX(pc.periods), 0) - COUNT(a.student_code), 0)
                              * COALESCE(MAX(un.counts_as_required), 0) AS SIGNED) AS required
                  FROM t_enrollments e
                  JOIN t_lectures l ON l.tenant_code = e.tenant_code AND l.lecture_code = e.lecture_code
                  LEFT JOIN t_lecture_attributes la
                    ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code
                  LEFT JOIN (SELECT p.lecture_code, COUNT(*) AS periods
                               FROM t_lecture_periods p
                               JOIN t_enrollments pe
                                 ON pe.tenant_code = p.tenant_code AND pe.lecture_code = p.lecture_code
                              WHERE p.tenant_code = :tenant AND pe.student_code = :studentCode
                              GROUP BY p.lecture_code) pc
                    ON pc.lecture_code = e.lecture_code
                  JOIN t_tenants tn ON tn.tenant_code = e.tenant_code
                  LEFT JOIN t_attendance_statuses un
                    ON un.tenant_code = tn.tenant_code AND un.status_code = tn.unrecorded_status_code
                  LEFT JOIN t_attendances a
                    ON a.tenant_code = e.tenant_code AND a.lecture_code = e.lecture_code
                   AND a.student_code = e.student_code
                  LEFT JOIN t_attendance_statuses st
                    ON st.tenant_code = a.tenant_code AND st.status_code = a.status_code
                 WHERE e.tenant_code = :tenant AND e.student_code = :studentCode
                   AND (:viewerUserId IS NULL OR EXISTS (
                         SELECT 1 FROM t_lecture_instructors li
                          WHERE li.tenant_code = e.tenant_code AND li.lecture_code = e.lecture_code
                            AND li.user_id = :viewerUserId))
                 GROUP BY l.lecture_code, l.lecture_name, %1$s
                 ORDER BY l.lecture_code
                """.formatted(LECTURE_ATTR_COLUMNS))
                .param("studentCode", studentCode)
                .param("viewerUserId", viewerUserId, Types.VARCHAR)
                .query(StudentRepository::mapLecture)
                .list();
    }

    // キーワードがなければ null（条件なし）
    private static String like(String keyword) {
        return keyword == null || keyword.isBlank() ? null : SearchKeyword.contains(keyword.strip());
    }

    private static StudentLecture mapLecture(ResultSet rs, int rowNum) throws SQLException {
        List<String> attrs = new ArrayList<>(10);
        for (String name : ATTR_NAMES) {
            attrs.add(rs.getString(name));
        }
        return new StudentLecture(rs.getString("lecture_code"), rs.getString("lecture_name"),
                Collections.unmodifiableList(attrs), rs.getInt("attended"), rs.getInt("required"));
    }

    private static StudentListRow mapListRow(ResultSet rs, int rowNum) throws SQLException {
        List<String> attrs = new ArrayList<>(10);
        for (String name : ATTR_NAMES) {
            attrs.add(rs.getString(name));
        }
        // 備考は詳細の画面にだけ出すので、一覧では読まない
        StudentRow student = new StudentRow(rs.getString("student_code"), rs.getString("family_name"),
                rs.getString("given_name"), rs.getString("family_name_kana"), rs.getString("given_name_kana"), null);
        int year = rs.getInt("fiscal_year");
        return new StudentListRow(student, rs.wasNull() ? null : year, Collections.unmodifiableList(attrs));
    }

    private static StudentYear mapYear(ResultSet rs, int rowNum) throws SQLException {
        List<String> attrs = new ArrayList<>(10);
        for (String name : ATTR_NAMES) {
            attrs.add(rs.getString(name));
        }
        return new StudentYear(rs.getInt("fiscal_year"), Collections.unmodifiableList(attrs));
    }
}
