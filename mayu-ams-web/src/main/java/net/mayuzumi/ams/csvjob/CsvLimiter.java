package net.mayuzumi.ams.csvjob;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.OptionalLong;

import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

import net.mayuzumi.ams.tenant.ConnectionPoolStatus;
import net.mayuzumi.ams.web.Paging;

/**
 * CSV の処理（出席率リストの CSV など）を、このインスタンスで同時にいくつしてよいかと、区切りの大きさを決める（決め方は {@link CsvAdmission}）。
 *
 * <p>すべての種類（{@link CsvKind}）で、この部品の 1 つの枠を共通に使う（2026-12-02 に利用者が決めた）。
 *
 * <p>見るものは、作っている CSV の進み具合のほかに、DB の接続（{@link ConnectionPoolStatus}。上限の天井は接続の数の半分）と、メモリー（コンテナーの空き。cgroup。読めなければ Java のヒープの空き）。
 * どれも動いているあいだにその場で読み、人が決める数は持たない。
 *
 * <p>決めておく値は、{@link CsvJobSettings}（{@code ams.csv.job}。処理にかけてよい時間〈Cloud Run の制限時間と同じ〉・送る余裕・区切りの大きさ）だけ。
 * 状態はこのインスタンスの中だけ（起動し直すと上限は 1 に戻る）。テナントのデータは持たない。
 */
@Component
public class CsvLimiter {

    // コンテナーのメモリー（cgroup v2、v1）。読めない・上限がないときは Java のヒープで数える
    private static final Path CGROUP2_MAX = Path.of("/sys/fs/cgroup/memory.max");
    private static final Path CGROUP2_CURRENT = Path.of("/sys/fs/cgroup/memory.current");
    private static final Path CGROUP1_MAX = Path.of("/sys/fs/cgroup/memory/memory.limit_in_bytes");
    private static final Path CGROUP1_CURRENT = Path.of("/sys/fs/cgroup/memory/memory.usage_in_bytes");
    // cgroup v1 で上限がないときの値（この大きさ以上は上限なしとみなす）
    private static final long UNLIMITED = Long.MAX_VALUE / 2;

    private final ConnectionPoolStatus pool;
    private final CsvAdmission admission;
    private final DataSize maxFileSize;

    /**
     * オブジェクトの生成（Spring が呼び出す）。
     *
     * @param pool     DB の接続の状態
     * @param settings CSV の処理の設定（{@code ams.csv.job}）
     */
    CsvLimiter(ConnectionPoolStatus pool, CsvJobSettings settings) {
        this.pool = pool;
        this.maxFileSize = settings.maxFileSize();
        this.admission = new CsvAdmission(new Signals(), System::nanoTime, settings,
                Collections.max(Paging.SIZES));
    }

    /**
     * 今、CSV を作り始めてよいかを決める（待たない、{@link CsvAdmission#tryAcquire}）。
     *
     * @param kind 処理の種類
     * @return 作ってよい印。作れなければ {@code null}
     */
    public CsvAdmission.Permit tryAcquire(CsvKind kind) {
        return admission.tryAcquire(kind);
    }

    /**
     * ダウンロードの CSV 1 つの大きさの上限を返す（{@code ams.csv.job.max-file-size}）。
     *
     * @return 大きさの上限
     */
    public DataSize maxFileSize() {
        return maxFileSize;
    }

    private final class Signals implements CsvAdmission.Signals {

        @Override
        public int ceiling() {
            return pool.maxConnections() / 2;
        }

        @Override
        public long freeMemory(long heldBytes) {
            OptionalLong container = containerFree();
            if (container.isPresent()) {
                // 一時ファイルはコンテナーのメモリーに入っているので、空きにもう入っている
                return container.getAsLong();
            }
            Runtime runtime = Runtime.getRuntime();
            return runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory()) - heldBytes;
        }
    }

    // コンテナーのメモリーの空き（上限 − 今の使用量）。読めない・上限がなければ空
    private static OptionalLong containerFree() {
        OptionalLong free = free(CGROUP2_MAX, CGROUP2_CURRENT);
        return free.isPresent() ? free : free(CGROUP1_MAX, CGROUP1_CURRENT);
    }

    private static OptionalLong free(Path maxFile, Path currentFile) {
        try {
            String max = Files.readString(maxFile).strip();
            if (max.equals("max")) {
                return OptionalLong.empty();
            }
            long limit = Long.parseLong(max);
            if (limit >= UNLIMITED) {
                return OptionalLong.empty();
            }
            return OptionalLong.of(limit - Long.parseLong(Files.readString(currentFile).strip()));
        } catch (IOException | NumberFormatException | SecurityException e) {
            return OptionalLong.empty();
        }
    }
}
