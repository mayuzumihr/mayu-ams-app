package net.mayuzumi.ams.lecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import net.mayuzumi.ams.IntegrationTestBase;

/**
 * 同時に同じものを追加・保存しても、エラー画面にならない（DB が「やり直して」と返したら、やり直す）。
 * 履修者の追加、講義担当の追加、実施日・時限の追加、出席の保存
 */
class ConcurrentWriteIntegrationTest extends IntegrationTestBase {

    private static final String L1 = "/lectures/L000000001";
    private static final String L2 = "/lectures/L000000002";
    private static final int USERS = 6;
    private static final int ROUNDS = 5;

    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        pool = Executors.newFixedThreadPool(USERS);
        jdbc.sql("""
                INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02) VALUES
                  ('NEEC', 'S00000003', 2026, 'K', 'D1')
                ON DUPLICATE KEY UPDATE attr_01 = VALUES(attr_01), attr_02 = VALUES(attr_02)
                """).update();
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    /** requests をいっせいに送り、すべてエラー画面にならず一覧などへ戻った（302）ことを確かめて、結果を返す */
    private List<MvcResult> atTheSameTime(List<Callable<MvcResult>> requests) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();
        for (Callable<MvcResult> request : requests) {
            futures.add(pool.submit(() -> {
                start.await();
                return request.call();
            }));
        }
        start.countDown();
        List<MvcResult> results = new ArrayList<>();
        for (Future<MvcResult> future : futures) {
            MvcResult result = future.get(60, TimeUnit.SECONDS);
            assertThat(result.getResponse().getStatus()).isEqualTo(302);
            results.add(result);
        }
        return results;
    }

    private List<MvcResult> sameRequest(Callable<MvcResult> request) throws Exception {
        return atTheSameTime(java.util.Collections.nCopies(USERS, request));
    }

    private static long messages(List<MvcResult> results, String message) {
        // 追加できたときは message、できなかったときは periodError などに入る
        return results.stream().filter(r -> r.getFlashMap().containsValue(message)).count();
    }

    @Test
    void sameStudentAddedAtTheSameTime() throws Exception {
        jdbc.sql("""
                INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                  ('NEEC', 'L000000001', '2026-10-05', 1)
                """).update();
        for (int round = 0; round < ROUNDS; round++) {
            jdbc.sql("DELETE FROM t_attendances WHERE student_code = 'S00000003'").update();
            jdbc.sql("DELETE FROM t_enrollments WHERE student_code = 'S00000003'").update();
            List<MvcResult> results = sameRequest(
                    () -> postAs("stf", L1 + "/students", "studentCodes", "S00000003").andReturn());
            // 追加したのは 1 人だけ。ほかの人には「すでに履修」と出す
            assertThat(messages(results, "1 名を追加しました。")).isEqualTo(1);
            assertThat(results.stream().filter(r -> List.of("学籍番号 S00000003 は、すでに履修しているため登録しませんでした。")
                    .equals(r.getFlashMap().get("studentErrors")))).hasSize(USERS - 1);
            // 履修と、既存の時限の出席の行も 1 つずつ
            assertThat(count("SELECT COUNT(*) FROM t_enrollments WHERE student_code = 'S00000003'")).isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM t_attendances WHERE student_code = 'S00000003'")).isEqualTo(1);
        }
    }

    @Test
    void sameInstructorAddedAtTheSameTime() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            jdbc.sql("DELETE FROM t_lecture_instructors WHERE lecture_code = 'L000000002'").update();
            List<MvcResult> results = sameRequest(
                    () -> postAs("adm", L2 + "/instructors", "userIds", "tch2").andReturn());
            assertThat(messages(results, "1 名を講義担当に追加しました。")).isEqualTo(1);
            assertThat(messages(results, "0 名を講義担当に追加しました。 すでに担当：tch2。")).isEqualTo(USERS - 1);
            assertThat(count("SELECT COUNT(*) FROM t_lecture_instructors WHERE lecture_code = 'L000000002'"))
                    .isEqualTo(1);
        }
    }

    @Test
    void samePeriodAddedAtTheSameTime() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            jdbc.sql("DELETE FROM t_attendances").update();
            jdbc.sql("DELETE FROM t_lecture_periods").update();
            List<MvcResult> results = sameRequest(() -> postAs("stf", L1 + "/periods",
                    "lectureDate", "2026-10-06", "periodNo", "1").andReturn());
            assertThat(messages(results, "2026-10-06 1 限 を追加しました。")).isEqualTo(1);
            assertThat(messages(results, "2026-10-06 1 限 はすでにあります。")).isEqualTo(USERS - 1);
            // 時限は 1 つ。出席の行は履修者 2 名の分
            assertThat(count("SELECT COUNT(*) FROM t_lecture_periods")).isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM t_attendances")).isEqualTo(2);
        }
    }

    @Test
    void periodAndStudentAddedAtTheSameTime() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            jdbc.sql("DELETE FROM t_attendances").update();
            jdbc.sql("DELETE FROM t_lecture_periods").update();
            jdbc.sql("DELETE FROM t_enrollments WHERE student_code = 'S00000003'").update();
            // 半分の人が時限を、半分の人が履修者を、同時に追加する
            List<Callable<MvcResult>> requests = new ArrayList<>();
            for (int i = 0; i < USERS / 2; i++) {
                requests.add(() -> postAs("stf", L1 + "/periods", "lectureDate", "2026-10-06", "periodNo", "1")
                        .andReturn());
                requests.add(() -> postAs("stf", L1 + "/students", "studentCodes", "S00000003").andReturn());
            }
            atTheSameTime(requests);
            // どちらが先でも、時限の出席の行は履修者 3 名の分がそろう
            assertThat(count("SELECT COUNT(*) FROM t_lecture_periods")).isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM t_enrollments WHERE lecture_code = 'L000000001'")).isEqualTo(3);
            assertThat(count("SELECT COUNT(*) FROM t_attendances")).isEqualTo(3);
        }
    }

    @Test
    void sameAttendanceSavedAtTheSameTime() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            jdbc.sql("DELETE FROM t_attendances").update();
            jdbc.sql("DELETE FROM t_lecture_periods").update();
            // 出席の行がない時限（VM の開講時限と同じ）。保存すると行を作る
            jdbc.sql("""
                    INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no) VALUES
                      ('NEEC', 'L000000001', '2026-10-05', 1)
                    """).update();
            // 一覧の画面と時限ごとの画面から、同じマスを同時に保存する
            List<Callable<MvcResult>> requests = new ArrayList<>();
            for (int i = 0; i < USERS / 2; i++) {
                requests.add(() -> postAs("stf", L1 + "/attendances", "a_2026-10-05_1_S00000001", "001").andReturn());
                requests.add(() -> postAs("stf", L1 + "/periods/2026-10-05/1", "status_S00000001", "001").andReturn());
            }
            atTheSameTime(requests);
            assertThat(count("SELECT COUNT(*) FROM t_attendances WHERE student_code = 'S00000001'"
                    + " AND status_code = '001'")).isEqualTo(1);
            assertThat(count("SELECT COUNT(*) FROM t_attendances")).isEqualTo(1);
        }
    }

    @Test
    void periodsChangedToSameTimeAtTheSameTime() throws Exception {
        // 別々の時限（1〜USERS 限）を、いっせいに同じ日付・時限に変える。変えられるのは 1 つだけで、ほかは「すでにあります」
        for (int round = 0; round < ROUNDS; round++) {
            jdbc.sql("DELETE FROM t_attendances WHERE lecture_code = 'L000000001'").update();
            jdbc.sql("DELETE FROM t_lecture_periods WHERE lecture_code = 'L000000001'").update();
            List<Callable<MvcResult>> requests = new ArrayList<>();
            for (int no = 1; no <= USERS; no++) {
                jdbc.sql("""
                        INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)
                        VALUES ('NEEC', 'L000000001', '2026-10-05', :no)
                        """).param("no", no).update();
                String url = L1 + "/periods/2026-10-05/" + no + "/edit";
                requests.add(() -> postAs("stf", url, "newDate", "2026-10-06", "newPeriodNo", "1").andReturn());
            }
            List<MvcResult> results = atTheSameTime(requests);
            assertThat(messages(results, "2026-10-06 1 限 に変更しました。")).isEqualTo(1);
            assertThat(messages(results, "2026-10-06 1 限 はすでにあります。")).isEqualTo(USERS - 1);
            assertThat(count("SELECT COUNT(*) FROM t_lecture_periods WHERE lecture_code = 'L000000001'"))
                    .isEqualTo(USERS);
            assertThat(count("SELECT COUNT(*) FROM t_lecture_periods WHERE lecture_code = 'L000000001'"
                    + " AND lecture_date = '2026-10-06'")).isEqualTo(1);
        }
    }
}
