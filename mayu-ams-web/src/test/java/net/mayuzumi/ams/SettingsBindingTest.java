package net.mayuzumi.ams;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.unit.DataSize;

import net.mayuzumi.ams.csvjob.CsvJobSettings;
import net.mayuzumi.ams.lecture.ConflictRetrySettings;
import net.mayuzumi.ams.lecture.LectureLimits;
import net.mayuzumi.ams.accesslog.AccessLogSettings;
import net.mayuzumi.ams.tenant.LoginSettings;
import net.mayuzumi.ams.web.CookieSettings;
import net.mayuzumi.ams.web.CsvUploadLimits;
import net.mayuzumi.ams.web.CsvUploadLimitsException;
import net.mayuzumi.ams.web.SettingsException;

/**
 * {@code application.yaml} の {@code ams} の値が、それぞれの設定の record に、Spring Boot と同じ仕組みで入ることを確かめる。
 *
 * <p>名前の書き違い（yaml と record の項目名）があると、値が入らずに起動が止まるので、ここで見つける。
 * 環境変数で上書きできること、値が正しくないと起動を止めることも確かめる。
 */
class SettingsBindingTest {

    // application.yaml を読み、必要なら環境変数を足した環境を作る（Spring Boot と同じく、環境変数が yaml より先）
    private static Binder binder(Map<String, Object> env, Map<String, Object> overrides) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        environment.getPropertySources().replace(name, new SystemEnvironmentPropertySource(name, env));
        environment.getPropertySources().addFirst(new MapPropertySource("overrides", overrides));
        new YamlPropertySourceLoader().load("application.yaml", new ClassPathResource("application.yaml"))
                .forEach(source -> environment.getPropertySources().addLast(source));
        ConfigurationPropertySources.attach(environment);
        return Binder.get(environment);
    }

    private static <T> T bind(Binder binder, String prefix, Class<T> type) {
        return binder.bindOrCreate(prefix, type);
    }

    @Test
    void applicationYamlFillsEverySetting() throws IOException {
        Binder binder = binder(Map.of(), Map.of());
        assertThat(bind(binder, "ams.db.retry", ConflictRetrySettings.class)).isEqualTo(new ConflictRetrySettings(5));
        assertThat(bind(binder, "ams.access-log", AccessLogSettings.class)).isEqualTo(new AccessLogSettings(180));
        assertThat(bind(binder, "ams.login", LoginSettings.class)).isEqualTo(
                new LoginSettings(Duration.ofHours(8), new LoginSettings.Pending(5, Duration.ofMinutes(10))));
        assertThat(bind(binder, "ams.csv.job", CsvJobSettings.class)).isEqualTo(new CsvJobSettings(Duration.ofSeconds(300),
                Duration.ofSeconds(10), DataSize.ofMegabytes(256), new CsvJobSettings.Chunk(50, Duration.ofMillis(500))));
        CsvUploadLimits.Limit oneMb1000 = new CsvUploadLimits.Limit(DataSize.ofMegabytes(1), 1000);
        CsvUploadLimits.Limit oneMb5000 = new CsvUploadLimits.Limit(DataSize.ofMegabytes(1), 5000);
        assertThat(bind(binder, "ams.csv.upload", CsvUploadLimits.class)).isEqualTo(new CsvUploadLimits(oneMb1000, oneMb1000,
                oneMb1000, new CsvUploadLimits.Attendances(oneMb5000, oneMb5000), 100));
        assertThat(bind(binder, "ams.lectures", LectureLimits.class)).isEqualTo(
                new LectureLimits(new LectureLimits.Students(500), new LectureLimits.Instructors(100, 50)));
        assertThat(bind(binder, "ams.cookie", CookieSettings.class)).isEqualTo(new CookieSettings(
                new CookieSettings.Cookie(Duration.ofDays(365)), new CookieSettings.Cookie(Duration.ofDays(365))));
        // A1・A4（Spring Boot がそのまま読む）も、既定と同じ値を書いている
        assertThat(binder.bind("spring.datasource.hikari.maximum-pool-size", Integer.class).get()).isEqualTo(10);
        assertThat(binder.bind("server.tomcat.max-parameter-count", Integer.class).get()).isEqualTo(1000);
    }

    @Test
    void environmentVariablesOverrideTheYaml() throws IOException {
        // ブロックの名前に "-" がないので、環境変数の名前は区切りがそのまま分かる
        Binder binder = binder(Map.of("AMS_CSV_UPLOAD_ATTENDANCES_BULK_MAXROWS", "8000",
                "AMS_LECTURES_INSTRUCTORS_MAXSEARCHRESULTS", "30",
                "AMS_CSV_JOB_CHUNK_MINROWS", "20",
                "AMS_CSV_JOB_MAXFILESIZE", "100MB",
                "AMS_COOKIE_TENANT_MAXAGE", "30d"), Map.of());
        assertThat(bind(binder, "ams.csv.upload", CsvUploadLimits.class).attendances().bulk().maxRows()).isEqualTo(8000);
        assertThat(bind(binder, "ams.csv.upload", CsvUploadLimits.class).attendances().lecture().maxRows()).isEqualTo(5000);
        assertThat(bind(binder, "ams.lectures", LectureLimits.class).instructors().maxSearchResults()).isEqualTo(30);
        assertThat(bind(binder, "ams.csv.job", CsvJobSettings.class).chunk().minRows()).isEqualTo(20);
        assertThat(bind(binder, "ams.csv.job", CsvJobSettings.class).maxFileSize()).isEqualTo(DataSize.ofMegabytes(100));
        assertThat(bind(binder, "ams.cookie", CookieSettings.class).tenant().maxAge()).isEqualTo(Duration.ofDays(30));
    }

    @Test
    void wrongValuesStopTheStart() throws IOException {
        // 0 以下・書いていない値は、どの設定をどう直すかを書いた例外で止める（ログは SettingsFailureAnalyzer）
        assertThatThrownBy(() -> bind(binder(Map.of(), Map.of("ams.db.retry.max-attempts", "0")), "ams.db.retry",
                ConflictRetrySettings.class))
                .isInstanceOf(BindException.class).rootCause().isInstanceOf(SettingsException.class)
                .hasMessageContaining("ams.db.retry.max-attempts");
        assertThatThrownBy(() -> bind(binder(Map.of(), Map.of("ams.login.pending.max-age", "0s")), "ams.login",
                LoginSettings.class))
                .rootCause().isInstanceOf(SettingsException.class).hasMessageContaining("ams.login.pending.max-age");
        assertThatThrownBy(() -> bind(binder(Map.of(), Map.of("ams.csv.job.chunk.min-rows", "-1")), "ams.csv.job",
                CsvJobSettings.class))
                .rootCause().isInstanceOf(SettingsException.class).hasMessageContaining("ams.csv.job.chunk.min-rows");
        assertThatThrownBy(() -> bind(binder(Map.of(), Map.of("ams.lectures.students.max-add", "0")), "ams.lectures",
                LectureLimits.class))
                .rootCause().isInstanceOf(SettingsException.class).hasMessageContaining("ams.lectures.students.max-add");
        assertThatThrownBy(() -> bind(binder(Map.of(), Map.of("ams.cookie.conditions.max-age", "0d")), "ams.cookie",
                CookieSettings.class))
                .rootCause().isInstanceOf(SettingsException.class).hasMessageContaining("ams.cookie.conditions.max-age");
        assertThatThrownBy(() -> bind(binder(Map.of(), Map.of("ams.csv.upload.users.max-rows", "0")), "ams.csv.upload",
                CsvUploadLimits.class))
                .rootCause().isInstanceOf(CsvUploadLimitsException.class).hasMessageContaining("ams.csv.upload.users");
        // まとまりごと書いていないときも止める
        assertThatThrownBy(() -> bind(binder(Map.of(), Map.of("ams.csv.job.max-file-size", "0B")), "ams.csv.job",
                CsvJobSettings.class))
                .rootCause().isInstanceOf(SettingsException.class).hasMessageContaining("ams.csv.job.max-file-size");
        assertThatThrownBy(() -> new CsvJobSettings(Duration.ofSeconds(300), Duration.ofSeconds(10), DataSize.ofMegabytes(256), null))
                .isInstanceOf(SettingsException.class).hasMessage("ams.csv.job.chunk を書いてください。");
    }
}
