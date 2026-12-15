package net.mayuzumi.ams.bulk;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import java.util.regex.Pattern;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import net.mayuzumi.ams.csvjob.CsvAdmission;
import net.mayuzumi.ams.csvjob.CsvProgress;
import net.mayuzumi.ams.csvjob.CsvRun;
import net.mayuzumi.ams.csvjob.CsvUserLock;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;
import net.mayuzumi.ams.web.SearchKeyword;

/**
 * 出席の一括ダウンロードの行を読む（条件に合う講義・学生の、見られる講義の、入力してある出席の行）。
 *
 * <p>講義ごと（{@link BulkDownload#LECTURES}）は、並びが出席の主キーの順（講義コード・実施日・時限・学籍番号）。条件に合う講義を先に選び、講義ごとに出席を主キーの範囲で読む。
 * 学生ごと（{@link BulkDownload#STUDENTS}。2026-12-07）は、並びが学籍番号・講義コード・実施日・時限。条件に合う学生を先に選び、学生ごとに出席を学生から引くインデックスで読む。
 * どちらも、同じ講義・学生の続きは、前の区切りの最後の行の続きから読む（{@code OFFSET} は使わない。出席率リストの CSV と同じ考え方）。
 */
@Repository
class BulkAttendanceRepository {

    // 条件に使える属性の列名。SQL に列名を埋め込むので、この形だけ許す
    private static final Pattern ATTR_COLUMN = Pattern.compile("attr_(0[1-9]|10)");

    /**
     * 出席の 1 行（CSV の 5 列）。
     *
     * @param lectureCode 講義コード
     * @param lectureDate 実施日（{@code 2026-10-05} の形）
     * @param periodNo    時限
     * @param studentCode 学籍番号
     * @param statusCode  出席区分コード
     */
    record Row(String lectureCode, String lectureDate, int periodNo, String studentCode, String statusCode) {
    }

    /**
     * 条件に合う行と、講義（講義ごと）・学生（学生ごと）の数。
     *
     * @param rows   行の数
     * @param groups 行のある講義の数（講義ごと）・学生の数（学生ごと）
     */
    record Count(long rows, long groups) {
    }


    private record Query(String sql, Map<String, Object> params) {
    }

    private final TenantJdbc db;
    private final CsvUserLock lock;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db   DB の入口
     * @param lock 同じ人の処理を同時に 1 つにするロック（出席率リストの CSV と共通）
     */
    BulkAttendanceRepository(TenantJdbc db, CsvUserLock lock) {
        this.db = db;
        this.lock = lock;
    }

    /**
     * 同じ人の処理がほかで動いていなければ、条件に合う行と、講義（講義ごと）・学生（学生ごと）の数を数える（条件の画面の「件数を数える」。2026-12-04）。
     *
     * <p>広い条件では数えるのに数秒かかるので、同じ人が CSV を作っているあいだや、数えているあいだに何度も押して、DB の仕事を重ねないようにする。
     * 同じ人のロック（{@link CsvUserLock}。出席率リストの CSV・一括アップロードと共通）を待たずに取り、取れなければ数えない。
     *
     * @param tenant    ログインしている人のテナント
     * @param userId    ログインしている人のユーザー ID（ロックの名前）
     * @param kind      講義ごとか学生ごとか
     * @param condition 条件
     * @return 行と、講義・学生の数。同じ人のほかの処理が動いていれば空
     */
    @Transactional(readOnly = true)
    Optional<Count> countAlone(TenantContext tenant, String userId, BulkDownload kind,
            BulkDownloadCondition condition) {
        if (!lock.tryLock(tenant, userId)) {
            return Optional.empty();
        }
        try {
            return Optional.of(count(tenant, kind, condition));
        } finally {
            lock.release(tenant, userId);
        }
    }

    /**
     * 同じ人の処理がほかで動いていなければ、条件に合うすべての行を、区切りごとに読んで 1 行ずつ渡す。
     *
     * <p>同じ人のロック（{@link CsvUserLock}）を待たずに取り、取れなければ何もしない。ロックを取るのと外すのを同じ接続にするため、
     * 読み取りだけの 1 つのトランザクションで実行する（すべての行が同じ時点のデータになる）。
     * 行の数を数えて進み具合に知らせ、{@code room} にその行の数を渡してメモリーの空きを確かめ（足りなければ読まない。2026-12-04）、
     * 区切りの大きさを聞き、区切りを 1 つ読み終えるたびに知らせる。進み具合がやめさせたら、残りは読まない。
     *
     * <p>条件に合うまとまり（講義ごとは講義、学生ごとは学生）をコードの順に先に選び、まとまりごとに出席を読む：
     * 講義ごとは主キーの範囲で（並びは講義コード・実施日・時限・学籍番号。2026-12-03。出席・講義・講義の属性をつないで
     * 区切りごとに {@code LIMIT} で読む前の形は、区切りのたびに条件に合う出席をすべて並べ替え、広い条件では制限時間に終わらなかった）、
     * 学生ごとは学生から引くインデックスで（並びは学籍番号・講義コード・実施日・時限。列は同じ 5 列なので、そのまま一括アップロードできる）。
     * 1 つの区切りには、いくつかのまとまりの行が入ることも、1 つのまとまりの一部だけが入ることもある。
     *
     * @param tenant    ログインしている人のテナント
     * @param userId    ログインしている人のユーザー ID（ロックの名前）
     * @param kind      講義ごとか学生ごとか
     * @param condition 条件
     * @param progress  進み具合を受け取るもの
     * @param room      行の数を受け取り、メモリーの空きが足りるかを返すもの（{@link CsvAdmission.Permit#reserve} を呼ぶ）
     * @param action    1 行ごとに呼ぶ処理
     * @return 結果
     */
    @Transactional(readOnly = true)
    CsvRun forEachAlone(TenantContext tenant, String userId, BulkDownload kind, BulkDownloadCondition condition,
            CsvProgress progress, LongFunction<CsvAdmission.Room> room, Consumer<Row> action) {
        if (!lock.tryLock(tenant, userId)) {
            return CsvRun.USER_BUSY;
        }
        try {
            long total = count(tenant, kind, condition).rows();
            progress.started(total);
            CsvAdmission.Room fits = room.apply(total);
            if (fits != CsvAdmission.Room.OK) {
                return CsvRun.refused(fits);
            }
            Groups groups = groups(kind, condition);
            List<String> codes = db.sql(tenant, "SELECT " + groups.codeColumn() + groups.where().sql()
                            + " ORDER BY " + groups.codeColumn())
                    .params(groups.where().params())
                    .query(String.class)
                    .list();
            GroupReader reader = switch (kind) {
                case LECTURES -> (code, last, limit) -> readLecture(tenant, code, groups.rows(), last, limit);
                case STUDENTS -> (code, last, limit) -> readStudent(tenant, code, groups.rows(), last, limit);
            };
            return readGroups(codes, reader, progress, action);
        } finally {
            lock.release(tenant, userId);
        }
    }

    // まとまり（講義・学生）を選ぶ SQL と、まとまりごとに読む出席の条件。
    // codeColumn はまとまりのコードの列（別名付き）、attendanceColumn はそれに当たる出席の列
    private record Groups(String codeColumn, String attendanceColumn, Query where, Query rows) {
    }

    private static Groups groups(BulkDownload kind, BulkDownloadCondition condition) {
        return switch (kind) {
            case LECTURES -> new Groups("l.lecture_code", "a.lecture_code", lectureWhere(condition),
                    periodWhere(condition.dateFrom(), condition.dateTo()));
            case STUDENTS -> new Groups("s.student_code", "a.student_code", studentWhere(condition),
                    studentRowsWhere(condition));
        };
    }

    // 条件に合う行と、まとまり（講義・学生）の数。まとまりを先に選び、講義ごとはその講義の出席を主キーで、
    // 学生ごとはその学生の出席を学生から引くインデックス（idx_attendances_student_status）で数える
    private Count count(TenantContext tenant, BulkDownload kind, BulkDownloadCondition condition) {
        Groups groups = groups(kind, condition);
        Map<String, Object> params = new HashMap<>(groups.where().params());
        params.putAll(groups.rows().params());
        return db.sql(tenant, "SELECT COUNT(*) AS n, COUNT(DISTINCT " + groups.attendanceColumn() + ") AS groups_n"
                        + " FROM t_attendances a WHERE a.tenant_code = :tenant"
                        + " AND " + groups.attendanceColumn() + " IN (SELECT " + groups.codeColumn() + groups.where().sql() + ")"
                        + groups.rows().sql())
                .params(params)
                .query((rs, n) -> new Count(rs.getLong("n"), rs.getLong("groups_n")))
                .single();
    }

    // 1 つのまとまり（講義・学生）の行を、前に読んだ行（last。最初は null）の続きから limit 行まで読む
    @FunctionalInterface
    private interface GroupReader {
        List<Row> read(String code, Row last, int limit);
    }

    // まとまり（講義・学生）ごとに読み、区切りの大きさで進み具合に知らせる。1 つの区切りには、いくつかのまとまりの行が入ることも、
    // 1 つのまとまりの一部だけが入ることもある。進み具合がやめさせたら、残りは読まない
    private static CsvRun readGroups(List<String> codes, GroupReader reader, CsvProgress progress,
            Consumer<Row> action) {
        int size = progress.nextRows();
        int inChunk = 0;
        long started = System.nanoTime();
        for (int i = 0; i < codes.size(); i++) {
            Row last = null;
            while (true) {
                int limit = size - inChunk;
                List<Row> rows = reader.read(codes.get(i), last, limit);
                rows.forEach(action);
                inChunk += rows.size();
                boolean groupDone = rows.size() < limit;
                if (inChunk >= size) {
                    // 区切りを 1 つ読み終えた
                    if (!progress.chunkDone(inChunk, System.nanoTime() - started)) {
                        return groupDone && i == codes.size() - 1 ? CsvRun.DONE : CsvRun.STOPPED;
                    }
                    size = progress.nextRows();
                    inChunk = 0;
                    started = System.nanoTime();
                }
                if (groupDone) {
                    break;
                }
                last = rows.getLast();
            }
        }
        if (inChunk > 0) {
            // 最後の区切り（ここで終わるので、やめるかどうかは聞かない）
            progress.chunkDone(inChunk, System.nanoTime() - started);
        }
        return CsvRun.DONE;
    }

    // 1 つの講義の出席を、前に読んだ行（last）の続きから、主キーの順に limit 行まで読む。
    // 続きの条件は、行の比較 (a, b, c) > (…) にしない（MariaDB が主キーの範囲に使わず、講義の先頭から読み直すため）
    private List<Row> readLecture(TenantContext tenant, String lectureCode, Query period, Row last, int limit) {
        Map<String, Object> params = new HashMap<>(period.params());
        params.put("lecture", lectureCode);
        String after = "";
        if (last != null) {
            after = " AND (a.lecture_date > :lastDate OR (a.lecture_date = :lastDate"
                    + " AND (a.period_no > :lastPeriod OR (a.period_no = :lastPeriod AND a.student_code > :lastStudent))))";
            params.put("lastDate", last.lectureDate());
            params.put("lastPeriod", last.periodNo());
            params.put("lastStudent", last.studentCode());
        }
        return db.sql(tenant, """
                SELECT a.lecture_code, a.lecture_date, a.period_no, a.student_code, a.status_code
                  FROM t_attendances a
                 WHERE a.tenant_code = :tenant AND a.lecture_code = :lecture"""
                        + period.sql() + after
                        + " ORDER BY a.lecture_date, a.period_no, a.student_code LIMIT :limit")
                .params(params)
                .param("limit", limit)
                .query((rs, n) -> new Row(rs.getString("lecture_code"), rs.getString("lecture_date"),
                        rs.getInt("period_no"), rs.getString("student_code"), rs.getString("status_code")))
                .list();
    }

    // 1 人の学生の出席を、前に読んだ行（last）の続きから、講義コード・実施日・時限の順に limit 行まで読む（学生から引くインデックス）。
    // 続きの条件は、行の比較にしない（readLecture と同じ）
    private List<Row> readStudent(TenantContext tenant, String studentCode, Query rowsWhere, Row last, int limit) {
        Map<String, Object> params = new HashMap<>(rowsWhere.params());
        params.put("student", studentCode);
        String after = "";
        if (last != null) {
            after = " AND (a.lecture_code > :lastLecture OR (a.lecture_code = :lastLecture"
                    + " AND (a.lecture_date > :lastDate OR (a.lecture_date = :lastDate AND a.period_no > :lastPeriod))))";
            params.put("lastLecture", last.lectureCode());
            params.put("lastDate", last.lectureDate());
            params.put("lastPeriod", last.periodNo());
        }
        return db.sql(tenant, """
                SELECT a.lecture_code, a.lecture_date, a.period_no, a.student_code, a.status_code
                  FROM t_attendances a
                 WHERE a.tenant_code = :tenant AND a.student_code = :student"""
                        + rowsWhere.sql() + after
                        + " ORDER BY a.lecture_code, a.lecture_date, a.period_no LIMIT :limit")
                .params(params)
                .param("limit", limit)
                .query((rs, n) -> new Row(rs.getString("lecture_code"), rs.getString("lecture_date"),
                        rs.getInt("period_no"), rs.getString("student_code"), rs.getString("status_code")))
                .list();
    }

    /**
     * 講義を選ぶ FROM と WHERE。講義と講義の属性（1 講義に 1 行）をつなぎ、キーワード・属性・担当で絞る（期間は {@code periodWhere}）。
     * 文字列をつなぐときは、つなぎ目の空白を忘れないように、各部分を空白で始める
     */
    private static Query lectureWhere(BulkDownloadCondition condition) {
        Map<String, Object> params = new HashMap<>();
        StringBuilder sql = new StringBuilder("""
                 FROM t_lectures l
                 LEFT JOIN t_lecture_attributes la ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code
                 WHERE l.tenant_code = :tenant
                """);
        if (condition.keyword() != null && !condition.keyword().isBlank()) {
            sql.append(" AND (l.lecture_code LIKE :keyword OR l.lecture_name LIKE :keyword OR l.lecture_name LIKE :keywordWide)");
            params.put("keyword", SearchKeyword.contains(condition.keyword()));
            params.put("keywordWide", SearchKeyword.contains(SearchKeyword.toFullWidth(condition.keyword())));
        }
        List<String> columns = new ArrayList<>(condition.attrValues().keySet());
        for (String column : columns) {
            if (!ATTR_COLUMN.matcher(column).matches()) {
                throw new IllegalArgumentException("属性の列名が不正です: " + column);
            }
            sql.append(" AND la.").append(column).append(" = :").append(column);
            params.put(column, condition.attrValues().get(column));
        }
        if (condition.viewerUserId() != null) {
            // 担当の講義だけ（すべての講義を見られる立場は絞らない）
            sql.append(" AND EXISTS (SELECT 1 FROM t_lecture_instructors li WHERE li.tenant_code = :tenant"
                    + " AND li.lecture_code = l.lecture_code AND li.user_id = :viewer)");
            params.put("viewer", condition.viewerUserId());
        }
        return new Query(sql.toString(), params);
    }

    // 出席の期間の条件（実施日。出席の表の別名 a）
    private static Query periodWhere(LocalDate from, LocalDate to) {
        Map<String, Object> params = new HashMap<>();
        StringBuilder sql = new StringBuilder();
        if (from != null) {
            sql.append(" AND a.lecture_date >= :from");
            params.put("from", from);
        }
        if (to != null) {
            sql.append(" AND a.lecture_date <= :to");
            params.put("to", to);
        }
        return new Query(sql.toString(), params);
    }

    /**
     * 学生を選ぶ FROM と WHERE（学生ごと）。キーワード（学籍番号・氏名・フリガナ。学生一覧と同じ）と学生の属性
     * （同じ年度の 1 行でそろうもの。出席率リストの学生別と同じ）で絞る。担当の講義だけの人は、担当の講義の履修者だけ（学生一覧と同じ）。
     * 文字列をつなぐときは、つなぎ目の空白を忘れないように、各部分を空白で始める
     */
    private static Query studentWhere(BulkDownloadCondition condition) {
        Map<String, Object> params = new HashMap<>();
        StringBuilder sql = new StringBuilder(" FROM t_students s WHERE s.tenant_code = :tenant");
        if (condition.keyword() != null && !condition.keyword().isBlank()) {
            sql.append(" AND (s.student_code LIKE :keyword"
                    + " OR CONCAT_WS('', s.family_name, s.given_name) LIKE :keyword"
                    + " OR CONCAT_WS(' ', s.family_name, s.given_name) LIKE :keyword"
                    + " OR CONCAT_WS('', s.family_name_kana, s.given_name_kana) LIKE :keyword"
                    + " OR CONCAT_WS(' ', s.family_name_kana, s.given_name_kana) LIKE :keyword)");
            params.put("keyword", SearchKeyword.contains(condition.keyword().strip()));
        }
        if (!condition.attrValues().isEmpty()) {
            sql.append(" AND EXISTS (SELECT 1 FROM t_student_attributes sa WHERE sa.tenant_code = :tenant"
                    + " AND sa.student_code = s.student_code");
            for (String column : new ArrayList<>(condition.attrValues().keySet())) {
                if (!ATTR_COLUMN.matcher(column).matches()) {
                    throw new IllegalArgumentException("属性の列名が不正です: " + column);
                }
                sql.append(" AND sa.").append(column).append(" = :").append(column);
                params.put(column, condition.attrValues().get(column));
            }
            sql.append(")");
        }
        if (condition.viewerUserId() != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM t_enrollments e JOIN t_lecture_instructors li"
                    + " ON li.tenant_code = e.tenant_code AND li.lecture_code = e.lecture_code"
                    + " WHERE e.tenant_code = :tenant AND e.student_code = s.student_code AND li.user_id = :viewer)");
            params.put("viewer", condition.viewerUserId());
        }
        return new Query(sql.toString(), params);
    }

    // 学生ごとに読む出席の条件（出席の表の別名 a）：期間と、担当の講義だけの人は担当の講義の出席だけ
    private static Query studentRowsWhere(BulkDownloadCondition condition) {
        Query period = periodWhere(condition.dateFrom(), condition.dateTo());
        if (condition.viewerUserId() == null) {
            return period;
        }
        Map<String, Object> params = new HashMap<>(period.params());
        params.put("viewer", condition.viewerUserId());
        return new Query(period.sql() + " AND a.lecture_code IN (SELECT li.lecture_code FROM t_lecture_instructors li"
                + " WHERE li.tenant_code = :tenant AND li.user_id = :viewer)", params);
    }
}
