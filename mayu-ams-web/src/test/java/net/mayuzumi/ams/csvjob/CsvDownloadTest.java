package net.mayuzumi.ams.csvjob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.SessionRepository;
import org.springframework.util.unit.DataSize;

import net.mayuzumi.ams.tenant.ConnectionPoolStatus;

/**
 * CSV を作って送る流れ（{@link CsvDownload}）のうち、送り方と大きさの上限（{@code ams.csv.job.max-file-size}）を確かめる（2026-12-07）。
 *
 * <p>長さ（Content-Length）を付けると、Cloud Run が 32 MiB を超える応答を返さず 500 になった（00198）ので、付けずに送る。
 */
class CsvDownloadTest {

    private static final CsvKind KIND = () -> "テストの CSV";
    private static final String PREFIX = "ams-download-test-";

    private CsvDownload download;

    @BeforeEach
    void setUp() {
        ConnectionPoolStatus pool = mock(ConnectionPoolStatus.class);
        when(pool.maxConnections()).thenReturn(10);
        // CSV 1 つは 100 バイトまで
        CsvJobSettings settings = new CsvJobSettings(Duration.ofSeconds(300), Duration.ofSeconds(10),
                DataSize.ofBytes(100), new CsvJobSettings.Chunk(50, Duration.ofMillis(500)));
        download = new CsvDownload(new CsvLimiter(pool, settings), new CsvWatch(mock(SessionRepository.class)),
                mock(CsvUserLock.class));
    }

    private Optional<CsvDownload.Refusal> send(MockHttpServletResponse response, String body, CsvRun result)
            throws Exception {
        return download.send(KIND, null, "adm", "test.csv", PREFIX, null, new MockHttpServletRequest(), response,
                (out, permit, progress) -> {
                    out.write(body);
                    return result;
                });
    }

    @Test
    void sendsWithoutContentLength() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(send(response, "a,b\n", CsvRun.DONE)).isEmpty();
        assertThat(response.getHeader("Content-Length")).isNull();
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("a,b\n");
        assertThat(temporaryFiles()).isZero();
    }

    @Test
    void fileOverTheLimitIsNotSent() throws Exception {
        // 見積もりのない CSV（出席率リスト）も、作った一時ファイルが上限を超えたら送らない。ちょうどなら送る
        MockHttpServletResponse over = new MockHttpServletResponse();
        assertThat(send(over, "x".repeat(101), CsvRun.DONE)).contains(new CsvDownload.Refusal(
                "CSV が大きすぎるため、作成できません（100 バイト まで）。条件を絞るか、期間を分けてから、もう一度押してください。", false));
        assertThat(over.getContentAsByteArray()).isEmpty();
        assertThat(over.isCommitted()).isFalse();
        assertThat(temporaryFiles()).isZero();
        MockHttpServletResponse exact = new MockHttpServletResponse();
        assertThat(send(exact, "x".repeat(100), CsvRun.DONE)).isEmpty();
        assertThat(exact.getContentAsByteArray()).hasSize(100);
    }

    @Test
    void expectedSizeOverTheLimitIsRefused() throws Exception {
        // 一括ダウンロードが行の数から見積もって断ったとき（CsvRun.OVER_FILE_LIMIT）も同じ文
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThat(send(response, "", CsvRun.OVER_FILE_LIMIT).map(CsvDownload.Refusal::message))
                .contains(CsvDownload.overFileLimit(DataSize.ofBytes(100)));
        assertThat(response.getContentAsByteArray()).isEmpty();
    }

    // 作りかけ・送りかけの一時ファイルの数
    private static long temporaryFiles() throws Exception {
        try (var files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.filter(f -> f.getFileName().toString().startsWith(PREFIX)).count();
        }
    }
}
