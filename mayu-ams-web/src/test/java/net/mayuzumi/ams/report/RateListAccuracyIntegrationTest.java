package net.mayuzumi.ams.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.report.RateListOracle.Condition;
import net.mayuzumi.ams.web.Csv;

/**
 * 出席率リスト（①〜④）の数字が正しいことを、網羅的に確かめる。
 *
 * <p>3 つのテストで確かめる。
 * <ul>
 * <li>手で答えを計算した小さい例（{@link #handCalculatedNumbers}）：境目の日付、出席の行がない時限、未入力の行、
 *     出席すべき時限が 0（% が空）、切り捨て、出席として数えるが出席すべき時限に数えない区分、年度ごとの属性、担当の講義だけの人。
 *     あわせて、答えを数える部品（{@link RateListOracle}）が手の計算と同じことも確かめる。</li>
 * <li>手で答えを計算した期間の境目の例（{@link #handCalculatedDateBoundaries}）：時限の前の日・次の日で区切る（範囲の外）、
 *     開始日と終了日の両方で月をまたぐ、どの開講時限より前で区切る（行なし）。</li>
 * <li>種を固定した乱数のデータ（{@link #csvMatchesIndependentCount}）：4 つのリスト × 見る人（権限レベル 2・4・5・6）×
 *     期間・属性・キーワードの条件で、CSV の見出しとすべての行・すべての列が {@link RateListOracle} の答えと同じこと。</li>
 * </ul>
 * 画面の 1 ページと CSV が同じになることは {@code RateListIntegrationTest.pageMatchesFullAggregation} で確かめているので、ここでは CSV だけを比べる。
 */
class RateListAccuracyIntegrationTest extends IntegrationTestBase {

    // 出席区分：表示順が出席区分コードの順と違い、フラグの組み合わせもいろいろ
    //   000 未入力（×・×）、001 出席（○・○）、003 遅刻（○・○）、005 公欠（○・○）、006 忌引等（×・×）、
    //   009 出席だけ数える（○・×。出席すべき時限には数えない）、002 欠席（×・○。表示順は最後）
    @BeforeEach
    void statusesAndViewers() {
        jdbc.sql("UPDATE t_attendance_statuses SET display_order = 9 WHERE tenant_code = 'NEEC' AND status_code = '002'")
                .update();
        jdbc.sql("""
                INSERT INTO t_attendance_statuses
                  (tenant_code, status_code, status_name, counts_as_attended, counts_as_required, display_order) VALUES
                  ('NEEC', '003', '遅刻', TRUE, TRUE, 3),
                  ('NEEC', '005', '公欠', TRUE, TRUE, 4),
                  ('NEEC', '006', '忌引等', FALSE, FALSE, 5),
                  ('NEEC', '009', '出席だけ数える', TRUE, FALSE, 6)
                """).update();
        // 権限レベル 4（すべての講義を見る）と 6（担当の講義だけを見る）の人
        jdbc.sql("""
                INSERT INTO t_user_roles (tenant_code, role_code, role_name, permission_level, assignable_as_instructor,
                                          display_order) VALUES
                  ('NEEC', 'VIEWER', '参照できる教員', 4, TRUE, 5),
                  ('NEEC', 'READER', '参照だけの教員', 6, TRUE, 6)
                """).update();
        jdbc.sql("""
                INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name) VALUES
                  ('NEEC', 'vw', 'VIEWER', '閲覧', '四郎'),
                  ('NEEC', 'rd', 'READER', '参照', '六郎')
                """).update();
    }

    /**
     * 手で答えを計算した例。
     *
     * <pre>
     * 講義 HXL01（蒲田・情報処理科）：開講時限 10-01 1 限・10-01 2 限・10-15 1 限・11-01 1 限
     * 講義 HXL02（北海道・機械科）  ：開講時限 10-02 1 限（tch の担当）
     * 講義 HXL03（属性なし）        ：開講時限なし
     * 学生 HXS000001（2026：蒲田・情報処理科）：HXL01・HXL02・HXL03 を履修
     *   HXL01：10-01 1 限 出席、10-01 2 限 欠席、10-15 遅刻、11-01 は出席の行なし
     *   HXL02：10-02 公欠
     * 学生 HXS000002（2025：北海道・機械科、2026：蒲田・情報処理科）：HXL01 を履修
     *   HXL01：10-01 1 限 未入力の行、10-01 2 限 出席だけ数える、10-15 は出席の行なし、11-01 忌引等
     * 学生 HXS000003（2026：属性なし）：履修なし
     * </pre>
     */
    @Test
    void handCalculatedNumbers() throws Exception {
        handData();
        // 列：…、授業時限数、未入力・出席・遅刻・公欠・忌引等・出席だけ数える・欠席、出席 (%)・遅刻 (%)・公欠 (%)・欠席 (%)、時限出席率 (%)
        List<String> tail = List.of("授業時限数", "未入力", "出席", "遅刻", "公欠", "忌引等", "出席だけ数える", "欠席",
                "出席 (%)", "遅刻 (%)", "公欠 (%)", "欠席 (%)", "時限出席率 (%)");

        // ② 学生別・講義ごと
        //   S1×L01：時限 4・行 3 → 未入力 1・出席 1・遅刻 1・欠席 1。出席すべき 3（出席・遅刻・欠席）、出席として 2 → 66%（切り捨て）
        //   S1×L02：公欠 1 → 100%。S1×L03：時限なし → すべて 0、% は空
        //   S2×L01：未入力 2（行 1 ＋ 行なし 1）・忌引等 1・出席だけ数える 1。出席すべき 0 → % は空（出席として 1 でも空）
        assertCsv("stf", "student-lectures", "q=HXS", rows(
                header("学籍番号", "氏名", "学校", "学科", "講義コード", "講義名", tail),
                row("HXS000001", "手計算 一郎", "蒲田", "情報処理科", "HXL01", "手計算の講義一", "3", "1", "1", "1", "0", "0", "0", "1", "33", "33", "0", "33", "66"),
                row("HXS000001", "手計算 一郎", "蒲田", "情報処理科", "HXL02", "手計算の講義二", "1", "0", "0", "0", "1", "0", "0", "0", "0", "0", "100", "0", "100"),
                row("HXS000001", "手計算 一郎", "蒲田", "情報処理科", "HXL03", "手計算の講義三", "0", "0", "0", "0", "0", "0", "0", "0", "", "", "", "", ""),
                row("HXS000002", "手計算 二郎", "蒲田", "情報処理科", "HXL01", "手計算の講義一", "0", "2", "0", "0", "0", "1", "1", "0", "", "", "", "", "")));

        // ① 学生別・講義全体：講義ごとの率の平均ではなく、時限の合計どうしで割る
        //   S1：出席すべき 4（出席 1・遅刻 1・公欠 1・欠席 1）、出席として 3 → 75%。S3 は履修なしで、すべて 0
        assertCsv("stf", "students-summary", "q=HXS", rows(
                header("学籍番号", "氏名", "学校", "学科", tail),
                row("HXS000001", "手計算 一郎", "蒲田", "情報処理科", "4", "1", "1", "1", "1", "0", "0", "1", "25", "25", "25", "25", "75"),
                row("HXS000002", "手計算 二郎", "蒲田", "情報処理科", "0", "2", "0", "0", "0", "1", "1", "0", "", "", "", "", ""),
                row("HXS000003", "手計算 三郎", "", "", "0", "0", "0", "0", "0", "0", "0", "0", "", "", "", "", "")));
        // 期間 10-01 だけ（両端を含む）：S1 は HXL01 の 2 時限（出席・欠席）→ 50%。S2 は 未入力 1・出席だけ数える 1。
        // S3 は、期間内に開講時限がある講義を履修していないので出さない
        assertCsv("stf", "students-summary", "q=HXS&from=2026-10-01&to=2026-10-01", rows(
                header("学籍番号", "氏名", "学校", "学科", tail),
                row("HXS000001", "手計算 一郎", "蒲田", "情報処理科", "2", "0", "1", "0", "0", "0", "0", "1", "50", "0", "0", "50", "50"),
                row("HXS000002", "手計算 二郎", "蒲田", "情報処理科", "0", "1", "0", "0", "0", "0", "1", "0", "", "", "", "", "")));
        // 属性の条件：北海道は S2 の 2025 年度の行だけが合い、その年度の属性を出す（数えるのは、すべての履修）
        assertCsv("stf", "students-summary", "q=HXS&attr_01=H", rows(
                header("学籍番号", "氏名", "学校", "学科", tail),
                row("HXS000002", "手計算 二郎", "北海道", "機械科", "0", "2", "0", "0", "0", "1", "1", "0", "", "", "", "", "")));
        // 担当の講義だけを見られる人（tch。HXL02 の担当）：S1 の HXL02 の分だけを数える
        assertCsv("tch", "students-summary", "q=HXS", rows(
                header("学籍番号", "氏名", "学校", "学科", tail),
                row("HXS000001", "手計算 一郎", "蒲田", "情報処理科", "1", "0", "0", "0", "1", "0", "0", "0", "0", "0", "100", "0", "100")));

        // ③ 講義別・学生全体：履修者数は期間に関係なく、すべての履修者
        //   L01：S1 と S2 を足す → 未入力 3・出席 1・遅刻 1・忌引等 1・出席だけ数える 1・欠席 1。出席すべき 3、出席として 3 → 100%
        assertCsv("stf", "lectures-summary", "q=HXL", rows(
                header("講義コード", "講義名", "学校", "学科", "履修者数", tail),
                row("HXL01", "手計算の講義一", "蒲田", "情報処理科", "2", "3", "3", "1", "1", "0", "1", "1", "1", "33", "33", "0", "33", "100"),
                row("HXL02", "手計算の講義二", "北海道", "機械科", "1", "1", "0", "0", "0", "1", "0", "0", "0", "0", "0", "100", "0", "100"),
                row("HXL03", "手計算の講義三", "", "", "1", "0", "0", "0", "0", "0", "0", "0", "0", "", "", "", "", "")));
        // 期間 11-01 から：期間内に開講時限があるのは HXL01 だけ。S1 は行なし（未入力）、S2 は忌引等
        assertCsv("stf", "lectures-summary", "q=HXL&from=2026-11-01", rows(
                header("講義コード", "講義名", "学校", "学科", "履修者数", tail),
                row("HXL01", "手計算の講義一", "蒲田", "情報処理科", "2", "0", "1", "0", "0", "0", "1", "0", "0", "", "", "", "", "")));

        // ④ 講義別・学生ごと：担当の講義だけを見られる人（tch）は HXL02 だけ
        assertCsv("tch", "lecture-students", "q=HXL", rows(
                header("講義コード", "講義名", "学校", "学科", "学籍番号", "氏名", tail),
                row("HXL02", "手計算の講義二", "北海道", "機械科", "HXS000001", "手計算 一郎", "1", "0", "0", "0", "1", "0", "0", "0", "0", "0", "100", "0", "100")));
        // 属性の条件（講義の学科が機械科）
        assertCsv("stf", "lecture-students", "q=HXL&attr_04=D2", rows(
                header("講義コード", "講義名", "学校", "学科", "学籍番号", "氏名", tail),
                row("HXL02", "手計算の講義二", "北海道", "機械科", "HXS000001", "手計算 一郎", "1", "0", "0", "0", "1", "0", "0", "0", "0", "0", "100", "0", "100")));

        // 答えを数える部品も、手の計算と同じ答えを出す（乱数のテストで使う部品の確かめ）
        RateListOracle oracle = new RateListOracle(jdbc);
        for (RateList list : RateList.values()) {
            for (String user : List.of("stf", "tch")) {
                for (Condition c : List.of(new Condition("HX", Map.of(), null, null),
                        new Condition("HX", Map.of(), LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-01")),
                        new Condition("HX", Map.of(), LocalDate.parse("2026-11-01"), null))) {
                    assertThat(csv(user, list.path(), c.query())).as("%s %s %s", list, user, c)
                            .isEqualTo(oracle.csv(list, user, c));
                }
            }
        }
    }

    /**
     * 手で答えを計算した、期間の境目の例。{@link #handCalculatedNumbers} のデータに、月をまたぐ講義を足す。
     *
     * <pre>
     * 講義 HXL04（蒲田・情報処理科）：開講時限 09-30 1 限・10-01 3 限
     * 学生 HXS000004（2026：蒲田・情報処理科）：HXL04 を履修。09-30 出席、10-01 欠席
     * </pre>
     * 確かめること：時限の前の日・次の日で区切ると、その時限を数えない（範囲の外）。開始日と終了日の両方で、月をまたぐ。
     * どの開講時限より前で区切ると、行が 1 つも出ない。
     */
    @Test
    void handCalculatedDateBoundaries() throws Exception {
        handData();
        jdbc.sql("INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name) VALUES ('NEEC', 'HXL04', '手計算の講義四')")
                .update();
        jdbc.sql("INSERT INTO t_lecture_attributes (tenant_code, lecture_code, fiscal_year, attr_03, attr_04)"
                + " VALUES ('NEEC', 'HXL04', 2026, 'K', 'D1')").update();
        jdbc.sql("INSERT INTO t_students (tenant_code, student_code, family_name, given_name)"
                + " VALUES ('NEEC', 'HXS000004', '手計算', '四郎')").update();
        jdbc.sql("INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02)"
                + " VALUES ('NEEC', 'HXS000004', 2026, 'K', 'D1')").update();
        jdbc.sql("INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on)"
                + " VALUES ('NEEC', 'HXS000004', 'HXL04', 2026, '2026-09-01')").update();
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                  ('NEEC', 'HXL04', '2026-09-30', 1), ('NEEC', 'HXL04', '2026-10-01', 3)
                """).update();
        jdbc.sql("""
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code) VALUES
                  ('NEEC', 'HXL04', '2026-09-30', 1, 'HXS000004', '001'), ('NEEC', 'HXL04', '2026-10-01', 3, 'HXS000004', '002')
                """).update();
        List<String> tail = List.of("授業時限数", "未入力", "出席", "遅刻", "公欠", "忌引等", "出席だけ数える", "欠席",
                "出席 (%)", "遅刻 (%)", "公欠 (%)", "欠席 (%)", "時限出席率 (%)");

        // 終了日を 10-15 の時限の前の日（10-14）にする：HXL01 の 10-15（遅刻）と 11-01 は数えない。
        //   S1×L01 は 10-01 の 2 時限（出席・欠席）だけで 50%。開講時限のない HXL03 の行は出さない
        assertCsv("stf", "student-lectures", "q=HXS&to=2026-10-14", rows(
                header("学籍番号", "氏名", "学校", "学科", "講義コード", "講義名", tail),
                row("HXS000001", "手計算 一郎", "蒲田", "情報処理科", "HXL01", "手計算の講義一", "2", "0", "1", "0", "0", "0", "0", "1", "50", "0", "0", "50", "50"),
                row("HXS000001", "手計算 一郎", "蒲田", "情報処理科", "HXL02", "手計算の講義二", "1", "0", "0", "0", "1", "0", "0", "0", "0", "0", "100", "0", "100"),
                row("HXS000002", "手計算 二郎", "蒲田", "情報処理科", "HXL01", "手計算の講義一", "0", "1", "0", "0", "0", "0", "1", "0", "", "", "", "", ""),
                row("HXS000004", "手計算 四郎", "蒲田", "情報処理科", "HXL04", "手計算の講義四", "2", "0", "1", "0", "0", "0", "0", "1", "50", "0", "0", "50", "50")));
        // 開始日を 10-15 の時限の次の日（10-16）にする：10-15 は数えず、11-01 だけ。期間内に開講時限があるのは HXL01 だけ
        assertCsv("stf", "lectures-summary", "q=HXL&from=2026-10-16", rows(
                header("講義コード", "講義名", "学校", "学科", "履修者数", tail),
                row("HXL01", "手計算の講義一", "蒲田", "情報処理科", "2", "0", "1", "0", "0", "0", "1", "0", "0", "", "", "", "", "")));
        // 月をまたぐ範囲（09-30〜10-01）：S1 は HXL01 の 10-01 の 2 時限（10-02 の HXL02 は範囲の外）、S4 は 09-30 と 10-01。
        // S3 は履修がないので出さない
        assertCsv("stf", "students-summary", "q=HXS&from=2026-09-30&to=2026-10-01", rows(
                header("学籍番号", "氏名", "学校", "学科", tail),
                row("HXS000001", "手計算 一郎", "蒲田", "情報処理科", "2", "0", "1", "0", "0", "0", "0", "1", "50", "0", "0", "50", "50"),
                row("HXS000002", "手計算 二郎", "蒲田", "情報処理科", "0", "1", "0", "0", "0", "0", "1", "0", "", "", "", "", ""),
                row("HXS000004", "手計算 四郎", "蒲田", "情報処理科", "2", "0", "1", "0", "0", "0", "0", "1", "50", "0", "0", "50", "50")));
        // 9 月だけ（09-01〜09-30）：HXL04 の 09-30 の出席だけ → 100%
        assertCsv("stf", "lectures-summary", "q=HXL&from=2026-09-01&to=2026-09-30", rows(
                header("講義コード", "講義名", "学校", "学科", "履修者数", tail),
                row("HXL04", "手計算の講義四", "蒲田", "情報処理科", "1", "1", "0", "1", "0", "0", "0", "0", "0", "100", "0", "0", "0", "100")));
        assertCsv("stf", "lecture-students", "q=HXL&from=2026-09-01&to=2026-09-30", rows(
                header("講義コード", "講義名", "学校", "学科", "学籍番号", "氏名", tail),
                row("HXL04", "手計算の講義四", "蒲田", "情報処理科", "HXS000004", "手計算 四郎", "1", "0", "1", "0", "0", "0", "0", "0", "100", "0", "0", "0", "100")));
        // どの開講時限より前（09-29 まで）：どのリストも行が出ない（見出しだけ）
        for (RateList list : RateList.values()) {
            assertThat(csv("stf", list.path(), "q=HX&to=2026-09-29")).as(list.path()).hasSize(1);
        }

        // 答えを数える部品も、同じ境目で同じ答えを出す
        RateListOracle oracle = new RateListOracle(jdbc);
        List<Condition> conditions = List.of(
                new Condition("HX", Map.of(), null, LocalDate.parse("2026-10-14")),
                new Condition("HX", Map.of(), LocalDate.parse("2026-10-16"), null),
                new Condition("HX", Map.of(), LocalDate.parse("2026-09-30"), LocalDate.parse("2026-10-01")),
                new Condition("HX", Map.of(), LocalDate.parse("2026-09-01"), LocalDate.parse("2026-09-30")),
                new Condition("HX", Map.of(), null, LocalDate.parse("2026-09-29")));
        for (RateList list : RateList.values()) {
            for (String user : List.of("stf", "tch")) {
                for (Condition c : conditions) {
                    assertThat(csv(user, list.path(), c.query())).as("%s %s %s", list, user, c)
                            .isEqualTo(oracle.csv(list, user, c));
                }
            }
        }
    }

    /**
     * 種を固定した乱数のデータで、4 つのリストの CSV が、アプリの SQL を使わずに数えた答え（{@link RateListOracle}）と同じこと。
     *
     * <p>見る人：stf（レベル 2）・vw（レベル 4。担当はあるが、すべての講義を数える）・tch（レベル 5）・rd（レベル 6）。
     * 条件：期間（なし・開始日だけ・終了日だけ・両方・1 日だけ・月をまたぐ両方・開講時限のない範囲）× 属性（なし・1 つ・2 つ）と、キーワード。
     */
    @ParameterizedTest
    @ValueSource(longs = { 20261201L, 7L, 42L })
    void csvMatchesIndependentCount(long seed) throws Exception {
        randomData(new Random(seed));
        RateListOracle oracle = new RateListOracle(jdbc);
        List<LocalDate[]> periods = List.of(new LocalDate[] { null, null },
                new LocalDate[] { LocalDate.parse("2026-10-01"), null },
                new LocalDate[] { null, LocalDate.parse("2026-10-20") },
                new LocalDate[] { LocalDate.parse("2026-10-10"), LocalDate.parse("2026-10-31") },
                new LocalDate[] { LocalDate.parse("2026-10-15"), LocalDate.parse("2026-10-15") },
                new LocalDate[] { LocalDate.parse("2026-09-28"), LocalDate.parse("2026-10-05") },
                new LocalDate[] { LocalDate.parse("2027-01-01"), null });
        Map<Boolean, List<Map<Integer, String>>> attrs = Map.of(
                true, List.of(Map.of(), Map.of(1, "K"), Map.of(1, "H", 2, "D2")),
                false, List.of(Map.of(), Map.of(3, "K"), Map.of(4, "D2")));
        int compared = 0;
        for (RateList list : RateList.values()) {
            List<Condition> conditions = new ArrayList<>();
            for (LocalDate[] p : periods) {
                for (Map<Integer, String> a : attrs.get(list.studentFirst())) {
                    conditions.add(new Condition(null, a, p[0], p[1]));
                }
            }
            conditions.add(new Condition(list.studentFirst() ? "R0000001" : "RL01", Map.of(), null, null));
            conditions.add(new Condition(list.studentFirst() ? "R0000001" : "RL01", Map.of(),
                    LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31")));
            for (String user : List.of("stf", "vw", "tch", "rd")) {
                for (Condition c : conditions) {
                    List<List<String>> expected = oracle.csv(list, user, c);
                    assertThat(csv(user, list.path(), c.query())).as("seed %d %s %s %s", seed, list, user, c)
                            .isEqualTo(expected);
                    compared += expected.size() - 1;
                }
            }
        }
        // 比べた行の数（データが空で、何も比べていないことがないように）
        assertThat(compared).isGreaterThan(1000);
    }

    // ---- データ ----

    private void handData() {
        jdbc.sql("""
                INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name) VALUES
                  ('NEEC', 'HXL01', '手計算の講義一'), ('NEEC', 'HXL02', '手計算の講義二'), ('NEEC', 'HXL03', '手計算の講義三')
                """).update();
        jdbc.sql("""
                INSERT INTO t_lecture_attributes (tenant_code, lecture_code, fiscal_year, attr_03, attr_04) VALUES
                  ('NEEC', 'HXL01', 2026, 'K', 'D1'), ('NEEC', 'HXL02', 2026, 'H', 'D2'), ('NEEC', 'HXL03', 2026, NULL, NULL)
                """).update();
        jdbc.sql("""
                INSERT INTO t_students (tenant_code, student_code, family_name, given_name) VALUES
                  ('NEEC', 'HXS000001', '手計算', '一郎'), ('NEEC', 'HXS000002', '手計算', '二郎'),
                  ('NEEC', 'HXS000003', '手計算', '三郎')
                """).update();
        jdbc.sql("""
                INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
                  ('NEEC', 'HXS000001', 2026, 'K', 'D1'), ('NEEC', 'HXS000002', 2025, 'H', 'D2'),
                  ('NEEC', 'HXS000002', 2026, 'K', 'D1'), ('NEEC', 'HXS000003', 2026, NULL, NULL)
                """).update();
        jdbc.sql("""
                INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on) VALUES
                  ('NEEC', 'HXS000001', 'HXL01', 2026, '2026-10-01'), ('NEEC', 'HXS000001', 'HXL02', 2026, '2026-10-01'),
                  ('NEEC', 'HXS000001', 'HXL03', 2026, '2026-10-01'), ('NEEC', 'HXS000002', 'HXL01', 2026, '2026-10-01')
                """).update();
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                  ('NEEC', 'HXL01', '2026-10-01', 1), ('NEEC', 'HXL01', '2026-10-01', 2), ('NEEC', 'HXL01', '2026-10-15', 1),
                  ('NEEC', 'HXL01', '2026-11-01', 1), ('NEEC', 'HXL02', '2026-10-02', 1)
                """).update();
        jdbc.sql("""
                INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code) VALUES
                  ('NEEC', 'HXL01', '2026-10-01', 1, 'HXS000001', '001'), ('NEEC', 'HXL01', '2026-10-01', 2, 'HXS000001', '002'),
                  ('NEEC', 'HXL01', '2026-10-15', 1, 'HXS000001', '003'), ('NEEC', 'HXL02', '2026-10-02', 1, 'HXS000001', '005'),
                  ('NEEC', 'HXL01', '2026-10-01', 1, 'HXS000002', '000'), ('NEEC', 'HXL01', '2026-10-01', 2, 'HXS000002', '009'),
                  ('NEEC', 'HXL01', '2026-11-01', 1, 'HXS000002', '006')
                """).update();
        jdbc.sql("INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id) VALUES ('NEEC', 'HXL02', 'tch')")
                .update();
    }

    /**
     * 乱数のデータ：学生 40 人（属性は 2025・2026 年度の行がある・ない、学校・学科は木どおり・ばらばら・空）、
     * 講義 16（2026 年度・2025 年度・属性の行なし）、履修（学生と講義の年度が同じ組の約 4 割）、
     * 開講時限（講義ごとに 0〜8、2026-09-25〜11-10、1〜4 限）、出席（約 2 割は行なし、ほかは区分をばらばら）、
     * 講義担当（tch・vw・rd に、ばらばらに）。テストのもとのデータ（S00000001 など）もそのまま数える
     */
    private void randomData(Random random) {
        String[] schools = { "K", "H", null };
        String[] statuses = { "000", "001", "002", "003", "005", "006", "009" };
        List<String> students = new ArrayList<>();
        List<int[]> studentYears = new ArrayList<>();
        for (int i = 1; i <= 40; i++) {
            String code = "R%08d".formatted(i);
            students.add(code);
            jdbc.sql("INSERT INTO t_students (tenant_code, student_code, family_name, given_name)"
                    + " VALUES ('NEEC', ?, ?, ?)")
                    .param(code).param("乱数" + (i % 7))
                    .param(random.nextInt(5) == 0 ? "ミドル 学生" + i : "学生" + i).update();
            List<Integer> years = new ArrayList<>();
            for (int year : new int[] { 2025, 2026 }) {
                if (random.nextInt(10) < (year == 2026 ? 9 : 4)) {
                    String school = schools[random.nextInt(3)];
                    jdbc.sql("INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02)"
                            + " VALUES ('NEEC', ?, ?, ?, ?)")
                            .param(code).param(year).param(school).param(department(random, school)).update();
                    years.add(year);
                }
            }
            studentYears.add(years.stream().mapToInt(Integer::intValue).toArray());
        }
        List<String> lectures = new ArrayList<>();
        for (int i = 1; i <= 16; i++) {
            String code = "RL%03d".formatted(i);
            lectures.add(code);
            jdbc.sql("INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name) VALUES ('NEEC', ?, ?)")
                    .param(code).param("乱数の講義" + i).update();
            // 属性の行：16 番目はなし（履修できない）、15 番目は 2025 年度、ほかは 2026 年度
            int year = i == 15 ? 2025 : 2026;
            if (i != 16) {
                String school = schools[random.nextInt(3)];
                jdbc.sql("INSERT INTO t_lecture_attributes (tenant_code, lecture_code, fiscal_year, attr_03, attr_04)"
                        + " VALUES ('NEEC', ?, ?, ?, ?)")
                        .param(code).param(year).param(school).param(department(random, school)).update();
            }
            // 開講時限
            int count = random.nextInt(9);
            List<String> slots = new ArrayList<>();
            while (slots.size() < count) {
                String date = LocalDate.parse("2026-09-25").plusDays(random.nextInt(47)).toString();
                String slot = date + "/" + (1 + random.nextInt(4));
                if (!slots.contains(slot)) {
                    slots.add(slot);
                    jdbc.sql("INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)"
                            + " VALUES ('NEEC', ?, ?, ?)")
                            .param(code).param(date).param(Integer.parseInt(slot.substring(11))).update();
                }
            }
            // 履修と出席
            for (int s = 0; s < students.size(); s++) {
                boolean sameYear = i != 16 && java.util.Arrays.stream(studentYears.get(s)).anyMatch(y -> y == year);
                if (!sameYear || random.nextInt(10) >= 4) {
                    continue;
                }
                jdbc.sql("INSERT INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on)"
                        + " VALUES ('NEEC', ?, ?, ?, '2026-04-01')")
                        .param(students.get(s)).param(code).param(year).update();
                for (String slot : slots) {
                    if (random.nextInt(5) == 0) {
                        continue;
                    }
                    jdbc.sql("INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code,"
                            + " status_code) VALUES ('NEEC', ?, ?, ?, ?, ?)")
                            .param(code).param(slot.substring(0, 10)).param(Integer.parseInt(slot.substring(11)))
                            .param(students.get(s)).param(statuses[random.nextInt(statuses.length)]).update();
                }
            }
            for (String user : new String[] { "tch", "vw", "rd" }) {
                if (random.nextInt(10) < 3) {
                    jdbc.sql("INSERT INTO t_lecture_instructors (tenant_code, lecture_code, user_id) VALUES ('NEEC', ?, ?)")
                            .param(code).param(user).update();
                }
            }
        }
    }

    // 学科：たいていは学校に合う学科（木どおり）、ときどき空・合わない学科（D3）
    private static String department(Random random, String school) {
        int r = random.nextInt(10);
        if (r < 2) {
            return null;
        }
        if (r < 3) {
            return "D3";
        }
        return school == null ? null : school.equals("K") ? "D1" : "D2";
    }

    // ---- CSV ----

    private List<List<String>> csv(String user, String path, String query) throws Exception {
        String body = getAs(user, "/lists/" + path + "/csv" + (query.isEmpty() ? "" : "?" + query))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Csv.Parsed parsed = Csv.parse(body);
        assertThat(parsed.error()).isEmpty();
        return parsed.records();
    }

    private void assertCsv(String user, String path, String query, List<List<String>> expected) throws Exception {
        assertThat(csv(user, path, query)).as("%s %s?%s", user, path, query).isEqualTo(expected);
    }

    private static List<String> header(String a, String b, List<String> tail) {
        List<String> h = new ArrayList<>(List.of(a, b));
        h.addAll(tail);
        return h;
    }

    private static List<String> header(String a, String b, String c, String d, List<String> tail) {
        List<String> h = new ArrayList<>(List.of(a, b, c, d));
        h.addAll(tail);
        return h;
    }

    private static List<String> header(String a, String b, String c, String d, String e, List<String> tail) {
        List<String> h = new ArrayList<>(List.of(a, b, c, d, e));
        h.addAll(tail);
        return h;
    }

    private static List<String> header(String a, String b, String c, String d, String e, String f, List<String> tail) {
        List<String> h = new ArrayList<>(List.of(a, b, c, d, e, f));
        h.addAll(tail);
        return h;
    }

    private static List<String> row(String... values) {
        return List.of(values);
    }

    @SafeVarargs
    private static List<List<String>> rows(List<String>... rows) {
        return List.of(rows);
    }
}
