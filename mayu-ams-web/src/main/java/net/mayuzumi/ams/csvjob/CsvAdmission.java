package net.mayuzumi.ams.csvjob;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * CSV の処理（出席率リストの CSV など。{@link CsvKind}）を、このインスタンスで同時にいくつ作ってよいかと、1 区切りを何行にするかを、
 * 作っている CSV の進み具合から自分で決める（インスタンスどうしでは何も共有しない）。
 *
 * <p>2 つの仕組みは、速いものから順に効く。
 * <ol>
 *   <li>区切りの大きさ（区切りごと）：1 区切りの SQL の時間が、1 区切りの目標（{@code ams.csv.job.chunk.target}。今は 0.5 秒）に近づくよう、
 *       次の区切りの行の数を決める（1 回に 2 倍・半分まで。{@code ams.csv.job.chunk.min-rows}〈今は 50〉行〜区切りの上限）。最初は {@code min-rows} 行。
 *       1 本の SQL が DB を続けて使う時間を短くそろえ、区切りのあいだに画面の SQL が入れるようにする。</li>
 *   <li>同時に作る数（CSV ごと。上限は起動したときは 1、天井は DB の接続の数の半分。数えるのは枠の数で、DB の接続を 2 本持つ種類は 2 つ。{@link CsvKind#slots}）：TCP の輻輳制御の「足して増やし、半分に減らす」と同じ考え方。
 *       押されたとき、ちょうど上限まで作っていて、どれも目標（制限時間の半分）の中で終わる見込みなら、上限を 1 増やして作らせる
 *       （増やして作らせた CSV の見込みが出るまでは、次は増やさない）。上限が足りなければ、待たせずに断る。
 *       目標を超える見込みの CSV があれば、上限を半分にする（最低 1。下げたあと目標の時間がたつまでは続けて下げない。作っている途中の CSV は止めない）。
 *       メモリーの空きが、直近の同じ種類の CSV の 2 倍より少なければ断る（ほかに作っている・送っている CSV がなければ断らない）。</li>
 * </ol>
 *
 * <p>見込み＝押してからの時間＋残りの行 ÷ 読む速さ。読む速さは、行を数え終えてからの時間で測る
 * （行を数える時間は、押してからの時間には入るが、速さには入れない）。全部の行の 1 割を書いてから出す。
 * 作るのをやめさせるのは、見込みではなく、押してからの実際の時間に、直近の 1 区切りの時間と送る余裕（{@code ams.csv.job.send-margin}。今は 10 秒）を
 * 足すと制限時間を超えるとき（間に合う CSV を、早すぎる見込みでやめさせないため）。
 *
 * <p>区切りのあいだに休む仕組み（一時停止）は、2026-11-20 に入れたが、もともと重いリスト（③）が DB が空いていても休んで遅くなり、
 * 休まなくても画面は遅くならなかったので、利用者の指示でやめた。
 *
 * <p>上限を変えたとき・断ったとき・CSV を作り終えたときに、ログに 1 行残す（だれの・どのテナントかは書かない）。
 * 状態はこのインスタンスの中だけで、起動し直すと上限は 1 に戻る。部品（{@link CsvLimiter}）が 1 つだけ持ち、すべての種類で共通の枠にする。
 */
public final class CsvAdmission {

    private static final Logger log = LoggerFactory.getLogger(CsvAdmission.class);

    /**
     * 見込みの大きさで、メモリーの空きが足りるかの答え（{@link Permit#reserve}）。
     */
    public enum Room {
        /** 足りる。 */
        OK,
        /** ほかに作っている・送っている処理があるため、今は足りない（あとで押し直せば作れることがある）。 */
        BUSY,
        /** ほかに何も動いていなくても足りない（条件を絞ってもらう）。 */
        TOO_LARGE,
        /** 見込みの大きさが CSV 1 つの大きさの上限（{@code ams.csv.job.max-file-size}）を超える（条件を絞ってもらう。2026-12-07）。 */
        OVER_FILE_LIMIT
    }

    /**
     * 上限を決めるのに見るもの（テストで差し替える）。
     */
    interface Signals {

        /**
         * 上限の天井を返す。
         *
         * @return 同時に作ってよい数のいちばん大きい値
         */
        int ceiling();

        /**
         * 使えるメモリーの空きを返す。
         *
         * @param heldBytes 作り終えて送っている CSV の一時ファイルの大きさの合計（空きの数え方によっては引く）
         * @return 空き（バイト）
         */
        long freeMemory(long heldBytes);
    }

    private final Signals signals;
    private final LongSupplier clockNanos;
    private final long timeLimit;
    private final long targetNanos;
    private final long chunkTargetNanos;
    private final long sendMarginNanos;
    // CSV 1 つの大きさの上限（バイト）
    private final long maxFileBytes;
    // 1 区切りのいちばん小さい行の数（最初の区切りもこの大きさ）
    private final int minRows;
    private final int maxRows;

    // 作っている CSV（作り終えたものは入れない）
    private final List<Permit> running = new ArrayList<>();
    // 直近の CSV の大きさ（種類ごと。まだなければ入れない）
    private final Map<CsvKind, Long> lastBytes = new HashMap<>();

    private int limit = 1;
    private long heldBytes;
    // 上限を増やして作らせた CSV（見込みが出るまでは次を増やさない）
    private Permit probe;
    private boolean decreasedOnce;
    private long lastDecreasedAt;

    /**
     * オブジェクトの生成（{@link CsvLimiter} が呼び出す）。
     *
     * @param signals    上限を決めるのに見るもの
     * @param clockNanos 今の時刻（ナノ秒）
     * @param settings   CSV の処理の設定（処理にかけてよい時間〈目標はこの半分〉・送る余裕・区切りの大きさ）
     * @param maxRows    1 区切りのいちばん大きい行の数
     */
    CsvAdmission(Signals signals, LongSupplier clockNanos, CsvJobSettings settings, int maxRows) {
        this.signals = signals;
        this.clockNanos = clockNanos;
        this.timeLimit = settings.timeLimit().toNanos();
        this.targetNanos = timeLimit / 2;
        this.chunkTargetNanos = settings.chunk().target().toNanos();
        this.sendMarginNanos = settings.sendMargin().toNanos();
        this.maxFileBytes = settings.maxFileSize().toBytes();
        this.minRows = settings.chunk().minRows();
        this.maxRows = Math.max(minRows, maxRows);
    }

    /**
     * 今、CSV を作り始めてよいかを決める（待たない）。
     *
     * @param kind 処理の種類（メモリーの見積もりとログに使う）
     * @return 作ってよい印（最後に必ず {@link Permit#close}）。作れなければ {@code null}
     */
    synchronized Permit tryAcquire(CsvKind kind) {
        long now = clockNanos.getAsLong();
        int ceiling = Math.max(1, signals.ceiling());
        if (limit > ceiling) {
            change(ceiling, "DB の接続の数が減った");
        }
        if (!memoryAvailable(kind)) {
            return refuse(kind, "メモリーの空きが足りない");
        }
        // 枠を 2 つ使う種類（CsvKind.slots）も、天井より多くは使わない（天井が 1 なら 1 つとして数える）。
        // 何も動いていなくても、上限より多くの枠が要るときは、下の「増やす」で入れる
        int slots = Math.min(Math.max(1, kind.slots()), ceiling);
        int used = used();
        if (used + slots <= limit) {
            return admit(kind, slots, now);
        }
        // 増やすのは、ちょうど上限まで作っているときだけ（下げたあと、上限より多く動いているあいだは増やさない）。
        // 増やす幅は、入れる処理の枠の数（ふつうは 1）
        if (used <= limit && used + slots <= ceiling && probe == null
                && running.stream().allMatch(Permit::onTrack)) {
            change(used + slots, "上限まで作っていて、どれも目標の時間の中で終わる見込み");
            probe = admit(kind, slots, now);
            return probe;
        }
        return refuse(kind, "上限まで作っている");
    }

    // 作っている処理が使っている枠の数
    private int used() {
        return running.stream().mapToInt(p -> p.slots).sum();
    }

    /**
     * 今の上限を返す。
     *
     * @return 同時に作ってよい数
     */
    synchronized int limit() {
        return limit;
    }

    /**
     * 今作っている数を返す。
     *
     * @return 作っている CSV の数（作り終えて送っているものは数えない）
     */
    synchronized int running() {
        return running.size();
    }

    /**
     * 今使っている枠の数を返す。
     *
     * @return 作っている処理の枠の数の合計（{@link CsvKind#slots}）
     */
    synchronized int usedSlots() {
        return used();
    }

    private Permit admit(CsvKind kind, int slots, long now) {
        Permit permit = new Permit(kind, slots, now);
        running.add(permit);
        return permit;
    }

    private Permit refuse(CsvKind kind, String reason) {
        log.info("{}を断りました（理由：{}、上限 {}、作っている数 {}、使っている枠 {}）",
                kind.logName(), reason, limit, running.size(), used());
        return null;
    }

    private boolean memoryAvailable(CsvKind kind) {
        long need = lastBytes.getOrDefault(kind, 0L) * 2;
        if (need == 0 || (running.isEmpty() && heldBytes == 0)) {
            return true;
        }
        return signals.freeMemory(heldBytes) >= need;
    }

    // 上限を半分にする（下げたあと目標の時間がたつまでは、続けては下げない）
    private void decrease(long now, String reason) {
        if (decreasedOnce && now - lastDecreasedAt < targetNanos) {
            return;
        }
        decreasedOnce = true;
        lastDecreasedAt = now;
        probe = null;
        change(Math.max(1, limit / 2), reason);
    }

    private void change(int newLimit, String reason) {
        if (newLimit == limit) {
            return;
        }
        log.info("CSV の処理を同時にする数の上限を {} から {} にしました（理由：{}、作っている数 {}）",
                limit, newLimit, reason, running.size());
        limit = newLimit;
    }

    private static long seconds(long nanos) {
        return TimeUnit.NANOSECONDS.toSeconds(nanos);
    }

    /**
     * CSV を作ってよい印（1 つの CSV に 1 つ）。進み具合を受け取り、区切りの大きさを決める（{@link CsvProgress}）。
     *
     * <p>作り終えたら {@link #generated(long)}（ほかの人が作り始められる。一時ファイルの大きさは、送り終えるまでメモリーに数える）、
     * 最後に必ず {@link #close()}（作れなかったときも）。
     */
    public final class Permit implements CsvProgress, AutoCloseable {

        private final CsvKind kind;
        private final int slots;
        private final long admittedAt;
        // 行を数え終えた時刻と、全部の行の数（started の前は -1）
        private long countedAt;
        private long totalRows = -1;
        private long doneRows;
        private int chunks;
        private int nextRows = minRows;
        private long lastReadNanos;
        private boolean late;
        private boolean aborted;
        private boolean generated;
        private boolean closed;
        private long bytes;
        // 見込みの大きさで予約したメモリー（reserve。作り終えたら使わない）
        private long reserved;

        private Permit(CsvKind kind, int slots, long admittedAt) {
            this.kind = kind;
            this.slots = slots;
            this.admittedAt = admittedAt;
        }

        @Override
        public void started(long rows) {
            synchronized (CsvAdmission.this) {
                totalRows = Math.max(0, rows);
                countedAt = clockNanos.getAsLong();
            }
        }

        @Override
        public int nextRows() {
            synchronized (CsvAdmission.this) {
                return nextRows;
            }
        }

        /**
         * 区切りを 1 つ書き終えたことを受け取り、次の区切りの大きさを決め、終わる時刻を見積もる。
         *
         * <p>目標の時間を超える見込みなら上限を下げる。押してからの時間に、直近の 1 区切りの時間と送る余裕を足すと
         * 制限時間を超えるなら、やめさせる。
         *
         * @param readRows  その区切りで読んだ行の数
         * @param readNanos その区切りの SQL にかかった時間（ナノ秒）
         * @return 続けてよければ {@code true}。やめさせるときは {@code false}
         */
        @Override
        public boolean chunkDone(int readRows, long readNanos) {
            synchronized (CsvAdmission.this) {
                long now = clockNanos.getAsLong();
                chunks++;
                doneRows += Math.max(0, readRows);
                lastReadNanos = Math.max(0, readNanos);
                resize(readRows);
                long elapsed = now - admittedAt;
                if (elapsed + lastReadNanos + sendMarginNanos > timeLimit) {
                    late = true;
                    aborted = true;
                    decrease(now, "時間内に終わらない CSV がある");
                    return false;
                }
                boolean known = known();
                if (probe == this && known) {
                    probe = null;
                }
                late = elapsed > targetNanos || (known && estimate(now, elapsed) > targetNanos);
                if (late) {
                    decrease(now, "目標の時間を超える見込みの CSV がある");
                }
                return true;
            }
        }

        // 1 区切りの時間が目標に近づくよう、次の区切りの行の数を決める（1 回に 2 倍・半分まで）
        private void resize(int readRows) {
            if (readRows <= 0 || lastReadNanos <= 0) {
                return;
            }
            long desired = (long) ((double) readRows * chunkTargetNanos / lastReadNanos);
            long bounded = Math.max(nextRows / 2, Math.min((long) nextRows * 2, desired));
            nextRows = (int) Math.max(minRows, Math.min(maxRows, bounded));
        }

        // 見込みが出たか（全部の行の 1 割を書いたあと）
        private boolean known() {
            return totalRows >= 0 && doneRows * 10 >= totalRows;
        }

        // 終わる時刻の見込み（押してからの時間＋残りの行 ÷ 読む速さ。速さには、行を数える時間を入れない）
        private long estimate(long now, long elapsed) {
            long working = now - countedAt;
            if (doneRows <= 0 || working <= 0) {
                return elapsed;
            }
            return elapsed + (long) ((double) (totalRows - doneRows) * working / doneRows);
        }

        /**
         * 一時ファイルの見込みの大きさで、メモリーの空きが足りるかを確かめ、足りれば予約する（出席の一括ダウンロード。2026-12-04）。
         *
         * <p>始めるときの確かめ（直近の同じ種類の 2 倍）は、まだ大きさの分からない最初の処理と、急に大きくなった処理を止められないので、
         * 行を数えたあとに、行の数から見積もった大きさで確かめ直す。必要な空きは、見込みの 1.25 倍と、ほかに作っている処理の予約の合計。
         * ほかの処理の予約は、もう書いた分も空きから引かれているので二重に数えることがあるが、足りなくなるよりはよいので、そのままにする。
         *
         * <p>先に、見込みの大きさが CSV 1 つの大きさの上限（{@code ams.csv.job.max-file-size}）を超えないかを確かめる（2026-12-07）。
         *
         * @param expectedBytes 一時ファイルの見込みの大きさ（バイト）
         * @return 足りれば {@link Room#OK}（予約する）。上限を超えれば {@link Room#OVER_FILE_LIMIT}。
         *         メモリーが足りなければ、ほかに動いている処理があるかで {@link Room#BUSY} か {@link Room#TOO_LARGE}
         */
        public Room reserve(long expectedBytes) {
            synchronized (CsvAdmission.this) {
                if (expectedBytes > maxFileBytes) {
                    log.info("{}を断りました（理由：CSV の大きさの上限を超える、見込み {} MB）", kind.logName(),
                            expectedBytes / (1024 * 1024));
                    return Room.OVER_FILE_LIMIT;
                }
                long need = Math.max(0, expectedBytes) + Math.max(0, expectedBytes) / 4;
                long others = running.stream().filter(p -> p != this).mapToLong(p -> p.reserved).sum();
                if (signals.freeMemory(heldBytes) - others >= need) {
                    reserved = need;
                    return Room.OK;
                }
                boolean alone = running.size() == 1 && heldBytes == 0;
                log.info("{}を断りました（理由：メモリーの空きが足りない、見込み {} MB、ほかの処理 {}）", kind.logName(),
                        need / (1024 * 1024), alone ? "なし" : "あり");
                return alone ? Room.TOO_LARGE : Room.BUSY;
            }
        }

        /**
         * 作り終えたことを知らせる（ほかの人が作り始められるようにする）。
         *
         * @param fileBytes 作った一時ファイルの大きさ（送り終えるまでメモリーに数え、次の同じ種類の見積もりに使う）
         */
        public void generated(long fileBytes) {
            synchronized (CsvAdmission.this) {
                if (generated || closed) {
                    return;
                }
                generated = true;
                bytes = Math.max(0, fileBytes);
                running.remove(this);
                heldBytes += bytes;
                lastBytes.put(kind, bytes);
                if (probe == this) {
                    probe = null;
                }
            }
        }

        /**
         * 印を返す（送り終えたとき・作れなかったとき）。2 回呼んでもよい。
         */
        @Override
        public void close() {
            synchronized (CsvAdmission.this) {
                if (closed) {
                    return;
                }
                closed = true;
                if (generated) {
                    heldBytes -= bytes;
                } else {
                    running.remove(this);
                }
                if (probe == this) {
                    probe = null;
                }
                if (totalRows >= 0) {
                    log.info("{}を{}（{}/{} 行、区切り {}、{} 秒、上限 {}）", kind.logName(),
                            generated ? "終えました" : aborted ? "途中でやめました" : "終えられませんでした",
                            doneRows, totalRows, chunks, seconds(clockNanos.getAsLong() - admittedAt),
                            limit);
                }
            }
        }

        // 見込みが出ていて、目標の時間の中で終わる見込みか
        private boolean onTrack() {
            return known() && !late;
        }
    }
}
