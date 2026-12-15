package net.mayuzumi.ams.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import jakarta.servlet.http.Cookie;
import net.mayuzumi.ams.csvjob.CsvWatch;
import net.mayuzumi.ams.csvjob.CsvProgress;
import net.mayuzumi.ams.IntegrationTestBase;
import net.mayuzumi.ams.tenant.TestLogin;

/**
 * 出席率リストの CSV を作っているあいだの、ダイアログとのやりとり（{@link CsvWatch}）：進み具合・キャンセル・画面が閉じられたとき・
 * 「前の CSV…」を消すための問い合わせ。CSV を作る側とダイアログの問い合わせは、ログインのセッション（DB）でやりとりする。
 */
class CsvWatchIntegrationTest extends IntegrationTestBase {

    private static final String TOKEN = "abcdef12345678";

    @Autowired
    SessionRepository<? extends Session> sessions;

    @Autowired
    DataSource dataSource;

    // 時計（ミリ秒）。テストで進める
    private final AtomicLong clock = new AtomicLong();

    private CsvWatch watch;
    private String sessionId;
    private Cookie cookie;

    @BeforeEach
    void session() {
        watch = new CsvWatch(sessions, CsvWatch.POLL_TIMEOUT, clock::get);
        sessionId = newSession(sessions);
        cookie = new Cookie("SESSION", Base64.getEncoder().encodeToString(sessionId.getBytes(StandardCharsets.UTF_8)));
    }

    // ログインのセッションを作る（ブラウザーの SESSION の cookie の値は、ID を Base64 にしたもの）
    private static <S extends Session> String newSession(SessionRepository<S> repository) {
        S session = repository.createSession();
        repository.save(session);
        return session.getId();
    }

    private Object attribute(String name) {
        Session session = sessions.findById(sessionId);
        return session == null ? null : session.getAttribute(name);
    }

    private MockHttpServletResponse as(String userId, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.cookie(cookie).with(TestLogin.as("NEEC", userId))).andReturn().getResponse();
    }

    private String progress(String userId) throws Exception {
        MockHttpServletResponse response = as(userId, get("/csv/progress").param("dl", TOKEN));
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).contains("json");
        return response.getContentAsString(StandardCharsets.UTF_8);
    }

    // ダイアログの問い合わせ（GET /csv/progress）と同じく、今の時刻（テストの時計）をセッションに書く
    private void heartbeat() {
        write(sessions, "ams.csv:" + TOKEN + ":seen", clock.get());
    }

    private <S extends Session> void write(SessionRepository<S> repository, String name, Object value) {
        S session = repository.findById(sessionId);
        session.setAttribute(name, value);
        repository.save(session);
    }

    private void advance(long millis) {
        clock.addAndGet(millis);
    }

    // 作る側がセッションを読み直す間隔だけ時計を進める（区切りを書き終えたときに、必ず読み直す）
    private void nextCheck() {
        advance(CsvWatch.CHECK_INTERVAL.toMillis());
    }

    @Test
    void dialogSeesProgressUntilTheCsvEnds() throws Exception {
        // 作り始める前は none。作り始めたら、行を数えている（counting）
        assertThat(progress("adm")).contains("\"state\":\"none\"");
        try (CsvWatch.Watch watching = watch.start(sessionId, TOKEN)) {
            CsvProgress progress = watching.wrap(CsvProgress.fixed(10));
            long before = System.currentTimeMillis();
            assertThat(progress("adm")).contains("\"state\":\"counting\"");
            // 問い合わせは、画面が開いている知らせとして、その時刻（ミリ秒）をセッションに書く
            assertThat((Long) attribute("ams.csv:" + TOKEN + ":seen")).isBetween(before, System.currentTimeMillis());
            // 行を数え終えたら、書いた行の数と全部の行の数
            progress.started(25);
            assertThat(progress("adm")).contains("\"state\":\"running\"", "\"rows\":0", "\"total\":25");
            // 区切りを書くたびに（1 秒に 1 回まで）書いた行の数を書く。包んだものの区切りの大きさもそのまま
            assertThat(progress.nextRows()).isEqualTo(10);
            assertThat(progress.chunkDone(10, 1)).isTrue();
            assertThat(progress("adm")).contains("\"rows\":0");
            nextCheck();
            assertThat(progress.chunkDone(10, 1)).isTrue();
            assertThat(progress("adm")).contains("\"rows\":20", "\"total\":25");
            // ほかの人（ほかのセッション）には見えない
            Cookie own = cookie;
            cookie = new Cookie("SESSION", Base64.getEncoder()
                    .encodeToString(newSession(sessions).getBytes(StandardCharsets.UTF_8)));
            assertThat(progress("stf")).contains("\"state\":\"none\"");
            cookie = own;
            assertThat(watching.stopped()).isNull();
        }
        // 終わったら、セッションの値を消す
        assertThat(progress("adm")).contains("\"state\":\"none\"");
        assertThat(attribute("ams.csv:" + TOKEN + ":progress")).isNull();
        assertThat(attribute("ams.csv:" + TOKEN + ":seen")).isNull();
    }

    @Test
    void cancelStopsTheCsvAtTheNextChunk() throws Exception {
        // 作っていない印のキャンセルは何もしない（セッションに値を残さない）
        assertThat(as("adm", post("/csv/cancel").param("dl", TOKEN).with(csrf())).getStatus()).isEqualTo(204);
        assertThat(attribute("ams.csv:" + TOKEN + ":cancel")).isNull();
        try (CsvWatch.Watch watching = watch.start(sessionId, TOKEN)) {
            CsvProgress progress = watching.wrap(CsvProgress.fixed(10));
            progress.started(100);
            // CSRF のトークンがなければ受け付けない（トップ画面に戻すだけで、キャンセルは記録しない。StaleFormAccessDeniedHandler）
            MockHttpServletResponse noToken = as("adm", post("/csv/cancel").param("dl", TOKEN));
            assertThat(noToken.getStatus()).isEqualTo(302);
            assertThat(noToken.getRedirectedUrl()).isEqualTo("/?stale=1");
            assertThat(attribute("ams.csv:" + TOKEN + ":cancel")).isNull();
            assertThat(as("adm", post("/csv/cancel").param("dl", TOKEN).with(csrf())).getStatus()).isEqualTo(204);
            // 1 秒たってから読むので、その前の区切りでは続ける
            assertThat(progress.chunkDone(10, 1)).isTrue();
            nextCheck();
            assertThat(progress.chunkDone(10, 1)).isFalse();
            assertThat(watching.stopped()).isEqualTo(CsvWatch.Stop.CANCELED);
        }
        assertThat(attribute("ams.csv:" + TOKEN + ":cancel")).isNull();
    }

    @Test
    void csvStopsWhenTheDialogStopsAsking() throws Exception {
        try (CsvWatch.Watch watching = watch.start(sessionId, TOKEN)) {
            CsvProgress progress = watching.wrap(CsvProgress.fixed(10));
            progress.started(1000);
            long poll = CsvWatch.POLL_MS;
            long timeout = CsvWatch.POLL_TIMEOUT.toMillis();
            // ダイアログが問い合わせているあいだは、POLL_TIMEOUT を超えても続ける（問い合わせは、その時刻をセッションに書く）
            for (long waited = 0; waited <= timeout * 2; waited += poll) {
                heartbeat();
                advance(poll);
                assertThat(progress.chunkDone(10, 1)).as("%d ミリ秒", waited).isTrue();
            }
            // 最後の問い合わせから POLL_TIMEOUT ちょうどまでは続け、それを超えたらやめる
            advance(timeout - poll);
            assertThat(progress.chunkDone(10, 1)).isTrue();
            nextCheck();
            assertThat(progress.chunkDone(10, 1)).isFalse();
            assertThat(watching.stopped()).isEqualTo(CsvWatch.Stop.ABANDONED);
        }
    }

    @Test
    void csvWithoutTokenOrSessionIsNotWatched() {
        // 印がない・形が違う・セッションがないときは見張らない（包まずにそのまま返し、やめさせない）
        CsvProgress fixed = CsvProgress.fixed(10);
        for (String token : new String[] { null, "abc", "<script>x</script>", "a".repeat(65) }) {
            try (CsvWatch.Watch watching = watch.start(sessionId, token)) {
                assertThat(watching.wrap(fixed)).isSameAs(fixed);
            }
        }
        try (CsvWatch.Watch watching = watch.start((String) null, TOKEN)) {
            assertThat(watching.wrap(fixed)).isSameAs(fixed);
        }
        // セッションがなくなったら（ログアウト・期限切れ）、画面が閉じられたときと同じくやめる
        try (CsvWatch.Watch watching = watch.start(sessionId, TOKEN)) {
            CsvProgress progress = watching.wrap(fixed);
            sessions.deleteById(sessionId);
            nextCheck();
            assertThat(progress.chunkDone(10, 1)).isFalse();
            assertThat(watching.stopped()).isEqualTo(CsvWatch.Stop.ABANDONED);
        }
    }

    @Test
    void logoutInAnotherSessionDoesNotStopTheCsv() throws Exception {
        // 別のブラウザー（別のセッション）でログアウトしても、このセッションの CSV はやめない
        String other = newSession(sessions);
        try (CsvWatch.Watch watching = watch.start(sessionId, TOKEN)) {
            CsvProgress progress = watching.wrap(CsvProgress.fixed(10));
            progress.started(100);
            sessions.deleteById(other);
            heartbeat();
            nextCheck();
            assertThat(progress.chunkDone(10, 1)).isTrue();
            assertThat(watching.stopped()).isNull();
            // 同じセッション（同じブラウザーのほかの画面）でログアウトすると、やめる
            sessions.deleteById(sessionId);
            nextCheck();
            assertThat(progress.chunkDone(10, 1)).isFalse();
            assertThat(watching.stopped()).isEqualTo(CsvWatch.Stop.ABANDONED);
        }
    }

    @Test
    void progressAskedAtTheSameTimeDoesNotFail() throws Exception {
        // ダイアログを開く直前の問い合わせと、定期の問い合わせが同時に届いても、どれも答える（500 にしない）。
        // 画面が開いている時刻は、作り始めたときに書いておく（問い合わせは、ある値を書き換えるだけ）
        // ログインのあと最初のリクエストはログインの時刻をセッションに書く（LoginTimeLimitFilter）ので、先に 1 回だけ問い合わせておく
        assertThat(progress("adm")).contains("\"state\":\"none\"");
        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < 5; round++) {
                String token = "concurrent" + round + "x";
                try (CsvWatch.Watch watching = watch.start(sessionId, token)) {
                    assertThat(attribute("ams.csv:" + token + ":seen")).isEqualTo(clock.get());
                    CountDownLatch go = new CountDownLatch(1);
                    List<Future<Integer>> answers = new ArrayList<>();
                    for (int i = 0; i < threads; i++) {
                        answers.add(pool.submit(() -> {
                            go.await();
                            return as("adm", get("/csv/progress").param("dl", token)).getStatus();
                        }));
                    }
                    go.countDown();
                    for (Future<Integer> answer : answers) {
                        assertThat(answer.get()).isEqualTo(200);
                    }
                    assertThat(watching.stopped()).isNull();
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void csvRequestLeavesNothingInTheSession() throws Exception {
        // ダイアログから押した CSV（dl 付き）は、作り終えたらセッションの値を消し、送り始めるときに cookie を付ける
        MockHttpServletResponse csv = as("adm", get("/lists/students-summary/csv").param("dl", TOKEN));
        assertThat(csv.getStatus()).isEqualTo(200);
        assertThat(csv.getHeaders("Set-Cookie")).anyMatch(c -> c.startsWith("ams_download=" + TOKEN + ";"));
        Session session = sessions.findById(sessionId);
        assertThat(session.getAttributeNames()).noneMatch(name -> name.startsWith("ams.csv:"));
    }

    @Test
    void busyMessageAsksWhetherThePreviousCsvEnded() throws Exception {
        // 同じ人の CSV をほかで作っているか（「前の CSV…」を消すための問い合わせ）
        assertThat(as("adm", get("/csv/busy")).getContentAsString()).isEqualTo("{\"busy\":false}");
        try (Connection other = dataSource.getConnection()) {
            assertThat(lock(other, "GET_LOCK")).isEqualTo(1);
            assertThat(as("adm", get("/csv/busy")).getContentAsString()).isEqualTo("{\"busy\":true}");
            assertThat(as("stf", get("/csv/busy")).getContentAsString()).isEqualTo("{\"busy\":false}");
            // 押した画面に戻すメッセージには、問い合わせ先を付ける（csv-download.js が消す）
            MockHttpServletResponse refused = as("adm", get("/lists/students-summary/csv").param("dl", TOKEN));
            assertThat(refused.getStatus()).isEqualTo(302);
            String page = as("adm", get(refused.getRedirectedUrl())).getContentAsString(StandardCharsets.UTF_8);
            assertThat(page).contains("<p class=\"error\" data-csv-busy=\"/csv/busy\" data-csv-message>前の CSV の処理（作成・ダウンロード・アップロード）が終わるまで");
            assertThat(lock(other, "RELEASE_LOCK")).isEqualTo(1);
        }
        assertThat(as("adm", get("/csv/busy")).getContentAsString()).isEqualTo("{\"busy\":false}");
        // ログインしていなければ、ログイン画面へ
        assertThat(mvc.perform(get("/csv/busy")).andReturn().getResponse().getStatus()).isEqualTo(302);
        assertThat(mvc.perform(get("/csv/progress").param("dl", TOKEN)).andReturn().getResponse().getStatus())
                .isEqualTo(302);
    }

    // アプリと同じ名前の CSV のロック（adm）を、テストの接続で取る・外す（GET_LOCK は待たない）
    private static int lock(Connection connection, String function) throws Exception {
        String args = "GET_LOCK".equals(function) ? ", 0" : "";
        try (PreparedStatement statement = connection.prepareStatement("SELECT " + function
                + "(CONCAT('ams-rate-csv-', MD5(CONCAT('NEEC', '/', LOWER(?))))" + args + ")")) {
            statement.setString(1, "adm");
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }
}
