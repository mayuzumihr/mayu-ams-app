package net.mayuzumi.ams.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * CSV の処理（出席率リストの CSV、出席の一括ダウンロード・一括アップロード）にかけてよい時間（{@code application.yaml} の {@code ams.csv.job.time-limit}）が、
 * Cloud Run の制限時間（{@code .github/workflows/mayu-ams-web-deploy.yml} の {@code --timeout}）とずれていないことを確かめる。
 *
 * <p>決まり：{@code .github/workflows/mayu-ams-web-deploy.yml} に {@code --timeout} がなければ、Cloud Run の既定の 300 秒なので、yaml も 300 秒。
 * {@code --timeout} があれば、同じ値を環境変数 {@code AMS_CSV_JOB_TIMELIMIT} でも渡して、yaml の値を上書きする。
 * コンソールや {@code gcloud run services update} で直接変えたときのずれは、確かめられない。
 */
class DeployTimeLimitTest {

    // Cloud Run の制限時間の既定の値（秒）
    private static final int CLOUD_RUN_DEFAULT_SECONDS = 300;
    private static final String ENV = "AMS_CSV_JOB_TIMELIMIT";

    private static final Pattern TIMEOUT = Pattern.compile("--timeout[= ]\"?([^\"\\s\\\\]+)");
    private static final Pattern ENV_VALUE = Pattern.compile(ENV + "=([^,\"\\s\\\\]+)");
    private static final Pattern YAML = Pattern.compile("(?m)^\\s+time-limit:\\s*(\\S+)\\s*$");

    @Test
    void deployScriptAndApplicationYamlAgree() throws Exception {
        String deploy = Files.readString(Path.of("../.github/workflows/mayu-ams-web-deploy.yml"));
        Matcher yaml = YAML.matcher(Files.readString(Path.of("src/main/resources/application.yaml")));
        assertThat(yaml.find()).as("application.yaml の ams.csv.job.time-limit").isTrue();
        Matcher timeout = TIMEOUT.matcher(deploy);
        Matcher env = ENV_VALUE.matcher(deploy);
        if (!timeout.find()) {
            assertThat(env.find()).as("--timeout がないのに " + ENV + " を渡している").isFalse();
            assertThat(yaml.group(1)).as("--timeout がなければ、yaml は Cloud Run の既定の値")
                    .isEqualTo(CLOUD_RUN_DEFAULT_SECONDS + "s");
            return;
        }
        assertThat(env.find()).as("--timeout を変えたら、同じ値を " + ENV + " でも渡す").isTrue();
        // 数字（600・600s）でも変数（$TIMEOUT・${TIMEOUT}）でも、同じものを渡していること
        assertThat(strip(env.group(1))).isEqualTo(strip(timeout.group(1)));
    }

    // 末尾の s（秒）と、変数の ${ } を外して比べる
    private static String strip(String value) {
        return value.replaceAll("^\\$\\{?|\\}?s?$|s$", "");
    }

    @Test
    void environmentVariableOverridesTheYamlValue() {
        // Spring Boot が環境変数を読むときと同じ仕組みで、AMS_CSV_JOB_TIMELIMIT が ams.csv.job.time-limit になることを確かめる
        StandardEnvironment environment = new StandardEnvironment();
        String name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        environment.getPropertySources().replace(name,
                new SystemEnvironmentPropertySource(name, Map.<String, Object>of(ENV, "600s")));
        ConfigurationPropertySources.attach(environment);
        assertThat(environment.getProperty("ams.csv.job.time-limit")).isEqualTo("600s");
    }
}
