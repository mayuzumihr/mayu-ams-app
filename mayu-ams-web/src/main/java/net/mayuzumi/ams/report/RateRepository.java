package net.mayuzumi.ams.report;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import net.mayuzumi.ams.csvjob.CsvProgress;
import net.mayuzumi.ams.csvjob.CsvRun;
import net.mayuzumi.ams.csvjob.CsvUserLock;
import net.mayuzumi.ams.student.StudentRow;
import net.mayuzumi.ams.tenant.TenantContext;
import net.mayuzumi.ams.tenant.TenantJdbc;
import net.mayuzumi.ams.web.Paging;
import net.mayuzumi.ams.web.SearchKeyword;

/**
 * 出席率のリスト（①〜④）を DB で集計する。
 *
 * <p>出席区分（{@code t_attendance_statuses}）ごとに時限の数を数える。出席の行がない時限（履修者 × 開講時限で、行のないもの）は未入力に足す
 * （そのため、未入力の区分のフラグを変えても、どの画面の出席率も同じになる）。
 * 出席率は、出席として数える区分の時限の数の合計 ÷ 出席すべき時限に数える区分の時限の数の合計
 * （{@code counts_as_attended}・{@code counts_as_required}）。
 *
 * <p>期間は実施日（{@code t_attendances}・{@code t_lecture_periods} の {@code lecture_date}）で絞る。
 * 期間を指定したときは、行も、期間内に開講時限がある講義（①は、その講義を履修している学生）だけにする。
 * 学生の条件は学生一覧（{@code StudentRepository}）、講義の条件は講義一覧（{@code LectureRepository}）と同じ。
 * 一般教員（{@link RateCondition#viewerUserId()} があるとき）は、担当の講義の分だけを数える。
 *
 * <p>SQL は部品（{@code Sql}。文と、その中のパラメーターの値の組）をつないで作る。
 */
@Repository
class RateRepository {

    private static final List<String> ATTR_NAMES = IntStream.rangeClosed(1, 10)
            .mapToObj(i -> "attr_%02d".formatted(i))
            .toList();

    // 条件に使える属性の列名。SQL に列名を埋め込むので、この形だけ許す
    private static final Pattern ATTR_COLUMN = Pattern.compile("attr_(0[1-9]|10)");

    private static final String STUDENT_COLUMNS = " s.student_code, s.family_name, s.given_name";
    private static final String NO_STUDENT_COLUMNS = " NULL AS student_code, NULL AS family_name,"
            + " NULL AS given_name";
    private static final String LECTURE_COLUMNS = " l.lecture_code, l.lecture_name";
    private static final String NO_LECTURE_COLUMNS = " NULL AS lecture_code, NULL AS lecture_name";
    // 出席の集計の列名（status0, status1, …）。出席区分の順番から作り、コードは列名にしない
    private static final String STATUS_COLUMN = "status%d";

    private final TenantJdbc db;
    private final CsvUserLock lock;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param db   DB の入口
     * @param lock 同じ人の CSV の処理を同時に 1 つにするロック
     */
    RateRepository(TenantJdbc db, CsvUserLock lock) {
        this.db = db;
        this.lock = lock;
    }

    /**
     * 数える出席区分を読む（リストの列になる）。
     *
     * @param tenant ログインしている人のテナント
     * @return 出席区分（表示順）
     */
    List<RateStatus> statuses(TenantContext tenant) {
        return db.sql(tenant, """
                SELECT st.status_code, st.status_name, st.counts_as_attended, st.counts_as_required,
                       st.status_code = t.unrecorded_status_code AS unrecorded
                  FROM t_attendance_statuses st
                  JOIN t_tenants t ON t.tenant_code = st.tenant_code
                 WHERE st.tenant_code = :tenant
                 ORDER BY st.display_order, st.status_code
                """)
                .query(RateStatus.class)
                .list();
    }

    /**
     * リストの行の数を数える（ページ送りに使う）。
     *
     * @param tenant    ログインしている人のテナント
     * @param list      リストの種類
     * @param condition 条件
     * @return 行の数
     */
    int count(TenantContext tenant, RateList list, RateCondition condition) {
        Query query = query(list, condition);
        Sql sql = Sql.of("SELECT COUNT(*)").then(query.from()).then(query.where());
        return db.sql(tenant, sql.text())
                .params(sql.params())
                .query(Integer.class)
                .single();
    }

    /**
     * リストの行を、ページの分だけ読む。
     *
     * <p>そのページの行（学生・講義・属性）を {@code WITH w} で決め、その行の学籍番号（①②）・講義コード（③④）の出席と
     * 履修者 × 開講時限だけを数えて、行に {@code LEFT JOIN} でつなぐ（{@code slice}。テナントの出席すべてを集計してから絞ることはしない）。
     * 1 本の SQL なので、行と集計は同じ時点のデータを読む。
     *
     * @param tenant    ログインしている人のテナント
     * @param list      リストの種類
     * @param condition 条件
     * @param statuses  数える出席区分（{@link #statuses(TenantContext)}。行の {@link RateRow#counts()} はこの順）
     * @param offset    読み飛ばす行の数
     * @param limit     読む行の数
     * @return リストの行（①② は学籍番号・講義コード、③④ は講義コード・学籍番号の順）
     */
    List<RateRow> find(TenantContext tenant, RateList list, RateCondition condition, List<RateStatus> statuses,
            int offset, int limit) {
        Query query = query(list, condition);
        Sql window = query.window(Sql.EMPTY,
                Sql.of(" LIMIT :limit OFFSET :offset", Map.of("limit", limit, "offset", offset)));
        return slice(tenant, list, window, statuses, condition);
    }

    /**
     * 区切りの行（window。{@code Query.window}）に、その行の分だけの集計をつないで読む（画面の 1 ページと CSV の 1 区切りで共通）。
     *
     * <p>集計は、区切りの行の学籍番号（①②）・講義コード（③④）を起点に、出席・履修を引く（{@code source}。値を並べた {@code IN} にしない）。
     * ②④ はその学生・講義のすべての組を数えるが、行とは学生と講義の両方でつなぐので、行にない組は使わない
     */
    private List<RateRow> slice(TenantContext tenant, RateList list, Sql window, List<RateStatus> statuses,
            RateCondition condition) {
        String drive = mainKey(list);
        List<String> keys = keysOf(list);
        boolean onlyViewer = onlyViewerLectures(list, condition);
        Sql sql = Sql.of("WITH w AS (").then(window).then(")")
                .then(" SELECT w.*," + RATE_COLUMNS.formatted(statusColumns(statuses)) + " FROM w LEFT JOIN (")
                .then(recordedSelect(statuses, keys, drive, condition, onlyViewer))
                .then(") r ON " + on("r", keys, "w") + "\n LEFT JOIN (")
                .then(slotsSelect(keys, drive, condition, onlyViewer))
                .then(") u ON " + on("u", keys, "w") + "\n")
                .then(orderBy(list, "w"));
        return db.sql(tenant, sql.text())
                .params(sql.params())
                .query((rs, rowNum) -> row(base(rs), recorded(rs, statuses), rs.getInt("slots"), statuses))
                .list();
    }

    /**
     * リストのすべての行を、区切りの大きさを {@link #CHUNK_ROWS} に決めて、並び順に 1 行ずつ渡す（テストで、画面と同じ結果になるかを確かめる）。
     *
     * <p>アプリの CSV はこのメソッドを使わず、{@link #forEachAlone} から、区切りの大きさを自動で決めるほうの
     * {@link #forEach(TenantContext, RateList, RateCondition, List, CsvProgress, Consumer)} を使う。
     *
     * <p>行を {@link #CHUNK_ROWS} 行（1000 行）ずつに区切り、区切りごとに {@link #find} と同じ方法でその行の分だけを集計する。
     * 次の区切りは、前の区切りの最後の行の続きから読む（並び順の列で比べる。{@code OFFSET} は使わない）。
     * 全部の区切りを、読み取りだけの 1 つのトランザクションで読むので、すべての行が同じ時点のデータになる。
     *
     * @param tenant    ログインしている人のテナント
     * @param list      リストの種類
     * @param condition 条件
     * @param statuses  数える出席区分
     * @param action    1 行ごとに呼ぶ処理
     */
    @Transactional(readOnly = true)
    void forEach(TenantContext tenant, RateList list, RateCondition condition, List<RateStatus> statuses,
            Consumer<RateRow> action) {
        forEach(tenant, list, condition, statuses, CHUNK_ROWS, action);
    }

    /**
     * {@link #forEach(TenantContext, RateList, RateCondition, List, Consumer)} を、区切りの行の数を決めて行う（テストで区切りを小さくする）。
     *
     * @param tenant    ログインしている人のテナント
     * @param list      リストの種類
     * @param condition 条件
     * @param statuses  数える出席区分
     * @param chunkRows 1 区切りの行の数
     * @param action    1 行ごとに呼ぶ処理
     */
    @Transactional(readOnly = true)
    void forEach(TenantContext tenant, RateList list, RateCondition condition, List<RateStatus> statuses,
            int chunkRows, Consumer<RateRow> action) {
        forEach(tenant, list, condition, statuses, CsvProgress.fixed(chunkRows), action);
    }

    /**
     * {@link #forEach(TenantContext, RateList, RateCondition, List, Consumer)} を、区切りの大きさを進み具合（{@code progress}）に聞き、
     * 区切りごとに知らせながら行う。
     *
     * <p>区切りごとに、次の区切りの行の数を聞き（{@link CsvProgress#nextRows()}）、その区切りの SQL の時間を測って知らせる。
     * やめさせたら（{@link CsvProgress#chunkDone} が {@code false}）、残りの区切りは読まない。ただし、最後の区切りを読み終えていれば、最後まで読んだことにする。
     *
     * @param tenant    ログインしている人のテナント
     * @param list      リストの種類
     * @param condition 条件
     * @param statuses  数える出席区分
     * @param progress  進み具合を受け取るもの
     * @param action    1 行ごとに呼ぶ処理
     * @return 最後まで読んだら {@code true}。途中でやめたら {@code false}
     */
    boolean forEach(TenantContext tenant, RateList list, RateCondition condition, List<RateStatus> statuses,
            CsvProgress progress, Consumer<RateRow> action) {
        Query query = query(list, condition);
        RateRow last = null;
        while (true) {
            int chunkRows = Math.max(1, progress.nextRows());
            Sql limit = Sql.of(" LIMIT :limit", Map.of("limit", chunkRows));
            long begin = System.nanoTime();
            List<RateRow> rows = slice(tenant, list, query.window(after(list, query.keyAlias(), last), limit),
                    statuses, condition);
            long read = System.nanoTime() - begin;
            rows.forEach(action);
            boolean go = progress.chunkDone(rows.size(), read);
            if (rows.size() < chunkRows) {
                return true;
            }
            if (!go) {
                return false;
            }
            last = rows.get(rows.size() - 1);
        }
    }

    /**
     * CSV の 1 区切りのいちばん大きい行の数。画面で選べるいちばん多い行数（{@link Paging#SIZES}）と同じにする
     * （画面がすでに 1 本の SQL で出している単位なので、新しい値を作らない。2026-11-20 に利用者と決めた）。
     * CSV を作るときの区切りの大きさは、この行の数までのあいだで、1 区切りの時間から自動で決める（{@code csvjob} の {@code CsvAdmission}）。
     */
    static final int CHUNK_ROWS = Collections.max(Paging.SIZES);

    /**
     * 前の区切りの最後の行（last）より後ろの行だけにする条件。並び順の列（{@code orderKeys}）で比べる。last が {@code null} なら最初の区切り
     */
    private static Sql after(RateList list, String alias, RateRow last) {
        if (last == null) {
            return Sql.EMPTY;
        }
        List<String> keys = orderKeys(list);
        Map<String, Object> params = new LinkedHashMap<>();
        for (int i = 0; i < keys.size(); i++) {
            params.put("after" + i, STUDENT_KEY.equals(keys.get(i)) ? last.studentCode() : last.lectureCode());
        }
        String first = alias + "." + keys.get(0);
        if (keys.size() == 1) {
            return Sql.of(" AND " + first + " > :after0", params);
        }
        String second = alias + "." + keys.get(1);
        return Sql.of(" AND (" + first + " > :after0 OR (" + first + " = :after0 AND " + second + " > :after1))",
                params);
    }

    /**
     * 同じ人の CSV の処理がほかで動いていなければ、リストのすべての行を {@link #forEach} と同じく 1 行ずつ渡す。
     *
     * <p>CSV はすべての行を集計するので重い。同じ人が続けて押しても DB の仕事が重ならないよう、
     * 同じ人のロック（{@link CsvUserLock}。出席率リストの CSV とファイル操作の一括の処理で共通）を待たずに取り、取れなければ何もしない。
     * 終わったら（途中で失敗しても）外し、接続が切れたときも DB が外す。
     *
     * <p>ロックを取れたら、行の数を数えて進み具合（{@code progress}）に知らせ、区切りの大きさを聞き、区切りを 1 つ書き終えるたびに知らせる。
     * 進み具合がやめさせたら、残りの区切りは読まない。
     *
     * <p>ロックを取るのと外すのを同じ接続にするため、読み取りだけの 1 つのトランザクションで実行する
     * （すべての行が同じ時点のデータになる）。
     *
     * @param tenant    ログインしている人のテナント
     * @param userId    ログインしている人のユーザー ID（ロックの名前）
     * @param list      リストの種類
     * @param condition 条件
     * @param statuses  数える出席区分
     * @param progress  進み具合を受け取るもの
     * @param start     ロックを取れたとき、最初の行の前に 1 回だけ呼ぶ処理（見出しを書く）
     * @param action    1 行ごとに呼ぶ処理
     * @return 結果（作った、同じ人の処理がほかで動いていた、途中でやめた）
     */
    @Transactional(readOnly = true)
    CsvRun forEachAlone(TenantContext tenant, String userId, RateList list, RateCondition condition,
            List<RateStatus> statuses, CsvProgress progress, Runnable start, Consumer<RateRow> action) {
        if (!lock.tryLock(tenant, userId)) {
            return CsvRun.USER_BUSY;
        }
        try {
            progress.started(count(tenant, list, condition));
            start.run();
            return forEach(tenant, list, condition, statuses, progress, action)
                    ? CsvRun.DONE : CsvRun.STOPPED;
        } finally {
            lock.release(tenant, userId);
        }
    }



    // ---- SQL の部品 ----

    /**
     * SQL の部品：文と、その中の名前付きパラメーターの値（{@code :tenant} は {@link TenantJdbc} が入れるので入れない）。
     * つなぐと、値もいっしょに合わせる（同じ名前の値は同じになるように作る）。
     * 文をつなぐときは、つなぎ目の空白を忘れないように、各部分を空白で始める
     */
    private record Sql(String text, Map<String, Object> params) {

        static final Sql EMPTY = of("");

        static Sql of(String text) {
            return new Sql(text, Map.of());
        }

        static Sql of(String text, Map<String, Object> params) {
            return new Sql(text, params);
        }

        Sql then(Sql next) {
            if (next.params().isEmpty()) {
                return new Sql(text + next.text(), params);
            }
            Map<String, Object> merged = new LinkedHashMap<>(params);
            merged.putAll(next.params());
            return new Sql(text + next.text(), Collections.unmodifiableMap(merged));
        }

        Sql then(String next) {
            return new Sql(text + next, params);
        }
    }

    /**
     * リストの行の SQL の部品（集計はつながない。集計は {@code slice} がつなぐ）。
     *
     * @param columns  SELECT の列（学生・講義・属性・履修者数）
     * @param from     数える対象の行（学生、学生 × 講義、講義、講義 × 学生）
     * @param where    条件
     * @param keyAlias 集計とつなぐ列（{@code keysOf}）を持ち、並び順を決める、行の側の表の別名
     * @param orderBy  並び順（インデックスの順に読み、{@code LIMIT} で止められる列で書く）
     * @param asWritten 区切りの行の SQL で、表を FROM に書いた順に読ませるか（{@code SELECT STRAIGHT_JOIN}。②④）
     */
    private record Query(String columns, Sql from, Sql where, String keyAlias, String orderBy, boolean asWritten) {

        /**
         * 区切りの行：行だけの SELECT に、範囲（range。前の区切りの続きなど）と行の数（limit）を付けたもの
         */
        Sql window(Sql range, Sql limit) {
            return Sql.of("SELECT" + (asWritten ? " STRAIGHT_JOIN" : "") + columns)
                    .then(from).then(where).then(range).then(orderBy).then(limit);
        }
    }

    private static Query query(RateList list, RateCondition condition) {
        String viewer = condition.viewerUserId();
        Sql attrConditions = attrConditions(list.studentFirst() ? "x" : "la", condition);
        return switch (list) {
            case STUDENTS_SUMMARY -> new Query(
                    STUDENT_COLUMNS + "," + NO_LECTURE_COLUMNS + "," + attrColumns("sa") + ", 0 AS students",
                    Sql.of(" FROM t_students s").then(studentAttributes(attrConditions)),
                    studentWhere(condition, attrConditions)
                            // 一般教員：担当の講義を履修している学生だけ
                            .then(viewer == null ? Sql.EMPTY : Sql.of(" AND EXISTS (SELECT 1 FROM t_enrollments ve"
                                    + " WHERE ve.tenant_code = s.tenant_code AND ve.student_code = s.student_code")
                                    .then(viewerLecture("ve", viewer)).then(")"))
                            .then(studentOpenedInPeriod(condition)),
                    "s", orderBy(list, "s"), false);
            // ②④ の区切りの行は、履修（e）から並び順のインデックスの順に読み、LIMIT で止める（SELECT STRAIGHT_JOIN で FROM に書いた順に読ませる）。
            // 順を決めないと、MariaDB は属性の条件があると属性（sa・la）から読み、毎回すべての組を並べ替える
            // （VM で ② の年度だけの 2 ページ目 2.23 → 0.017 秒。2026-11-20。絞った条件では少し遅くなる：北海道 0.91 → 1.41 秒）
            case STUDENT_LECTURES -> new Query(
                    STUDENT_COLUMNS + "," + LECTURE_COLUMNS + "," + attrColumns("sa") + ", 0 AS students",
                    Sql.of(" FROM t_enrollments e JOIN t_students s"
                            + " ON s.tenant_code = e.tenant_code AND s.student_code = e.student_code")
                            .then(studentAttributes(attrConditions))
                            .then(" JOIN t_lectures l"
                                    + " ON l.tenant_code = e.tenant_code AND l.lecture_code = e.lecture_code\n"),
                    studentWhere(condition, attrConditions).then(" AND e.tenant_code = :tenant")
                            .then(viewerLecture("e", viewer)).then(openedInPeriod("e", condition)),
                    // 履修の主キー（tenant_code, student_code, lecture_code）の順
                    "e", orderBy(list, "e"), true);
            case LECTURES_SUMMARY -> new Query(
                    NO_STUDENT_COLUMNS + "," + LECTURE_COLUMNS + "," + attrColumns("la") + """
                            , (SELECT COUNT(*) FROM t_enrollments ce
                                WHERE ce.tenant_code = l.tenant_code AND ce.lecture_code = l.lecture_code) AS students
                            """,
                    Sql.of(" FROM t_lectures l" + LECTURE_ATTRIBUTES),
                    lectureWhere(condition, attrConditions).then(openedInPeriod("l", condition)),
                    "l", orderBy(list, "l"), false);
            case LECTURE_STUDENTS -> new Query(
                    STUDENT_COLUMNS + "," + LECTURE_COLUMNS + "," + attrColumns("la") + ", 0 AS students",
                    Sql.of(" FROM t_enrollments e JOIN t_lectures l"
                            + " ON l.tenant_code = e.tenant_code AND l.lecture_code = e.lecture_code"
                            + LECTURE_ATTRIBUTES
                            + " JOIN t_students s"
                            + " ON s.tenant_code = e.tenant_code AND s.student_code = e.student_code\n"),
                    lectureWhere(condition, attrConditions).then(" AND e.tenant_code = :tenant")
                            .then(openedInPeriod("e", condition)),
                    // 履修の idx_enrollments_lecture_year（tenant_code, lecture_code, fiscal_year と主キーの student_code）の順。
                    // 1 つの講義の年度は 1 つ（uq_lecture_attributes_lecture と外部キー）なので、講義コード・学籍番号の順と同じ
                    "e", " ORDER BY e.lecture_code, e.fiscal_year, e.student_code", true);
        };
    }

    // 属性の条件（alias.attr_NN = :attr_NN）
    private static Sql attrConditions(String alias, RateCondition condition) {
        StringBuilder sql = new StringBuilder();
        Map<String, Object> params = new LinkedHashMap<>();
        condition.attrValues().forEach((column, value) -> {
            if (!ATTR_COLUMN.matcher(column).matches()) {
                throw new IllegalArgumentException("属性の列名が不正です: " + column);
            }
            sql.append(" AND ").append(alias).append('.').append(column).append(" = :").append(column);
            params.put(column, value);
        });
        return Sql.of(sql.toString(), params);
    }

    private static String attrColumns(String alias) {
        return ATTR_NAMES.stream().map(name -> " " + alias + "." + name).collect(Collectors.joining(","));
    }

    /**
     * 学生（s）につなぐ学生の属性（条件に合う年度のうちいちばん新しい年度の 1 行）。学生一覧と同じ。
     * 属性の条件があるときは、その 1 行がある学生だけを出す（studentWhere。年度の違う行どうしで条件を混ぜない）
     */
    private static Sql studentAttributes(Sql attrConditions) {
        return Sql.of("""
                 LEFT JOIN t_student_attributes sa
                   ON sa.tenant_code = s.tenant_code AND sa.student_code = s.student_code
                  AND sa.fiscal_year = (SELECT MAX(x.fiscal_year) FROM t_student_attributes x
                                         WHERE x.tenant_code = s.tenant_code AND x.student_code = s.student_code
                """).then(attrConditions).then(")\n");
    }

    private static Sql studentWhere(RateCondition condition, Sql attrConditions) {
        Sql sql = Sql.of(" WHERE s.tenant_code = :tenant");
        if (hasText(condition.keyword())) {
            sql = sql.then(Sql.of(" AND (s.student_code LIKE :keyword"
                    + " OR CONCAT_WS('', s.family_name, s.given_name) LIKE :keyword"
                    + " OR CONCAT_WS(' ', s.family_name, s.given_name) LIKE :keyword"
                    + " OR CONCAT_WS('', s.family_name_kana, s.given_name_kana) LIKE :keyword"
                    + " OR CONCAT_WS(' ', s.family_name_kana, s.given_name_kana) LIKE :keyword)",
                    Map.of("keyword", SearchKeyword.contains(condition.keyword()))));
        }
        if (!attrConditions.text().isEmpty()) {
            sql = sql.then(" AND sa.student_code IS NOT NULL");
        }
        return sql;
    }

    // 講義の属性（講義に 1 行。l の後ろにつなぐ）
    private static final String LECTURE_ATTRIBUTES = """
             LEFT JOIN t_lecture_attributes la
               ON la.tenant_code = l.tenant_code AND la.lecture_code = l.lecture_code
            """;

    private static Sql lectureWhere(RateCondition condition, Sql attrConditions) {
        Sql sql = Sql.of(" WHERE l.tenant_code = :tenant");
        if (hasText(condition.keyword())) {
            // 講義名は全角で登録しているので、入力のままと全角にしたものの両方で探す（講義一覧と同じ）
            sql = sql.then(Sql.of(" AND (l.lecture_code LIKE :keyword OR l.lecture_name LIKE :keyword"
                    + " OR l.lecture_name LIKE :keywordWide)",
                    Map.of("keyword", SearchKeyword.contains(condition.keyword()),
                            "keywordWide", SearchKeyword.contains(SearchKeyword.toFullWidth(condition.keyword())))));
        }
        return sql.then(viewerLecture("l", condition.viewerUserId())).then(attrConditions);
    }

    /**
     * 一般教員（viewer が null でないとき）：担当の講義だけにする条件。alias は講義コードを持つ表。
     * 講義担当の表の別名は alias から作る（1 つの SQL に何回出てもぶつからない）
     */
    private static Sql viewerLecture(String alias, String viewer) {
        if (viewer == null) {
            return Sql.EMPTY;
        }
        String vi = alias + "_vi";
        return Sql.of(" AND EXISTS (SELECT 1 FROM t_lecture_instructors " + vi
                + " WHERE " + vi + ".tenant_code = " + alias + ".tenant_code"
                + " AND " + vi + ".lecture_code = " + alias + ".lecture_code"
                + " AND " + vi + ".user_id = :viewer)", Map.of("viewer", viewer));
    }

    /**
     * 期間を指定したとき（開始日・終了日のどちらかがあるとき）：期間内に開講時限がある講義だけにする条件。alias は講義コードを持つ表。
     * 期間がなければ空（今までどおり、属性などに合う行をすべて出す）。開講時限の表の別名は alias から作る。
     * EXISTS ではなく {@code (SELECT 1 … LIMIT 1) = 1} にする：EXISTS だと MariaDB が準結合（semi-join）にして、
     * 区切りごとにテナントの開講時限をすべて読んで一時表を作り（VM で 19 万行）、CSV の ②④ が区切り 1 つ約 1 秒になって
     * 制限時間で途中でやめた。この形なら、行ごとに開講時限の主キー（テナント・講義コード・実施日）で引く（2026-11-30）
     */
    private static Sql openedInPeriod(String alias, RateCondition condition) {
        if (condition.dateFrom() == null && condition.dateTo() == null) {
            return Sql.EMPTY;
        }
        String op = alias + "_op";
        return Sql.of(" AND (SELECT 1 FROM t_lecture_periods " + op
                + " WHERE " + op + ".tenant_code = :tenant"
                + " AND " + op + ".lecture_code = " + alias + ".lecture_code")
                .then(dateRange(op, condition)).then(" LIMIT 1) = 1");
    }

    /**
     * ① で期間を指定したとき：期間内に開講時限がある講義を 1 つ以上履修している学生（s）だけにする条件。
     * 一般教員は、そのうち担当の講義だけで見る。期間がなければ空。
     * {@code openedInPeriod} と同じ理由で、EXISTS ではなく {@code (SELECT 1 … LIMIT 1) = 1} にする（学生ごとに履修の主キーで引く）
     */
    private static Sql studentOpenedInPeriod(RateCondition condition) {
        if (condition.dateFrom() == null && condition.dateTo() == null) {
            return Sql.EMPTY;
        }
        return Sql.of(" AND (SELECT 1 FROM t_enrollments pe"
                + " WHERE pe.tenant_code = :tenant AND pe.student_code = s.student_code")
                .then(viewerLecture("pe", condition.viewerUserId()))
                .then(openedInPeriod("pe", condition)).then(" LIMIT 1) = 1");
    }

    // ---- 出席の集計（画面と CSV で共通） ----

    // 集計の単位の列（t_attendances・t_enrollments の列名）
    private static final String STUDENT_KEY = "student_code";
    private static final String LECTURE_KEY = "lecture_code";

    /** リストの 1 行が、どの列ごとの集計か（① 学生、③ 講義、②④ 学生と講義。この順）。 */
    private static List<String> keysOf(RateList list) {
        List<String> keys = new ArrayList<>(2);
        if (list.perStudent()) {
            keys.add(STUDENT_KEY);
        }
        if (list.perLecture()) {
            keys.add(LECTURE_KEY);
        }
        return keys;
    }

    /** 区切りの起点にする列（①② は学籍番号、③④ は講義コード）。 */
    private static String mainKey(RateList list) {
        return list.studentFirst() ? STUDENT_KEY : LECTURE_KEY;
    }

    /** 並び順の列：①② は学籍番号・講義コード、③④ は講義コード・学籍番号の順（{@code keysOf} の列）。 */
    private static List<String> orderKeys(RateList list) {
        List<String> order = new ArrayList<>(keysOf(list));
        if (!list.studentFirst()) {
            Collections.reverse(order);
        }
        return order;
    }

    // 並び順（alias は orderKeys の列を持つ表。②④ の e の列は、学生・講義の表の列と同じ値）
    private static String orderBy(RateList list, String alias) {
        return " ORDER BY " + keyColumns(alias, orderKeys(list));
    }

    /**
     * 集計の中で、担当の講義の出席だけを数えるか。講義ごとに数えないリスト（一般教員の ①）だけ
     * （講義ごとに数えるリストは、行を担当の講義に絞っているので、集計では絞らない）
     */
    private static boolean onlyViewerLectures(RateList list, RateCondition condition) {
        return condition.viewerUserId() != null && !list.perLecture();
    }

    // 集計の列（集計がない行は 0）。%s は出席区分ごとの列
    private static final String RATE_COLUMNS = "%s CAST(COALESCE(r.recorded, 0) AS SIGNED) AS recorded,"
            + " CAST(COALESCE(u.slots, 0) AS SIGNED) AS slots";

    private static String statusColumns(List<RateStatus> statuses) {
        StringBuilder sql = new StringBuilder();
        for (int i = 0; i < statuses.size(); i++) {
            String column = STATUS_COLUMN.formatted(i);
            sql.append(" CAST(COALESCE(r.").append(column).append(", 0) AS SIGNED) AS ").append(column).append(',');
        }
        return sql.toString();
    }

    /**
     * 集計の表の FROM（table は表、alias は別名。別名のあとにインデックスの指定を付けてもよい）。区切りの行（{@code w}）の drive の列を先に読み、そこから表を引く。
     * {@code STRAIGHT_JOIN} で読む順を決めるのは、MariaDB が区切りの行の数を {@code OFFSET} の分まで多く見積もり、
     * 深いページで表全体を読む計画を選ぶため（VM の DB で ① の 190 ページ目が 7.2 秒、決めると 0.8 秒。2026-11-20）
     */
    private static String source(String table, String alias, String drive) {
        String name = alias.split(" ")[0];
        return " FROM (SELECT DISTINCT k." + drive + " FROM w k) k STRAIGHT_JOIN " + table + " " + alias
                + " ON " + name + "." + drive + " = k." + drive;
    }

    /**
     * 出席の行を、keys ごと・出席区分ごとに数える SELECT（status0, status1, …、recorded）。
     * drive は数える範囲を区切りの行に絞る列（{@code source}）。期間は実施日で絞る。
     * onlyViewerLectures なら、担当の講義の出席だけ
     */
    private static Sql recordedSelect(List<RateStatus> statuses, List<String> keys, String drive,
            RateCondition condition, boolean onlyViewerLectures) {
        StringBuilder sql = new StringBuilder("SELECT ").append(keyColumns("a", keys)).append(", COUNT(*) AS recorded");
        Map<String, Object> params = new LinkedHashMap<>();
        for (int i = 0; i < statuses.size(); i++) {
            String column = STATUS_COLUMN.formatted(i);
            sql.append(", SUM(a.status_code = :").append(column).append(") AS ").append(column);
            params.put(column, statuses.get(i).statusCode());
        }
        // 引くインデックスを決める。講義から引くとき（③④）は主キー（テナント・講義コード・…）、学生から引くとき（①②）は
        // idx_attendances_student_status（テナント・学籍番号・講義コード・出席区分。履修への外部キー用。名前で指定するので、
        // db/create_tables.sql で名前を変えるときはここも直す）。決めないと、統計のぶれで MariaDB が idx_attendances_status
        // （テナント・出席区分）を選び、区切りの行ごとにテナントの出席をすべて読み直すことがある
        // （架空のデータ 580 万件の試験で、③ の 1 区切りが 1446 秒。①② では起きなかったが、同じ理由で決める。2026-11-20）
        String alias = "a FORCE INDEX (" + (LECTURE_KEY.equals(drive) ? "PRIMARY" : "idx_attendances_student_status") + ")";
        sql.append(source("t_attendances", alias, drive)).append(" WHERE a.tenant_code = :tenant");
        return Sql.of(sql.toString(), params)
                .then(dateRange("a", condition))
                .then(viewerLecture("a", onlyViewerLectures ? condition.viewerUserId() : null))
                .then(" GROUP BY " + keyColumns("a", keys));
    }

    /**
     * 履修者 × 開講時限の数を keys ごとに数える SELECT（slots。出席の行がない時限を未入力に足すため）。
     * 履修ごとに、その講義の期間内の開講時限を数えて足す（講義ごとの数は、MariaDB がサブクエリーの結果を覚えて使い回す）。
     * ほかは {@code recordedSelect} と同じ
     */
    private static Sql slotsSelect(List<String> keys, String drive, RateCondition condition,
            boolean onlyViewerLectures) {
        return Sql.of("SELECT " + keyColumns("se", keys) + ", SUM((SELECT COUNT(*) FROM t_lecture_periods p"
                + " WHERE p.tenant_code = :tenant AND p.lecture_code = se.lecture_code")
                .then(dateRange("p", condition))
                .then(")) AS slots" + source("t_enrollments", "se", drive) + " WHERE se.tenant_code = :tenant")
                .then(viewerLecture("se", onlyViewerLectures ? condition.viewerUserId() : null))
                .then(" GROUP BY " + keyColumns("se", keys));
    }

    private static String keyColumns(String alias, List<String> keys) {
        return keys.stream().map(key -> alias + "." + key).collect(Collectors.joining(", "));
    }

    // 集計（alias）と行（keyAlias）を、集計の単位の列で結ぶ条件
    private static String on(String alias, List<String> keys, String keyAlias) {
        return keys.stream()
                .map(key -> alias + "." + key + " = " + keyAlias + "." + key)
                .collect(Collectors.joining(" AND "));
    }

    // 実施日の範囲（alias は lecture_date を持つ表）
    private static Sql dateRange(String alias, RateCondition condition) {
        Sql sql = Sql.EMPTY;
        if (condition.dateFrom() != null) {
            sql = sql.then(Sql.of(" AND " + alias + ".lecture_date >= :dateFrom",
                    Map.of("dateFrom", condition.dateFrom())));
        }
        if (condition.dateTo() != null) {
            sql = sql.then(Sql.of(" AND " + alias + ".lecture_date <= :dateTo",
                    Map.of("dateTo", condition.dateTo())));
        }
        return sql;
    }

    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }

    // ---- 行を読む ----

    /** 行の学生・講義・属性（集計の前）。 */
    private record Base(String studentCode, String studentName, String lectureCode, String lectureName,
            List<String> attrs, int students) {
    }

    /** 出席の行の数（出席区分ごと〈{@code statuses} の順〉と合計）。 */
    private record Recorded(List<Integer> counts, int total) {
    }

    private static Base base(ResultSet rs) throws SQLException {
        List<String> attrs = new ArrayList<>(10);
        for (String name : ATTR_NAMES) {
            attrs.add(rs.getString(name));
        }
        String studentCode = rs.getString("student_code");
        String studentName = studentCode == null ? null : new StudentRow(studentCode, rs.getString("family_name"),
                rs.getString("given_name"), null, null, null).fullName();
        return new Base(studentCode, studentName, rs.getString("lecture_code"),
                rs.getString("lecture_name"), Collections.unmodifiableList(attrs), rs.getInt("students"));
    }

    // 出席区分ごとの数（status0, status1, …）と合計（recorded）を読む
    private static Recorded recorded(ResultSet rs, List<RateStatus> statuses) throws SQLException {
        List<Integer> counts = new ArrayList<>(statuses.size());
        for (int i = 0; i < statuses.size(); i++) {
            counts.add(rs.getInt(STATUS_COLUMN.formatted(i)));
        }
        return new Recorded(Collections.unmodifiableList(counts), rs.getInt("recorded"));
    }

    /**
     * 1 行を作る。出席の行がない時限（slots − 出席の行の数）は未入力の区分に足す。
     * 出席として数える時限・出席すべき時限は、区分ごとの数から足す
     */
    private static RateRow row(Base base, Recorded recorded, int slots, List<RateStatus> statuses) {
        int missing = Math.max(0, slots - recorded.total());
        List<Integer> counts = new ArrayList<>(statuses.size());
        int attended = 0;
        int required = 0;
        for (int i = 0; i < statuses.size(); i++) {
            RateStatus status = statuses.get(i);
            int count = recorded.counts().get(i) + (status.unrecorded() ? missing : 0);
            counts.add(count);
            attended += status.countsAsAttended() ? count : 0;
            required += status.countsAsRequired() ? count : 0;
        }
        return new RateRow(base.studentCode(), base.studentName(), base.lectureCode(), base.lectureName(),
                base.attrs(), base.students(), Collections.unmodifiableList(counts), attended, required);
    }
}
