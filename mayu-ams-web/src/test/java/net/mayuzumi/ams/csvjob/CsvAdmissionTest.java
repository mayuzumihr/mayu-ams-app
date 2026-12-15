package net.mayuzumi.ams.csvjob;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

/**
 * CSV を同時に作る数・区切りの大きさの決め方（{@link CsvAdmission}）を、時計と DB の接続の数・メモリーを差し替えて確かめる。
 * 制限時間は 300 秒（目標 150 秒、1 区切りの目標 0.5 秒、送る余裕 10 秒）。区切りの上限は 1000 行。
 */
class CsvAdmissionTest {

    // 処理の種類（どれでも同じ枠で数える）
    private static final CsvKind LIST = () -> "テストの CSV";

    // application.yaml の ams.csv.job と同じ値（制限時間 300 秒・送る余裕 10 秒・CSV 1 つは 256 MB まで・区切りは 50 行から・1 区切りの目標 0.5 秒）
    private static final CsvJobSettings SETTINGS = new CsvJobSettings(Duration.ofSeconds(300), Duration.ofSeconds(10),
            DataSize.ofMegabytes(256), new CsvJobSettings.Chunk(50, Duration.ofMillis(500)));

    private long now;
    private int ceiling;
    private long free;
    private CsvAdmission admission;

    @BeforeEach
    void setUp() {
        now = 0;
        ceiling = 5;
        free = Long.MAX_VALUE;
        admission = new CsvAdmission(new CsvAdmission.Signals() {
            @Override
            public int ceiling() {
                return ceiling;
            }

            @Override
            public long freeMemory(long heldBytes) {
                return free;
            }
        }, () -> now, SETTINGS, 1000);
    }

    private static long seconds(double s) {
        return Math.round(s * TimeUnit.SECONDS.toNanos(1));
    }

    private void advance(double s) {
        now += seconds(s);
    }

    // 全部で rows 行の CSV を始める（作れなければ null）
    private CsvAdmission.Permit start(long rows) {
        CsvAdmission.Permit permit = admission.tryAcquire(LIST);
        if (permit != null) {
            permit.started(rows);
        }
        return permit;
    }

    // rows 行の区切りを s 秒で読んだことにする（時計も進める）。続けてよければ true
    private boolean chunk(CsvAdmission.Permit permit, int rows, double s) {
        advance(s);
        return permit.chunkDone(rows, seconds(s));
    }

    @Test
    void startsWithOneAndRefusesWithoutWaitingUntilTheFirstIsKnown() {
        CsvAdmission.Permit first = start(1000);
        assertThat(first).isNotNull();
        // 1 つ目の見込みがまだ出ていないので、増やさずに断る
        assertThat(start(1000)).isNull();
        chunk(first, 50, 0.1);
        assertThat(start(1000)).isNull();
        // 全部の行の 1 割（100 行）を書いたら見込みが出る（0.2 秒＋900 行 ÷ 毎秒 500 行 ≒ 2 秒）。目標の中なので、増やして作らせる
        chunk(first, 50, 0.1);
        CsvAdmission.Permit second = start(1000);
        assertThat(second).isNotNull();
        assertThat(admission.limit()).isEqualTo(2);
        assertThat(admission.running()).isEqualTo(2);
    }

    @Test
    void estimateLeavesOutCountingAndStartUp() {
        // 負荷の試験で、間に合う CSV を 2 区切り目でやめさせていた場面：137000 行、行を数えるのに 1 秒、最初の区切りが重い。
        // 見込みは、行を数える時間を速さに入れず、1 割を書いてから出すので、目標の中になり、やめさせない
        CsvAdmission.Permit permit = admission.tryAcquire(LIST);
        advance(1);
        permit.started(137_000);
        assertThat(chunk(permit, 50, 0.6)).isTrue();
        long done = 50;
        while (done < 13_700) {
            int rows = permit.nextRows();
            assertThat(chunk(permit, rows, rows * 0.0003)).isTrue();
            done += rows;
        }
        // 見込みが目標の中なら、もう 1 つ作らせる（上限を増やす）
        assertThat(start(1000)).isNotNull();
        assertThat(admission.limit()).isEqualTo(2);
    }

    @Test
    void doesNotIncreaseAgainUntilTheAddedOneIsKnown() {
        CsvAdmission.Permit first = start(100);
        chunk(first, 100, 0.1);
        CsvAdmission.Permit second = start(1000);
        assertThat(admission.limit()).isEqualTo(2);
        // 増やして作らせた CSV の見込みが出るまでは、次は増やさない
        assertThat(start(1000)).isNull();
        chunk(second, 50, 0.1);
        assertThat(start(1000)).isNull();
        chunk(second, 50, 0.1);
        assertThat(start(1000)).isNotNull();
        assertThat(admission.limit()).isEqualTo(3);
    }

    // 上限を n にする（軽い CSV で 1 つずつ増やす）。作った印を返す（全部 1000 行で、1 割の 100 行を 0 秒で書いた）
    private List<CsvAdmission.Permit> raiseTo(int n) {
        List<CsvAdmission.Permit> permits = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            CsvAdmission.Permit permit = start(1000);
            assertThat(permit).isNotNull();
            permit.chunkDone(100, 0);
            permits.add(permit);
        }
        assertThat(admission.limit()).isEqualTo(n);
        return permits;
    }

    @Test
    void halvesWhenACsvIsLateAndNotAgainWithinTheTarget() {
        List<CsvAdmission.Permit> permits = raiseTo(4);
        // 1 つが目標（150 秒）を超える見込み（60 秒で 300/1000 行 → 60＋700 × 60 ÷ 300 ＝ 200 秒）になったら半分に
        assertThat(chunk(permits.get(0), 200, 60)).isTrue();
        assertThat(admission.limit()).isEqualTo(2);
        // 目標の時間（150 秒）がたつまでは、ほかが遅れても続けては下げない
        assertThat(chunk(permits.get(1), 100, 10)).isTrue();
        assertThat(admission.limit()).isEqualTo(2);
        // 動いている CSV は止めない。上限より多く動いていて、遅れているものもあるので断る
        assertThat(admission.running()).isEqualTo(4);
        assertThat(start(10)).isNull();
        // 目標の時間がたてば、また下げる
        advance(150);
        assertThat(chunk(permits.get(2), 100, 1)).isTrue();
        assertThat(admission.limit()).isEqualTo(1);
    }

    @Test
    void doesNotIncreaseWhileMoreThanTheLimitAreRunning() {
        // 上限 4 で 4 つ動いているときに、1 つが遅れて上限が 2 に下がる。その CSV が持ち直して、どれも目標の中の見込みになっても、
        // 上限（2）より多く（4 つ）動いているあいだは増やさない（増やすと、天井を超えて作らせてしまう）
        List<CsvAdmission.Permit> permits = raiseTo(4);
        CsvAdmission.Permit slow = permits.get(0);
        chunk(slow, 200, 60);
        assertThat(admission.limit()).isEqualTo(2);
        // 持ち直す（残りの 700 行を 1 秒で）
        chunk(slow, 700, 1);
        assertThat(start(1)).isNull();
        assertThat(admission.limit()).isEqualTo(2);
        assertThat(admission.running()).isEqualTo(4);
        // 上限まで減れば、また増やせる
        permits.get(1).generated(1);
        permits.get(2).generated(1);
        assertThat(start(1)).isNotNull();
        assertThat(admission.limit()).isEqualTo(3);
    }

    @Test
    void stopsOnlyWhenTheActualTimeRunsOut() {
        // 見込みが制限時間を大きく超えても（30 秒で 100/1000 行 → 300 秒）、実際の時間が残っていれば、やめさせない
        CsvAdmission.Permit permit = start(1000);
        assertThat(chunk(permit, 100, 30)).isTrue();
        // 押してからの時間＋直近の 1 区切り＋送る余裕（10 秒）が 300 秒を超えたら、やめさせる（286 秒＋6 秒＋10 秒）
        advance(250);
        assertThat(chunk(permit, 100, 6)).isFalse();
        permit.close();
        assertThat(admission.running()).isZero();
    }

    @Test
    void chunkSizeFollowsTheTimeOfOneChunk() {
        // 最初は 50 行。1 区切りが目標（0.5 秒）より速ければ大きく（1 回に 2 倍まで、1000 行まで）、遅ければ小さく（半分まで）
        CsvAdmission.Permit permit = start(1_000_000);
        assertThat(permit.nextRows()).isEqualTo(SETTINGS.chunk().minRows());
        chunk(permit, 50, 0.01);
        assertThat(permit.nextRows()).isEqualTo(100);
        chunk(permit, 100, 0.01);
        chunk(permit, 200, 0.01);
        chunk(permit, 400, 0.01);
        chunk(permit, 800, 0.01);
        assertThat(permit.nextRows()).isEqualTo(1000);
        // 1000 行に 0.5 秒なら変えない。2 秒かかれば半分（目標どおりなら 250 行だが、1 回に半分まで）
        chunk(permit, 1000, 0.5);
        assertThat(permit.nextRows()).isEqualTo(1000);
        chunk(permit, 1000, 2);
        assertThat(permit.nextRows()).isEqualTo(500);
        // 小さくなっても 50 行より下にはしない
        for (int i = 0; i < 10; i++) {
            chunk(permit, permit.nextRows(), 5);
        }
        assertThat(permit.nextRows()).isEqualTo(SETTINGS.chunk().minRows());
    }

    @Test
    void oneHeavyCsvKeepsOthersOut() {
        // 1 本だけ極端に重い（目標を超える見込み）あいだは、ほかは作らない。終われば作れる
        CsvAdmission.Permit heavy = start(1000);
        chunk(heavy, 100, 16);
        assertThat(start(1)).isNull();
        heavy.generated(1000);
        assertThat(start(1)).isNotNull();
    }

    @Test
    void manyLightCsvsRaiseTheLimitUpToTheCeiling() {
        // 軽い CSV が続けて来て、どれも目標の中なら、天井（接続の数の半分）まで 1 つずつ増やす
        List<CsvAdmission.Permit> permits = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            CsvAdmission.Permit permit = start(50);
            if (permit != null) {
                chunk(permit, 50, 1);
                permits.add(permit);
            }
        }
        assertThat(admission.limit()).isEqualTo(5);
        assertThat(permits).hasSize(5);
        // 天井が下がれば（接続の数が減った）上限も下げる
        ceiling = 2;
        assertThat(start(1)).isNull();
        assertThat(admission.limit()).isEqualTo(2);
    }

    @Test
    void threeHeavyCsvsAtOnce() {
        // 重い CSV が 3 本同時に押されたら、1 本だけ作り、2 本は断る
        CsvAdmission.Permit first = start(1000);
        assertThat(start(1000)).isNull();
        assertThat(start(1000)).isNull();
        // 1 本目が目標の中の見込みなら、次に押された 1 本を足す
        chunk(first, 100, 4);
        CsvAdmission.Permit second = start(1000);
        assertThat(second).isNotNull();
        // 2 本になって遅れたら（20 秒で 100/1000 行 → 200 秒の見込み）、半分に戻す
        chunk(second, 100, 20);
        assertThat(admission.limit()).isEqualTo(1);
        assertThat(start(1000)).isNull();
    }

    // 処理の種類が違っても、同時にする数は 1 つの枠で数える（出席率リストの CSV とファイル操作の一括の処理で共通。2026-12-02）。
    // メモリーの見積もり（直近の大きさ）は種類ごと
    @Test
    void differentKindsShareOneLimitAndKeepTheirOwnSizes() {
        CsvKind other = () -> "ほかの種類の CSV";
        CsvAdmission.Permit first = start(1000);
        assertThat(admission.tryAcquire(other)).isNull();
        assertThat(admission.running()).isEqualTo(1);
        chunk(first, 1000, 1);
        first.generated(100);
        // 送っている CSV があっても、まだ作ったことのない種類は、空きが少なくても見積もりがないので断らない
        free = 199;
        CsvAdmission.Permit second = admission.tryAcquire(other);
        assertThat(second).isNotNull();
        // 同じ種類は、直近の大きさの 2 倍（200）より空きが少ないので断る
        assertThat(start(1)).isNull();
        second.close();
        first.close();
    }

    @Test
    void kindsHoldingTwoConnectionsUseTwoSlots() {
        // DB の接続を 2 本持つ種類（一括アップロードの登録）は、枠を 2 つ使う
        CsvKind two = new CsvKind() {
            @Override
            public String logName() {
                return "接続を 2 本持つ処理";
            }

            @Override
            public int slots() {
                return 2;
            }
        };
        // 何も動いていなければ、上限 1 でも、上限を 2 に上げて入れる
        CsvAdmission.Permit first = admission.tryAcquire(two);
        assertThat(first).isNotNull();
        assertThat(admission.limit()).isEqualTo(2);
        assertThat(admission.usedSlots()).isEqualTo(2);
        // 見込みが出るまでは、ほかの処理を入れない（上限まで使っている）
        first.started(10);
        assertThat(admission.tryAcquire(LIST)).isNull();
        // 見込みが出て目標の中なら、1 つ使う処理を入れる（上限は 3）
        chunk(first, 1, 0.1);
        CsvAdmission.Permit second = admission.tryAcquire(LIST);
        assertThat(second).isNotNull();
        assertThat(admission.limit()).isEqualTo(3);
        assertThat(admission.usedSlots()).isEqualTo(3);
        // 天井（5）を超えては入れない：もう 1 つの 2 つ使う処理は、3 + 2 = 5 なので入る。その次は入らない
        second.started(10);
        chunk(second, 1, 0.1);
        CsvAdmission.Permit third = admission.tryAcquire(two);
        assertThat(third).isNotNull();
        assertThat(admission.usedSlots()).isEqualTo(5);
        third.started(10);
        chunk(third, 1, 0.1);
        assertThat(admission.tryAcquire(LIST)).isNull();
        first.close();
        second.close();
        third.close();
        assertThat(admission.usedSlots()).isZero();

        // 天井が 1 なら、2 つ使う種類も 1 つとして数える（いつまでも入れないことはない）
        ceiling = 1;
        CsvAdmission.Permit alone = admission.tryAcquire(two);
        assertThat(alone).isNotNull();
        assertThat(admission.usedSlots()).isEqualTo(1);
        alone.close();
    }

    @Test
    void reservesTheExpectedSizeAfterCounting() {
        free = 1000;
        // 見込み 800 の 1.25 倍（1000）は足りる
        CsvAdmission.Permit first = start(10);
        assertThat(first.reserve(800)).isEqualTo(CsvAdmission.Room.OK);
        chunk(first, 1, 0.1);
        // ほかの処理の予約（1000）を引くと足りないので、混み合っている
        CsvAdmission.Permit second = start(10);
        assertThat(second).isNotNull();
        assertThat(second.reserve(100)).isEqualTo(CsvAdmission.Room.BUSY);
        second.close();
        first.close();
        // ほかに何も動いていなくても足りなければ、大きすぎる
        CsvAdmission.Permit alone = start(10);
        assertThat(alone.reserve(801)).isEqualTo(CsvAdmission.Room.TOO_LARGE);
        alone.close();
        assertThat(admission.running()).isZero();
    }

    @Test
    void refusesWhenTheExpectedSizeIsOverTheFileLimit() {
        // メモリーが足りていても、見込みが CSV 1 つの大きさの上限（256 MB）を超えれば断る。ちょうどなら作れる
        CsvAdmission.Permit permit = start(10);
        assertThat(permit.reserve(DataSize.ofMegabytes(256).toBytes() + 1)).isEqualTo(CsvAdmission.Room.OVER_FILE_LIMIT);
        assertThat(CsvRun.refused(CsvAdmission.Room.OVER_FILE_LIMIT)).isEqualTo(CsvRun.OVER_FILE_LIMIT);
        assertThat(permit.reserve(DataSize.ofMegabytes(256).toBytes())).isEqualTo(CsvAdmission.Room.OK);
        permit.close();
        assertThat(CsvRun.refused(CsvAdmission.Room.TOO_LARGE)).isEqualTo(CsvRun.TOO_LARGE);
        assertThat(CsvRun.refused(CsvAdmission.Room.BUSY)).isEqualTo(CsvRun.NO_ROOM);
    }

    @Test
    void refusesWhenMemoryIsShort() {
        CsvAdmission.Permit first = start(10);
        chunk(first, 10, 0.1);
        first.generated(100);
        // 送っている CSV があり、空きが直近の同じ種類の 2 倍（200）より少なければ断る
        free = 199;
        assertThat(start(1)).isNull();
        // 送り終えて、ほかに作っている・送っている CSV がなければ、空きが少なくても作る
        first.close();
        assertThat(start(1)).isNotNull();
    }

    @Test
    void closingTwiceAndClosingWithoutStartingAreSafe() {
        CsvAdmission.Permit permit = admission.tryAcquire(LIST);
        // 同じ人の CSV がほかで作られていたときなど、始めずに返す
        permit.close();
        permit.close();
        assertThat(admission.running()).isZero();
        CsvAdmission.Permit next = start(1);
        chunk(next, 1, 0.1);
        next.generated(10);
        assertThat(admission.running()).isZero();
        next.close();
        next.close();
        assertThat(start(1)).isNotNull();
    }
}
