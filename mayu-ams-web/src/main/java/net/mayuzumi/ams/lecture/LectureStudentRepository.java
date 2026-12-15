package net.mayuzumi.ams.lecture;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import net.mayuzumi.ams.attribute.AttributeMatch;
import net.mayuzumi.ams.attribute.AttributeRepository;
import net.mayuzumi.ams.attribute.AttributeTarget;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;

/**
 * 講義の履修者（{@code t_enrollments}）の読み書き。
 *
 * <p>履修の年度は講義の年度で、外部キーでその年度の学生の属性の行を指す。追加できるのは、講義の属性と合う学生だけ
 * （{@link AttributeMatch}。属性を確かめるのは追加のときだけで、あとで属性を変えても履修は残す）。
 */
@Repository
public class LectureStudentRepository {

    /**
     * 追加の結果（履修者と講義担当で使う）。
     *
     * @param added           追加した数
     * @param alreadyEnrolled すでに履修していた（講義担当なら、すでに担当だった）コード
     * @param notFound        見つからなかったコード（講義担当なら、講義担当にできない立場の人も入る）
     */
    record AddResult(int added, List<String> alreadyEnrolled, List<String> notFound) {
    }

    /**
     * 履修者の追加の結果。
     *
     * @param added           追加した人数
     * @param alreadyEnrolled すでに履修していた学籍番号（登録されている形）
     * @param notFound        見つからなかった学籍番号（入力したままの形）
     * @param rejected        講義の属性と合わないので追加しなかった学籍番号（登録されている形）
     */
    record StudentAddResult(int added, List<String> alreadyEnrolled, List<String> notFound, List<String> rejected) {
    }

    /** 履修者の削除の結果。 */
    enum RemoveResult {
        /** 削除した。 */
        REMOVED,
        /** 履修していない。 */
        NOT_ENROLLED,
        /** 出席を入力済み（未入力の区分以外がある）なので削除しない。 */
        HAS_ATTENDANCE
    }

    private final TenantJdbc db;
    private final AttributeRepository attributes;
    private final ConflictRetry retry;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db         DB の入口
     * @param attributes 属性を読むリポジトリ（講義と学生の属性を比べる列を作る）
     * @param retry      同時に書き込まれたときにやり直す部品
     */
    LectureStudentRepository(TenantJdbc db, AttributeRepository attributes, ConflictRetry retry) {
        this.db = db;
        this.attributes = attributes;
        this.retry = retry;
    }

    /**
     * 履修者（学籍番号と氏名）。
     *
     * @param studentCode 学籍番号
     * @param studentName 氏名（姓 名）
     */
    public record EnrolledStudent(String studentCode, String studentName) {
    }

    /**
     * 講義の履修者の学籍番号と氏名だけを読む（出席の CSV のチェック。出席の集計はしない）。
     *
     * <p>{@link #findStudents} は講義の出席をすべて集計するので、出席の多い講義では重い。出席の CSV のチェックには学籍番号と氏名だけが要るので、
     * こちらを使う（2026-12-04。一括アップロードで、ファイルにある講義の出席の合計で時間が決まっていたため）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link LectureGuard} で確かめたもの）
     * @return 履修者（学籍番号の順）
     */
    public List<EnrolledStudent> findEnrolled(TenantContext tenant, String lectureCode) {
        return db.sql(tenant, """
                SELECT s.student_code, CONCAT_WS(' ', s.family_name, s.given_name) AS student_name
                  FROM t_enrollments e
                  JOIN t_students s ON s.tenant_code = e.tenant_code AND s.student_code = e.student_code
                 WHERE e.tenant_code = :tenant AND e.lecture_code = :lectureCode
                 ORDER BY s.student_code
                """)
                .param("lectureCode", lectureCode)
                .query(EnrolledStudent.class)
                .list();
    }

    /**
     * 講義の履修者と、この講義での出席の集計を読む。
     *
     * <p>出席の行がない時限（講義の開講時限の数 − 出席の行の数）は、未入力の区分として数える
     * （出席率リストの {@code RateRepository} と同じ。未入力を出席すべき時限に数えるかは、未入力の区分の行のフラグで決まる）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @return 履修者と出席の集計（学籍番号の順）
     */
    public List<StudentItem> findStudents(TenantContext tenant, String lectureCode) {
        return db.sql(tenant, """
                SELECT s.student_code, CONCAT_WS(' ', s.family_name, s.given_name) AS student_name,
                       CAST(COALESCE(SUM(st.counts_as_attended), 0)
                            + GREATEST(COALESCE(MAX(pc.periods), 0) - COUNT(a.student_code), 0)
                              * COALESCE(MAX(un.counts_as_attended), 0) AS SIGNED) AS attended,
                       CAST(COALESCE(SUM(st.counts_as_required), 0)
                            + GREATEST(COALESCE(MAX(pc.periods), 0) - COUNT(a.student_code), 0)
                              * COALESCE(MAX(un.counts_as_required), 0) AS SIGNED) AS required
                  FROM t_enrollments e
                  JOIN t_students s ON s.tenant_code = e.tenant_code AND s.student_code = e.student_code
                  CROSS JOIN (SELECT COUNT(*) AS periods
                                FROM t_lecture_periods p
                               WHERE p.tenant_code = :tenant AND p.lecture_code = :lectureCode) pc
                  JOIN t_tenants tn ON tn.tenant_code = e.tenant_code
                  LEFT JOIN t_attendance_statuses un
                    ON un.tenant_code = tn.tenant_code AND un.status_code = tn.unrecorded_status_code
                  LEFT JOIN t_attendances a
                    ON a.tenant_code = e.tenant_code AND a.lecture_code = e.lecture_code
                   AND a.student_code = e.student_code
                  LEFT JOIN t_attendance_statuses st
                    ON st.tenant_code = a.tenant_code AND st.status_code = a.status_code
                 WHERE e.tenant_code = :tenant AND e.lecture_code = :lectureCode
                 GROUP BY s.student_code, s.family_name, s.given_name
                 ORDER BY s.student_code
                """)
                .param("lectureCode", lectureCode)
                .query(StudentItem.class)
                .list();
    }

    /**
     * 履修者を追加する。同じテナントに存在し、まだ履修していなくて、講義の属性と合う学生だけを追加する。
     *
     * <p>講義にすでに時限（{@code t_lecture_periods}）があれば、追加した学生の出席を未入力の区分で作る。
     * 同時に追加されて DB が「やり直して」と返したら、やり直す（{@link ConflictRetry}）。先に入った学生は「すでに履修」になる。
     * そのために、すでに履修かどうかはロックを取って読む（{@code FOR SHARE}。理由は {@link LectureInstructorRepository} の講義担当の追加と同じ）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @param studentCodes 追加する学籍番号（重複は除いてあるもの。一度に 500 名まで）
     * @return 追加の結果
     */
    StudentAddResult addStudents(TenantContext tenant, String lectureCode, List<String> studentCodes) {
        return retry.inTransaction(() -> addStudentsOnce(tenant, lectureCode, studentCodes));
    }

    private StudentAddResult addStudentsOnce(TenantContext tenant, String lectureCode, List<String> studentCodes) {
        if (studentCodes.isEmpty()) {
            return new StudentAddResult(0, List.of(), List.of(), List.of());
        }
        List<String> existing = db.sql(tenant, """
                SELECT student_code
                  FROM t_students
                 WHERE tenant_code = :tenant AND student_code IN (:codes)
                """)
                .param("codes", studentCodes)
                .query(String.class)
                .list();
        List<String> enrolled = db.sql(tenant, """
                SELECT student_code
                  FROM t_enrollments
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode AND student_code IN (:codes)
                   FOR SHARE
                """)
                .param("lectureCode", lectureCode)
                .param("codes", studentCodes)
                .query(String.class)
                .list();
        List<String> matched = findMatchedStudents(tenant, lectureCode, existing);
        // 学籍番号は大文字・小文字を区別しない（DB と同じ）。どちらも入力の順に並べる
        List<String> notFound = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        for (String code : studentCodes) {
            Optional<String> student = existing.stream().filter(e -> e.equalsIgnoreCase(code)).findFirst();
            if (student.isEmpty()) {
                notFound.add(code);
            } else if (!containsIgnoreCase(enrolled, student.get()) && !containsIgnoreCase(matched, student.get())) {
                rejected.add(student.get());
            }
        }
        List<String> toAdd = matched.stream().filter(code -> !containsIgnoreCase(enrolled, code)).toList();
        if (toAdd.isEmpty()) {
            return new StudentAddResult(0, enrolled, notFound, rejected);
        }

        int added = db.sql(tenant, """
                INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on)
                SELECT s.tenant_code, s.student_code, la.lecture_code, la.fiscal_year, CURDATE()
                  FROM t_students s
                  JOIN t_lecture_attributes la ON la.tenant_code = s.tenant_code
                 WHERE s.tenant_code = :tenant AND la.lecture_code = :lectureCode AND s.student_code IN (:codes)
                   AND NOT EXISTS (SELECT 1 FROM t_enrollments e
                                    WHERE e.tenant_code = s.tenant_code AND e.student_code = s.student_code
                                      AND e.lecture_code = la.lecture_code)
                """)
                .param("lectureCode", lectureCode)
                .param("codes", toAdd)
                .update();
        db.sql(tenant, """
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code)
                SELECT p.tenant_code, p.lecture_code, p.lecture_date, p.period_no, e.student_code, tn.unrecorded_status_code
                  FROM t_lecture_periods p
                  JOIN t_enrollments e ON e.tenant_code = p.tenant_code AND e.lecture_code = p.lecture_code
                  JOIN t_tenants tn ON tn.tenant_code = p.tenant_code
                 WHERE p.tenant_code = :tenant AND p.lecture_code = :lectureCode AND e.student_code IN (:codes)
                   AND NOT EXISTS (SELECT 1 FROM t_attendances a
                                    WHERE a.tenant_code = p.tenant_code AND a.lecture_code = p.lecture_code
                                      AND a.lecture_date = p.lecture_date AND a.period_no = p.period_no
                                      AND a.student_code = e.student_code)
                """)
                .param("lectureCode", lectureCode)
                .param("codes", toAdd)
                .update();
        return new StudentAddResult(added, enrolled, notFound, rejected);
    }

    /**
     * 学生のうち、講義の属性と合う学生。選択肢の属性番号（value_set_no）が同じ属性どうしを比べ、
     * 学生の属性のうち講義と同じ年度（fiscal_year）の 1 行で、すべてそろう学生だけを返す
     * （履修の年度は講義の年度で、外部キーでその年度の学生の属性の行を指すため）。
     * 講義の属性が空の列は比べない。講義の属性の行がなければ（年度が分からないので）、だれも合わない。
     * 学生の属性が空の列や、講義の年度の属性の行がない学生は合わないものとする。
     * 比べる属性が 1 つもなければ（属性の設計がない）、だれも合わない。
     */
    private List<String> findMatchedStudents(TenantContext tenant, String lectureCode, List<String> studentCodes) {
        List<AttributeMatch.Column> columns = matchColumns(tenant);
        if (studentCodes.isEmpty() || columns.isEmpty()) {
            return List.of();
        }
        String conditions = AttributeMatch.conditions(columns);
        String sql = """
                SELECT s.student_code
                  FROM t_students s
                 WHERE s.tenant_code = :tenant AND s.student_code IN (:codes)
                   AND EXISTS (SELECT 1
                                 FROM t_student_attributes sa
                                 JOIN t_lecture_attributes la
                                   ON la.tenant_code = sa.tenant_code AND la.lecture_code = :lectureCode
                                  AND la.fiscal_year = sa.fiscal_year
                                WHERE sa.tenant_code = s.tenant_code AND sa.student_code = s.student_code
                """ + conditions + " )";
        return db.sql(tenant, sql)
                .param("lectureCode", lectureCode)
                .param("codes", studentCodes)
                .query(String.class)
                .list();
    }

    // 講義の属性と学生の属性で、比べる列の組（AttributeMatch）
    private List<AttributeMatch.Column> matchColumns(TenantContext tenant) {
        return AttributeMatch.columns(attributes.findDefinitions(tenant, AttributeTarget.LECTURE),
                attributes.findDefinitions(tenant, AttributeTarget.STUDENT));
    }

    /**
     * 履修者のうち、今の属性が講義の属性と合わない学生を探す（履修者に追加したあとで、講義や学生の属性を変えたときなど）。
     *
     * <p>合うかどうかは追加のときと同じ（{@link AttributeMatch}）。講義の詳細の画面で、注意を出すのに使う（履修はそのまま残し、変更は止めない）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @return 合わない学生の学籍番号。比べる属性が 1 つもなければ（属性の設計がない）空
     */
    Set<String> findMismatchedStudents(TenantContext tenant, String lectureCode) {
        List<AttributeMatch.Column> columns = matchColumns(tenant);
        if (columns.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(db.sql(tenant, """
                SELECT e.student_code
                  FROM t_enrollments e
                  LEFT JOIN t_lecture_attributes la
                    ON la.tenant_code = e.tenant_code AND la.lecture_code = e.lecture_code
                 WHERE e.tenant_code = :tenant AND e.lecture_code = :lectureCode
                """ + AttributeMatch.notMatchedEnrollment(columns))
                .param("lectureCode", lectureCode)
                .query(String.class)
                .list());
    }

    private static boolean containsIgnoreCase(List<String> codes, String code) {
        return codes.stream().anyMatch(c -> c.equalsIgnoreCase(code));
    }

    /**
     * 履修者を削除する（未入力の出席の行もいっしょに）。出席を入力済みなら削除しない（記録を消さないため）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード
     * @param studentCode 学籍番号
     * @return 削除の結果
     */
    @Transactional
    RemoveResult removeStudent(TenantContext tenant, String lectureCode, String studentCode) {
        // 入力済みの出席があるかどうかだけ分かればよいので、1 件見つかったところで止める
        boolean recorded = db.sql(tenant, """
                SELECT 1
                  FROM t_attendances
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode AND student_code = :studentCode
                   AND status_code <> (SELECT tn.unrecorded_status_code FROM t_tenants tn
                                        WHERE tn.tenant_code = :tenant)
                 LIMIT 1
                """)
                .param("lectureCode", lectureCode)
                .param("studentCode", studentCode)
                .query(Integer.class)
                .optional()
                .isPresent();
        if (recorded) {
            return RemoveResult.HAS_ATTENDANCE;
        }
        db.sql(tenant, """
                DELETE FROM t_attendances
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode AND student_code = :studentCode
                """)
                .param("lectureCode", lectureCode)
                .param("studentCode", studentCode)
                .update();
        int removed = db.sql(tenant, """
                DELETE FROM t_enrollments
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode AND student_code = :studentCode
                """)
                .param("lectureCode", lectureCode)
                .param("studentCode", studentCode)
                .update();
        return removed == 1 ? RemoveResult.REMOVED : RemoveResult.NOT_ENROLLED;
    }
}
