package net.mayuzumi.ams.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.diagnostics.FailureAnalyzer;
import org.springframework.core.io.support.SpringFactoriesLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.util.unit.DataSize;

class CsvUploadLimitsTest {

    private static final CsvUploadLimits.Limit ONE_MB = limit(DataSize.ofMegabytes(1), 1000);
    private static final CsvUploadLimits LIMITS = new CsvUploadLimits(ONE_MB, ONE_MB, ONE_MB,
            new CsvUploadLimits.Attendances(limit(DataSize.ofMegabytes(1), 5000), limit(DataSize.ofMegabytes(1), 5000)), 100);

    private static CsvUploadLimits.Limit limit(DataSize maxBytes, int maxRows) {
        return new CsvUploadLimits.Limit(maxBytes, maxRows);
    }

    // 1 つの対象だけを変えた上限（ほかは 1 MB・1000 行）
    private static CsvUploadLimits withBulk(CsvUploadLimits.Limit bulk) {
        return new CsvUploadLimits(ONE_MB, ONE_MB, ONE_MB, new CsvUploadLimits.Attendances(ONE_MB, bulk), 100);
    }

    @Test
    void sizeLabelAndMessagesComeFromTheSetting() {
        assertThat(ONE_MB.sizeLabel()).isEqualTo("1 MB");
        assertThat(limit(DataSize.ofKilobytes(512), 1).sizeLabel()).isEqualTo("512 KB");
        assertThat(limit(DataSize.ofBytes(1000), 1).sizeLabel()).isEqualTo("1000 バイト");
        assertThat(limit(DataSize.ofMegabytes(5), 1).tooLargeError())
                .isEqualTo("ファイルが大きすぎます（5 MB まで）。ファイルを分けてください。");
    }

    @Test
    void fileAndPostedTextAreCheckedAgainstMaxBytes() throws IOException {
        CsvUploadLimits.Limit small = limit(DataSize.ofBytes(10), 1);
        assertThat(small.text(new MockMultipartFile("file", "a.csv", "text/csv", "a,b\n1,2\n".getBytes()))).contains("a,b\n1,2\n");
        MockMultipartFile large = new MockMultipartFile("file", "a.csv", "text/csv", "a,b\n1,2\n3,4\n".getBytes());
        assertThat(small.text(large)).isEmpty();
        assertThat(small.fileError(large)).contains("10 バイト まで");
        assertThat(small.text("0123456789")).contains("0123456789");
        assertThat(small.text("01234567890")).isEmpty();
    }

    @Test
    void eachTargetHasItsOwnLimitOnTheScreen() {
        // 対象ごとに、画面の説明（行の数・大きさ）と、送る前のブラウザーのチェックの値が変わる
        CsvUploadLimits limits = new CsvUploadLimits(limit(DataSize.ofKilobytes(100), 10), limit(DataSize.ofKilobytes(200), 20),
                limit(DataSize.ofKilobytes(300), 30),
                new CsvUploadLimits.Attendances(limit(DataSize.ofKilobytes(400), 40), limit(DataSize.ofKilobytes(500), 50)), 2);
        ExtendedModelMap model = new ExtendedModelMap();
        CsvUploadLimits.addTo(model, limits.attendances().bulk());
        assertThat(model).containsEntry("maxRows", 50).containsEntry("maxSize", "500 KB")
                .containsEntry("maxBytes", DataSize.ofKilobytes(500).toBytes())
                .containsEntry("tooLarge", "ファイルが大きすぎます（500 KB まで）。ファイルを分けてください。");
        CsvUploadLimits.addTo(model, limits.students());
        assertThat(model).containsEntry("maxRows", 20).containsEntry("maxSize", "200 KB");
        assertThat(limits.largestMaxBytes()).isEqualTo(DataSize.ofKilobytes(500));
        // エラーは max-errors-shown 個まで出し、残りは数だけ
        limits.addErrorsTo(model, List.of("a", "b", "c", "d"));
        assertThat(model).containsEntry("errors", List.of("a", "b")).containsEntry("moreErrors", 2);
    }

    @Test
    void wrongValuesStopTheStart() {
        assertThatThrownBy(() -> withBulk(null)).isInstanceOf(CsvUploadLimitsException.class);
        assertThatThrownBy(() -> withBulk(limit(null, 1))).isInstanceOf(CsvUploadLimitsException.class);
        assertThatThrownBy(() -> withBulk(limit(DataSize.ofBytes(0), 1))).isInstanceOf(CsvUploadLimitsException.class);
        assertThatThrownBy(() -> withBulk(limit(DataSize.ofMegabytes(1), 0))).isInstanceOf(CsvUploadLimitsException.class);
        assertThatThrownBy(() -> new CsvUploadLimits(ONE_MB, ONE_MB, ONE_MB, null, 100))
                .isInstanceOf(CsvUploadLimitsException.class);
        assertThatThrownBy(() -> new CsvUploadLimits(ONE_MB, ONE_MB, ONE_MB, LIMITS.attendances(), 0))
                .isInstanceOf(CsvUploadLimitsException.class).hasMessageContaining("max-errors-shown");
    }

    // Tomcat の maxPostSize を multipart のリクエストの上限と同じにして確かめる
    private static void check(CsvUploadLimits limits, DataSize maxFileSize, DataSize maxRequestSize) {
        CsvUploadLimitsCheck.check(limits, maxFileSize, maxRequestSize, maxRequestSize);
    }

    @Test
    void multipartLimitsMustBeLargerThanTheLargestCsvLimit() {
        check(LIMITS, DataSize.ofMegabytes(10), DataSize.ofMegabytes(11));
        check(LIMITS, DataSize.ofMegabytes(2), DataSize.ofMegabytes(3));
        // ファイルの上限が同じ（大きすぎるファイルが 413 になる）
        assertThatThrownBy(() -> check(LIMITS, DataSize.ofMegabytes(1), DataSize.ofMegabytes(11)))
                .isInstanceOf(CsvUploadLimitsException.class).hasMessageContaining("max-file-size");
        // 確認の画面の「登録」で送る文字が入らない
        assertThatThrownBy(() -> check(LIMITS, DataSize.ofMegabytes(10), DataSize.ofBytes(3 * 1024 * 1024 - 1)))
                .isInstanceOf(CsvUploadLimitsException.class).hasMessageContaining("max-request-size");
        // 比べるのは、いちばん大きい対象（ここでは一括の出席の 4 MB）
        CsvUploadLimits bulkLarger = withBulk(limit(DataSize.ofMegabytes(4), 5000));
        assertThatThrownBy(() -> check(bulkLarger, DataSize.ofMegabytes(4), DataSize.ofMegabytes(20)))
                .hasMessage("spring.servlet.multipart.max-file-size（4 MB）は、ams.csv.upload の max-bytes のいちばん大きい値（4 MB）より大きくしてください。");
        assertThatThrownBy(() -> check(bulkLarger, DataSize.ofMegabytes(10), DataSize.ofMegabytes(11)))
                .hasMessageContaining("max-request-size");
    }

    @Test
    void tomcatMaxPostSizeMustNotBeSmallerThanTheMultipartRequest() {
        // 00190（2026-12-04）の形：一括の出席 8 MB・リクエスト 25 MB で、Tomcat の maxPostSize が既定の 2 MB のまま
        CsvUploadLimits bulk8 = withBulk(limit(DataSize.ofMegabytes(8), 500000));
        assertThatThrownBy(() -> CsvUploadLimitsCheck.check(bulk8, DataSize.ofMegabytes(10), DataSize.ofMegabytes(25), DataSize.ofMegabytes(2)))
                .isInstanceOf(CsvUploadLimitsException.class)
                .hasMessage("server.tomcat.max-http-form-post-size（2 MB）は、spring.servlet.multipart.max-request-size（25 MB）以上にしてください"
                        + "（確認の画面の「登録」で送り直すファイルの文字に、この上限もかかります）。");
        // 今の 1 MB の上限でも、既定の 2 MB では確認の画面の文字（最大 3 MB）が入らない
        assertThatThrownBy(() -> CsvUploadLimitsCheck.check(LIMITS, DataSize.ofMegabytes(10), DataSize.ofMegabytes(11), DataSize.ofMegabytes(2)))
                .hasMessageContaining("max-http-form-post-size");
        // 0 は Spring Boot が Tomcat に渡さないので、Tomcat の既定の 2 MB として比べる
        assertThatThrownBy(() -> CsvUploadLimitsCheck.check(LIMITS, DataSize.ofMegabytes(10), DataSize.ofMegabytes(11), DataSize.ofBytes(0)))
                .hasMessageContaining("max-http-form-post-size（2 MB）");
        // ちょうど同じ・大きい・負の値（上限なし）はよい
        CsvUploadLimitsCheck.check(LIMITS, DataSize.ofMegabytes(10), DataSize.ofMegabytes(11), DataSize.ofMegabytes(11));
        CsvUploadLimitsCheck.check(LIMITS, DataSize.ofMegabytes(10), DataSize.ofMegabytes(11), DataSize.ofMegabytes(50));
        CsvUploadLimitsCheck.check(bulk8, DataSize.ofMegabytes(10), DataSize.ofMegabytes(25), DataSize.ofBytes(-1));
        // 1 バイトでも小さければ止める
        assertThatThrownBy(() -> CsvUploadLimitsCheck.check(LIMITS, DataSize.ofMegabytes(10), DataSize.ofMegabytes(11),
                DataSize.ofBytes(DataSize.ofMegabytes(11).toBytes() - 1))).hasMessageContaining("max-http-form-post-size");
    }

    @Test
    void applicationYamlHasTheLimits() throws IOException {
        // application.yaml の値（変えたら、画面の説明・テストの「1 MB」「1000 行」「5000 行」も変わる）
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yaml"));
        Properties p = yaml.getObject();
        for (String target : List.of("lectures", "students", "users")) {
            assertThat(p.getProperty("ams.csv.upload." + target + ".max-bytes")).as(target).isEqualTo("1MB");
            assertThat(p.getProperty("ams.csv.upload." + target + ".max-rows")).as(target).isEqualTo("1000");
        }
        for (String target : List.of("lecture", "bulk")) {
            assertThat(p.getProperty("ams.csv.upload.attendances." + target + ".max-bytes")).as(target).isEqualTo("1MB");
            assertThat(p.getProperty("ams.csv.upload.attendances." + target + ".max-rows")).as(target).isEqualTo("5000");
        }
        assertThat(p.getProperty("ams.csv.upload.max-errors-shown")).isEqualTo("100");
        assertThat(p.getProperty("server.tomcat.max-http-form-post-size")).isEqualTo("11MB");
        CsvUploadLimitsCheck.check(LIMITS, DataSize.parse(p.getProperty("spring.servlet.multipart.max-file-size")),
                DataSize.parse(p.getProperty("spring.servlet.multipart.max-request-size")),
                DataSize.parse(p.getProperty("server.tomcat.max-http-form-post-size")));
    }

    @Test
    void wrongSettingsAreExplainedAtTheTopOfTheLog() {
        // 起動を止めた理由は、スタックトレースの奥ではなく「APPLICATION FAILED TO START」の Description と Action に出す
        CsvUploadLimitsException cause = new CsvUploadLimitsException("理由の文。");
        FailureAnalysis analysis = new CsvUploadLimitsFailureAnalyzer()
                .analyze(new IllegalStateException("Bean の生成に失敗", cause));
        assertThat(analysis.getDescription()).isEqualTo("CSV ファイルのアップロードの上限の設定に不備があります。理由の文。");
        assertThat(analysis.getAction()).contains("application.yaml", "AMS_CSV_UPLOAD_LECTURES_MAXBYTES");
        // 値がないものは、どの対象のどの値かが分かる
        assertThatThrownBy(() -> withBulk(limit(null, 1000)))
                .hasMessage("ams.csv.upload.attendances.bulk の max-bytes・max-rows は、どちらも書いて、1 以上にしてください"
                        + "（今の値：max-bytes=なし、max-rows=1000。書いていない行の数は 0）。");
        // ams のほかの設定の不備も、同じように説明する
        FailureAnalysis settings = new SettingsFailureAnalyzer()
                .analyze(new IllegalStateException("Bean の生成に失敗", new SettingsException("理由の文。")));
        assertThat(settings.getDescription()).isEqualTo("アプリの設定（ams）に不備があります。理由の文。");
        assertThat(settings.getAction()).contains("application.yaml", "AMS_CSV_JOB_TIMELIMIT");
        // Spring Boot が META-INF/spring.factories から読む（引数の要るほかの分析は、ここでは作らずに飛ばす）
        assertThat(SpringFactoriesLoader.forDefaultResourceLocation().load(FailureAnalyzer.class, null,
                SpringFactoriesLoader.FailureHandler.handleMessage((message, failure) -> { })))
                .hasAtLeastOneElementOfType(CsvUploadLimitsFailureAnalyzer.class)
                .hasAtLeastOneElementOfType(SettingsFailureAnalyzer.class);
    }
}
