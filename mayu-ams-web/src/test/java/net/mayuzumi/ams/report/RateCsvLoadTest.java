package net.mayuzumi.ams.report;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import net.mayuzumi.ams.tenant.TestLogin;

/**
 * 出席率リストの CSV を、別々の人が同時に何本も押したときの動きを測る（負荷の試験。ふだんのテストでは動かさない）。
 *
 * <p>動かし方：{@code ./mvnw test -Dtest=RateCsvLoadTest -Dams.load=true -Dsurefire.failIfNoSpecifiedTests=false}。
 * 使い捨ての MySQL 8.4（バッファープール 512 MB。元の VM と同じ。いまの VM は 128 MB）に、VM と同じくらいの量の架空のデータを入れる
 * （学生 9741・講義 6464・履修 約 13.6 万・開講時限 約 19 万・出席 約 580 万。実在の人のデータは使わない）。
 * 5・10・20 人（{@code -Dams.load.users=10,20} で変えられる）の管理者が同時に CSV を押し、断られたら 20 秒後に押し直す。
 * 制限時間は {@code -Dams.csv.job.time-limit=100s} のように変えられる（短くすると、上限を下げる・途中でやめる動きも試せる）。そのあいだ、ふつうの画面の応答時間も測る。
 * 結果は標準出力の {@code LOAD:} の行と、{@link CsvAdmission} のログ（上限の変化・断った理由・作り終えた CSV）。
 */
@EnabledIfSystemProperty(named = "ams.load", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
class RateCsvLoadTest {

    private static final MySQLContainer DB = new MySQLContainer(DockerImageName.parse("mysql:8.4"))
            .withDatabaseName("mayu_ams_app")
            .withCommand("--innodb-buffer-pool-size=512M", "--default-time-zone=+09:00");

    static {
        DB.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
    }

    private static final String[] LISTS = { "student-lectures", "lecture-students", "students-summary", "lectures-summary" };
    private static final long RETRY_MILLIS = 20_000;
    private static final long SCENARIO_LIMIT_MILLIS = TimeUnit.MINUTES.toMillis(25);

    @Autowired
    MockMvc mvc;

    @Autowired
    DataSource dataSource;

    @org.springframework.beans.factory.annotation.Value("${ams.csv.job.time-limit}")
    java.time.Duration timeLimit;

    @Test
    void manyUsersAtOnce() throws Exception {
        long start = System.nanoTime();
        load();
        log("データを入れました（%d 秒）", (System.nanoTime() - start) / 1_000_000_000L);
        log("制限時間：%s", timeLimit);
        for (String users : System.getProperty("ams.load.users", "5,10,20").split(",")) {
            scenario(Integer.parseInt(users.strip()));
        }
    }

    private void load() throws Exception {
        new ResourceDatabasePopulator(new FileSystemResource("../ams-migrate/schema-mysql84.sql")).execute(dataSource);
        new ResourceDatabasePopulator(new ClassPathResource("integration-data.sql")).execute(dataSource);
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.execute("SET SESSION foreign_key_checks = 0");
            createSequences(s);
            s.execute("""
                    INSERT INTO t_users (tenant_code, user_id, role_code, family_name, given_name)
                    SELECT 'NEEC', CONCAT('lt', LPAD(seq, 2, '0')), 'ADMIN', '負荷', CONCAT('試験', seq) FROM seq_1_to_20""");
            s.execute("""
                    INSERT INTO t_students (tenant_code, student_code, family_name, given_name)
                    SELECT 'NEEC', CONCAT('P', LPAD(seq, 8, '0')), '架空', CONCAT('学生', seq) FROM seq_1_to_9741""");
            s.execute("""
                    INSERT INTO t_student_attributes (tenant_code, student_code, fiscal_year, attr_01, attr_02)
                    SELECT 'NEEC', CONCAT('P', LPAD(seq, 8, '0')), 2026, IF(seq % 2 = 1, 'K', 'H'), IF(seq % 2 = 1, 'D1', 'D2')
                    FROM seq_1_to_9741""");
            s.execute("""
                    INSERT INTO t_lectures (tenant_code, lecture_code, lecture_name)
                    SELECT 'NEEC', CONCAT('Q', LPAD(seq, 9, '0')), CONCAT('架空の講義', seq) FROM seq_1_to_6464""");
            s.execute("""
                    INSERT INTO t_lecture_attributes (tenant_code, lecture_code, fiscal_year, attr_03, attr_04)
                    SELECT 'NEEC', CONCAT('Q', LPAD(seq, 9, '0')), 2026, IF(seq % 2 = 1, 'K', 'H'), IF(seq % 2 = 1, 'D1', 'D2')
                    FROM seq_1_to_6464""");
            // 学生 1 人に 14 講義（4483 講義のどれか）
            s.execute("""
                    INSERT IGNORE INTO t_enrollments (tenant_code, student_code, lecture_code, fiscal_year, enrolled_on)
                    SELECT 'NEEC', CONCAT('P', LPAD(st.seq, 8, '0')),
                           CONCAT('Q', LPAD(1 + (st.seq * 7 + k.seq * 331) % 4483, 9, '0')), 2026, '2026-04-01'
                    FROM seq_1_to_9741 st CROSS JOIN seq_0_to_13 k""");
            // 3100 講義に 62 回ずつの開講時限
            s.execute("""
                    INSERT INTO t_lecture_periods (tenant_code, lecture_code, lecture_date, period_no)
                    SELECT 'NEEC', CONCAT('Q', LPAD(l.seq, 9, '0')), '2026-04-01' + INTERVAL (d.seq * 2 + l.seq % 2) DAY, 1 + l.seq % 9
                    FROM seq_1_to_3100 l CROSS JOIN seq_0_to_61 d""");
            // 履修者 × 開講時限の出席（1 割が欠席、1 割が未入力）。講義 310 ずつに分けて入れる
            for (int from = 1; from <= 3100; from += 310) {
                s.execute("""
                        INSERT INTO t_attendances (tenant_code, lecture_code, lecture_date, period_no, student_code, status_code)
                        SELECT p.tenant_code, p.lecture_code, p.lecture_date, p.period_no, e.student_code,
                               CASE (DAYOFYEAR(p.lecture_date) + CAST(RIGHT(e.student_code, 3) AS UNSIGNED)) %% 10
                                 WHEN 0 THEN '002' WHEN 1 THEN '000' ELSE '001' END
                        FROM t_lecture_periods p
                        JOIN t_enrollments e ON e.tenant_code = p.tenant_code AND e.lecture_code = p.lecture_code
                        WHERE p.tenant_code = 'NEEC' AND p.lecture_code BETWEEN '%s' AND '%s'"""
                        .formatted(code(from), code(from + 309)));
            }
            s.execute("ANALYZE TABLE t_students, t_student_attributes, t_lectures, t_lecture_attributes, "
                    + "t_enrollments, t_lecture_periods, t_attendances");
            for (String table : new String[] { "t_enrollments", "t_lecture_periods", "t_attendances" }) {
                try (var rs = s.executeQuery("SELECT COUNT(*) FROM " + table)) {
                    rs.next();
                    log("%s：%d 件", table, rs.getLong(1));
                }
            }
        }
    }

    // MariaDB の連番の表（seq_1_to_20 など）の代わりに、MySQL では 0〜9999 の表と、それを絞ったビューを作る
    private static void createSequences(Statement s) throws java.sql.SQLException {
        s.execute("CREATE TABLE load_seq (seq INT PRIMARY KEY)");
        s.execute("""
                INSERT INTO load_seq (seq)
                SELECT a.n + b.n * 10 + c.n * 100 + d.n * 1000
                FROM (SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                      UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) a,
                     (SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                      UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) b,
                     (SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                      UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) c,
                     (SELECT 0 n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                      UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9) d""");
        for (int[] range : new int[][] { { 1, 20 }, { 1, 9741 }, { 1, 6464 }, { 0, 13 }, { 1, 3100 }, { 0, 61 } }) {
            s.execute("CREATE VIEW seq_%d_to_%d AS SELECT seq FROM load_seq WHERE seq BETWEEN %d AND %d"
                    .formatted(range[0], range[1], range[0], range[1]));
        }
    }

    private static String code(int lecture) {
        return "Q" + String.format("%09d", lecture);
    }

    // 1 回の試験：users 人が同時に CSV を押す。断られたら 20 秒後に押し直す
    private void scenario(int users) throws Exception {
        log("==== %d 人が同時に押す ====", users);
        ExecutorService pool = Executors.newFixedThreadPool(users + 1);
        AtomicBoolean running = new AtomicBoolean(true);
        List<Long> screens = Collections.synchronizedList(new ArrayList<>());
        long begin = System.nanoTime();
        Future<?> probe = pool.submit(() -> {
            while (running.get()) {
                try {
                    long t = System.nanoTime();
                    mvc.perform(get("/lectures").param("q", "Q00000").with(TestLogin.as("NEEC", "adm"))).andReturn();
                    screens.add((System.nanoTime() - t) / 1_000_000);
                    Thread.sleep(3000);
                } catch (Exception e) {
                    return;
                }
            }
        });
        List<Future<String>> results = new ArrayList<>();
        for (int i = 1; i <= users; i++) {
            String user = String.format("lt%02d", i);
            String list = LISTS[(i - 1) % LISTS.length];
            results.add(pool.submit(() -> oneUser(user, list, begin)));
        }
        for (Future<String> result : results) {
            log("%s", result.get());
        }
        running.set(false);
        probe.get();
        pool.shutdown();
        List<Long> sorted = new ArrayList<>(screens);
        Collections.sort(sorted);
        if (!sorted.isEmpty()) {
            log("画面（講義一覧）の応答時間：%d 回、中央値 %d ミリ秒、最大 %d ミリ秒", sorted.size(),
                    sorted.get(sorted.size() / 2), sorted.get(sorted.size() - 1));
        }
        log("この試験の時間：%d 秒", (System.nanoTime() - begin) / 1_000_000_000L);
    }

    private String oneUser(String user, String list, long begin) throws Exception {
        int refused = 0;
        while (true) {
            long t = System.nanoTime();
            MvcResult result = mvc.perform(get("/lists/" + list + "/csv").with(TestLogin.as("NEEC", user))).andReturn();
            MockHttpServletResponse response = result.getResponse();
            long took = (System.nanoTime() - t) / 1_000_000_000L;
            long since = (System.nanoTime() - begin) / 1_000_000_000L;
            if (response.getStatus() == 200) {
                return String.format("%s %-17s 作れた：%d 秒（押してから。断られた %d 回、最初に押してから %d 秒）、%d バイト",
                        user, list, took, refused, since, response.getContentAsByteArray().length);
            }
            Object error = result.getFlashMap().get("csvError");
            String message = error == null ? "HTTP " + response.getStatus() : error.toString();
            if (!message.startsWith("混み合っている") || (System.nanoTime() - begin) / 1_000_000 > SCENARIO_LIMIT_MILLIS) {
                return String.format("%s %-17s 作れなかった：%s（%d 秒。断られた %d 回、最初に押してから %d 秒）",
                        user, list, message, took, refused, since);
            }
            refused++;
            Thread.sleep(RETRY_MILLIS);
        }
    }

    private static void log(String format, Object... args) {
        System.out.println("LOAD: " + String.format(format, args));
    }
}
