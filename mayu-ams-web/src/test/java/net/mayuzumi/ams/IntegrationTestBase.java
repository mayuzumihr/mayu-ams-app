package net.mayuzumi.ams;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import net.mayuzumi.ams.tenant.CheckingTenantJdbc;
import net.mayuzumi.ams.tenant.TestLogin;

/**
 * 結合テストの土台。テスト用の MySQL 8.4（Testcontainers）に db/schema-mysql84.sql で表を作り、
 * テストのたびに src/test/resources/integration-data.sql のデータを入れ直す。
 * 画面の操作は MockMvc で、ログインしている人は TestLogin で決める。
 * アプリが実行する SQL は CheckingTenantJdbc で、すべての表がテナントで絞られているかを確かめる。
 */
@Import({ TestcontainersConfiguration.class, CheckingTenantJdbc.Config.class })
@SpringBootTest
@AutoConfigureMockMvc
public abstract class IntegrationTestBase {

    // 表を作るのは、テストの実行中に 1 回だけ（コンテナーも 1 つを使い回す）
    private static boolean schemaCreated;

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void resetDatabase() {
        if (!schemaCreated) {
            new ResourceDatabasePopulator(new FileSystemResource("../db/schema-mysql84.sql")).execute(dataSource);
            schemaCreated = true;
        }
        new ResourceDatabasePopulator(new ClassPathResource("integration-data.sql")).execute(dataSource);
    }

    // アプリが実行した SQL に、テナントの条件の書き忘れがなかったこと
    @AfterEach
    void noTenantSqlViolations() {
        assertThat(CheckingTenantJdbc.takeViolations()).isEmpty();
    }

    /** NEEC のユーザーとして GET する */
    protected ResultActions getAs(String userId, String url) throws Exception {
        return mvc.perform(get(url).with(TestLogin.as("NEEC", userId)));
    }

    /** NEEC のユーザーとして POST する（name, value, name, value, ...） */
    protected ResultActions postAs(String userId, String url, String... params) throws Exception {
        var request = post(url).with(TestLogin.as("NEEC", userId)).with(csrf());
        for (int i = 0; i < params.length; i += 2) {
            request = request.param(params[i], params[i + 1]);
        }
        return mvc.perform(request);
    }

    /**
     * DB のすべての表（{@code t_} で始まるもの）の指紋：表ごとの「行の数:全列の CRC32 の BIT_XOR」。
     * リクエストのたびに書く {@code last_accessed_at}・{@code last_login_at} と、アクセスログの表 {@code t_access_logs} は入れない
     * （何も変えない送信の前後で同じになる）。
     */
    protected Map<String, String> dbFingerprint() {
        List<String> tables = jdbc.sql("""
                SELECT table_name FROM information_schema.tables
                 WHERE table_schema = DATABASE() AND table_name LIKE 't\\_%' AND table_name <> 't_access_logs'
                 ORDER BY table_name
                """).query(String.class).list();
        Map<String, String> sums = new LinkedHashMap<>();
        for (String table : tables) {
            List<String> columns = jdbc.sql("""
                    SELECT column_name FROM information_schema.columns
                     WHERE table_schema = DATABASE() AND table_name = :table
                       AND column_name NOT IN ('last_accessed_at', 'last_login_at')
                     ORDER BY ordinal_position
                    """).param("table", table).query(String.class).list();
            String row = columns.stream().map(c -> "COALESCE(CAST(" + c + " AS CHAR), '<NULL>')")
                    .collect(Collectors.joining(", '|', "));
            sums.put(table, jdbc.sql("SELECT CONCAT(COUNT(*), ':', COALESCE(BIT_XOR(CRC32(CONCAT(" + row + "))), 0)) FROM "
                    + table).query(String.class).single());
        }
        return sums;
    }

    /** SELECT COUNT(*) の結果 */
    protected int count(String sql, Object... params) {
        var statement = jdbc.sql(sql);
        for (Object param : params) {
            statement = statement.param(param);
        }
        return statement.query(Integer.class).single();
    }
}
