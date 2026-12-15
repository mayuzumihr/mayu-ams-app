package net.mayuzumi.ams.lecture;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;

/**
 * 開講時限（{@code t_lecture_periods}、講義を実施した日付・時限）の読み書き。
 *
 * <p>時限を追加すると、履修者全員の出席を未入力の区分で作る。時限の番号の上限（テナントの時限の最大番号）は、呼ぶ側で確かめる。
 * 同時に書き込まれて DB が「やり直して」と返したら、やり直す（{@link ConflictRetry}）。
 */
@Repository
public class LecturePeriodRepository {

    /** 時限の変更の結果。 */
    public enum ChangeResult {
        /** 変えた。 */
        CHANGED,
        /** もとの時限がない。 */
        NOT_FOUND,
        /** 変更先の日付・時限が、すでにある。 */
        DUPLICATE
    }

    private final TenantJdbc db;
    private final ConflictRetry retry;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db    DB の入口
     * @param retry 同時に書き込まれたときにやり直す部品
     */
    LecturePeriodRepository(TenantJdbc db, ConflictRetry retry) {
        this.db = db;
        this.retry = retry;
    }

    /**
     * 講義の時限の実施日・時限だけを読む（出席の CSV のチェック。出席の集計はしない）。
     *
     * <p>{@link #findPeriods} は時限ごとに入力済みの人数を集計するので、出席の多い講義では重い。出席の CSV のチェックには、
     * 時限が講義にあるかだけが要るので、こちらを使う（2026-12-04）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link LectureGuard} で確かめたもの）
     * @return 時限（日付・時限の順）
     */
    public List<PeriodKey> findPeriodKeys(TenantContext tenant, String lectureCode) {
        return db.sql(tenant, """
                SELECT lecture_date, period_no
                  FROM t_lecture_periods
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                 ORDER BY lecture_date, period_no
                """)
                .param("lectureCode", lectureCode)
                .query(PeriodKey.class)
                .list();
    }

    /**
     * 講義の時限を読む（講義の詳細の「実施日・時限」、出席の一覧の見出し、時限ごとの画面の前後の時限と同じ日の時限）。
     *
     * <p>講義のすべての月の時限を返す。1 か月ごとに区切るのは呼ぶ側（講義の詳細は {@link PeriodMonths}、出席の一覧は月ごとの表）。
     * {@link PeriodItem#recorded()} は出席を入力済み（未入力の区分以外）の人数、{@link PeriodItem#total()} は講義の履修者の数。
     * total は出席の行の数ではない（取り込んだ時限など、出席の行がない学生もいるため。出席の入力の画面・リストと同じく、
     * 行がない学生は未入力として数える。出席の行は履修者の分しかないので、recorded が total を超えることはない）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link LectureGuard} で確かめたもの）
     * @return 時限（日付・時限の順）
     */
    public List<PeriodItem> findPeriods(TenantContext tenant, String lectureCode) {
        return db.sql(tenant, """
                SELECT p.lecture_date, p.period_no,
                       CAST(COALESCE(SUM(a.status_code <> tn.unrecorded_status_code), 0) AS SIGNED) AS recorded,
                       (SELECT COUNT(*) FROM t_enrollments e
                         WHERE e.tenant_code = p.tenant_code AND e.lecture_code = p.lecture_code) AS total
                  FROM t_lecture_periods p
                  JOIN t_tenants tn ON tn.tenant_code = p.tenant_code
                  LEFT JOIN t_attendances a
                    ON a.tenant_code = p.tenant_code AND a.lecture_code = p.lecture_code
                   AND a.lecture_date = p.lecture_date AND a.period_no = p.period_no
                 WHERE p.tenant_code = :tenant AND p.lecture_code = :lectureCode
                 GROUP BY p.tenant_code, p.lecture_code, p.lecture_date, p.period_no
                 ORDER BY p.lecture_date, p.period_no
                """)
                .param("lectureCode", lectureCode)
                .query(PeriodItem.class)
                .list();
    }

    /**
     * 時限があるかを判定する。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link LectureGuard} で確かめたもの）
     * @param lectureDate 実施日
     * @param periodNo    時限
     * @return あれば {@code true}
     */
    public boolean exists(TenantContext tenant, String lectureCode, LocalDate lectureDate, int periodNo) {
        return db.sql(tenant, """
                SELECT COUNT(*)
                  FROM t_lecture_periods
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                   AND lecture_date = :lectureDate AND period_no = :periodNo
                """)
                .param("lectureCode", lectureCode)
                .param("lectureDate", lectureDate)
                .param("periodNo", periodNo)
                .query(Integer.class)
                .single() > 0;
    }

    /**
     * 時限を 1 つ追加し、履修者全員の出席を未入力の区分で作る。
     *
     * <p>同時に同じ時限や履修者を追加されて DB が「やり直して」と返したら、やり直す（{@link ConflictRetry}）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link LectureGuard} で確かめたもの）
     * @param lectureDate 実施日
     * @param periodNo    時限
     * @return 追加したら {@code true}。すでに同じ日付・時限があれば追加せずに {@code false}
     */
    boolean add(TenantContext tenant, String lectureCode, LocalDate lectureDate, int periodNo) {
        return addRange(tenant, lectureCode, lectureDate, periodNo, 1).isEmpty();
    }

    /**
     * 同じ日の、続けた時限（例：5 限から 4 コマなら 5〜8 限）を、1 つのトランザクションで追加する。
     *
     * <p>履修者全員の出席は未入力の区分で作る。範囲の中に 1 つでもすでにある時限があれば、1 つも追加しない。
     * 同時に追加されて DB が「やり直して」と返したら、やり直す（{@link ConflictRetry}）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link LectureGuard} で確かめたもの）
     * @param lectureDate 実施日
     * @param firstNo     最初の時限
     * @param count       コマ数（1 以上）
     * @return すでにあった時限の番号。すべて追加したら空
     */
    public List<Integer> addRange(TenantContext tenant, String lectureCode, LocalDate lectureDate, int firstNo, int count) {
        return retry.inTransaction(() -> addRangeOnce(tenant, lectureCode, lectureDate, firstNo, count, true));
    }

    // withAttendances が false なら、時限だけを足し、出席の行は作らない（時限の変更で、もとの行を移すとき）
    private List<Integer> addRangeOnce(TenantContext tenant, String lectureCode, LocalDate lectureDate, int firstNo,
            int count, boolean withAttendances) {
        List<Integer> existing = db.sql(tenant, """
                SELECT period_no
                  FROM t_lecture_periods
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                   AND lecture_date = :lectureDate AND period_no BETWEEN :firstNo AND :lastNo
                 ORDER BY period_no
                """)
                .param("lectureCode", lectureCode)
                .param("lectureDate", lectureDate)
                .param("firstNo", firstNo)
                .param("lastNo", firstNo + count - 1)
                .query(Integer.class)
                .list();
        if (!existing.isEmpty()) {
            return existing;
        }
        // 同時に同じ時限を追加されて主キーが重複したら、ConflictRetry がやり直し、上の SELECT ですでにあることになる
        for (int periodNo = firstNo; periodNo < firstNo + count; periodNo++) {
            insertPeriod(tenant, lectureCode, lectureDate, periodNo, withAttendances);
        }
        return List.of();
    }

    /**
     * まだない時限だけを追加し、履修者全員の出席を未入力の区分で作る。
     *
     * <p>トランザクションは呼ぶ側で作る（出席の CSV ファイルの登録で、出席の保存と 1 つのトランザクションにするため。
     * {@code attendance.AttendanceRepository.saveWithPeriods}）。時限の番号の範囲は、呼ぶ側で確かめておく。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link LectureGuard} で確かめたもの）
     * @param keys        追加する実施日・時限
     * @return 追加した数
     */
    public int addMissingInCurrentTransaction(TenantContext tenant, String lectureCode, List<PeriodKey> keys) {
        int added = 0;
        for (PeriodKey key : keys) {
            if (!exists(tenant, lectureCode, key.lectureDate(), key.periodNo())) {
                insertPeriod(tenant, lectureCode, key.lectureDate(), key.periodNo(), true);
                added++;
            }
        }
        return added;
    }

    /**
     * 実施日・時限の組。
     *
     * @param lectureDate 実施日
     * @param periodNo    時限
     */
    public record PeriodKey(LocalDate lectureDate, int periodNo) {
    }

    private void insertPeriod(TenantContext tenant, String lectureCode, LocalDate lectureDate, int periodNo,
            boolean withAttendances) {
        db.sql(tenant, """
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)
                SELECT tenant_code, lecture_code, :lectureDate, :periodNo
                  FROM t_lectures
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                """)
                .param("lectureCode", lectureCode)
                .param("lectureDate", lectureDate)
                .param("periodNo", periodNo)
                .update();
        if (!withAttendances) {
            return;
        }
        db.sql(tenant, """
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code)
                SELECT e.tenant_code, e.lecture_code, :lectureDate, :periodNo, e.student_code, tn.unrecorded_status_code
                  FROM t_enrollments e
                  JOIN t_tenants tn ON tn.tenant_code = e.tenant_code
                 WHERE e.tenant_code = :tenant AND e.lecture_code = :lectureCode
                """)
                .param("lectureCode", lectureCode)
                .param("lectureDate", lectureDate)
                .param("periodNo", periodNo)
                .update();
    }

    /**
     * 時限の日付・時限を変える。入力済みの出席も、新しい日付・時限に移す（記録日時は変えない）。
     *
     * <p>新しい時限の追加・出席の移動・もとの時限の削除を 1 つのトランザクションで行い、同時に書き込まれて DB が
     * 「やり直して」と返したら、最初からやり直す（{@link ConflictRetry}。先に同じ時限を作られていれば {@link ChangeResult#DUPLICATE} になる）。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link LectureGuard} で確かめたもの）
     * @param fromDate    もとの実施日
     * @param fromNo      もとの時限
     * @param toDate      新しい実施日
     * @param toNo        新しい時限
     * @return 変更の結果
     */
    public ChangeResult change(TenantContext tenant, String lectureCode, LocalDate fromDate, int fromNo,
            LocalDate toDate, int toNo) {
        return retry.inTransaction(() -> changeOnce(tenant, lectureCode, fromDate, fromNo, toDate, toNo));
    }

    private ChangeResult changeOnce(TenantContext tenant, String lectureCode, LocalDate fromDate, int fromNo,
            LocalDate toDate, int toNo) {
        if (!exists(tenant, lectureCode, fromDate, fromNo)) {
            return ChangeResult.NOT_FOUND;
        }
        if (fromDate.equals(toDate) && fromNo == toNo) {
            return ChangeResult.CHANGED;
        }
        // やり直しは change の全体で行うので、ここでは、やり直しを含まない追加（addRangeOnce）を使う。
        // 新しい時限には出席の行を作らず、もとの行を移す（記録日時は変えない。行のなかった学生は、移したあとも行がない）。
        // 未入力の行を作らないので、未入力の区分が登録されていなくても変えられる
        if (!addRangeOnce(tenant, lectureCode, toDate, toNo, 1, false).isEmpty()) {
            return ChangeResult.DUPLICATE;
        }
        db.sql(tenant, """
                UPDATE t_attendances
                   SET lecture_date = :toDate, period_no = :toNo, recorded_at = recorded_at
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                   AND lecture_date = :fromDate AND period_no = :fromNo
                """)
                .param("lectureCode", lectureCode)
                .param("fromDate", fromDate)
                .param("fromNo", fromNo)
                .param("toDate", toDate)
                .param("toNo", toNo)
                .update();
        remove(tenant, lectureCode, fromDate, fromNo);
        return ChangeResult.CHANGED;
    }

    /**
     * 時限を削除する。その時限の出席もいっしょに削除する。
     *
     * @param tenant      ログインしている人のテナント
     * @param lectureCode 講義コード（{@link LectureGuard} で確かめたもの）
     * @param lectureDate 実施日
     * @param periodNo    時限
     * @return 削除したら {@code true}。なければ {@code false}
     */
    @Transactional
    public boolean remove(TenantContext tenant, String lectureCode, LocalDate lectureDate, int periodNo) {
        db.sql(tenant, """
                DELETE FROM t_attendances
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                   AND lecture_date = :lectureDate AND period_no = :periodNo
                """)
                .param("lectureCode", lectureCode)
                .param("lectureDate", lectureDate)
                .param("periodNo", periodNo)
                .update();
        return db.sql(tenant, """
                DELETE FROM t_lecture_periods
                 WHERE tenant_code = :tenant AND lecture_code = :lectureCode
                   AND lecture_date = :lectureDate AND period_no = :periodNo
                """)
                .param("lectureCode", lectureCode)
                .param("lectureDate", lectureDate)
                .param("periodNo", periodNo)
                .update() == 1;
    }
}
