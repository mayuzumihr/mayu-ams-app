package net.mayuzumi.ams.attendance;

import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Repository;

import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;

/**
 * 学生の出席の一覧（{@link StudentAttendanceGridController}。縦が講義、横が実施日・時限）で読むもの（2026-12-08）。
 *
 * <p>講義の時限・学生の出席を読む。学生と履修している講義（出席の集計つき）は、学生の詳細と同じ入口
 * （{@link net.mayuzumi.ams.student.StudentDirectory}）で読む（2026-12-09）。保存は講義の出席の一覧と同じ処理（{@link AttendanceRepository#saveLectures}）。
 */
@Repository
class StudentAttendanceRepository {

    /**
     * 講義の時限（学生の出席の一覧のマスがある所）。
     *
     * @param lectureCode 講義コード
     * @param lectureDate 実施日
     * @param periodNo    時限
     */
    record Slot(String lectureCode, LocalDate lectureDate, int periodNo) {
    }

    /**
     * 学生の出席の行。
     *
     * @param lectureCode 講義コード
     * @param lectureDate 実施日
     * @param periodNo    時限
     * @param statusCode  出席区分コード
     */
    record Cell(String lectureCode, LocalDate lectureDate, int periodNo, String statusCode) {
    }

    private final TenantJdbc db;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db DB の入口
     */
    StudentAttendanceRepository(TenantJdbc db) {
        this.db = db;
    }

    /**
     * 講義の時限を読む（実施日・時限・講義コードの順）。
     *
     * @param tenant       ログインしている人のテナント
     * @param lectureCodes 講義コード（学生の出席の一覧の行の講義）
     * @param from         期間の最初の日（この日を含む。{@code null} なら制限しない）
     * @param to           期間の最後の日（この日を含む。{@code null} なら制限しない）
     * @return 時限
     */
    List<Slot> findSlots(TenantContext tenant, List<String> lectureCodes, LocalDate from, LocalDate to) {
        if (lectureCodes.isEmpty()) {
            return List.of();
        }
        return db.sql(tenant, """
                SELECT p.lecture_code, p.lecture_date, p.period_no
                  FROM t_lecture_periods p
                 WHERE p.tenant_code = :tenant AND p.lecture_code IN (:lectureCodes)
                   AND (:from IS NULL OR p.lecture_date >= :from)
                   AND (:to IS NULL OR p.lecture_date <= :to)
                 ORDER BY p.lecture_date, p.period_no, p.lecture_code
                """)
                .param("lectureCodes", lectureCodes)
                .param("from", from, Types.DATE)
                .param("to", to, Types.DATE)
                .query(Slot.class)
                .list();
    }

    /**
     * 学生の、ある期間の出席の行を読む（学生のインデックス {@code idx_attendances_student_status} で引く）。
     *
     * @param tenant       ログインしている人のテナント
     * @param studentCode  学籍番号
     * @param lectureCodes 講義コード（学生の出席の一覧の行の講義）
     * @param from         期間の最初の日（この日を含む）
     * @param to           期間の最後の日（この日を含む）
     * @return 出席の行
     */
    List<Cell> findCells(TenantContext tenant, String studentCode, List<String> lectureCodes, LocalDate from,
            LocalDate to) {
        if (lectureCodes.isEmpty()) {
            return List.of();
        }
        return db.sql(tenant, """
                SELECT a.lecture_code, a.lecture_date, a.period_no, a.status_code
                  FROM t_attendances a
                 WHERE a.tenant_code = :tenant AND a.student_code = :studentCode
                   AND a.lecture_code IN (:lectureCodes)
                   AND a.lecture_date BETWEEN :from AND :to
                """)
                .param("studentCode", studentCode)
                .param("lectureCodes", lectureCodes)
                .param("from", from)
                .param("to", to)
                .query(Cell.class)
                .list();
    }

    /**
     * 学生の出席の行を、出席データのダウンロードの形で読む（講義コード・実施日・時限の順。2026-12-08）。
     *
     * <p>出す講義は、学生の出席の一覧と同じ範囲（履修している講義のうち、見られるもの）。行のある出席だけ（未入力の区分の行も。講義の出席データのダウンロードと同じ）。
     *
     * @param tenant       ログインしている人のテナント
     * @param studentCode  学籍番号（見られることを確かめた学生）
     * @param viewerUserId 担当の講義だけを見られる人のユーザー ID（すべての講義を見られるなら {@code null}）
     * @return 行（講義コード・実施日・時限・学籍番号・出席区分）
     */
    List<List<String>> findRecords(TenantContext tenant, String studentCode, String viewerUserId) {
        return db.sql(tenant, """
                SELECT a.lecture_code, a.lecture_date, a.period_no, a.student_code, a.status_code
                  FROM t_attendances a
                  JOIN t_enrollments e
                    ON e.tenant_code = a.tenant_code AND e.lecture_code = a.lecture_code
                   AND e.student_code = a.student_code
                 WHERE a.tenant_code = :tenant AND a.student_code = :studentCode
                   AND (:viewerUserId IS NULL OR EXISTS (
                         SELECT 1 FROM t_lecture_instructors li
                          WHERE li.tenant_code = e.tenant_code AND li.lecture_code = e.lecture_code
                            AND li.user_id = :viewerUserId))
                 ORDER BY a.lecture_code, a.lecture_date, a.period_no
                """)
                .param("studentCode", studentCode)
                .param("viewerUserId", viewerUserId, Types.VARCHAR)
                .query((rs, n) -> List.of(rs.getString("lecture_code"), rs.getDate("lecture_date").toLocalDate().toString(),
                        String.valueOf(rs.getInt("period_no")), rs.getString("student_code"), rs.getString("status_code")))
                .list();
    }

    /**
     * 講義コードを、マスや行を引くキーにする（大文字・小文字は区別しない）。
     *
     * @param lectureCode 講義コード
     * @return 大文字にしたもの
     */
    static String key(String lectureCode) {
        return lectureCode.toUpperCase(Locale.ROOT);
    }
}
