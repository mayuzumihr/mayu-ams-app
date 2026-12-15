package net.mayuzumi.ams.csvjob;

import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseCookie;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * CSV の処理（出席率リストの CSV など）をしているあいだ、画面のダイアログと進み具合・キャンセル・画面が開いているかをやりとりする。
 *
 * <p>CSV を作るリクエストと、ダイアログが送る問い合わせ（{@code GET /csv/progress}）・キャンセル（{@code POST /csv/cancel}。{@link CsvJobController}）は、
 * Cloud Run の別のインスタンスに届くことがあるので、ログインのセッション（Spring Session。DB にある）の値でやりとりする（表を足さない）。
 * CSV は、押したときに画面が付けた印（{@code dl}）で見分け、値の名前に入れる。印のない CSV は見張らない（やめさせない）。
 *
 * <ul>
 *   <li>進み具合：CSV を作る側が、書いた行の数と全部の行の数を書く（行を数えているあいだは全部の行の数が -1）</li>
 *   <li>画面が開いているか：ダイアログが問い合わせるたびに、その時刻（ミリ秒）を書く。CSV を作る側は、最後の問い合わせから
 *       {@link #POLL_TIMEOUT} を超えたら、画面が閉じられたとみなしてやめる（Cloud Run のインスタンスの時計は合わせてあるので、ほかのインスタンスの時刻と比べる。
 *       ずれは 15 秒に比べてごく小さい。問い合わせに気づいた時刻ではなく問い合わせの時刻で比べるので、1 区切りが長くても遅れない）</li>
 *   <li>キャンセル：ダイアログの「キャンセル」で印を書く。CSV を作る側が見つけたらやめる</li>
 * </ul>
 *
 * <p>CSV を作る側は、区切りを書き終えるたびに（{@link #CHECK_INTERVAL} に 1 回まで）セッションを読み書きする。
 * Spring Session は CSV の読み取りのトランザクションとは別の接続・トランザクションで読み書きするので、ほかのリクエストが書いた値が見える。
 */
@Component
public class CsvWatch {

    /** ダイアログが進み具合を問い合わせる間隔（ミリ秒、キープアライブ、{@code csv-download.js} の {@code POLL_MS} と同じ値にする）。 */
    public static final long POLL_MS = 3000;

    /** 画面からの問い合わせがこの時間途切れたら、画面が閉じられたとみなして CSV をやめる（問い合わせの間隔の 5 倍、2026-11-23 に利用者が決めた）。 */
    public static final Duration POLL_TIMEOUT = Duration.ofMillis(POLL_MS * 5);

    /** CSV を作る側がセッションを読み書きする間隔（区切りのあいだで、これより短い間隔では読まない）。 */
    public static final Duration CHECK_INTERVAL = Duration.ofSeconds(1);

    // CSV の印（dl）の形。画面（csv-download.js）が作る乱数
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9]{8,64}");

    private static final String PREFIX = "ams.csv:";

    /** 処理の印の入力の名前（{@code csv-download.js} が URL に付ける。形は {@link #validToken}）。 */
    public static final String DOWNLOAD_PARAM = "dl";

    /** CSV を送り始めたことを画面に知らせる cookie の名前（{@code csv-download.js} が読む。値は印だけ）。 */
    public static final String DOWNLOAD_COOKIE = "ams_download";

    /**
     * CSV を送り始めたことを画面に知らせる cookie の {@code Set-Cookie} の値を作る。
     *
     * <p>パスは {@code /}（出席率リスト〈{@code /lists}〉とファイル操作〈{@code /bulk}〉の両方の画面で読むため。2026-12-02 に {@code /lists} から変えた）。
     * 画面のスクリプトが読むので HttpOnly にしない。値は印だけで、1 分で消える。
     *
     * @param token  処理の印（{@link #validToken} で確かめたもの）
     * @param secure https のリクエストなら {@code true}
     * @return {@code Set-Cookie} の値
     */
    public static String downloadCookie(String token, boolean secure) {
        return ResponseCookie.from(DOWNLOAD_COOKIE, token).path("/").maxAge(Duration.ofMinutes(1)).sameSite("Lax")
                .secure(secure).httpOnly(false).build().toString();
    }

    private final SessionRepository<? extends Session> sessions;
    private final long timeoutMillis;
    private final LongSupplier clockMillis;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param sessions ログインのセッションを読み書きするもの（Spring Session）
     */
    @Autowired
    public CsvWatch(SessionRepository<? extends Session> sessions) {
        this(sessions, POLL_TIMEOUT, System::currentTimeMillis);
    }

    /**
     * 画面が閉じられたとみなす時間と時計を決めて作る（テストで短くする）。
     *
     * @param sessions   ログインのセッションを読み書きするもの
     * @param timeout     画面からの問い合わせが途切れたらやめるまでの時間
     * @param clockMillis 時計（1970 年からのミリ秒。インスタンスのあいだで比べる）
     */
    public CsvWatch(SessionRepository<? extends Session> sessions, Duration timeout, LongSupplier clockMillis) {
        this.sessions = sessions;
        this.timeoutMillis = timeout.toMillis();
        this.clockMillis = clockMillis;
    }

    /**
     * 印が正しい形かを返す。
     *
     * @param token 画面が付けた印（{@code dl}）
     * @return 正しい形なら {@code true}
     */
    public static boolean validToken(String token) {
        return token != null && TOKEN.matcher(token).matches();
    }

    /**
     * CSV を作り始めるときに呼び、見張りを始める（行を数えている、と書く）。
     *
     * <p>印が正しくないとき・セッションがないときは、何もしない見張りを返す（やめさせない）。
     *
     * @param request CSV のリクエスト（セッションの ID を読む）
     * @param token   画面が付けた印（{@code dl}。ないときは {@code null}）
     * @return 見張り。CSV を作り終えたら（作れなかったときも）必ず閉じる
     */
    public Watch start(HttpServletRequest request, String token) {
        HttpSession session = request.getSession(false);
        return start(session == null ? null : session.getId(), token);
    }

    /**
     * {@link #start(HttpServletRequest, String)} を、セッションの ID で行う（テストからも使う）。
     *
     * @param sessionId ログインのセッションの ID（ないときは {@code null}）
     * @param token     画面が付けた印（{@code dl}。ないときは {@code null}）
     * @return 見張り。CSV を作り終えたら（作れなかったときも）必ず閉じる
     */
    public Watch start(String sessionId, String token) {
        if (!validToken(token) || sessionId == null) {
            return new Watch(null, null);
        }
        Watch watch = new Watch(sessionId, token);
        watch.begin();
        return watch;
    }

    /**
     * ダイアログからの問い合わせに答え、画面が開いていることを記録する（{@code GET /csv/progress}）。
     *
     * @param session ログインのセッション（なければ {@code null}）
     * @param token   画面が付けた印
     * @return 進み具合。その印の CSV を作っていなければ（まだ始まっていない・終わった）{@code null}
     */
    public Progress poll(HttpSession session, String token) {
        if (session == null || !validToken(token)
                || !(session.getAttribute(PREFIX + token + ":progress") instanceof String value)) {
            return null;
        }
        session.setAttribute(PREFIX + token + ":seen", clockMillis.getAsLong());
        int slash = value.indexOf('/');
        try {
            return new Progress(Long.parseLong(value.substring(0, slash)), Long.parseLong(value.substring(slash + 1)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * ダイアログの「キャンセル」を記録する（{@code POST /csv/cancel}）。その印の CSV を作っていなければ何もしない。
     *
     * @param session ログインのセッション（なければ {@code null}）
     * @param token   画面が付けた印
     */
    public static void cancel(HttpSession session, String token) {
        if (session != null && validToken(token) && session.getAttribute(PREFIX + token + ":progress") != null) {
            session.setAttribute(PREFIX + token + ":cancel", Boolean.TRUE);
        }
    }

    /**
     * 進み具合。
     *
     * @param rows  書いた行の数
     * @param total 全部の行の数（行を数えているあいだは -1）
     */
    public record Progress(long rows, long total) {
    }

    /** CSV をやめた理由。 */
    public enum Stop {
        /** ダイアログの「キャンセル」が押された。 */
        CANCELED,
        /** 画面からの問い合わせが {@link CsvWatch#POLL_TIMEOUT} のあいだ途切れた（画面が閉じられた）、またはセッションがなくなった。 */
        ABANDONED
    }

    /**
     * 1 つの CSV の見張り。進み具合を受け取るもの（{@link CsvProgress}）を包み、キャンセル・画面が閉じられたときにやめさせる。
     */
    public final class Watch implements AutoCloseable {

        private final String sessionId;
        private final String token;
        private long totalRows = -1;
        private long doneRows;
        private long checkedAt;
        private long seenAt;
        private Stop stop;

        private Watch(String sessionId, String token) {
            this.sessionId = sessionId;
            this.token = token;
            this.checkedAt = clockMillis.getAsLong();
            this.seenAt = checkedAt;
        }

        /**
         * 進み具合を受け取るものを包む。包んだものにも、今までどおりすべてを知らせる。
         *
         * @param delegate 包むもの（同時に作る数を決める印）
         * @return 見張りを足したもの
         */
        public CsvProgress wrap(CsvProgress delegate) {
            if (sessionId == null) {
                return delegate;
            }
            return new CsvProgress() {
                @Override
                public void started(long rows) {
                    delegate.started(rows);
                    totalRows = Math.max(0, rows);
                    check(true);
                }

                @Override
                public int nextRows() {
                    return delegate.nextRows();
                }

                @Override
                public boolean chunkDone(int readRows, long readNanos) {
                    boolean go = delegate.chunkDone(readRows, readNanos);
                    doneRows += Math.max(0, readRows);
                    check(false);
                    return go && stop == null;
                }
            };
        }

        /**
         * やめた理由を返す。
         *
         * @return 見張りがやめさせたときはその理由。そうでなければ {@code null}
         */
        public Stop stopped() {
            return stop;
        }

        // 進み具合を書き、キャンセルと画面からの問い合わせを読む（force でなければ CHECK_INTERVAL に 1 回まで）
        private void check(boolean force) {
            long now = clockMillis.getAsLong();
            if (!force && now - checkedAt < CHECK_INTERVAL.toMillis()) {
                return;
            }
            checkedAt = now;
            boolean found = update(sessions, session -> {
                if (Boolean.TRUE.equals(session.getAttribute(PREFIX + token + ":cancel"))) {
                    stop = Stop.CANCELED;
                }
                if (session.getAttribute(PREFIX + token + ":seen") instanceof Long seen) {
                    seenAt = Math.max(seenAt, seen);
                }
                session.setAttribute(PREFIX + token + ":progress", doneRows + "/" + totalRows);
            });
            if (stop == null && (!found || now - seenAt > timeoutMillis)) {
                stop = Stop.ABANDONED;
            }
        }

        // 始めたときに、進み具合（数えているあいだの -1）と、画面が開いている時刻（押した時刻とみなす）を書く。
        // 時刻も先に書いておくのは、問い合わせが同時に 2 つ届いたとき、どちらもその値を新しく作ろうとして
        // Spring Session の表の主キーが重なる（500 になる）のを防ぐため（2026-11-24。問い合わせは、ある値を書き換えるだけになる）
        private void begin() {
            update(sessions, session -> {
                session.setAttribute(PREFIX + token + ":progress", doneRows + "/" + totalRows);
                session.setAttribute(PREFIX + token + ":seen", seenAt);
            });
        }

        /**
         * 見張りを終え、セッションの値を消す（作り終えたとき・作れなかったとき）。
         */
        @Override
        public void close() {
            if (sessionId == null) {
                return;
            }
            update(sessions, session -> {
                session.removeAttribute(PREFIX + token + ":progress");
                session.removeAttribute(PREFIX + token + ":seen");
                session.removeAttribute(PREFIX + token + ":cancel");
            });
        }

        // セッションを読んで変え、書き戻す。セッションがなければ false
        private <S extends Session> boolean update(SessionRepository<S> repository, Consumer<Session> change) {
            S session = repository.findById(sessionId);
            if (session == null) {
                return false;
            }
            change.accept(session);
            repository.save(session);
            return true;
        }
    }
}
